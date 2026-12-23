package net.akakitune87.consolelauncher.ui

import android.graphics.Bitmap
import android.os.SystemClock
import android.util.LruCache
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableLongStateOf
import androidx.compose.runtime.mutableStateListOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import net.akakitune87.consolelauncher.HomeActivity
import org.json.JSONArray
import org.json.JSONObject
import java.util.Calendar
import java.util.Locale

/** 並び順: 英字 → かな → 漢字（端末の ICU の ja はかなが先なので英字を先頭に） */
private val appCollator: java.util.Comparator<Any> = android.icu.text.Collator.getInstance(android.icu.util.ULocale.JAPANESE).apply {
    setReorderCodes(android.icu.lang.UScript.LATIN)
}

data class App(
    val pkg: String, val cls: String, val label: String, val system: Boolean,
    val category: String, val shortcut: Boolean, val installed: Long,
) { val key get() = "$pkg/$cls" }

data class Battery(val level: Int, val charging: Boolean, val plugged: String, val temp: Double)
data class Net(val type: String, val level: Int, val validated: Boolean)
data class Notif(val id: String, val pkg: String, val app: String, val title: String, val text: String, val time: Long, val active: Boolean)

/**
 * 電脳空間マップのノード。
 * inner = 親ノードの「中」にある階層（座標は親と同じ。スワイプでは出入りせず、タップで拡大して入る）
 */
data class Node(val id: String, val x: Int, val y: Int, val en: String, val jp: String, val path: String, val parent: String?, val scene: FloatArray,
                val inner: Boolean = false)

/** 標準ノード（位置は固定）。ユーザが追加したノードは NodeMap。両方を合わせたものが NodeState.map.all */
val CORE_NODES = listOf(
    Node("overview", 0, 0, "OVERVIEW", "概要", "", null, floatArrayOf(0f, 0f, 0f, 0f)),
    Node("apps", 0, 1, "APPS", "アプリ", "apps", "overview", floatArrayOf(1f, 0f, 0f, 0f)),
    Node("geo", 0, -1, "GEO", "現在地", "geo", "overview", floatArrayOf(0f, 1f, 0f, 0f)),
    Node("places", 0, -2, "PLACES", "登録地点", "geo/places", "geo", floatArrayOf(0f, .3f, .8f, 0f)),
    Node("device", -1, 0, "DEVICE", "端末", "sys", "overview", floatArrayOf(0f, 0f, .6f, 0f)),
    Node("settings", -2, 0, "CONFIG", "設定", "sys/config", "device", floatArrayOf(0f, 0f, 1f, 0f)),
    // マップ編集は設定の「中」
    Node("map", -2, 0, "MAP", "マップ編集", "sys/config/map", "settings", floatArrayOf(0f, .5f, .5f, 0f), inner = true),
    Node("folders", 1, 0, "STACKS", "フォルダ", "stack", "overview", floatArrayOf(0f, 0f, 0f, 1f)),
    // フォルダの中身は STACKS の「中」（フォルダをタップすると拡大して入る）
    Node("folder", 1, 0, "STACK", "フォルダ", "stack/*", "folders", floatArrayOf(0f, 0f, .35f, 1f), inner = true),
    // 概要の左上（DEVICE の上・GEO の左）。スワイプでも行け、概要の NOTIFY 見出し・通知数のリングのタップでは斜めに移動する
    Node("notify", -1, -1, "NOTIFY", "通知", "notify", "overview", floatArrayOf(.4f, 0f, .3f, 0f)),
).associateBy { it.id }

/**
 * ネイティブ UI の状態一式。データは HomeActivity の LauncherBridge から取る。
 * イベントは HomeActivity.emit() → NativeHost → onEvent() で届く（すべてメインスレッド）。
 */
class NodeState(val act: HomeActivity) {
    val bridge = act.bridge
    val prefs = Prefs(act.prefs)

    // ---- アプリ・ドック・フォルダ ----
    var apps by mutableStateOf(emptyList<App>()); private set
    var byKey by mutableStateOf(emptyMap<String, App>()); private set
    var dock by mutableStateOf(emptyList<String>())
    var folders by mutableStateOf(emptyList<Prefs.Folder>())
    /** 起動履歴（新しい順、最大 12。キー "recent"） */
    var recent by mutableStateOf(emptyList<String>()); private set
    /** ドックのパネル: -1 最近使った / 0 ドック / +1 最近入れた */
    var dockPanel by mutableStateOf(0)

