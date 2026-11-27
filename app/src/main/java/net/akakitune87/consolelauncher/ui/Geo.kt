package net.akakitune87.consolelauncher.ui

import android.graphics.BitmapFactory
import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.CubicBezierEasing
import androidx.compose.animation.core.tween
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.BasicText
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.produceState
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.graphics.PathEffect
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import org.json.JSONObject
import java.util.Locale
import kotlin.math.atan2
import kotlin.math.cos
import kotlin.math.hypot
import kotlin.math.max
import kotlin.math.min
import kotlin.math.roundToInt
import kotlin.math.sin

private val EasePop = CubicBezierEasing(.2f, .9f, .2f, 1f)

// ---------------------------------------------------------------- アイコン

/** URL の favicon（端末に保存済みのもの）。無ければホスト名の頭文字のグリフ */
@Composable
fun PlaceIcon(s: NodeState, p: JSONObject, size: Float, radius: Float) {
    val g = s.geo
    if (!g.isUrl(p)) {
        val a = g.placeApp(p)
        if (a != null) AppIcon(s, a, size, radius = radius) else Glyph(p.optString("label"), size, radius)
        return
    }
    val img by produceState<ImageBitmap?>(null, p.optString("id"), g.favVersion) {
        value = withContext(Dispatchers.IO) { runCatching { BitmapFactory.decodeFile(g.favFile(p).path)?.asImageBitmap() }.getOrNull() }
    }
    val i = img
    if (i != null) Image(i, null, Modifier.size(size.dp).clip(RoundedCornerShape(radius.dp)))
    else Glyph(g.hostOf(p.optString("url")), size, radius)
}

/** .glyph: 頭文字 1 文字 */
@Composable
fun Glyph(t: String, size: Float, radius: Float) {
    Box(Modifier.size(size.dp).clip(RoundedCornerShape(radius.dp)).background(N.c(.22f)), contentAlignment = Alignment.Center) {
        BasicText((t.firstOrNull() ?: '?').uppercase(), style = big(15f).copy(shadow = null))
    }
}

// ---------------------------------------------------------------- [0,-1] GEO

