package net.akakitune87.consolelauncher.ui

import android.net.Uri
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import org.json.JSONArray
import org.json.JSONObject
import kotlin.math.PI
import kotlin.math.asin
import kotlin.math.cos
import kotlin.math.min
import kotlin.math.roundToInt
import kotlin.math.sin
import kotlin.math.sqrt

/**
 * 位置情報ランチャー（↑ GEO / ↑↑ PLACES）の状態と処理（app.js の GEO 部分の移植）。
 * 位置は GEO に入った時・RESCAN・登録時にだけ 1 回取得（GeoLocator → "location" イベント）。
 * 登録は SharedPreferences "places"（WebView 版と同じ JSON 配列）。未知のキーもそのまま残す。
 */
class GeoState(private val s: NodeState) {

    data class Loc(val lat: Double, val lng: Double, val acc: Double)

    /** 登録一覧（JSONObject を直接持つ。変更時は新しいリストに差し替えて再描画させる） */
    var places by mutableStateOf(load())
    var radius by mutableStateOf(s.prefs.num("geoRadius", 500.0).toInt())
    var state by mutableStateOf("idle") // idle / locating / ok / error
    var loc by mutableStateOf<Loc?>(null)
    var at = 0L
    var stale by mutableStateOf(false)
    var error by mutableStateOf("")
    private val waiters = ArrayList<(Loc) -> Unit>()
    var sort by mutableStateOf("near")
    var query by mutableStateOf("")
    /** favicon を取り直したら +1（画像の読み直し用） */
    var favVersion by mutableIntStateOf(0)

    private fun load(): List<JSONObject> = (s.prefs.json("places") as? JSONArray)?.let { a ->
        (0 until a.length()).mapNotNull { a.optJSONObject(it) }
    } ?: emptyList()

    fun save() {
        s.prefs.putRaw("places", JSONArray(places).toString())
        places = places.toList()
    }

    // ---------------------------------------------------------------- 計算

    /** 2 点間の距離 [m]（ハバーサイン） */
    fun distM(a: Loc, p: JSONObject): Double {
        val r = 6371000.0; val rad = PI / 180
        val lat = p.optDouble("lat"); val lng = p.optDouble("lng")
        val dLat = (lat - a.lat) * rad; val dLng = (lng - a.lng) * rad
        val h = sin(dLat / 2).let { it * it } + cos(a.lat * rad) * cos(lat * rad) * sin(dLng / 2).let { it * it }
        return 2 * r * asin(min(1.0, sqrt(h)))
    }

    fun hostOf(u: String): String = runCatching { Uri.parse(u).host }.getOrNull()?.takeIf { it.isNotEmpty() } ?: u

    fun isUrl(p: JSONObject) = p.optString("kind") == "url"

    fun placeApp(p: JSONObject): App? = if (isUrl(p)) null else s.byKey[p.optString("key")] ?: s.apps.firstOrNull { it.pkg == p.optString("pkg") }

    fun placeLabel(p: JSONObject): String = p.optString("memo").ifEmpty {
        if (isUrl(p)) p.optString("title").ifEmpty { hostOf(p.optString("url")) } else placeApp(p)?.label ?: p.optString("label")
    }

    fun geoErr(e: String) = when (e) {
        "denied" -> "位置情報が許可されていません"
        "disabled" -> "端末の位置情報が OFF です"
        else -> "現在地を取得できませんでした"
    }

    /** 現在地から半径内の登録（近い順、同じアプリ / URL は一番近い 1 件だけ） */
    fun nearby(): List<Pair<JSONObject, Double>> {
        val l = loc ?: return emptyList()
        val r = if (radius == 0) Double.POSITIVE_INFINITY else radius.toDouble()
        val seen = HashSet<String>()
        return places.map { it to distM(l, it) }
            .filter { (p, d) -> d <= r && (isUrl(p) || placeApp(p) != null) }
            .sortedBy { it.second }
            .filter { (p, _) -> seen.add(if (isUrl(p)) p.optString("url") else p.optString("pkg")) }
    }

