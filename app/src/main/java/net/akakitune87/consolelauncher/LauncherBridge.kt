package net.akakitune87.consolelauncher

import android.app.ActivityManager
import android.content.ComponentName
import android.content.Context
import android.content.Intent
import android.content.IntentFilter
import android.content.pm.ApplicationInfo
import android.content.pm.LauncherApps
import android.content.pm.ShortcutInfo
import android.os.Process
import android.graphics.Bitmap
import android.graphics.Canvas
import android.net.ConnectivityManager
import android.net.NetworkCapabilities
import android.net.TrafficStats
import android.net.Uri
import android.os.BatteryManager
import android.os.Build
import android.os.Environment
import android.os.StatFs
import android.os.SystemClock
import android.provider.Settings
import android.util.Log
import android.webkit.JavascriptInterface
import android.webkit.WebResourceResponse
import org.json.JSONArray
import org.json.JSONObject
import java.io.ByteArrayInputStream
import java.io.ByteArrayOutputStream
import java.util.concurrent.ConcurrentHashMap
import java.util.concurrent.Executors

/**
 * JS から `window.AndroidBridge.xxx()` で呼ばれる窓口。
 * 戻り値はすべて JSON 文字列（JS 側の bridge.js がパースする）。
 *
 * ※ 将来 Compose 版に移行するときは、このクラスのデータ取得部分をそのまま流用できるよう
 *   「データを返すだけ」に留めている。
 */
private const val SC_PREFIX = "sc_"
private val SAFE_ID = Regex("[A-Za-z0-9_-]+")

class LauncherBridge(private val act: HomeActivity) {

    private val pm = act.packageManager
    private val prefs = act.getSharedPreferences("console", Context.MODE_PRIVATE)
    private val iconCache = ConcurrentHashMap<String, ByteArray>()
    private val worker = Executors.newSingleThreadExecutor()

    // ---------- アプリ ----------

    @JavascriptInterface
    fun getApps(): String {
        val intent = Intent(Intent.ACTION_MAIN).addCategory(Intent.CATEGORY_LAUNCHER)
        val arr = JSONArray()
        for (ri in pm.queryIntentActivities(intent, 0)) {
            val ai = ri.activityInfo
            if (ai.packageName == act.packageName) continue
            arr.put(JSONObject().apply {
                put("pkg", ai.packageName)
                put("cls", ai.name)
                put("label", ri.loadLabel(pm).toString())
                put("system", (ai.applicationInfo.flags and ApplicationInfo.FLAG_SYSTEM) != 0)
                put("category", categoryName(ai.applicationInfo.category))
                put("installed", try { pm.getPackageInfo(ai.packageName, 0).firstInstallTime } catch (_: Exception) { 0L })
            })
        }
        // ピン留めショートカット（ブラウザの「ホーム画面に追加」など）。cls は "sc_" + id の base64
        for (si in pinnedShortcuts()) {
            arr.put(JSONObject().apply {
                put("pkg", si.`package`)
                put("cls", SC_PREFIX + encId(si.id))
                put("label", (si.shortLabel ?: si.longLabel ?: si.id).toString())
                put("system", false)
                put("category", "LINK")
                put("shortcut", true)
                put("enabled", si.isEnabled)
                put("installed", si.lastChangedTimestamp)
            })
        }
        return arr.toString()
    }

    // ---------- ピン留めショートカット ----------

    private val la = act.getSystemService(LauncherApps::class.java)
    private val user = Process.myUserHandle()

    /** 既定のホームアプリになっている時だけ読める */
    private fun pinnedShortcuts(pkg: String? = null): List<ShortcutInfo> = try {
        if (!la.hasShortcutHostPermission()) emptyList()
        else la.getShortcuts(LauncherApps.ShortcutQuery().apply {
            setQueryFlags(LauncherApps.ShortcutQuery.FLAG_MATCH_PINNED)
            if (pkg != null) setPackage(pkg)
        }, user) ?: emptyList()
    } catch (e: Exception) { Log.w(HomeActivity.TAG, "shortcuts", e); emptyList() }