@OptIn(ExperimentalLayoutApi::class)
@Composable
fun GeoPage(s: NodeState) {
    val g = s.geo
    val near = remember(g.places, g.loc, g.radius, s.apps) { g.nearby() }
    val sug = remember(g.places, near, s.apps) { if (g.loc != null) g.suggestions(near) else emptyList() }
    val r = if (g.radius != 0) g.radius.toDouble() else max(500.0, near.maxOfOrNull { it.second } ?: 0.0) * 1.1
    val l = g.loc
    val sub = when {
        g.state == "locating" -> "LOCATING…"
        l != null -> String.format(Locale.US, "%.5f, %.5f · ±%dm", l.lat, l.lng, l.acc.roundToInt()) + if (g.stale) " · CACHED" else ""
        g.state == "error" -> "NO FIX — " + g.geoErr(g.error)
        else -> "STANDBY"
    }
    val list = rememberLazyListState()
    LazyColumn(state = list, modifier = Modifier.fillMaxSize().navScroller(s, "geo", list).scrollMask(),
        contentPadding = PaddingValues(start = 2.dp, end = 4.dp, bottom = 18.dp)) {
        item(key = "head") { PageHead("NODE://GEO", "現在地", sub, count = if (l != null) near.size.toString() else null, align = "center") }
        item(key = "radar") { Radar(s, if (l != null) near.take(24) else emptyList(), r) }
        item(key = "ctl") {
            FlowRow(Modifier.fillMaxWidth().padding(top = 2.dp, bottom = 8.dp), horizontalArrangement = Arrangement.spacedBy(6.dp, Alignment.CenterHorizontally),
                verticalArrangement = Arrangement.spacedBy(6.dp)) {
                SegBtn(s, "⟳ RESCAN") { s.haptic(); g.requestLocation(true) }
                Seg(s, "geo", GeoState.RADII.map { it.first.toString() to it.second }, g.radius.toString(), padH = 8f) {
                    g.radius = it.toInt(); s.prefs.putRaw("geoRadius", it); s.haptic()
                }
                SegBtn(s, "＋ 登録") { s.haptic(); s.registerSheet("app") }
            }
        }
        if (l != null && near.isEmpty()) item(key = "empty") {
            BasicText("この周辺（半径内）に登録はありません —「＋ 登録」で現在地に紐づけられます", style = BaseText.copy(fontSize = 10.sp, color = N.muted, textAlign = TextAlign.Center),
                modifier = Modifier.fillMaxWidth().padding(10.dp))
        }
        if (sug.isNotEmpty()) {
            item(key = "sugh") { SecHead("SUGGEST", "よく使う — タップでここにも登録") }
            item(key = "sug") {
                val st = rememberLazyListState()
                LazyRow(state = st, modifier = Modifier.fillMaxWidth().navBlocker(s, "geo", st), horizontalArrangement = Arrangement.spacedBy(10.dp),
                    contentPadding = PaddingValues(horizontal = 2.dp, vertical = 4.dp)) {
                    items(sug.size) { i ->
                        val a = sug[i]
                        Column(Modifier.width(62.dp).tap(s) {
                            s.openSheet(SheetSpec(a.label, "よく使うアプリ", a) {
                                Act(s, "この場所にも登録", "REGISTER HERE") { s.closeSheet(); g.registerApp(a) }
                                Act(s, "起動", "LAUNCH") { s.closeSheet(); s.launch(a) }
                            })
                        }, horizontalAlignment = Alignment.CenterHorizontally, verticalArrangement = Arrangement.spacedBy(4.dp)) {
                            AppIcon(s, a, 46f)
                            BasicText(a.label, style = BaseText.copy(fontSize = 9.5.sp, fontWeight = FontWeight.Medium), maxLines = 1, overflow = TextOverflow.Ellipsis)
                        }
                    }
                }
            }
        }
    }
}

/** .seg-btn */
@Composable
fun SegBtn(s: NodeState, label: String, onTap: () -> Unit) {
    Box(Modifier.border(1.dp, N.line).tap(s, onTap = onTap).padding(horizontal = 10.dp, vertical = 7.dp)) {
        BasicText(label, style = mono(11f, N.hi, bold = true).copy(shadow = null))
    }
}

/** .seg（ボタンの並び。選択中は反転） */
@Composable
fun Seg(s: NodeState, page: String, opts: List<Pair<String, String>>, cur: String, padH: Float = 10f, onPick: (String) -> Unit) {
    Row(Modifier.border(1.dp, N.line).navBlocker(s, page, null)) {
        for ((v, l) in opts) {
            val on = v == cur
            Box(Modifier.background(if (on) N.ink else androidx.compose.ui.graphics.Color.Transparent).tap(s) { if (v != cur) onPick(v) }
                .padding(horizontal = padH.dp, vertical = 6.dp)) {
                BasicText(l, style = mono(10f, if (on) N.mint else N.ink, bold = true).copy(shadow = null))
            }
        }
    }
}

/** レーダー上の点（%） */
private data class Pt(val p: JSONObject, val d: Double, var x: Double, var y: Double, val mini: Boolean, val i: Int)
private data class Deco(val ring: Boolean, val x: Double, val y: Double, val size: Double, val n: Int, val dist: Double)

/**
 * 方角と距離で置いた後、近すぎる点どうしをまとめ、まとまりは中心のまわりに輪の形で散らす（app.js radarPoints）。
 */
