package net.akakitune87.consolelauncher.ui

import android.Manifest
import android.app.AlarmManager
import android.app.AppOpsManager
import android.app.usage.UsageEvents
import android.app.usage.UsageStatsManager
import android.content.ComponentName
import android.content.ContentUris
import android.content.Intent
import android.content.pm.PackageManager
import android.hardware.Sensor
import android.hardware.SensorEvent
import android.hardware.SensorEventListener
import android.hardware.SensorManager
import android.location.LocationManager
import android.media.MediaMetadata
import android.media.session.MediaController
import android.media.session.MediaSessionManager
import android.media.session.PlaybackState
import android.net.Uri
import android.os.SystemClock
import android.provider.CalendarContract
import android.provider.Settings
import android.util.Log
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import net.akakitune87.consolelauncher.HomeActivity
import net.akakitune87.consolelauncher.NotifService
import org.json.JSONObject
import java.net.HttpURLConnection
import java.net.URL
import java.util.Calendar
import java.util.Locale
import kotlin.math.roundToInt

/**
 * 概要の四隅の衛星（スロット）。スロットごとに表示するウィジェットを選べる（長押し → シート）。
 * 保存: "corners" = [左上, 右上, 左下, 右下] のウィジェット id、"cornerApps" = 好きなアプリのキー（スロットごと）。
 *
 * データは概要を表示している間だけ tick()（2 秒ごと）で、ウィジェットごとの間隔を守って取り直す。
 * 外部への通信は「天気」（Open-Meteo、座標は小数 2 桁に丸める、30 分に 1 回まで）だけ。
 */
class Corners(private val s: NodeState) : SensorEventListener {

    data class W(val id: String, val en: String, val jp: String)

    companion object {
        val ALL = listOf(
            W("battery", "BATTERY", "電池"), W("date", "DATE", "日付"), W("net", "NETWORK", "通信"), W("notify", "NOTIFY", "通知数"),
            W("alarm", "ALARM", "次のアラーム"), W("event", "EVENT", "次の予定"), W("music", "MUSIC", "再生中の音楽"),
            W("geoapp", "NEAR", "最も近い登録地点のアプリ"), W("storage", "STORAGE", "ストレージ / メモリ"), W("steps", "STEPS", "歩数"),
            W("screen", "SCREEN", "画面の使用時間"), W("weather", "WEATHER", "天気"), W("fav", "FAVORITE", "好きなアプリ"), W("empty", "EMPTY", "空き"),
        )
        val DEFAULT = listOf("battery", "date", "notify", "net")
        val SLOT_JP = listOf("左上", "右上", "左下", "右下")
        private const val GEO_AUTO_MS = 10 * 60_000L
        private const val WEATHER_MS = 30 * 60_000L
        private val FITNESS = listOf("com.google.android.apps.fitness", "com.oneplus.health", "com.heytap.health", "com.samsung.android.app.health")
        private val WELLBEING = listOf("com.google.android.apps.wellbeing", "com.oplus.wellbeing", "com.coloros.digitalwellbeing")
    }

    private val act: HomeActivity get() = s.act

    var slots by mutableStateOf(load())
        private set
    var favs by mutableStateOf(s.prefs.strList("cornerApps")?.let { l -> List(4) { l.getOrElse(it) { "" } } } ?: List(4) { "" })
        private set

    private fun load(): List<String> {
        val ids = ALL.map { it.id }.toSet()
        val l = s.prefs.strList("corners") ?: return DEFAULT
        return List(4) { i -> l.getOrNull(i)?.takeIf { it in ids } ?: DEFAULT[i] }
    }

    private fun uses(id: String) = id in slots

    // ---------------------------------------------------------------- データ
    var alarmAt by mutableStateOf<Long?>(null); private set

    data class Ev(val title: String, val begin: Long, val end: Long, val allDay: Boolean)
    var event by mutableStateOf<Ev?>(null); private set
    var calPerm by mutableStateOf(has(Manifest.permission.READ_CALENDAR)); private set

    data class Music(val title: String, val artist: String, val pkg: String, val playing: Boolean, val progress: Float)
    var music by mutableStateOf<Music?>(null); private set
    private var controller: MediaController? = null