    private fun encId(id: String) = android.util.Base64.encodeToString(id.toByteArray(), android.util.Base64.URL_SAFE or android.util.Base64.NO_WRAP or android.util.Base64.NO_PADDING)
    private fun decId(cls: String) = String(android.util.Base64.decode(cls.removePrefix(SC_PREFIX), android.util.Base64.URL_SAFE or android.util.Base64.NO_WRAP or android.util.Base64.NO_PADDING))
    private fun shortcutOf(pkg: String, cls: String): ShortcutInfo? {
        val id = runCatching { decId(cls) }.getOrNull() ?: return null
        return pinnedShortcuts(pkg).firstOrNull { it.id == id }
    }

    /** ショートカットのピン留めを外す（＝ APPS 一覧から消える） */
    @JavascriptInterface
    fun unpinShortcut(pkg: String, cls: String): Boolean = try {
        val id = decId(cls)
        val rest = pinnedShortcuts(pkg).map { it.id }.filter { it != id }
        la.pinShortcuts(pkg, rest, user)
        iconCache.remove("$pkg/$cls")
        true
    } catch (e: Exception) { Log.w(HomeActivity.TAG, "unpin", e); false }

    private val shortcutCallback = object : LauncherApps.Callback() {
        override fun onPackageRemoved(packageName: String?, user: android.os.UserHandle?) {}
        override fun onPackageAdded(packageName: String?, user: android.os.UserHandle?) {}
        override fun onPackageChanged(packageName: String?, user: android.os.UserHandle?) {}
        override fun onPackagesAvailable(packageNames: Array<out String>?, user: android.os.UserHandle?, replacing: Boolean) {}
        override fun onPackagesUnavailable(packageNames: Array<out String>?, user: android.os.UserHandle?, replacing: Boolean) {}
        override fun onShortcutsChanged(packageName: String, shortcuts: MutableList<ShortcutInfo>, user: android.os.UserHandle) {
            act.emit("apps", JSONObject().put("action", "SHORTCUTS").put("pkg", packageName))
        }
    }
    init { runCatching { la.registerCallback(shortcutCallback, android.os.Handler(android.os.Looper.getMainLooper())) } }

    @JavascriptInterface
    fun launchApp(pkg: String, cls: String): Boolean = try {
        if (cls.startsWith(SC_PREFIX)) la.startShortcut(pkg, decId(cls), null, null, user)
        else act.startActivity(Intent(Intent.ACTION_MAIN).apply {
            addCategory(Intent.CATEGORY_LAUNCHER)
            component = ComponentName(pkg, cls)
            addFlags(Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_RESET_TASK_IF_NEEDED)
        })
        true
    } catch (e: Exception) {
        Log.w(HomeActivity.TAG, "launch failed $pkg/$cls", e)
        false
    }

    /** パッケージ名でアプリを起動（インストールされていなければ false） */
    @JavascriptInterface
    fun launchPackage(pkg: String): Boolean {
        val i = pm.getLaunchIntentForPackage(pkg) ?: return false
        return start(i.addFlags(Intent.FLAG_ACTIVITY_RESET_TASK_IF_NEEDED))
    }

    @JavascriptInterface
    fun openAlarms() = start(Intent(android.provider.AlarmClock.ACTION_SHOW_ALARMS))

    @JavascriptInterface
    fun openCalendarView(): Boolean = start(
        Intent(Intent.ACTION_VIEW, android.provider.CalendarContract.CONTENT_URI.buildUpon()
            .appendPath("time").appendPath(System.currentTimeMillis().toString()).build())
    )

    @JavascriptInterface
    fun openAppInfo(pkg: String) = start(Intent(Settings.ACTION_APPLICATION_DETAILS_SETTINGS, Uri.parse("package:$pkg")))

    @JavascriptInterface
    fun uninstallApp(pkg: String) = start(Intent(Intent.ACTION_DELETE, Uri.parse("package:$pkg")))

    // ---------- 設定・システム ----------