private fun radarPoints(s: NodeState, list: List<Pair<JSONObject, Double>>, loc: GeoState.Loc, rr: Double): Pair<List<Pt>, List<Deco>> {
    data class Raw(val p: JSONObject, val d: Double, val x: Double, val y: Double)
    val raw = list.map { (p, d) ->
        val dx = (p.optDouble("lng") - loc.lng) * cos(loc.lat * Math.PI / 180) * 111320
        val dy = (p.optDouble("lat") - loc.lat) * 110540
        val r = min(1.0, d / rr) * 40; val ang = atan2(dy, dx)
        Raw(p, d, 50 + cos(ang) * r, 50 - sin(ang) * r)
    }
    class Group(var x: Double, var y: Double, val items: MutableList<Raw>)
    val groups = ArrayList<Group>()
    for (pt in raw) {
        val g = groups.firstOrNull { hypot(it.x - pt.x, it.y - pt.y) < 15 }
        if (g != null) { g.items += pt; g.x = g.items.sumOf { it.x } / g.items.size; g.y = g.items.sumOf { it.y } / g.items.size }
        else groups += Group(pt.x, pt.y, mutableListOf(pt))
    }
    val nodes = ArrayList<Pt>(); val decor = ArrayList<Deco>()
    for (gr in groups) {
        val n = gr.items.size
        if (n == 1) { gr.items[0].let { nodes += Pt(it.p, it.d, it.x, it.y, false, 0) }; continue }
        val ring = min(32.0, 10 + n * 2.6)
        var cx = gr.x; var cy = gr.y
        val off = hypot(cx - 50, cy - 50)
        if (off + ring > 44) { val k = max(0.0, 44 - ring) / (if (off == 0.0) 1.0 else off); cx = 50 + (cx - 50) * k; cy = 50 + (cy - 50) * k }
        decor += Deco(true, cx, cy, ring * 2, n, 0.0)
        if (hypot(cx - 50, cy - 50) > 8) decor += Deco(false, cx, cy, 0.0, n, gr.items.minOf { it.d })
        gr.items.forEachIndexed { i, it ->
            val a = i.toDouble() / n * Math.PI * 2 - Math.PI / 2
            nodes += Pt(it.p, it.d, cx + cos(a) * ring, cy + sin(a) * ring, true, i)
        }
    }
    // それでも近すぎる点どうしを少しずつ押し離す（円の内側に収める）
    val minD = 18.0
    for (it in 0 until 30) {
        var moved = false
        for (i in nodes.indices) for (j in i + 1 until nodes.size) {
            val a = nodes[i]; val b = nodes[j]
            var dx = b.x - a.x; var dy = b.y - a.y; var dd = hypot(dx, dy)
            if (dd >= minD) continue
            if (dd < .01) { dx = cos((i + j).toDouble()); dy = sin((i + j).toDouble()); dd = 1.0 }
            val push = (minD - dd) / 2
            a.x -= dx / dd * push; a.y -= dy / dd * push; b.x += dx / dd * push; b.y += dy / dd * push
            moved = true
        }
        for (n in nodes) { val o = hypot(n.x - 50, n.y - 50); if (o > 45) { n.x = 50 + (n.x - 50) * 45 / o; n.y = 50 + (n.y - 50) * 45 / o } }
        if (!moved) break
    }
    return nodes to decor
}