    var steps by mutableStateOf<Long?>(null); private set
    var stepPerm by mutableStateOf(has(Manifest.permission.ACTIVITY_RECOGNITION)); private set
    /** 歩数センサーの再登録用 */
    var stepsVer by mutableStateOf(0); private set

    var screenMs by mutableStateOf<Long?>(null); private set
    var usageAccess by mutableStateOf(false); private set

    data class Weather(val temp: Double, val code: Int, val hi: Double, val lo: Double)
    var weather by mutableStateOf<Weather?>(null); private set
    var weatherErr by mutableStateOf(false); private set

    /** 最も近い登録地点（geoapp 用）の計算に使う位置（GEO の最後の測位 or システムの最終位置） */
    var fix by mutableStateOf<GeoState.Loc?>(null); private set

    private var tAlarm = 0L; private var tEvent = 0L; private var tScreen = 0L; private var tWeather = 0L
    private var tGeoAuto = 0L

    private fun has(p: String) = act.checkSelfPermission(p) == PackageManager.PERMISSION_GRANTED
    private fun hasLocation() = has(Manifest.permission.ACCESS_FINE_LOCATION) || has(Manifest.permission.ACCESS_COARSE_LOCATION)

    /** 概要を表示中、2 秒ごと */
    suspend fun tick() {
        val now = System.currentTimeMillis()
        if (uses("alarm") && now - tAlarm > 30_000) {
            tAlarm = now
            alarmAt = runCatching { act.getSystemService(AlarmManager::class.java).nextAlarmClock?.triggerTime }.getOrNull()
        }
        if (uses("event") && now - tEvent > 5 * 60_000) {
            tEvent = now
            calPerm = has(Manifest.permission.READ_CALENDAR)
            event = if (calPerm) withContext(Dispatchers.IO) { queryEvent(now) } else null
        }
        if (uses("music")) pollMusic()
        if (uses("screen") && now - tScreen > 5 * 60_000) {
            usageAccess = hasUsageAccess()
            tScreen = if (usageAccess) now else now - 4 * 60_000 // 未許可なら 1 分ごとに確認し直す
            screenMs = if (usageAccess) withContext(Dispatchers.IO) { runCatching { screenTime(now) }.getOrNull() } else null
        }
        if (uses("geoapp") || uses("weather")) updateFix(now, autoFix = uses("geoapp"))
        if (uses("weather") && now - tWeather > WEATHER_MS) {
            val l = fix
            if (l != null) {
                tWeather = now
                val w = withContext(Dispatchers.IO) { fetchWeather(l) }
                if (w != null) { weather = w; weatherErr = false; s.log("WEATHER", String.format(Locale.US, "%.0f°", w.temp)) }
                else { weatherErr = true; tWeather = now - WEATHER_MS + 5 * 60_000 } // 失敗時は 5 分後に再試行
            }
        }
    }

    /** 戻ってきた時などに、次の tick ですぐ取り直す */
    fun invalidate() { tAlarm = 0; tEvent = 0; tScreen = 0 }

    // ---- 次の予定（7 日先まで。終日より時刻のある予定を優先） ----
    private fun queryEvent(now: Long): Ev? = try {
        val b = CalendarContract.Instances.CONTENT_URI.buildUpon()
        ContentUris.appendId(b, now - 86_400_000L); ContentUris.appendId(b, now + 7 * 86_400_000L)
        val proj = arrayOf(CalendarContract.Instances.TITLE, CalendarContract.Instances.BEGIN, CalendarContract.Instances.END,
            CalendarContract.Instances.ALL_DAY, CalendarContract.Instances.SELF_ATTENDEE_STATUS)
        val list = ArrayList<Ev>()
        act.contentResolver.query(b.build(), proj, "${CalendarContract.Instances.VISIBLE} = 1", null, "${CalendarContract.Instances.BEGIN} ASC")?.use { c ->
            while (c.moveToNext()) {
                if (c.getInt(4) == CalendarContract.Attendees.ATTENDEE_STATUS_DECLINED) continue
                val allDay = c.getInt(3) == 1
                var begin = c.getLong(1); var end = c.getLong(2)
                if (allDay) { begin = utcDayToLocal(begin); end = utcDayToLocal(end) }
                if (end <= now) continue
                list += Ev(c.getString(0) ?: "(無題)", begin, end, allDay)
            }
        }
        list.firstOrNull { !it.allDay } ?: list.firstOrNull()
    } catch (e: Exception) { Log.w(HomeActivity.TAG, "calendar", e); null }