    // ---- 端末 ----
    var battery by mutableStateOf<Battery?>(null)
    var net by mutableStateOf<Net?>(null)
    var rateDown by mutableFloatStateOf(Float.NaN)
    var rateUp by mutableFloatStateOf(Float.NaN)
    var notifAccess by mutableStateOf(false)
    val notifs = mutableStateListOf<Notif>()

    // ---- 画面 ----
    var visible by mutableStateOf(true)
    var screenOn by mutableStateOf(true)
    var now by mutableLongStateOf(System.currentTimeMillis())
    /** 背景・装飾アニメーション用の時計 [秒]（fps 上限つきで進む。描画フェーズでだけ読む） */
    var time by mutableFloatStateOf(0f)
    var fx by mutableStateOf(prefs.str("fx", "mid"))
    var hapticsOn by mutableStateOf(prefs.bool("haptics", true))
    /** 壁紙（設定で選んだ画像。filesDir/wallpaper.jpg）。wallVer を上げると読み直す */
    var wallpaper by mutableStateOf<androidx.compose.ui.graphics.ImageBitmap?>(null)
    var wallVer by mutableStateOf(0)
    /** 壁紙の暗さ [%] "0" / "30" / "60" */
    var wallDim by mutableStateOf(prefs.str("wallDim", "30"))
    /** getDeviceInfo() の JSON そのまま（DEVICE ノード用） */
    var device by mutableStateOf<JSONObject?>(null)
    var toastMsg by mutableStateOf<Pair<String, Long>?>(null)
    val events = mutableStateListOf<String>()

    /** 最後に触った時刻（背景の fps を 10 秒操作が無ければ半分に） */
    @Volatile var pokeAt = SystemClock.uptimeMillis()

    // ---- シート・ドック編集・検索 ----
    var sheet by mutableStateOf<SheetSpec?>(null)
    var dockEdit by mutableStateOf(false)
    /** ウィジェットを編集中のノード */
    var widgetEdit by mutableStateOf<String?>(null)
    /** アプリの追加・更新・削除のたびに上げる（ウィジェットの提供元を確かめ直す） */
    var widgetVer by mutableStateOf(0)
    var query by mutableStateOf("")
    var filter by mutableStateOf("ALL")
    /** フォルダ一覧のスクロール位置（中身から戻った時に同じ位置へ縮むように保持） */
    val foldersList = androidx.compose.foundation.lazy.LazyListState()

    val map = NodeMap(this).also { it.load() }
    val nav = Nav(this)
    val geo = GeoState(this)
    val corners = Corners(this)

    // ---------------------------------------------------------------- 起動
    fun load() {
        dock = prefs.strList("dock") ?: emptyList()
        recent = prefs.strList("recent") ?: emptyList()
        loadApps(first = true)
        refreshDevice()
        loadNotifs()
        // 追加の途中で終わったウィジェットの後始末（保存データが読めない時は触らない）
        if (!map.loadFailed) act.widgets.prune(map.user.filter { it.kind == WidgetKind.id }.flatMap { placedOf(it) }.map { it.id }.toSet())
        log("BOOT", "NATIVE")
        log("APPS_LOADED", apps.size.toString())
    }

    fun loadApps(first: Boolean = false) {
        val arr = runCatching { JSONArray(bridge.getApps()) }.getOrDefault(JSONArray())
        val list = (0 until arr.length()).map { arr.getJSONObject(it) }.map {
            App(it.optString("pkg"), it.optString("cls"), it.optString("label"), it.optBoolean("system"),
                it.optString("category", "APP"), it.optBoolean("shortcut"), it.optLong("installed"))
        }.sortedWith(compareBy(appCollator) { it.label })
        apps = list
        byKey = list.associateBy { it.key }

        // 初回起動時の既定（app.js の loadApps と同じ規則）
        if (first && prefs.json("dock") == null) {
            val d = mutableListOf<String>()
            for (w in listOf("chrome", "gm", "camera", "maps", "discord", "line")) {
                val a = list.firstOrNull { it.pkg.lowercase().contains(w) && it.key !in d }
                if (a != null && d.size < 5) d += a.key
            }
            dock = d; prefs.putStrList("dock", d)
        }
        var fs = prefs.folders()
        if (fs == null) {
            val g = LinkedHashMap<String, MutableList<String>>()
            for (a in list) {
                val c = if (a.pkg.startsWith("com.google.")) "GOOGLE" else a.category
                if (c == "APP") continue
                g.getOrPut(c) { mutableListOf() } += a.key
            }
            val base = java.lang.Long.toString(System.currentTimeMillis(), 36)
            fs = g.entries.filter { it.value.size >= 2 }.mapIndexed { i, (name, keys) -> Prefs.Folder("f$base$i", name, keys) }
            prefs.putFolders(fs)
        }
        // 消えたアプリを除く（保存はしない＝ JS 版と同じ）
        dock = dock.filter { it in byKey }
        recent = recent.filter { it in byKey }
        folders = fs.map { f -> f.copy(apps = f.apps.filter { it in byKey }) }
    }