@Composable
private fun Radar(s: NodeState, near: List<Pair<JSONObject, Double>>, r: Double) {
    val g = s.geo
    val l = g.loc
    BoxWithConstraints(Modifier.fillMaxWidth().padding(bottom = 8.dp), contentAlignment = Alignment.TopCenter) {
        val w: Dp = min(maxWidth.value * .92f, 340f).dp
        val (pts, decor) = remember(near, l, r) { if (l != null) radarPoints(s, near, l, r) else emptyList<Pt>() to emptyList() }
        Box(
            Modifier.size(w).glow(N.c(.2f), 30f).clip(CircleShape)
                .background(Brush.radialGradient(0f to N.c(.10f), .7f to N.p(.82f)))
                .border(1.dp, N.line, CircleShape)
        ) {
            // 同心円（回転するスイープは無し）
            Canvas(Modifier.fillMaxSize()) {
                val dash = PathEffect.dashPathEffect(floatArrayOf(3.dp.toPx(), 3.dp.toPx()))
                drawCircle(N.i(.28f), size.width * .14f, style = Stroke(1.dp.toPx(), pathEffect = dash))
                drawCircle(N.i(.28f), size.width * .27f, style = Stroke(1.dp.toPx(), pathEffect = dash))
                drawCircle(N.i(.28f), size.width * .40f, style = Stroke(1.dp.toPx()))
                for (d in decor) if (d.ring) drawCircle(N.i(.45f), (d.size / 200 * size.width).toFloat(),
                    Offset((d.x / 100 * size.width).toFloat(), (d.y / 100 * size.height).toFloat()), style = Stroke(1.dp.toPx(), pathEffect = dash))
            }
            // 自分の位置（脈打つ点。取得中は速く、未取得は薄く）
            val period = if (g.state == "locating") .7f else 2f
            Canvas(Modifier.fillMaxSize().graphicsLayer()) {
                val ph = (s.time % period) / period
                val k = (1 - kotlin.math.abs(ph * 2 - 1)) // 0→1→0
                val a = if (l == null) .4f else 1f
                drawCircle(N.c(.25f - .17f * k).copy(alpha = (.25f - .17f * k) * a), (6 + 6 * k).dp.toPx() + 6.dp.toPx(), center)
                drawCircle(N.cyan.copy(alpha = .5f * a), 9.dp.toPx(), center)
                drawCircle(N.hi.copy(alpha = a), 6.dp.toPx(), center)
            }
            for (d in decor) if (!d.ring) {
                Column(Modifier.align(Alignment.TopStart).offset(w * (d.x / 100).toFloat() - 20.dp, w * (d.y / 100).toFloat() - 14.dp).width(40.dp),
                    horizontalAlignment = Alignment.CenterHorizontally) {
                    BasicText("${d.n}", style = big(16f))
                    BasicText(GeoState.fmtDist(d.dist), style = mono(8f, N.muted))
                }
            }
            for (pt in pts) key(pt.p.optString("id")) {
                val pw = if (pt.mini) 52.dp else 66.dp
                val pop = remember { Animatable(0f) }
                LaunchedEffect(Unit) { pop.animateTo(1f, tween(450, if (pt.mini) 350 + pt.i * 40 else 350, EasePop)) }
                Column(
                    Modifier.align(Alignment.TopStart)
                        .offset(w * (pt.x / 100).toFloat() - pw / 2, w * (pt.y / 100).toFloat() - (if (pt.mini) 22.dp else 26.dp))
                        .width(pw)
                        .graphicsLayer { alpha = pop.value.coerceIn(0f, 1f); scaleX = .3f + .7f * pop.value; scaleY = .3f + .7f * pop.value }
                        .tap(s, onLong = { s.placeSheet(pt.p) }) { g.launchPlace(pt.p) },
                    horizontalAlignment = Alignment.CenterHorizontally,
                    verticalArrangement = Arrangement.spacedBy(1.dp),
                ) {
                    val isz = if (pt.mini) 28f else 32f
                    Box(Modifier.glow(N.c(.55f), 12f).border(1.dp, N.i(.4f), RoundedCornerShape((if (pt.mini) 8 else 9).dp))) {
                        PlaceIcon(s, pt.p, isz, if (pt.mini) 8f else 9f)
                    }
                    BasicText(g.placeLabel(pt.p), style = BaseText.copy(fontSize = (if (pt.mini) 8 else 9).sp, color = N.hi), maxLines = 1, overflow = TextOverflow.Ellipsis)
                    if (!pt.mini) BasicText(GeoState.fmtDist(pt.d), style = mono(8f, N.muted))
                }
            }
            BasicText(
                if (l != null) "R " + GeoState.fmtDist(r) else if (g.state == "locating") "SCANNING…" else "",
                style = mono(9f, N.muted, spacing = .1f),
                modifier = Modifier.align(Alignment.BottomCenter).padding(bottom = w * .08f),
            )
        }
    }
}