    /** 終日予定は UTC の 0 時で入っているので、同じ日付のローカル 0 時に直す */
    private fun utcDayToLocal(t: Long): Long {
        val u = Calendar.getInstance(java.util.TimeZone.getTimeZone("UTC")).apply { timeInMillis = t }
        return Calendar.getInstance().apply { clear(); set(u.get(Calendar.YEAR), u.get(Calendar.MONTH), u.get(Calendar.DAY_OF_MONTH)) }.timeInMillis
    }

    // ---- 再生中の音楽（通知へのアクセスが許可されていれば MediaSession を読める） ----
    private fun pollMusic() {
        val list = try {
            act.getSystemService(MediaSessionManager::class.java).getActiveSessions(ComponentName(act, NotifService::class.java))
        } catch (_: SecurityException) { controller = null; music = null; return }
        // 操作・表示の対象: 再生中のアプリ → 指定した音楽アプリ → 最後に再生したアプリ のセッションだけ。
        // 裏でセッションを登録しただけのアプリ（再生していない）は対象にしない
        val c = list.firstOrNull { it.playbackState?.state == PlaybackState.STATE_PLAYING }
            ?: musicTarget()?.let { pkg -> list.firstOrNull { it.packageName == pkg } }
        controller = c
        if (c == null) { music = null; return }
        val md = c.metadata
        val st = c.playbackState
        val playing = st?.state == PlaybackState.STATE_PLAYING
        val dur = md?.getLong(MediaMetadata.METADATA_KEY_DURATION) ?: 0L
        var pos = st?.position ?: 0L
        if (playing && st != null && st.lastPositionUpdateTime > 0) pos += ((SystemClock.elapsedRealtime() - st.lastPositionUpdateTime) * st.playbackSpeed).toLong()
        val title = md?.getString(MediaMetadata.METADATA_KEY_TITLE) ?: md?.getString(MediaMetadata.METADATA_KEY_DISPLAY_TITLE) ?: ""
        val artist = md?.getString(MediaMetadata.METADATA_KEY_ARTIST) ?: md?.getString(MediaMetadata.METADATA_KEY_ALBUM_ARTIST) ?: ""
        music = Music(title, artist, c.packageName, playing, if (dur > 0) (pos.toFloat() / dur).coerceIn(0f, 1f) else 0f)
        // 実際に再生した時だけ「最後に再生したアプリ」として覚える
        if (playing && s.prefs.str("lastMediaPkg", "") != c.packageName) s.prefs.putStr("lastMediaPkg", c.packageName)
    }

    /** 指定した音楽アプリ（無ければ最後に再生したアプリ）のパッケージ */
    private fun musicTarget(): String? =
        s.prefs.str("musicApp", "").ifEmpty { s.prefs.str("lastMediaPkg", "") }.ifEmpty { null }

    private fun labelOf(pkg: String) = s.apps.firstOrNull { it.pkg == pkg && !it.shortcut }?.label ?: pkg

    private fun openMusicApp() {
        val pkg = musicTarget()
        if (pkg != null && s.bridge.launchPackage(pkg)) { s.log("MUSIC", "OPEN"); return }
        // まだ何も再生していない・指定もしていない時は選んでもらう（HF Player など「音楽アプリ」を名乗らないアプリも選べる）
        musicPicker()
    }

    /** 音楽の枠で開くアプリを選ぶ（名前で絞り込み）。「自動」は最後に再生したアプリ */
    private fun musicPicker() {
        s.openSheet(SheetSpec("音楽アプリ", "NOT PLAYING の時に開くアプリ") {
            var q by remember { mutableStateOf("") }
            val cur = s.prefs.str("musicApp", "")
            val last = s.prefs.str("lastMediaPkg", "")
            Act(s, (if (cur.isEmpty()) "✓ " else "") + "自動（最後に再生したアプリ）", if (last.isEmpty()) "まだ記録なし" else labelOf(last)) {
                s.prefs.putStr("musicApp", ""); s.closeSheet(); s.log("MUSIC", "APP=AUTO")
            }
            SheetInput(q, { q = it }, "名前で絞り込み", 30, focus = false)
            val list = s.apps.filter { !it.shortcut && (q.isBlank() || it.label.contains(q, true) || it.pkg.contains(q, true)) }
                .distinctBy { it.pkg }.take(60)
            for (a in list) Act(s, (if (a.pkg == cur) "✓ " else "") + a.label, a.pkg) {
                s.prefs.putStr("musicApp", a.pkg); s.closeSheet(); s.log("MUSIC", "APP=${a.label}")
            }
        })
    }