    @JavascriptInterface
    fun openSettings(key: String): Boolean {
        val action = when (key) {
            "wifi" -> Settings.ACTION_WIFI_SETTINGS
            "bluetooth" -> Settings.ACTION_BLUETOOTH_SETTINGS
            "display" -> Settings.ACTION_DISPLAY_SETTINGS
            "sound" -> Settings.ACTION_SOUND_SETTINGS
            "battery" -> Intent.ACTION_POWER_USAGE_SUMMARY
            "apps" -> Settings.ACTION_APPLICATION_SETTINGS
            "notifications" -> Settings.ACTION_ALL_APPS_NOTIFICATION_SETTINGS
            "home" -> Settings.ACTION_HOME_SETTINGS
            "storage" -> Settings.ACTION_INTERNAL_STORAGE_SETTINGS
            "network" -> Settings.ACTION_WIRELESS_SETTINGS
            "location" -> Settings.ACTION_LOCATION_SOURCE_SETTINGS
            "security" -> Settings.ACTION_SECURITY_SETTINGS
            "developer" -> Settings.ACTION_APPLICATION_DEVELOPMENT_SETTINGS
            "wallpaper" -> Intent.ACTION_SET_WALLPAPER
            else -> Settings.ACTION_SETTINGS
        }
        return start(Intent(action)) || start(Intent(Settings.ACTION_SETTINGS))
    }

    /** 通知シェードを下ろす（非公開 API なので失敗しても無視） */
    @JavascriptInterface
    fun expandNotifications() {
        try {
            val sb = act.getSystemService("statusbar")
            sb.javaClass.getMethod("expandNotificationsPanel").invoke(sb)
        } catch (e: Exception) {
            Log.w(HomeActivity.TAG, "expandNotifications failed", e)
        }
    }

    @JavascriptInterface
    fun openUrl(url: String) = start(Intent(Intent.ACTION_VIEW, Uri.parse(url)))

    // ---------- 脱出・制御 ----------

    @JavascriptInterface
    fun openSafeMode() = act.goSafeMode(null)

    @JavascriptInterface
    fun openHomeSettings() = openSettings("home")

    @JavascriptInterface
    fun reload() { act.reloadUi() }

    /** UI の切り替え: "web"（この WebView 版）/ "native"（Compose 版） */
    @JavascriptInterface
    fun setUiMode(mode: String) { act.setUiMode(mode) }

    /** UI の起動完了通知（ウォッチドッグ解除） */
    @JavascriptInterface
    fun ready() = act.runOnUiThread { act.onUiReady() }

    @JavascriptInterface
    fun haptic(kind: String) { act.haptic(kind) }

    /** "cyber"(ダーク) / "mint"(ライト) に合わせてシステムバーと下地色を切り替え */
    @JavascriptInterface
    fun setTheme(name: String) { act.applyTheme(name) }

    @JavascriptInterface
    fun log(msg: String) { Log.i(HomeActivity.TAG, "[ui] $msg") }

    // ---------- 位置情報ランチャー ----------

    /** 現在地を 1 回取得（結果は "location" イベント） */
    @JavascriptInterface
    fun fetchLocation() { act.geo.fetch() }

    /**
     * URL の favicon を Google の favicon サービスから取得して端末に保存（"favicon" イベントで通知）。
     * 一度保存したものは /fav/{id} から配信し、再取得しない。
     */
    @JavascriptInterface
    fun fetchFavicon(id: String, url: String) {
        worker.execute {
            var ok = false
            try {
                val host = Uri.parse(url).host
                if (!host.isNullOrBlank() && id.matches(SAFE_ID)) {
                    val conn = java.net.URL("https://www.google.com/s2/favicons?domain=$host&sz=128")
                        .openConnection() as java.net.HttpURLConnection
                    conn.connectTimeout = 5000; conn.readTimeout = 5000
                    if (conn.responseCode == 200) {
                        val bytes = conn.inputStream.use { it.readBytes() }
                        favFile(id).apply { parentFile?.mkdirs() }.writeBytes(bytes)
                        ok = true
                    }
                    conn.disconnect()
                }
            } catch (e: Exception) {
                Log.w(HomeActivity.TAG, "favicon failed $url", e)
            }
            act.emit("favicon", JSONObject().put("id", id).put("ok", ok))
        }
    }