// ---------------------------------------------------------------- [0,-2] PLACES

@Composable
fun PlacesPage(s: NodeState) {
    val g = s.geo
    val q = g.query.trim().lowercase()
    val l = g.loc
    val shown = remember(g.places, q, g.sort, l, s.apps) {
        val f = g.places.filter { p -> q.isEmpty() || listOf(g.placeLabel(p), p.optString("memo"), p.optString("url"), p.optString("pkg"), p.optString("label")).any { it.lowercase().contains(q) } }
        when {
            g.sort == "near" && l != null -> f.sortedBy { g.distM(l, it) }
            g.sort == "uses" -> f.sortedWith(compareByDescending<JSONObject> { it.optInt("uses") }.thenByDescending { it.optLong("created") })
            else -> f.sortedByDescending { it.optLong("created") }
        }
    }
    val list = rememberLazyListState()
    LazyColumn(state = list, modifier = Modifier.fillMaxSize().navScroller(s, "places", list).scrollMask(),
        contentPadding = PaddingValues(start = 2.dp, end = 4.dp, bottom = 18.dp), verticalArrangement = Arrangement.spacedBy(5.dp)) {
        item(key = "head") { PageHead("NODE://GEO/PLACES", "登録地点", "TAP → EDIT · 全地点の登録を管理", count = g.places.size.toString()) }
        item(key = "search") { SearchBox(s, "名前・メモ・URL で絞り込み", g.query, { g.query = it }, "${shown.size}/${g.places.size}", page = "places") }
        item(key = "ctl") {
            Row(Modifier.fillMaxWidth().padding(bottom = 3.dp), horizontalArrangement = Arrangement.spacedBy(6.dp), verticalAlignment = Alignment.CenterVertically) {
                Seg(s, "places", GeoState.SORTS, g.sort, padH = 8f) { g.sort = it; s.haptic() }
                SegBtn(s, "＋ 登録") { s.haptic(); s.registerSheet("app") }
            }
        }
        if (shown.isEmpty()) item(key = "empty") {
            BasicText("まだ登録がありません。↓ GEO の「＋ 登録」、アプリの長押し →「現在地に登録」、他アプリの共有 →「現在地に登録」から追加できます",
                style = BaseText.copy(fontSize = 10.sp, color = N.muted), modifier = Modifier.padding(horizontal = 2.dp, vertical = 10.dp))
        }
        items(shown.size, key = { shown[it].optString("id") }) { i -> PlaceRow(s, i, shown[i]) }
    }
}

@Composable
private fun PlaceRow(s: NodeState, i: Int, p: JSONObject) {
    val g = s.geo
    val l = g.loc
    val dist = if (l != null) GeoState.fmtDist(g.distM(l, p)) else "--"
    val sub = if (g.isUrl(p)) p.optString("url") else if (p.optString("memo").isNotEmpty()) (g.placeApp(p)?.label ?: p.optString("label")) else p.optString("pkg")
    AppRow(s, i, dist, "${if (g.isUrl(p)) "URL" else "APP"} · ${p.optInt("uses")}回", g.placeLabel(p), sub,
        icon = { PlaceIcon(s, p, 30f, 8f) }, onLong = { s.placeSheet(p) }) { s.haptic(); s.placeSheet(p) }
}

// ---------------------------------------------------------------- シート（登録・編集）

/** アプリ → メモ → 現在地で登録 */
fun NodeState.memoSheet(a: App) {
    openSheet(SheetSpec(a.label, "現在地に登録", a) {
        var memo by remember { mutableStateOf("") }
        SheetInput(memo, { memo = it }, "メモ（任意: 例 駅前店）", 40)
        Act(this@memoSheet, "現在地で登録", "SAVE") { closeSheet(); geo.registerApp(a, memo.trim()) }
    })
}

