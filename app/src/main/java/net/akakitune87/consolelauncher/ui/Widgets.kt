package net.akakitune87.consolelauncher.ui

import android.appwidget.AppWidgetProviderInfo
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.gestures.awaitEachGesture
import androidx.compose.foundation.gestures.awaitFirstDown
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.gestures.drag
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.text.BasicText
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.produceState
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clipToBounds
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.input.pointer.positionChange
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.IntOffset
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.viewinterop.AndroidView
import androidx.compose.ui.zIndex
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import org.json.JSONArray
import org.json.JSONObject
import kotlin.math.ceil
import kotlin.math.max
import kotlin.math.min
import kotlin.math.roundToInt

/** ウィジェットを置く格子 */
private const val COLS = 4
private const val ROWS = 8
/** ウィジェットどうしの隙間（片側） */
private val GAP = 4.dp

/** ノードの種類: ウィジェット。data = {widgets: [{id, x, y, w, h}]}（単位はマス） */
val WidgetKind = NodeKind("widget", "WIDGET", "ウィジェット", "ほかのアプリのウィジェットを置く", floatArrayOf(.2f, .2f, 0f, .4f),
    page = { s, n -> WidgetPage(s, n) },
    onRemove = { s, n -> placedOf(n).forEach { s.act.widgets.delete(it.id) } })

data class Placed(val id: Int, val x: Int, val y: Int, val w: Int, val h: Int) {
    fun hits(o: Placed) = x < o.x + o.w && o.x < x + w && y < o.y + o.h && o.y < y + h
}

fun placedOf(n: UserNode): List<Placed> = (n.data.optJSONArray("widgets") ?: JSONArray()).let { a ->
    (0 until a.length()).mapNotNull { a.optJSONObject(it) }.map { Placed(it.optInt("id"), it.optInt("x"), it.optInt("y"), it.optInt("w", 1), it.optInt("h", 1)) }
}

private fun savePlaced(s: NodeState, nodeId: String, list: List<Placed>) {
    val n = s.map.userOf(nodeId) ?: return
    s.map.setData(nodeId, JSONObject(n.data.toString()).put("widgets", JSONArray(list.map {
        JSONObject().put("id", it.id).put("x", it.x).put("y", it.y).put("w", it.w).put("h", it.h)
    })))
}

private fun fits(p: Placed, others: List<Placed>) =
    p.x >= 0 && p.y >= 0 && p.w >= 1 && p.h >= 1 && p.x + p.w <= COLS && p.y + p.h <= ROWS && others.none { it.id != p.id && it.hits(p) }

/** 上の段から順に、w×h が入る最初の場所 */
private fun findSpot(w: Int, h: Int, others: List<Placed>): Placed? {
    for (y in 0..ROWS - h) for (x in 0..COLS - w) Placed(0, x, y, w, h).let { if (fits(it, others)) return it }
    return null
}

/** ウィジェットが指定している大きさをマスに直したもの。cw / ch は 1 マスの px */
private class Spans(info: AppWidgetProviderInfo, cw: Float, ch: Float) {
    private val canW = info.resizeMode and AppWidgetProviderInfo.RESIZE_HORIZONTAL != 0
    private val canH = info.resizeMode and AppWidgetProviderInfo.RESIZE_VERTICAL != 0
    private fun up(px: Int, cell: Float, n: Int) = ceil(px / cell - .15f).toInt().coerceIn(1, n)
    private fun down(px: Int, cell: Float, n: Int) = if (px <= 0) n else (px / cell + .15f).toInt().coerceIn(1, n)
    val w = (if (info.targetCellWidth > 0) info.targetCellWidth else up(info.minWidth, cw, COLS)).coerceIn(1, COLS)
    val h = (if (info.targetCellHeight > 0) info.targetCellHeight else up(info.minHeight, ch, ROWS)).coerceIn(1, ROWS)
    // 伸縮できない向きは最初の大きさのまま
    val minW = if (!canW) w else min(w, up(if (info.minResizeWidth > 0) min(info.minResizeWidth, info.minWidth) else info.minWidth, cw, COLS))
    val minH = if (!canH) h else min(h, up(if (info.minResizeHeight > 0) min(info.minResizeHeight, info.minHeight) else info.minHeight, ch, ROWS))
    val maxW = if (!canW) w else max(w, down(info.maxResizeWidth, cw, COLS))
    val maxH = if (!canH) h else max(h, down(info.maxResizeHeight, ch, ROWS))
    val resizable get() = maxW > minW || maxH > minH
}

// ---------------------------------------------------------------- ページ