    // ---- 歩数（TYPE_STEP_COUNTER は起動からの累計。0 時の値を基準に保存しておく） ----
    fun stepSensorOn(on: Boolean) {
        val sm = act.getSystemService(SensorManager::class.java)
        sm.unregisterListener(this)
        if (!on) return
        stepPerm = has(Manifest.permission.ACTIVITY_RECOGNITION)
        if (!stepPerm) return
        val sensor = sm.getDefaultSensor(Sensor.TYPE_STEP_COUNTER) ?: return
        sm.registerListener(this, sensor, SensorManager.SENSOR_DELAY_NORMAL)
    }

    override fun onSensorChanged(e: SensorEvent) {
        val counter = e.values[0].toLong()
        val today = dayKey(System.currentTimeMillis())
        val o = (s.prefs.json("steps") as? JSONObject) ?: JSONObject()
        var base = o.optLong("base", counter); var acc = o.optLong("acc", 0); val last = o.optLong("last", counter)
        if (o.optString("day") != today) { base = counter; acc = 0 } // 日付が変わった（最初の読み取りを 0 時の値とみなす）
        else if (counter < last) { acc += last - base; base = 0 } // 再起動でカウンタが戻った
        steps = acc + (counter - base)
        s.prefs.putRaw("steps", JSONObject().put("day", today).put("base", base).put("acc", acc).put("last", counter).toString())
    }

    override fun onAccuracyChanged(sensor: Sensor?, accuracy: Int) {}

    private fun dayKey(t: Long): String {
        val c = Calendar.getInstance().apply { timeInMillis = t }
        return "${c.get(Calendar.YEAR)}-${c.get(Calendar.DAY_OF_YEAR)}"
    }

    // ---- 画面の使用時間（今日 0 時から。前面にあったアクティビティの時間の和集合、このランチャー自身は除く） ----
    private fun hasUsageAccess(): Boolean {
        val ops = act.getSystemService(AppOpsManager::class.java)
        return ops.unsafeCheckOpNoThrow(AppOpsManager.OPSTR_GET_USAGE_STATS, android.os.Process.myUid(), act.packageName) == AppOpsManager.MODE_ALLOWED
    }

    private fun screenTime(now: Long): Long {
        val midnight = Calendar.getInstance().apply { timeInMillis = now; set(Calendar.HOUR_OF_DAY, 0); set(Calendar.MINUTE, 0); set(Calendar.SECOND, 0); set(Calendar.MILLISECOND, 0) }.timeInMillis
        val usm = act.getSystemService(UsageStatsManager::class.java)
        val ev = usm.queryEvents(midnight, now)
        val e = UsageEvents.Event()
        val resumed = HashSet<String>()
        var since = 0L; var total = 0L
        while (ev.hasNextEvent()) {
            ev.getNextEvent(e)
            if (e.packageName == act.packageName) continue
            val k = e.packageName + "/" + e.className
            when (e.eventType) {
                UsageEvents.Event.ACTIVITY_RESUMED -> { if (resumed.isEmpty()) since = e.timeStamp; resumed += k }
                UsageEvents.Event.ACTIVITY_PAUSED, UsageEvents.Event.ACTIVITY_STOPPED -> {
                    if (resumed.remove(k) && resumed.isEmpty()) total += e.timeStamp - since
                }
                UsageEvents.Event.SCREEN_NON_INTERACTIVE -> { if (resumed.isNotEmpty()) total += e.timeStamp - since; resumed.clear() }
            }
        }
        if (resumed.isNotEmpty()) total += now - since
        return total
    }