/** 「＋ 登録」/ 共有からの登録シート。mode: app | url */
fun NodeState.registerSheet(mode: String, preUrl: String = "", preTitle: String = "") {
    val l = geo.loc
    openSheet(SheetSpec("現在地に登録", if (l != null) String.format(Locale.US, "%.5f, %.5f", l.lat, l.lng) else "LOCATION WILL BE FETCHED") {
        Box(Modifier.padding(bottom = 1.dp)) {
            Seg(this@registerSheet, "*", listOf("app" to "APP", "url" to "URL"), mode) { registerSheet(it, preUrl, preTitle) }
        }
        if (mode == "app") {
            var q by remember { mutableStateOf("") }
            SheetInput(q, { q = it }, "アプリを検索", 40, focus = false)
            val qq = q.trim().lowercase()
            val list = apps.filter { qq.isEmpty() || it.label.lowercase().contains(qq) || it.pkg.contains(qq) }.take(80)
            Column(verticalArrangement = Arrangement.spacedBy(4.dp)) {
                for (a in list) key(a.key) {
                    Row(Modifier.fillMaxWidth().border(1.dp, N.line).tap(this@registerSheet) { memoSheet(a) }.padding(horizontal = 8.dp, vertical = 6.dp),
                        verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                        AppIcon(this@registerSheet, a, 28f, radius = 7f)
                        BasicText(a.label, style = BaseText.copy(fontSize = 13.sp, fontWeight = FontWeight.Bold, color = N.hi, shadow = null), maxLines = 1, overflow = TextOverflow.Ellipsis)
                    }
                }
            }
        } else {
            var url by remember { mutableStateOf(preUrl) }
            var title by remember { mutableStateOf(preTitle) }
            SheetInput(url, { url = it }, "https://...", 2000, focus = preUrl.isEmpty())
            SheetInput(title, { title = it }, "名前（例: ○○の会員証）", 40, focus = false)
            Act(this@registerSheet, "現在地で登録", "SAVE") {
                val u = url.trim()
                if (!Regex("^https?://", RegexOption.IGNORE_CASE).containsMatchIn(u)) { toast("http(s):// から始まる URL を入力してください"); return@Act }
                val t = title.trim().ifEmpty { geo.hostOf(u) }
                closeSheet()
                geo.withLocation { loc -> geo.savePlace(JSONObject().put("kind", "url").put("url", u).put("title", t), loc) }
            }
        }
    })
}

/** 登録の編集（起動・メモ・地図・削除） */
fun NodeState.placeSheet(p: JSONObject) {
    val g = geo
    val l = g.loc
    val d = if (l != null) GeoState.fmtDist(g.distM(l, p)) else "--"
    openSheet(SheetSpec(g.placeLabel(p), "${if (g.isUrl(p)) g.hostOf(p.optString("url")) else p.optString("pkg")} · $d · ${p.optInt("uses")}回", g.placeApp(p)) {
        Act(this@placeSheet, "起動", "LAUNCH") { closeSheet(); g.launchPlace(p) }
        Act(this@placeSheet, "メモを編集", "MEMO") {
            openSheet(SheetSpec("メモを編集", g.placeLabel(p)) {
                var memo by remember { mutableStateOf(p.optString("memo")) }
                SheetInput(memo, { memo = it }, "", 40)
                Act(this@placeSheet, "保存", "SAVE") { p.put("memo", memo.trim()); g.save(); closeSheet() }
            })
        }
        Act(this@placeSheet, "地図で確認", "MAP") { closeSheet(); bridge.openUrl("https://maps.google.com/maps?q=${p.optDouble("lat")},${p.optDouble("lng")}") }
        Act(this@placeSheet, "この登録を削除", "DELETE", red = true) { g.delete(p); closeSheet() }
    })
}