    /** よく使う（登録回数の多い）アプリのうち、近くに無いもの */
    fun suggestions(near: List<Pair<JSONObject, Double>>): List<App> {
        val counts = LinkedHashMap<String, Int>()
        places.filter { !isUrl(it) }.forEach { counts[it.optString("pkg")] = (counts[it.optString("pkg")] ?: 0) + 1 }
        val nearPkgs = near.map { it.first.optString("pkg") }.toSet()
        return counts.entries.filter { it.key !in nearPkgs }.sortedByDescending { it.value }.take(5)
            .mapNotNull { e -> s.apps.firstOrNull { it.pkg == e.key } }
    }

    // ---------------------------------------------------------------- 現在地

    fun requestLocation(force: Boolean) {
        if (state == "locating") return
        if (!force && loc != null && System.currentTimeMillis() - at < FRESH_MS) return
        s.bridge.fetchLocation()
    }

    /** 新しい現在地が必要な処理（登録など）。古ければ取り直してから実行 */
    fun withLocation(fn: (Loc) -> Unit) {
        val l = loc
        if (l != null && System.currentTimeMillis() - at < FRESH_MS) { fn(l); return }
        s.toast("現在地を取得中…")
        waiters += fn
        requestLocation(true)
    }

    fun onLocation(e: JSONObject) {
        when (e.optString("state")) {
            "locating" -> state = "locating"
            "ok" -> {
                val l = Loc(e.optDouble("lat"), e.optDouble("lng"), e.optDouble("acc"))
                loc = l; at = System.currentTimeMillis(); stale = e.optBoolean("stale"); error = ""; state = "ok"
                s.log("GEO_FIX", "±${l.acc.roundToInt()}m")
                val w = waiters.toList(); waiters.clear(); w.forEach { it(l) }
            }
            else -> {
                state = "error"; error = e.optString("error")
                waiters.clear()
                s.toast(geoErr(error)); s.log("GEO_FAIL", error)
            }
        }
    }

    // ---------------------------------------------------------------- 登録・起動

    fun savePlace(base: JSONObject, l: Loc) {
        val id = "p" + java.lang.Long.toString(System.currentTimeMillis(), 36) + java.lang.Long.toString((Math.random() * 46656).toLong(), 36).padStart(3, '0')
        val p = JSONObject().put("id", id).put("lat", l.lat).put("lng", l.lng).put("acc", l.acc)
            .put("uses", 0).put("lastUsed", 0).put("created", System.currentTimeMillis()).put("memo", "")
        base.keys().forEach { p.put(it, base.get(it)) }
        places = places + p; save()
        if (isUrl(p)) s.bridge.fetchFavicon(id, p.optString("url"))
        s.haptic("confirm"); s.log("GEO_REG", placeLabel(p))
        s.toast("${placeLabel(p)} を現在地に登録しました")
    }

    fun registerApp(a: App, memo: String = "") = withLocation { l ->
        savePlace(JSONObject().put("kind", "app").put("key", a.key).put("pkg", a.pkg).put("label", a.label).put("memo", memo), l)
    }

    fun launchPlace(p: JSONObject) {
        p.put("uses", p.optInt("uses") + 1).put("lastUsed", System.currentTimeMillis()); save()
        if (isUrl(p)) { s.haptic("confirm"); s.log("URL_OPEN", hostOf(p.optString("url"))); s.bridge.openUrl(p.optString("url")) }
        else placeApp(p)?.let { s.launch(it) } ?: s.toast("アプリが見つかりません")
    }

    fun delete(p: JSONObject) {
        places = places.filter { it !== p }; save()
        if (isUrl(p)) s.bridge.deleteFavicon(p.optString("id"))
        s.log("GEO_DEL", placeLabel(p))
    }

    fun favFile(p: JSONObject) = java.io.File(s.act.filesDir, "fav/${p.optString("id")}.png")

    companion object {
        const val FRESH_MS = 60_000L
        val RADII = listOf(100 to "100m", 500 to "500m", 1000 to "1km", 0 to "∞")
        val SORTS = listOf("near" to "近い順", "new" to "新しい順", "uses" to "よく使う順")
        fun fmtDist(m: Double): String = when {
            m < 1000 -> "${m.roundToInt()}m"
            m < 10000 -> String.format(java.util.Locale.US, "%.1fkm", m / 1000)
            else -> "${(m / 1000).roundToInt()}km"
        }
    }
}