    fun refreshDevice() {
        val d = runCatching { JSONObject(bridge.getDeviceInfo()) }.getOrNull() ?: return
        device = d
        d.optJSONObject("battery")?.let { battery = parseBattery(it) }
        d.optJSONObject("network")?.let { net = parseNet(it) }
    }

    private fun parseBattery(b: JSONObject) = Battery(b.optInt("level", -1), b.optBoolean("charging"), b.optString("plugged", "NONE"), b.optDouble("temp", 0.0))
    private fun parseNet(n: JSONObject) = Net(n.optString("type", "--"), n.optInt("level", -1), n.optBoolean("validated", true))

    fun loadNotifs() {
        val o = runCatching { JSONObject(bridge.getNotifications()) }.getOrNull() ?: return
        notifAccess = o.optBoolean("access")
        val arr = o.optJSONArray("list") ?: JSONArray()
        val list = (0 until arr.length()).map { arr.getJSONObject(it) }.map {
            Notif(it.optString("id").ifEmpty { it.optString("key") }, it.optString("pkg"), it.optString("app"),
                it.optString("title"), it.optString("text"), it.optLong("time"), it.optBoolean("active", true))
        }
        notifs.clear(); notifs.addAll(list)
    }

    // ---- 通信速度（概要表示中だけ 2 秒ごと） ----
    private var netPrev: Triple<Long, Long, Long>? = null
    fun resetNet() { netPrev = null }
    fun pollNet() {
        val o = runCatching { JSONObject(bridge.getNetInfo()) }.getOrNull() ?: return
        o.optJSONObject("network")?.let { net = parseNet(it) }
        val rx = o.optLong("rx"); val tx = o.optLong("tx"); val t = o.optLong("t")
        val p = netPrev
        if (p != null && t > p.third && rx >= p.first) {
            val dt = (t - p.third) / 1000f
            rateDown = (rx - p.first) / dt; rateUp = (tx - p.second) / dt
        } else { rateDown = Float.NaN; rateUp = Float.NaN }
        netPrev = Triple(rx, tx, t)
    }

    // ---------------------------------------------------------------- 操作
    fun haptic(kind: String = "tick") { if (hapticsOn) act.haptic(kind) }

    fun toast(msg: String) { toastMsg = msg to SystemClock.uptimeMillis() }

    fun log(type: String, detail: String = "") {
        val c = Calendar.getInstance()
        val t = String.format(Locale.US, "%02d:%02d:%02d", c.get(Calendar.HOUR_OF_DAY), c.get(Calendar.MINUTE), c.get(Calendar.SECOND))
        events.add(0, "$t $type $detail".trim())
        while (events.size > 40) events.removeAt(events.size - 1)
    }

    fun launch(a: App) {
        haptic("confirm")
        log("APP_LAUNCH", a.pkg)
        recent = (listOf(a.key) + recent.filter { it != a.key }).take(12)
        prefs.putStrList("recent", recent)
        if (!bridge.launchApp(a.pkg, a.cls)) { toast("起動できませんでした"); log("LAUNCH_FAIL", a.pkg) }
    }

    fun openClock() {
        log("OPEN", "CLOCK")
        for (p in listOf("com.oneplus.deskclock", "com.google.android.deskclock", "com.android.deskclock")) if (bridge.launchPackage(p)) return
        bridge.openAlarms()
    }

    fun openCalendar() {
        log("OPEN", "CALENDAR")
        for (p in listOf("com.google.android.calendar", "com.oneplus.calendar")) if (bridge.launchPackage(p)) return
        bridge.openCalendarView()
    }