@Composable
fun WidgetPage(s: NodeState, n: UserNode) {
    val placed = placedOf(n)
    val edit = s.widgetEdit == n.id
    val density = LocalDensity.current
    Column(Modifier.fillMaxSize()) {
        // 1 マスの大きさは格子を測って決まるので、追加ボタンからも使えるように覚えておく
        var cell by remember { mutableStateOf(Size.Zero) }
        Row(Modifier.fillMaxWidth().padding(bottom = 6.dp), verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(6.dp)) {
            BasicText(n.name, style = cond(13f, N.ink, FontWeight.ExtraBold, italic = true), maxLines = 1, overflow = TextOverflow.Ellipsis, modifier = Modifier.weight(1f))
            if (edit || placed.isEmpty()) SmallBtn(s, "＋ 追加") { pickApp(s, n.id, cell) }
            if (edit || placed.isNotEmpty()) SmallBtn(s, if (edit) "完了" else "編集", on = edit) { s.widgetEdit = if (edit) null else n.id }
        }
        // 編集中はどこを触ってもノード移動にしない
        BoxWithConstraints(Modifier.fillMaxSize().then(if (edit) Modifier.navBlocker(s, n.id, null) else Modifier)) {
            // キーボードが出て縮んでも、ウィジェットの大きさは変えない（画面の幅が変わった時だけ測り直す）
            val full = remember(maxWidth) { mutableStateOf(maxHeight) }
            if (maxHeight > full.value) full.value = maxHeight
            val cw = maxWidth / COLS; val ch = full.value / ROWS
            cell = with(density) { Size(cw.toPx(), ch.toPx()) }
            if (placed.isEmpty()) Column(Modifier.align(Alignment.Center), horizontalAlignment = Alignment.CenterHorizontally) {
                BasicText("ウィジェットはまだありません", style = BaseText.copy(color = N.hi))
                BasicText("右上の「＋ 追加」から選んでください", style = BaseText.copy(fontSize = 11.sp), modifier = Modifier.padding(top = 4.dp))
            }
            if (edit) Canvas(Modifier.fillMaxSize()) {
                for (i in 0..COLS) for (j in 0..ROWS) {
                    val c = Offset(size.width / COLS * i, size.height / ROWS * j); val r = 3.dp.toPx()
                    drawLine(N.line, c - Offset(r, 0f), c + Offset(r, 0f), 1.dp.toPx()); drawLine(N.line, c - Offset(0f, r), c + Offset(0f, r), 1.dp.toPx())
                }
            }
            for (p in placed) key(p.id) { WidgetCell(s, n.id, p, placed, cell, edit) }
        }
    }
}

/** 編集中の指の動き。resize = 右下の角を引いている */
private data class Grab(val resize: Boolean, val d: Offset)

@Composable
private fun WidgetCell(s: NodeState, nodeId: String, p0: Placed, all: List<Placed>, cell: Size, edit: Boolean) {
    val host = s.act.widgets
    val ver = s.widgetVer
    val info = remember(p0.id, ver) { host.info(p0.id) }
    val spans = remember(info, cell) { info?.takeIf { cell.width > 0 }?.let { Spans(it, cell.width, cell.height) } }
    val density = LocalDensity.current
    var grab by remember { mutableStateOf<Grab?>(null) }
    // 指を離したら収まる場所
    fun target(g: Grab): Placed {
        val dx = (g.d.x / cell.width).roundToInt(); val dy = (g.d.y / cell.height).roundToInt()
        return if (g.resize) p0.copy(
            w = (p0.w + dx).coerceIn(spans?.minW ?: 1, spans?.maxW ?: COLS).coerceAtMost(COLS - p0.x),
            h = (p0.h + dy).coerceIn(spans?.minH ?: 1, spans?.maxH ?: ROWS).coerceAtMost(ROWS - p0.y))
        else p0.copy(x = (p0.x + dx).coerceIn(0, max(0, COLS - p0.w)), y = (p0.y + dy).coerceIn(0, max(0, ROWS - p0.h)))
    }
    val g = grab
    val tgt = g?.let { target(it) }
    val ok = tgt == null || fits(tgt, all)
    val p = p0
    with(density) {
        // 行き先の枠
        if (tgt != null) Box(Modifier.zIndex(2f).offset((tgt.x * cell.width).toDp(), (tgt.y * cell.height).toDp())
            .size((tgt.w * cell.width).toDp(), (tgt.h * cell.height).toDp()).padding(GAP)
            .background((if (ok) N.cyan else N.red).copy(alpha = .22f)).border(1.dp, if (ok) N.ink else N.red), contentAlignment = Alignment.Center) {
            if (g.resize) BasicText("${tgt.w} × ${tgt.h}", style = mono(18f, N.hi, bold = true), modifier = Modifier.background(N.d(.7f)).padding(horizontal = 10.dp, vertical = 4.dp))
        }
        val w = (p.w * cell.width).toDp(); val h = (p.h * cell.height).toDp()
        Box(
            Modifier.zIndex(if (g != null) 1f else 0f)
                .offset { IntOffset((p.x * cell.width + (if (g?.resize == false) g.d.x else 0f)).roundToInt(), (p.y * cell.height + (if (g?.resize == false) g.d.y else 0f)).roundToInt()) }
                .size(w, h).padding(GAP)
        ) {
            Box(Modifier.fillMaxSize().clipToBounds()
                // ウィジェットの上で始めた操作は、縦も横もすべてウィジェットに渡す
                .then(if (info != null && !edit) Modifier.navBlocker(s, nodeId, null) else Modifier)
            ) {
                val iw = (w - GAP * 2).value; val ih = (h - GAP * 2).value
                if (info != null) key(ver) {
                    AndroidView(factory = { ctx -> host.view(p.id) ?: android.view.View(ctx) }, modifier = Modifier.fillMaxSize())
                    LaunchedEffect(iw, ih) { if (iw > 0 && ih > 0) host.resized(p.id, iw, ih) }
                } else Box(Modifier.fillMaxSize().background(N.p(.84f)).border(1.dp, N.line), contentAlignment = Alignment.Center) {
                    BasicText("このウィジェットは使えなくなりました\n「編集」から消せます", style = BaseText.copy(fontSize = 10.sp, textAlign = TextAlign.Center))
                }
            }
            if (edit) EditOverlay(s, nodeId, p, info, spans, onGrab = { grab = it }, onDrop = { gg ->
                val t = target(gg); grab = null
                if (t == p0) return@EditOverlay
                // 指を離した時点の配置で確かめる
                val cur = s.map.userOf(nodeId)?.let { placedOf(it) } ?: return@EditOverlay
                if (fits(t, cur)) { savePlaced(s, nodeId, cur.map { if (it.id == t.id) t else it }); s.haptic("confirm") } else s.haptic("reject")
            })
        }
    }
}