    @JavascriptInterface
    fun deleteFavicon(id: String) { if (id.matches(SAFE_ID)) favFile(id).delete() }

    private fun favFile(id: String) = java.io.File(act.filesDir, "fav/$id.png")

    // ---------- 保存 ----------

    @JavascriptInterface
    fun getPref(key: String): String? = prefs.getString(key, null)

    @JavascriptInterface
    fun setPref(key: String, value: String) { prefs.edit().putString(key, value).apply() }

    // ---------- 端末情報 ----------

    @JavascriptInterface
    fun getDeviceInfo(): String {
        val o = JSONObject()
        o.put("model", "${Build.MANUFACTURER} ${Build.MODEL}")
        o.put("device", Build.DEVICE)
        o.put("android", Build.VERSION.RELEASE)
        o.put("sdk", Build.VERSION.SDK_INT)
        o.put("patch", Build.VERSION.SECURITY_PATCH)
        o.put("cores", Runtime.getRuntime().availableProcessors())
        o.put("abi", Build.SUPPORTED_ABIS.firstOrNull() ?: "")
        o.put("uptimeMs", SystemClock.elapsedRealtime())

        val am = act.getSystemService(ActivityManager::class.java)
        val mi = ActivityManager.MemoryInfo().also { am.getMemoryInfo(it) }
        o.put("ram", JSONObject().put("total", mi.totalMem).put("avail", mi.availMem).put("low", mi.lowMemory))

        val st = StatFs(Environment.getDataDirectory().path)
        o.put("storage", JSONObject().put("total", st.totalBytes).put("avail", st.availableBytes))

        val bi = act.registerReceiver(null, IntentFilter(Intent.ACTION_BATTERY_CHANGED))
        if (bi != null) o.put("battery", batteryJson(bi))

        o.put("network", networkJson())
        o.put("traffic", JSONObject()
            .put("rx", TrafficStats.getTotalRxBytes())
            .put("tx", TrafficStats.getTotalTxBytes()))

        val dm = act.resources.displayMetrics
        o.put("screen", JSONObject().put("w", dm.widthPixels).put("h", dm.heightPixels).put("dpi", dm.densityDpi))
        return o.toString()
    }

    fun batteryJson(i: Intent): JSONObject {
        val level = i.getIntExtra(BatteryManager.EXTRA_LEVEL, -1)
        val scale = i.getIntExtra(BatteryManager.EXTRA_SCALE, 100)
        val status = i.getIntExtra(BatteryManager.EXTRA_STATUS, -1)
        return JSONObject()
            .put("level", if (level >= 0) level * 100 / scale else -1)
            .put("charging", status == BatteryManager.BATTERY_STATUS_CHARGING || status == BatteryManager.BATTERY_STATUS_FULL)
            .put("plugged", when (i.getIntExtra(BatteryManager.EXTRA_PLUGGED, 0)) {
                BatteryManager.BATTERY_PLUGGED_AC -> "AC"
                BatteryManager.BATTERY_PLUGGED_USB -> "USB"
                BatteryManager.BATTERY_PLUGGED_WIRELESS -> "WIRELESS"
                else -> "NONE"
            })
            .put("temp", i.getIntExtra(BatteryManager.EXTRA_TEMPERATURE, 0) / 10.0)
            .put("voltage", i.getIntExtra(BatteryManager.EXTRA_VOLTAGE, 0))
    }

    // ---------- 通知 ----------

    private val notifComponent get() = ComponentName(act, NotifService::class.java)

    /** {access, list:[...]}。list は届いた順の履歴（最新 100 件、active=まだ通知シェードにある） */
    @JavascriptInterface
    fun getNotifications(): String {
        val nm = act.getSystemService(android.app.NotificationManager::class.java)
        val access = nm.isNotificationListenerAccessGranted(notifComponent)
        val svc = NotifService.get()
        return JSONObject()
            .put("access", access)
            .put("connected", svc != null)
            .put("list", if (access) NotifService.historyJson(act, svc?.activeKeys() ?: emptySet()) else JSONArray())
            .toString()
    }