    /** 設定 → 壁紙を選ぶ */
    fun pickWallpaper() {
        act.pickImage { uri ->
            if (uri == null) return@pickImage
            toast("壁紙を読み込み中…")
            Thread {
                val ok = Wall.save(act, uri)
                act.runOnUiThread {
                    if (ok) { wallVer++; log("WALL", "SET"); toast("壁紙を設定しました") } else toast("画像を読み込めませんでした")
                }
            }.start()
        }
    }

    fun clearWallpaper() {
        Wall.clear(act); wallpaper = null; wallVer++; log("WALL", "CLEAR"); toast("壁紙を外しました")
    }

    // ---------------------------------------------------------------- シート（app.js appSheet / folderPicker / newFolder）
    fun openSheet(spec: SheetSpec) { sheet = spec }
    fun closeSheet() { sheet = null }

    fun saveDock() = prefs.putStrList("dock", dock)
    fun saveFolders() = prefs.putFolders(folders)

    fun setDockEditMode(on: Boolean) {
        dockEdit = on
        if (on) dockPanel = 0
        if (on) { toast("ドラッグで並べ替え → DONE"); log("DOCK_EDIT", "ON") }
    }

    fun appSheet(a: App) {
        val k = a.key
        val inDock = k in dock
        openSheet(SheetSpec(a.label, if (a.shortcut) "LINK · ${a.pkg}" else a.pkg, a) {
            Act(this@NodeState, "起動", "LAUNCH") { closeSheet(); launch(a) }
            Act(this@NodeState, if (inDock) "ドックから外す" else "ドックに追加", if (inDock) "UNDOCK" else "DOCK ${dock.size}/5") {
                if (inDock) dock = dock.filter { it != k }
                else if (dock.size >= 5) { toast("ドックは5個まで"); return@Act }
                else dock = dock + k
                saveDock(); closeSheet(); log(if (inDock) "UNDOCK" else "DOCK", a.pkg)
            }
            if (inDock) Act(this@NodeState, "ドックを並べ替え", "REORDER") { closeSheet(); setDockEditMode(true) }
            val inF = if (nav.current == "folder") nav.curFolder() else null
            if (inF != null && k in inF.apps) {
                Act(this@NodeState, "フォルダから削除", "REMOVE") {
                    folders = folders.map { if (it.id == inF.id) it.copy(apps = it.apps.filter { x -> x != k }) else it }
                    saveFolders(); closeSheet(); log("STACK_OUT", inF.name); toast("フォルダから外しました")
                }
            }
            if (inF == null) Act(this@NodeState, "フォルダに追加", "STACK") { folderPicker(a) }
            if (a.shortcut) {
                // ピン留めショートカット: 削除はピン留め解除（アプリ本体は消えない）
                Act(this@NodeState, "ショートカットを削除", "UNPIN", red = true) {
                    closeSheet()
                    if (bridge.unpinShortcut(a.pkg, a.cls)) { toast("ショートカットを削除しました"); log("LINK_DEL", a.label); loadApps() }
                    else toast("削除できませんでした")
                }
                return@SheetSpec
            }
            Act(this@NodeState, "現在地に登録", "GEO") { memoSheet(a) }
            Act(this@NodeState, "アプリ情報", "APP INFO") { closeSheet(); bridge.openAppInfo(a.pkg) }
            Act(this@NodeState, "アンインストール", "UNINSTALL", red = true) { closeSheet(); bridge.uninstallApp(a.pkg) }
        })
    }

    fun folderPicker(a: App) {
        val k = a.key
        openSheet(SheetSpec("フォルダを選択", a.label, a) {
            for (f in folders) {
                val has = k in f.apps
                Act(this@NodeState, (if (has) "✓ " else "") + f.name, if (has) "REMOVE" else "${f.apps.size} APPS") {
                    folders = folders.map { if (it.id == f.id) it.copy(apps = if (has) it.apps.filter { x -> x != k } else it.apps + k) else it }
                    saveFolders(); closeSheet(); log(if (has) "STACK_OUT" else "STACK_IN", f.name)
                }
            }
            Act(this@NodeState, "＋ 新しいフォルダ", "NEW") {
                newFolder { f -> folders = folders.map { if (it.id == f.id) it.copy(apps = it.apps + k) else it }; saveFolders() }
            }
        })
    }