/** 編集モードでウィジェットに重ねる操作部: 本体ドラッグ = 移動 / 右下 = 大きさ / 右上 = 削除 / 左上 = 設定 */
@Composable
private fun EditOverlay(s: NodeState, nodeId: String, p: Placed, info: AppWidgetProviderInfo?, spans: Spans?, onGrab: (Grab?) -> Unit, onDrop: (Grab) -> Unit) {
    val grabbed by rememberUpdatedState(onGrab)
    val dropped by rememberUpdatedState(onDrop)
    fun Modifier.dragger(resize: Boolean) = this.pointerInput(p.id, resize) {
        awaitEachGesture {
            val down = awaitFirstDown()
            down.consume()
            s.haptic()
            var d = Offset.Zero
            val done = try {
                drag(down.id) { c -> d += c.positionChange(); c.consume(); grabbed(Grab(resize, d)) }
            } catch (e: Throwable) { grabbed(null); throw e }
            if (done) dropped(Grab(resize, d)) else grabbed(null)
        }
    }
    Box(Modifier.fillMaxSize().background(N.d(.35f)).border(1.dp, N.ink).dragger(false)) {
        Box(Modifier.align(Alignment.TopEnd).size(34.dp).background(N.red).tap(s) {
            s.haptic()
            val list = s.map.userOf(nodeId)?.let { placedOf(it) } ?: return@tap
            s.act.widgets.delete(p.id)
            savePlaced(s, nodeId, list.filter { it.id != p.id })
            s.log("WIDGET_DEL", info?.loadLabel(s.act.packageManager) ?: "")
        }, contentAlignment = Alignment.Center) { BasicText("×", style = mono(16f, Color.White, bold = true)) }
        if (info != null && remember(p.id) { s.act.widgets.canReconfigure(p.id) }) Box(Modifier.align(Alignment.TopStart).size(34.dp).background(N.mint).border(1.dp, N.ink).tap(s) {
            s.haptic(); if (!s.act.widgets.reconfigure(p.id)) s.toast("設定画面を開けませんでした")
        }, contentAlignment = Alignment.Center) { BasicText("⚙", style = mono(14f, N.hi)) }
        if (spans?.resizable == true) Box(Modifier.align(Alignment.BottomEnd).size(38.dp).background(N.ink).dragger(true), contentAlignment = Alignment.Center) {
            BasicText("◢", style = mono(14f, N.mint).copy(shadow = null))
        }
    }
}

// ---------------------------------------------------------------- 追加（アプリ → ウィジェット）