    private fun openUsageAccess() {
        s.toast("「使用状況へのアクセス」で NodeportLauncher を ON に")
        val ok = runCatching {
            act.startActivity(Intent(Settings.ACTION_USAGE_ACCESS_SETTINGS, Uri.parse("package:${act.packageName}")).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)); true
        }.getOrDefault(false)
        if (!ok) runCatching { act.startActivity(Intent(Settings.ACTION_USAGE_ACCESS_SETTINGS).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)) }
    }

    // ---- 位置（最も近い登録地点・天気） ----
    @android.annotation.SuppressLint("MissingPermission")
    private fun updateFix(now: Long, autoFix: Boolean) {
        val g = s.geo.loc
        if (g != null && now - s.geo.at < GEO_AUTO_MS) { fix = g; return }
        if (!hasLocation()) return
        val lm = act.getSystemService(LocationManager::class.java)
        if (fix == null || g == null) {
            lm.getProviders(true).mapNotNull { runCatching { lm.getLastKnownLocation(it) }.getOrNull() }.maxByOrNull { it.time }
                ?.let { fix = GeoState.Loc(it.latitude, it.longitude, if (it.hasAccuracy()) it.accuracy.toDouble() else -1.0) }
        } else fix = g
        // 最も近い登録地点のアプリ: 概要に来た時に 1 回だけ測り直す（10 分に 1 回まで）
        if (autoFix && now - tGeoAuto > GEO_AUTO_MS && lm.isLocationEnabled && s.geo.places.isNotEmpty()) {
            tGeoAuto = now
            s.geo.requestLocation(false)
        }
    }

    fun nearest(): Pair<JSONObject, Double>? {
        val l = fix ?: return null
        val g = s.geo
        return g.places.filter { g.isUrl(it) || g.placeApp(it) != null }.map { it to g.distM(l, it) }.minByOrNull { it.second }
    }

    // ---- 天気（Open-Meteo。API キー不要） ----
    private fun fetchWeather(l: GeoState.Loc): Weather? = try {
        val u = String.format(Locale.US,
            "https://api.open-meteo.com/v1/forecast?latitude=%.2f&longitude=%.2f&current=temperature_2m,weather_code&daily=temperature_2m_max,temperature_2m_min&forecast_days=1&timezone=auto",
            l.lat, l.lng)
        val c = URL(u).openConnection() as HttpURLConnection
        c.connectTimeout = 8000; c.readTimeout = 8000
        c.setRequestProperty("User-Agent", "NodeportLauncher")
        try {
            if (c.responseCode != 200) null
            else {
                val o = JSONObject(c.inputStream.bufferedReader().use { it.readText() })
                val cur = o.getJSONObject("current"); val d = o.optJSONObject("daily")
                Weather(cur.getDouble("temperature_2m"), cur.optInt("weather_code"),
                    d?.optJSONArray("temperature_2m_max")?.optDouble(0) ?: Double.NaN, d?.optJSONArray("temperature_2m_min")?.optDouble(0) ?: Double.NaN)
            }
        } finally { c.disconnect() }
    } catch (e: Exception) { Log.w(HomeActivity.TAG, "weather", e); null }

    private fun wmo(c: Int) = when (c) {
        0 -> "CLEAR"; 1 -> "MOSTLY CLEAR"; 2 -> "PARTLY CLOUDY"; 3 -> "OVERCAST"
        45, 48 -> "FOG"; in 51..57 -> "DRIZZLE"; in 61..67 -> "RAIN"; in 71..77 -> "SNOW"
        in 80..82 -> "SHOWERS"; 85, 86 -> "SNOW SHOWERS"; in 95..99 -> "THUNDER"; else -> "--"
    }

    private fun weatherApp(): App? = s.apps.firstOrNull { a ->
        !a.shortcut && (a.pkg.contains("weather", true) || a.label.contains("天気") || a.label.contains("weather", true))
    }

    // ---------------------------------------------------------------- 表示

    /** 衛星 1 つ分の表示。icon があれば値の代わりにアイコンを描く */
    data class Sat(val v: Float, val warn: Boolean, val top: String, val value: String, val lab: String, val sub: String,
                   val icon: Any? = null, val empty: Boolean = false)

    private val pad2 = { n: Int -> n.toString().padStart(2, '0') }
    private val DOW = arrayOf("SUN", "MON", "TUE", "WED", "THU", "FRI", "SAT")

    private fun hm(t: Long): String { val c = Calendar.getInstance().apply { timeInMillis = t }; return "${pad2(c.get(Calendar.HOUR_OF_DAY))}:${pad2(c.get(Calendar.MINUTE))}" }
    private fun md(t: Long): String { val c = Calendar.getInstance().apply { timeInMillis = t }; return "${pad2(c.get(Calendar.MONTH) + 1)}/${pad2(c.get(Calendar.DAY_OF_MONTH))}" }
    private fun dayDiff(now: Long, t: Long): Int {
        val a = Calendar.getInstance().apply { timeInMillis = now; set(Calendar.HOUR_OF_DAY, 12) }
        val b = Calendar.getInstance().apply { timeInMillis = t; set(Calendar.HOUR_OF_DAY, 12) }
        return ((b.timeInMillis - a.timeInMillis) / 86_400_000.0).roundToInt()
    }
    private fun dur(ms: Long): String { val m = ms / 60_000; return if (m < 60) "${m}M" else "${m / 60}H${pad2((m % 60).toInt())}M" }
    private fun gb(b: Double) = if (b >= 1e11) String.format(Locale.US, "%.0f", b / 1e9) else String.format(Locale.US, "%.1f", b / 1e9)

    /** 時計・電池・通信など既存の 4 つ以外のウィジェット（既存は Overview 側で作る） */
    fun sat(id: String, slot: Int, now: Long): Sat? = when (id) {
        "alarm" -> {
            val t = alarmAt
            if (t == null) Sat(0f, false, "ALARM", "--:--", "NO ALARM", "")
            else {
                val left = t - now
                val dd = dayDiff(now, t)
                Sat((1f - left / 86_400_000f).coerceIn(0f, 1f), false, "ALARM", hm(t),
                    when (dd) { 0 -> "TODAY"; 1 -> "TOMORROW"; else -> DOW[Calendar.getInstance().apply { timeInMillis = t }.get(Calendar.DAY_OF_WEEK) - 1] },
                    "IN " + dur(left.coerceAtLeast(0)))
            }
        }
        "event" -> {
            val e = event
            when {
                !calPerm -> Sat(0f, false, "EVENT", "OFF", "TAP TO ALLOW", "")
                e == null -> Sat(0f, false, "EVENT", "--", "NO EVENT", "7 DAYS")
                else -> {
                    val dd = dayDiff(now, e.begin)
                    val running = e.begin <= now
                    val day = when { running -> "NOW"; dd == 0 -> "TODAY"; dd == 1 -> "TOMORROW"; else -> md(e.begin) }
                    Sat(if (running) 1f else (1f - (e.begin - now) / 86_400_000f).coerceIn(0f, 1f), false, day,
                        if (e.allDay) (if (dd <= 0) "ALL DAY" else md(e.begin)) else hm(e.begin), e.title, if (e.allDay) "" else "→" + hm(e.end))
                }
            }
        }
        "music" -> {
            val m = music
            when {
                !s.notifAccess -> Sat(0f, false, "MUSIC", "OFF", "TAP TO ALLOW", "")
                m == null -> Sat(0f, false, "MUSIC", "♪", "NOT PLAYING", musicTarget()?.let { "→ " + labelOf(it) } ?: "TAP TO PICK")
                else -> Sat(m.progress, false, if (m.playing) "PLAYING" else "PAUSED", if (m.playing) "❚❚" else "▶",
                    m.title.ifEmpty { s.byKey.values.firstOrNull { it.pkg == m.pkg }?.label ?: m.pkg }, m.artist)
            }
        }
        "geoapp" -> {
            val n = nearest()
            when {
                s.geo.places.isEmpty() -> Sat(0f, false, "NEAR", "--", "NO PLACE", "")
                !hasLocation() -> Sat(0f, false, "NEAR", "OFF", "TAP TO ALLOW", "")
                n == null -> Sat(0f, false, "NEAR", "--", "NO FIX", "")
                else -> Sat((1f - (n.second / 2000.0).toFloat()).coerceIn(0.05f, 1f), false, GeoState.fmtDist(n.second), "",
                    s.geo.placeLabel(n.first), "", icon = n.first)
            }
        }
        "storage" -> {
            val d = s.device
            val st = d?.optJSONObject("storage"); val ram = d?.optJSONObject("ram")
            val t = st?.optDouble("total", 0.0) ?: 0.0; val a = st?.optDouble("avail", 0.0) ?: 0.0
            val rt = ram?.optDouble("total", 0.0) ?: 0.0; val ra = ram?.optDouble("avail", 0.0) ?: 0.0
            if (t <= 0) Sat(0f, false, "STORAGE", "--", "", "")
            else Sat(((t - a) / t).toFloat(), a / t < .1, "STORAGE", "${((t - a) / t * 100).roundToInt()}%",
                "${gb(t - a)}/${gb(t)}G", if (rt > 0) "RAM ${((rt - ra) / rt * 100).roundToInt()}%" else "")
        }
        "steps" -> {
            val n = steps
            when {
                !stepPerm -> Sat(0f, false, "STEPS", "OFF", "TAP TO ALLOW", "")
                n == null -> Sat(0f, false, "STEPS", "--", "TODAY", "")
                else -> Sat((n / 8000f).coerceIn(0f, 1f), false, "STEPS", n.toString(), "TODAY", "/ 8000")
            }
        }
        "screen" -> {
            val ms = screenMs
            when {
                !usageAccess -> Sat(0f, false, "SCREEN", "OFF", "TAP TO ALLOW", "")
                ms == null -> Sat(0f, false, "SCREEN", "--", "TODAY", "")
                else -> { val m = ms / 60_000; Sat((m / 360f).coerceIn(0f, 1f), m >= 360, "SCREEN", "${m / 60}:${pad2((m % 60).toInt())}", "TODAY", "H:MM") }
            }
        }
        "weather" -> {
            val w = weather
            when {
                !hasLocation() -> Sat(0f, false, "WEATHER", "OFF", "TAP TO ALLOW", "")
                w == null -> Sat(0f, false, "WEATHER", "--", if (weatherErr) "NO DATA" else if (fix == null) "NO FIX" else "LOADING", "")
                else -> Sat(((w.temp + 10) / 50).toFloat().coerceIn(0f, 1f), false, "WEATHER", String.format(Locale.US, "%.0f°", w.temp), wmo(w.code),
                    if (w.hi.isNaN()) "" else String.format(Locale.US, "H%.0f° L%.0f°", w.hi, w.lo))
            }
        }
        "fav" -> {
            val a = s.byKey[favs[slot]]
            if (a == null) Sat(0f, false, "FAVORITE", "+", "TAP TO PICK", "")
            else Sat(1f, false, "FAVORITE", "", a.label, "", icon = a)
        }
        "empty" -> Sat(0f, false, "", "", "", "", empty = true)
        else -> null
    }

    /** スロット i に重ねるアイコン（App / 登録地点の JSONObject）。minute は分ごとの再計算用 */
    fun iconOf(i: Int, @Suppress("UNUSED_PARAMETER") minute: Long): Any? = when (slots[i]) {
        "fav" -> s.byKey[favs[i]]
        "geoapp" -> if (hasLocation()) nearest()?.first else null
        else -> null
    }

    // ---------------------------------------------------------------- 操作

    fun tap(i: Int) {
        val id = slots[i]
        s.haptic()
        when (id) {
            "battery" -> s.bridge.openSettings("battery")
            "date" -> s.openCalendar()
            "notify" -> if (!s.notifAccess) s.bridge.openNotificationAccess() else s.nav.go("notify")
            "net" -> s.bridge.openSettings(if (s.net?.type == "CELL") "network" else "wifi")
            "alarm" -> s.openClock()
            "event" -> if (calPerm) s.openCalendar() else askCalendar()
            "music" -> {
                val c = controller
                when {
                    !s.notifAccess -> s.bridge.openNotificationAccess()
                    c == null -> openMusicApp()
                    c.playbackState?.state == PlaybackState.STATE_PLAYING -> { c.transportControls.pause(); s.log("MUSIC", "PAUSE") }
                    else -> { c.transportControls.play(); s.log("MUSIC", "PLAY") }
                }
                music = music?.copy(playing = !(music?.playing ?: false))
            }
            "geoapp" -> {
                val n = nearest()
                when {
                    !hasLocation() -> askLocation()
                    n != null -> s.geo.launchPlace(n.first)
                    else -> s.nav.go("geo")
                }
            }
            "storage" -> s.nav.go("device")
            "steps" -> if (!stepPerm) askSteps() else if (FITNESS.none { s.bridge.launchPackage(it) }) s.toast("今日の歩数 ${steps ?: "--"}")
            "screen" -> if (!hasUsageAccess()) openUsageAccess() else if (WELLBEING.none { s.bridge.launchPackage(it) }) openUsageAccess()
            "weather" -> when {
                !hasLocation() -> askLocation()
                else -> weatherApp()?.let { s.launch(it) } ?: run { tWeather = 0; s.toast("天気を更新します") }
            }
            "fav" -> s.byKey[favs[i]]?.let { s.launch(it) } ?: favPicker(i)
            "empty" -> sheet(i)
        }
    }

    private fun askCalendar() = act.requestPerms(arrayOf(Manifest.permission.READ_CALENDAR)) { ok -> calPerm = ok; tEvent = 0 }
    private fun askSteps() = act.requestPerms(arrayOf(Manifest.permission.ACTIVITY_RECOGNITION)) { ok -> stepPerm = ok; stepsVer++ }
    private fun askLocation() = act.requestPerms(arrayOf(Manifest.permission.ACCESS_FINE_LOCATION, Manifest.permission.ACCESS_COARSE_LOCATION)) { ok ->
        if (ok) { tGeoAuto = 0; tWeather = 0; fix = null }
    }

    /** 長押し: このスロットに出すものを選ぶ */
    fun sheet(i: Int) {
        s.openSheet(SheetSpec("${SLOT_JP[i]}の表示", "CORNER ${i + 1} · 表示するものを選ぶ") {
            if (slots[i] == "music") {
                Act(s, "音楽アプリを開く", musicTarget()?.let { labelOf(it) } ?: "OPEN") { s.closeSheet(); openMusicApp() }
                Act(s, "音楽アプリを選ぶ", if (s.prefs.str("musicApp", "").isEmpty()) "AUTO" else "FIXED") { musicPicker() }
            }
            if (slots[i] == "fav") Act(s, "別のアプリを選ぶ", "PICK") { favPicker(i) }
            for (w in ALL) {
                val on = slots[i] == w.id
                Act(s, (if (on) "✓ " else "") + w.jp, w.en) { choose(i, w.id) }
            }
        })
    }

    private fun choose(i: Int, id: String) {
        slots = slots.toMutableList().also { it[i] = id }
        s.prefs.putStrList("corners", slots)
        s.log("CORNER", "${i + 1}=${id.uppercase()}")
        invalidate()
        s.closeSheet()
        when (id) {
            "event" -> if (!has(Manifest.permission.READ_CALENDAR)) askCalendar()
            "steps" -> if (!has(Manifest.permission.ACTIVITY_RECOGNITION)) askSteps() else stepsVer++
            "screen" -> if (!hasUsageAccess()) openUsageAccess()
            "music" -> if (!s.notifAccess) s.bridge.openNotificationAccess()
            "geoapp", "weather" -> if (!hasLocation()) askLocation() else { tGeoAuto = 0; tWeather = minOf(tWeather, 0) }
            "fav" -> if (s.byKey[favs[i]] == null) favPicker(i)
        }
    }

    /** 好きなアプリを選ぶ（名前で絞り込み） */
    private fun favPicker(i: Int) {
        s.openSheet(SheetSpec("好きなアプリ", "${SLOT_JP[i]} · TAP TO PICK") {
            var q by remember { mutableStateOf("") }
            SheetInput(q, { q = it }, "名前で絞り込み", 30, focus = false)
            val list = s.apps.filter { q.isBlank() || it.label.contains(q, true) || it.pkg.contains(q, true) }.take(60)
            for (a in list) Act(s, a.label, a.pkg) {
                favs = favs.toMutableList().also { it[i] = a.key }
                s.prefs.putStrList("cornerApps", favs)
                if (slots[i] != "fav") { slots = slots.toMutableList().also { it[i] = "fav" }; s.prefs.putStrList("corners", slots) }
                s.closeSheet(); s.log("CORNER", "${i + 1}=FAV ${a.label}")
            }
        })
    }
}