    @JavascriptInterface
    fun openNotification(id: String): Boolean {
        val svc = NotifService.get()
        if (svc != null) return svc.open(id) { pkg -> launchPackage(pkg) }
        val h = NotifService.find(act, id) ?: return false
        return launchPackage(h.optString("pkg"))
    }

    @JavascriptInterface
    fun dismissNotification(id: String) {
        val svc = NotifService.get()
        if (svc != null) svc.dismiss(id) else { NotifService.remove(act, id); NotifService.changed() }
    }

    @JavascriptInterface
    fun dismissAllNotifications() {
        val svc = NotifService.get()
        if (svc != null) svc.dismissAll() else { NotifService.clear(act); NotifService.changed() }
    }

    @JavascriptInterface
    fun openNotificationAccess(): Boolean =
        start(Intent(Settings.ACTION_NOTIFICATION_LISTENER_DETAIL_SETTINGS)
            .putExtra(Settings.EXTRA_NOTIFICATION_LISTENER_COMPONENT_NAME, notifComponent.flattenToString()))
            || start(Intent(Settings.ACTION_NOTIFICATION_LISTENER_SETTINGS))

    /** 概要画面の通信速度表示用（2 秒ごとに呼ばれる軽い版） */
    @JavascriptInterface
    fun getNetInfo(): String = JSONObject()
        .put("network", networkJson())
        .put("rx", TrafficStats.getTotalRxBytes())
        .put("tx", TrafficStats.getTotalTxBytes())
        .put("t", SystemClock.elapsedRealtime())
        .toString()

    private fun networkJson(): JSONObject {
        val cm = act.getSystemService(ConnectivityManager::class.java)
        val caps = cm.getNetworkCapabilities(cm.activeNetwork)
        val type = when {
            caps == null -> "OFFLINE"
            caps.hasTransport(NetworkCapabilities.TRANSPORT_WIFI) -> "WIFI"
            caps.hasTransport(NetworkCapabilities.TRANSPORT_CELLULAR) -> "CELL"
            caps.hasTransport(NetworkCapabilities.TRANSPORT_ETHERNET) -> "ETH"
            caps.hasTransport(NetworkCapabilities.TRANSPORT_VPN) -> "VPN"
            else -> "OTHER"
        }
        // 通信品質: 電波レベル 0..4（Wi-Fi は RSSI、モバイルは TelephonyManager の signalStrength）
        var level = -1
        var rssi = 0
        try {
            if (type == "WIFI" && caps != null) {
                rssi = caps.signalStrength
                if (rssi != Int.MIN_VALUE && rssi != 0) {
                    val wm = act.applicationContext.getSystemService(android.net.wifi.WifiManager::class.java)
                    level = (wm.calculateSignalLevel(rssi) * 4 / maxOf(1, wm.maxSignalLevel)).coerceIn(0, 4)
                }
            } else if (type == "CELL") {
                val tm = act.getSystemService(android.telephony.TelephonyManager::class.java)
                level = tm.signalStrength?.level ?: -1
            }
        } catch (_: Exception) { }
        return JSONObject()
            .put("type", type)
            .put("level", level)
            .put("rssi", rssi)
            .put("validated", caps?.hasCapability(NetworkCapabilities.NET_CAPABILITY_VALIDATED) ?: false)
            .put("downKbps", caps?.linkDownstreamBandwidthKbps ?: 0)
            .put("upKbps", caps?.linkUpstreamBandwidthKbps ?: 0)
            .put("metered", cm.isActiveNetworkMetered)
    }

    // ---------- WebView へのファイル配信 ----------