private fun pickApp(s: NodeState, nodeId: String, cell: Size) {
    if (cell.width <= 0f) return
    val pm = s.act.packageManager
    val groups = s.act.widgets.providers().groupBy { it.provider.packageName }.map { (pkg, list) ->
        (runCatching { pm.getApplicationLabel(pm.getApplicationInfo(pkg, 0)).toString() }.getOrDefault(pkg)) to list
    }.sortedBy { it.first.lowercase() }
    s.openSheet(SheetSpec("ウィジェットを追加", "PICK APP") {
        var q by remember { mutableStateOf("") }
        SheetInput(q, { q = it }, "アプリ名で絞り込み", 30, focus = false)
        for ((label, list) in groups.filter { q.isBlank() || it.first.contains(q, true) }) Act(s, label, "${list.size} 種類") { pickWidget(s, nodeId, cell, label, list) }
        if (groups.isEmpty()) BasicText("ウィジェットのあるアプリが見つかりません", style = BaseText.copy(shadow = null), modifier = Modifier.padding(4.dp))
    })
}

private fun pickWidget(s: NodeState, nodeId: String, cell: Size, app: String, list: List<AppWidgetProviderInfo>) {
    val pm = s.act.packageManager
    s.openSheet(SheetSpec(app, "PICK WIDGET") {
        for (info in list) {
            val sp = remember(info) { Spans(info, cell.width, cell.height) }
            Row(
                Modifier.fillMaxWidth().background(N.p(.84f)).border(1.dp, N.line)
                    .pointerInput(info) { detectTapGestures { s.haptic(); addWidget(s, nodeId, info, sp) } }.padding(10.dp),
                verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(12.dp),
            ) {
                Preview(s, info)
                Column(Modifier.weight(1f)) {
                    BasicText(info.loadLabel(pm), style = BaseText.copy(fontSize = 13.sp, fontWeight = FontWeight.Bold, color = N.hi, shadow = null), maxLines = 2, overflow = TextOverflow.Ellipsis)
                    runCatching { info.loadDescription(s.act)?.toString() }.getOrNull()?.takeIf { it.isNotBlank() }?.let {
                        BasicText(it, style = BaseText.copy(fontSize = 10.sp, shadow = null), maxLines = 2, overflow = TextOverflow.Ellipsis, modifier = Modifier.padding(top = 2.dp))
                    }
                    BasicText("${sp.w} × ${sp.h}" + if (sp.resizable) "（変更できます）" else "（固定）", style = mono(9.5f, N.mint2).copy(shadow = null), modifier = Modifier.padding(top = 4.dp))
                }
            }
        }
        Act(s, "アプリ選択に戻る", "BACK") { pickApp(s, nodeId, cell) }
    })
}

@Composable
private fun Preview(s: NodeState, info: AppWidgetProviderInfo) {
    val img by produceState<ImageBitmap?>(null, info) {
        value = withContext(Dispatchers.IO) {
            runCatching {
                val dpi = s.act.resources.displayMetrics.densityDpi
                val d = info.loadPreviewImage(s.act, dpi) ?: info.loadIcon(s.act, dpi) ?: return@runCatching null
                val k = min(1f, 400f / max(1, max(d.intrinsicWidth, d.intrinsicHeight)))
                val w = max(1, (d.intrinsicWidth * k).toInt()); val h = max(1, (d.intrinsicHeight * k).toInt())
                val b = android.graphics.Bitmap.createBitmap(w, h, android.graphics.Bitmap.Config.ARGB_8888)
                d.setBounds(0, 0, w, h); d.draw(android.graphics.Canvas(b)); b.asImageBitmap()
            }.getOrNull()
        }
    }
    Box(Modifier.size(96.dp, 72.dp), contentAlignment = Alignment.Center) { img?.let { Image(it, null, Modifier.fillMaxSize(), contentScale = ContentScale.Fit) } ?: Spacer(Modifier.height(1.dp)) }
}

private fun addWidget(s: NodeState, nodeId: String, info: AppWidgetProviderInfo, sp: Spans) {
    fun spot(): Placed? {
        val cur = s.map.userOf(nodeId)?.let { placedOf(it) } ?: return null
        // 入らなければ、縮められる範囲で縮めて探す
        for (h in sp.h downTo sp.minH) for (w in sp.w downTo sp.minW) findSpot(w, h, cur)?.let { return it }
        return null
    }
    if (spot() == null) { s.toast("空きがありません。ほかのウィジェットを小さくするか、ノードを増やしてください"); return }
    s.closeSheet()
    s.act.widgets.add(info) { id ->
        if (id == null) { s.toast("ウィジェットは追加されませんでした"); return@add }
        val at = spot()
        if (at == null) { s.act.widgets.delete(id); return@add }
        savePlaced(s, nodeId, placedOf(s.map.userOf(nodeId)!!) + at.copy(id = id))
        s.log("WIDGET_ADD", info.loadLabel(s.act.packageManager))
    }
}