    fun newFolder(after: ((Prefs.Folder) -> Unit)? = null) {
        openSheet(SheetSpec("新しいフォルダ", "NEW STACK") {
            var name by androidx.compose.runtime.remember { mutableStateOf("") }
            val create: () -> Unit = {
                val n = name.trim().ifEmpty { "STACK ${folders.size + 1}" }
                val f = Prefs.Folder("f" + java.lang.Long.toString(System.currentTimeMillis(), 36), n, emptyList())
                folders = folders + f; saveFolders(); closeSheet(); log("STACK_NEW", n)
                after?.invoke(f)
            }
            SheetInput(name, { name = it }, "フォルダ名", 24, onDone = create)
            Act(this@NodeState, "作成", "CREATE") { create() }
        })
    }

    /** フォルダ長押し: 名前変更・並べ替え・削除（app.js folderSheet） */
    fun folderSheet(f0: Prefs.Folder) {
        val f = folders.firstOrNull { it.id == f0.id } ?: return
        openSheet(SheetSpec(f.name, "STACK · ${f.apps.size} APPS") {
            Act(this@NodeState, "名前を変更", "RENAME") {
                openSheet(SheetSpec("名前を変更", f.name) {
                    var name by androidx.compose.runtime.remember { mutableStateOf(f.name) }
                    val save: () -> Unit = {
                        val n = name.trim().ifEmpty { f.name }
                        folders = folders.map { if (it.id == f.id) it.copy(name = n) else it }
                        saveFolders(); closeSheet()
                    }
                    SheetInput(name, { name = it }, "", 24, onDone = save)
                    Act(this@NodeState, "保存", "SAVE") { save() }
                })
            }
            if (folders.size > 1) Act(this@NodeState, "フォルダの順番を並べ替え", "REORDER STACKS") { foldersOrder() }
            Act(this@NodeState, "フォルダを削除（アプリは消えません）", "DELETE", red = true) {
                folders = folders.filter { it.id != f.id }; saveFolders(); closeSheet(); log("STACK_DEL", f.name)
                if (nav.folderId == f.id) {
                    nav.folderId = null
                    if (nav.current == "folder") nav.go("folders")
                }
            }
        })
    }

    fun foldersOrder() {
        reorderSheet("フォルダの並べ替え", "DRAG ≡ TO REORDER", folders.map { it.id to "${it.name}（${it.apps.size}）" }) { keys ->
            val by = folders.associateBy { it.id }
            folders = keys.mapNotNull { by[it] }; saveFolders(); log("STACK_SORT")
        }
    }

    // ---- アイコン（Bitmap のキャッシュ） ----
    private val icons = object : LruCache<String, Bitmap>(24 * 1024 * 1024) {
        override fun sizeOf(key: String, value: Bitmap) = value.byteCount
    }
    fun iconCached(a: App): Bitmap? = icons.get(a.key)
    /** IO スレッドから呼ぶ */
    fun loadIcon(a: App): Bitmap? = icons.get(a.key) ?: bridge.iconBitmap(a.pkg, a.cls, 144)?.also { icons.put(a.key, it) }

    // ---------------------------------------------------------------- ネイティブイベント
    fun onEvent(type: String, data: JSONObject) {
        when (type) {
            "battery" -> {
                val was = battery?.charging
                val b = parseBattery(data)
                battery = b
                device?.let { device = JSONObject(it.toString()).put("battery", data) }
                if (was != null && was != b.charging) log(if (b.charging) "POWER_IN" else "POWER_OUT", b.plugged)
            }
            "apps" -> {
                log("PKG_" + data.optString("action", "CHANGED").removePrefix("PACKAGE_"), data.optString("pkg"))
                icons.evictAll()
                widgetVer++
                loadApps()
            }
            "visibility" -> {
                visible = data.optBoolean("visible")
                if (visible) {
                    pokeAt = SystemClock.uptimeMillis(); now = System.currentTimeMillis(); refreshDevice(); loadNotifs()
                    if (nav.current == "geo") geo.requestLocation(false)
                }
            }
            "screen" -> screenOn = data.optBoolean("on")
            "notifs" -> loadNotifs()
            "back" -> nav.back()
            "home" -> nav.home()
            "location" -> geo.onLocation(data)
            "favicon" -> geo.favVersion++
            // 他アプリの共有から URL を受け取った → GEO へ移動して URL 登録シートを開く
            "share" -> {
                val m = Regex("""https?://\S+""").find(data.optString("text"))
                if (m == null) toast("URL が見つかりませんでした")
                else { closeSheet(); nav.go("geo"); registerSheet("url", m.value, data.optString("subject")) }
            }
        }
    }
}