    /**
     * https://appassets.androidplatform.net/ 配下のリクエストを処理する。
     *  /www/...            → assets/www/ の静的ファイル
     *  /icon/{pkg}/{cls}   → アプリアイコン PNG
     */
    fun serve(url: Uri): WebResourceResponse? {
        val path = url.path ?: return null
        return try {
            when {
                path.startsWith("/icon/") -> {
                    val seg = url.pathSegments
                    if (seg.size < 3) return notFound()
                    val png = icon(seg[1], seg[2]) ?: return notFound()
                    WebResourceResponse("image/png", null, ByteArrayInputStream(png)).apply {
                        responseHeaders = mapOf("Cache-Control" to "max-age=86400")
                    }
                }
                path.startsWith("/fav/") -> {
                    val id = url.lastPathSegment ?: return notFound()
                    if (!id.matches(SAFE_ID)) return notFound()
                    val f = favFile(id)
                    if (!f.exists()) return notFound()
                    WebResourceResponse("image/png", null, f.inputStream())
                }
                path.startsWith("/www/") -> {
                    val asset = path.removePrefix("/")
                    WebResourceResponse(mime(asset), "utf-8", act.assets.open(asset))
                }
                else -> notFound()
            }
        } catch (e: Exception) {
            notFound()
        }
    }

    private fun icon(pkg: String, cls: String): ByteArray? {
        val key = "$pkg/$cls"
        iconCache[key]?.let { return it }
        val bmp = iconBitmap(pkg, cls, 144) ?: return null
        val out = ByteArrayOutputStream()
        bmp.compress(Bitmap.CompressFormat.PNG, 100, out)
        bmp.recycle()
        return out.toByteArray().also { iconCache[key] = it }
    }

    /** アプリ / ピン留めショートカットのアイコンを Bitmap で（ネイティブ UI 用。キャッシュは呼び出し側） */
    fun iconBitmap(pkg: String, cls: String, size: Int): Bitmap? {
        val d = if (cls.startsWith(SC_PREFIX)) {
            val si = shortcutOf(pkg, cls) ?: return null
            la.getShortcutIconDrawable(si, act.resources.displayMetrics.densityDpi)
                ?: runCatching { pm.getApplicationIcon(pkg) }.getOrNull() ?: return null
        } else try {
            pm.getActivityIcon(ComponentName(pkg, cls))
        } catch (_: Exception) {
            try { pm.getApplicationIcon(pkg) } catch (_: Exception) { return null }
        }
        val bmp = Bitmap.createBitmap(size, size, Bitmap.Config.ARGB_8888)
        d.setBounds(0, 0, size, size)
        d.draw(Canvas(bmp))
        return bmp
    }

    fun invalidateIcons() = iconCache.clear()

    fun shutdown() {
        worker.shutdownNow()
        runCatching { la.unregisterCallback(shortcutCallback) }
    }

    private fun notFound() = WebResourceResponse("text/plain", "utf-8", 404, "Not Found", null, ByteArrayInputStream(ByteArray(0)))

    private fun mime(p: String) = when (p.substringAfterLast('.').lowercase()) {
        "html" -> "text/html"
        "js", "mjs" -> "text/javascript"
        "css" -> "text/css"
        "json" -> "application/json"
        "svg" -> "image/svg+xml"
        "png" -> "image/png"
        "jpg", "jpeg" -> "image/jpeg"
        "webp" -> "image/webp"
        "woff2" -> "font/woff2"
        "ttf" -> "font/ttf"
        "glsl", "txt" -> "text/plain"
        else -> "application/octet-stream"
    }

    private fun categoryName(c: Int) = when (c) {
        ApplicationInfo.CATEGORY_GAME -> "GAME"
        ApplicationInfo.CATEGORY_AUDIO -> "AUDIO"
        ApplicationInfo.CATEGORY_VIDEO -> "VIDEO"
        ApplicationInfo.CATEGORY_IMAGE -> "IMAGE"
        ApplicationInfo.CATEGORY_SOCIAL -> "SOCIAL"
        ApplicationInfo.CATEGORY_NEWS -> "NEWS"
        ApplicationInfo.CATEGORY_MAPS -> "MAPS"
        ApplicationInfo.CATEGORY_PRODUCTIVITY -> "WORK"
        ApplicationInfo.CATEGORY_ACCESSIBILITY -> "A11Y"
        else -> "APP"
    }

    private fun start(i: Intent): Boolean = try {
        act.startActivity(i.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK))
        true
    } catch (e: Exception) {
        Log.w(HomeActivity.TAG, "start failed ${i.action}", e)
        false
    }
}
