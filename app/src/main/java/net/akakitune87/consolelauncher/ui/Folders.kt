package net.akakitune87.consolelauncher.ui

import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.CubicBezierEasing
import androidx.compose.animation.core.tween
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.gestures.awaitEachGesture
import androidx.compose.foundation.gestures.awaitFirstDown
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.gestures.drag
import androidx.compose.foundation.gestures.waitForUpOrCancellation
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.text.BasicText
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.runtime.mutableStateListOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.PathEffect
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.drawscope.rotate
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.input.pointer.positionChange
import androidx.compose.ui.layout.LayoutCoordinates
import androidx.compose.ui.layout.onGloballyPositioned
import androidx.compose.ui.layout.positionInParent
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import kotlin.math.PI
import kotlin.math.cos
import kotlin.math.min
import kotlin.math.sin

private val EasePop = CubicBezierEasing(.2f, .9f, .2f, 1f)
private val pad2 = { n: Int -> n.toString().padStart(2, '0') }

/** セクション見出し（.sec-h） */
@Composable
fun SecHead(en: String, jp: String, modifier: Modifier = Modifier, top: androidx.compose.ui.unit.Dp = 14.dp) {
    Row(modifier.fillMaxWidth().padding(top = top, bottom = 6.dp), verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(6.dp)) {
        BasicText(en, style = cond(14f, N.ink, FontWeight.ExtraBold, italic = true, spacing = .14f))
        BasicText(jp, style = mono(9f, N.muted, spacing = .05f))
        Box(Modifier.weight(1f).size(1.dp).background(N.line))
    }
}

/** アイコン＋名前のボタン（.ico-btn）。タップで起動、長押しでメニュー */
@Composable
fun IcoBtn(s: NodeState, a: App, modifier: Modifier = Modifier, icon: Float = 46f, label: Float = 9.5f, ring: Boolean = false) {
    Column(
        modifier.width(62.dp).tap(s, onLong = { s.appSheet(a) }) { s.launch(a) },
        horizontalAlignment = Alignment.CenterHorizontally,
        verticalArrangement = Arrangement.spacedBy(4.dp),
    ) {
        Box(if (ring) Modifier.glow(N.c(.35f), 12f).border(1.dp, N.i(.35f), androidx.compose.foundation.shape.RoundedCornerShape(12.dp)) else Modifier) {
            AppIcon(s, a, icon)
        }
        BasicText(a.label, style = BaseText.copy(fontSize = label.sp, fontWeight = FontWeight.Medium, color = if (ring) N.ink else N.ink),
            maxLines = 1, overflow = TextOverflow.Ellipsis)
    }
}

// ---------------------------------------------------------------- [+1,0] フォルダ一覧: 浮遊するバブル

@Composable
fun FoldersPage(s: NodeState) {
    val list = s.foldersList
    LazyColumn(state = list, modifier = Modifier.fillMaxSize().navScroller(s, "folders", list).scrollMask()) {
        item(key = "head") { PageHead("NODE://STACK", "フォルダ", "TAP → ZOOM IN · HOLD → EDIT / REORDER", count = s.folders.size.toString(), align = "center") }
        // 2 列。右の列は 42% 下げて互い違いに（.bubble:nth-child(even)）
        val cells = s.folders.map { it as Any? } + listOf(null) // 最後は ＋NEW
        val rows = cells.chunked(2)
        items(rows.size, key = { "row$it" }) { r ->
            BoxWithConstraints(Modifier.fillMaxWidth().padding(horizontal = 8.dp)) {
                val w = (maxWidth - 16.dp) / 2
                Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(16.dp)) {
                    rows[r].forEachIndexed { c, cell ->
                        val idx = r * 2 + c
                        Box(Modifier.width(w).padding(top = 3.dp, bottom = 3.dp).offset(y = if (c == 1) w * .42f else 0.dp)) {
                            if (cell is Prefs.Folder) Bubble(s, cell, idx) else NewBubble(s)
                        }
                    }
                }
            }
        }
        item(key = "tail") { Box(Modifier.size(1.dp, 24.dp + 120.dp)) } // 右列のずらし分と下の余白
    }
}

@Composable
private fun Bubble(s: NodeState, f: Prefs.Folder, i: Int) {
    val apps = f.apps.mapNotNull { s.byKey[it] }
    var down by remember { mutableStateOf(false) }
    val at = remember { arrayOfNulls<LayoutCoordinates>(1) }
    Box(
        Modifier.fillMaxWidth().aspectRatio(1f)
            .onGloballyPositioned { at[0] = it }
            .pointerInput(f.id) {
            detectTapGestures(
                onPress = { down = true; tryAwaitRelease(); down = false },
                onLongPress = { s.haptic("long"); s.folderSheet(f) },
                onTap = {
                    s.haptic()
                    // 拡大して入る（戻る時はここへ縮む）中心 = タップした時のフォルダの位置
                    at[0]?.takeIf { it.isAttached }?.let { c -> s.nav.tileCenter[f.id] = c.localToRoot(Offset(c.size.width / 2f, c.size.height / 2f)) }
                    s.nav.folderId = f.id; s.nav.go("folder")
                },
            )
        },
        contentAlignment = Alignment.Center,
    ) {
        // svg viewBox -50..50: b-ring r46 / b-dash r41 / b-arc r49（14s で回る）
        Canvas(Modifier.fillMaxSize()) {
            val k = size.width / 100f
            drawCircle(if (down) N.c(.25f) else N.p(.72f), 46 * k)
            drawCircle(N.i(.55f), 46 * k, style = Stroke(1 * k))
            drawCircle(N.i(.35f), 41 * k, style = Stroke(2 * k, pathEffect = PathEffect.dashPathEffect(floatArrayOf(1 * k, 4 * k))))
        }
        Canvas(Modifier.fillMaxSize().graphicsLayer()) {
            val k = size.width / 100f
            val u = (2 * PI * 49 * k).toFloat() / 100f
            val off = ((i * 23) % 100) * u
            rotate(s.time / 14f * 360f) {
                drawCircle(N.ink, 49 * k, style = Stroke(2.5f * k, pathEffect = PathEffect.dashPathEffect(floatArrayOf(18 * u, 82 * u), off)))
            }
        }
        Column(horizontalAlignment = Alignment.CenterHorizontally, verticalArrangement = Arrangement.spacedBy(3.dp)) {
            BasicText(pad2(i + 1), style = big(12f, N.muted))
            BasicText(f.name, style = cond(16f, N.hi, spacing = .06f).copy(textAlign = TextAlign.Center), maxLines = 1, overflow = TextOverflow.Ellipsis,
                modifier = Modifier.fillMaxWidth(.76f))
            Row(horizontalArrangement = Arrangement.spacedBy(3.dp)) { apps.take(4).forEach { AppIcon(s, it, 20f, radius = 6f) } }
            BasicText("${apps.size} APPS", style = mono(8.5f, N.muted))
        }
    }
}

@Composable
private fun NewBubble(s: NodeState) {
    Box(Modifier.fillMaxWidth().aspectRatio(1f).tap(s) { s.newFolder() }, contentAlignment = Alignment.Center) {
        Canvas(Modifier.fillMaxSize()) {
            val k = size.width / 100f
            drawCircle(N.i(.55f), 46 * k, style = Stroke(1 * k, pathEffect = PathEffect.dashPathEffect(floatArrayOf(4 * k, 4 * k))))
        }
        Column(horizontalAlignment = Alignment.CenterHorizontally, verticalArrangement = Arrangement.spacedBy(3.dp)) {
            BasicText("＋ NEW", style = cond(16f, N.hi, spacing = .06f))
            BasicText("新しいフォルダ", style = mono(8.5f, N.muted))
        }
    }
}

// ---------------------------------------------------------------- [+2,0] フォルダの中身: 軌道上にアプリ

@Composable
fun FolderPage(s: NodeState) {
    val f = s.nav.curFolder() ?: return
    val apps = f.apps.mapNotNull { s.byKey[it] }
    val inOrbit = apps.take(16)
    val rest = apps.drop(16)
    val list = rememberLazyListState()
    // 大きな軌道の円の外の何もない所をタップ → フォルダ一覧へ戻る（円の中の空き部分は何もしない）
    val orbitAt = remember { arrayOfNulls<LayoutCoordinates>(1) }
    val listAt = remember { arrayOfNulls<LayoutCoordinates>(1) }
    val outside = { p: Offset ->
        val o = orbitAt[0]?.takeIf { it.isAttached }
        val l = listAt[0]?.takeIf { it.isAttached }
        if (o == null || l == null) true
        else {
            val w = o.size.width.toFloat()
            val c = o.localToRoot(Offset(w / 2, o.size.height / 2f))
            // 外周のアイコンまで含めた半径
            val r = maxOf(w / 2, w * .43f + 34 * s.act.resources.displayMetrics.density)
            (l.localToRoot(p) - c).getDistance() > r
        }
    }
    LazyColumn(state = list, modifier = Modifier.fillMaxSize().navScroller(s, "folder", list).scrollMask()
        .onGloballyPositioned { listAt[0] = it }
        .pointerInput(f.id) {
            // 指を動かした（スワイプ・スクロール）・長押しした時は戻らない
            awaitEachGesture {
                val down = awaitFirstDown(requireUnconsumed = false)
                val up = waitForUpOrCancellation() ?: return@awaitEachGesture
                val moved = (up.position - down.position).getDistance() > viewConfiguration.touchSlop
                val long = up.uptimeMillis - down.uptimeMillis > viewConfiguration.longPressTimeoutMillis
                if (!moved && !long && s.nav.from == null && outside(down.position)) { up.consume(); s.haptic(); s.nav.go("folders") }
            }
        }) {
        item(key = "head") {
            PageHead("NODE://STACK/" + pad2(s.folders.indexOfFirst { it.id == f.id } + 1), f.name, "${apps.size} APPS · HOLD CENTER → EDIT · TAP OUTSIDE → BACK", align = "center")
        }
        item(key = "orbit") {
            BoxWithConstraints(Modifier.fillMaxWidth(), contentAlignment = Alignment.TopCenter) {
                val w = min(maxWidth.value, 380f)
                Box(Modifier.size(w.dp).onGloballyPositioned { orbitAt[0] = it }) {
                    // .o-ring r1（54% 破線）/ r2（86%、上辺だけ光る弧が 9s で回る）
                    Canvas(Modifier.fillMaxSize()) {
                        drawCircle(N.i(.3f), size.width * .27f, style = Stroke(1.dp.toPx(), pathEffect = PathEffect.dashPathEffect(floatArrayOf(3.dp.toPx(), 3.dp.toPx()))))
                        drawCircle(N.i(.3f), size.width * .43f, style = Stroke(1.dp.toPx()))
                    }
                    Canvas(Modifier.fillMaxSize().graphicsLayer()) {
                        val r = size.width * .43f
                        rotate(s.time / 9f * 360f) {
                            drawArc(N.ink, -135f, 90f, false, topLeft = center - Offset(r, r), size = androidx.compose.ui.geometry.Size(r * 2, r * 2), style = Stroke(2.dp.toPx()))
                        }
                    }
                    // 中央: 長押しでフォルダの編集
                    Box(
                        Modifier.align(Alignment.Center).fillMaxWidth(.3f).aspectRatio(1f)
                            .glow(N.c(.35f), 24f)
                            .clip(CircleShape)
                            .background(Brush.radialGradient(0f to N.c(.35f), .7f to N.p(.85f)))
                            .border(1.dp, N.line, CircleShape)
                            .tap(s, onLong = { s.folderSheet(f) }),
                        contentAlignment = Alignment.Center,
                    ) {
                        Column(horizontalAlignment = Alignment.CenterHorizontally) {
                            BasicText(f.name, style = cond(15f, N.hi).copy(textAlign = TextAlign.Center), maxLines = 1, overflow = TextOverflow.Ellipsis, modifier = Modifier.fillMaxWidth(.88f))
                            BasicText("${apps.size} APPS", style = mono(8f, N.muted))
                        }
                    }
                    // 軌道: 内 6 個（半径 27%）・外 10 個（43%）。入ってくる時にポップ（popIn .45s、220ms + 40ms ずつ遅らせる）
                    var idx = 0
                    for ((ri, cnt) in listOf(6, 10).withIndex()) {
                        val items = inOrbit.drop(idx).take(cnt)
                        val rad = if (ri == 0) .27f else .43f
                        items.forEachIndexed { j, a ->
                            val ang = j.toFloat() / items.size * 2 * PI.toFloat() - PI.toFloat() / 2 + ri * .3f
                            val delay = 220 + (idx + j) * 40
                            key(a.key) {
                                val pop = remember { Animatable(0f) }
                                LaunchedEffect(Unit) { pop.animateTo(1f, tween(450, delay, EasePop)) }
                                IcoBtn(s, a, icon = 42f, label = 9f, ring = true, modifier = Modifier
                                    .offset(x = (w * (.5f + cos(ang) * rad)).dp - 31.dp, y = (w * (.5f + sin(ang) * rad)).dp - 34.dp)
                                    .graphicsLayer { val v = pop.value; alpha = v.coerceIn(0f, 1f); scaleX = .3f + .7f * v; scaleY = .3f + .7f * v })
                            }
                        }
                        idx += items.size
                    }
                }
            }
        }
        if (rest.isNotEmpty()) {
            item(key = "more") { SecHead("MORE", "その他") }
            items((rest.size + 3) / 4, key = { "g$it" }) { r ->
                Row(
                    Modifier.fillMaxWidth()
                        // 一覧の行の空き部分のタップでは戻らない
                        .pointerInput(Unit) { detectTapGestures { } }
                        .background(N.p(.84f))
                        .drawBehind {
                            // border: 1px line（上辺なし）
                            val w = 1.dp.toPx()
                            drawLine(N.line, Offset(w / 2, 0f), Offset(w / 2, size.height), w)
                            drawLine(N.line, Offset(size.width - w / 2, 0f), Offset(size.width - w / 2, size.height), w)
                            if (r == (rest.size + 3) / 4 - 1) drawLine(N.line, Offset(0f, size.height - w / 2), Offset(size.width, size.height - w / 2), w)
                        }
                        .padding(horizontal = 8.dp, vertical = 6.dp),
                ) {
                    for (c in 0 until 4) {
                        Box(Modifier.weight(1f), contentAlignment = Alignment.Center) {
                            rest.getOrNull(r * 4 + c)?.let { IcoBtn(s, it) }
                        }
                    }
                }
            }
        }
        if (apps.isEmpty()) item(key = "empty") {
            BasicText("空のフォルダ — ↓ APPS でアプリを長押し →「フォルダに追加」", style = BaseText.copy(fontSize = 10.sp, color = N.muted, textAlign = TextAlign.Center),
                modifier = Modifier.fillMaxWidth().padding(10.dp))
        }
        item(key = "tail") { Box(Modifier.size(1.dp, 18.dp)) }
    }
}

// ---------------------------------------------------------------- 並べ替えシート（≡ をドラッグ）

/** 縦リストをドラッグで並べ替えるシート（app.js reorderSheet）。並びが変わるたびに onChange(keys) */
fun NodeState.reorderSheet(title: String, sub: String, items: List<Pair<String, String>>, onChange: (List<String>) -> Unit) {
    val labels = items.toMap()
    openSheet(SheetSpec(title, sub) {
        val keys = remember { mutableStateListOf<String>().apply { addAll(items.map { it.first }) } }
        val ys = remember { HashMap<String, Float>() }
        var dragKey by remember { mutableStateOf<String?>(null) }
        var dragDy by remember { mutableStateOf(0f) }
        Column(verticalArrangement = Arrangement.spacedBy(4.dp)) {
            keys.forEachIndexed { i, k ->
                key(k) {
                    val dragging = dragKey == k
                    Row(
                        Modifier.fillMaxWidth()
                            .onGloballyPositioned { ys[k] = it.positionInParent().y }
                            .graphicsLayer { if (dragging) translationY = dragDy }
                            .then(if (dragging) Modifier.glow(N.c(.55f), 14f) else Modifier)
                            .background(if (dragging) N.p(.95f) else N.p(.84f))
                            .border(1.dp, if (dragging) N.ink else N.line)
                            .padding(start = 10.dp),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(10.dp),
                    ) {
                        BasicText(pad2(i + 1), style = mono(10f, N.muted).copy(shadow = null), modifier = Modifier.width(18.dp))
                        Box(Modifier.padding(horizontal = 9.dp).size(10.dp).graphicsLayer { rotationZ = 45f }.border(2.dp, N.ink))
                        BasicText(labels[k] ?: k, style = BaseText.copy(fontSize = 13.sp, fontWeight = FontWeight.Bold, color = N.hi, shadow = null),
                            maxLines = 1, overflow = TextOverflow.Ellipsis, modifier = Modifier.weight(1f).padding(vertical = 8.dp))
                        // つまみ（行の他の部分は通常スクロール）
                        Box(
                            Modifier.padding(end = 4.dp).pointerInput(k) {
                                awaitEachGesture {
                                    val down = awaitFirstDown()
                                    dragKey = k; dragDy = 0f; haptic()
                                    var dy = 0f
                                    drag(down.id) { ch ->
                                        dy += ch.positionChange().y; ch.consume()
                                        val cur = keys.indexOf(k)
                                        val me = ys[k] ?: 0f
                                        val next = keys.getOrNull(cur + 1)?.let { ys[it] }
                                        val prev = keys.getOrNull(cur - 1)?.let { ys[it] }
                                        if (next != null && dy > (next - me) / 2) {
                                            val other = keys[cur + 1]
                                            keys.add(cur + 1, keys.removeAt(cur)); dy -= next - me; haptic()
                                            ys[k] = next; ys[other] = me
                                        } else if (prev != null && dy < -(me - prev) / 2) {
                                            val other = keys[cur - 1]
                                            keys.add(cur - 1, keys.removeAt(cur)); dy += me - prev; haptic()
                                            ys[k] = prev; ys[other] = me
                                        }
                                        dragDy = dy
                                    }
                                    dragKey = null; dragDy = 0f
                                    onChange(keys.toList())
                                }
                            }.padding(start = 18.dp, end = 6.dp, top = 4.dp, bottom = 4.dp)
                        ) { BasicText("≡", style = BaseText.copy(fontSize = 20.sp, color = N.ink, shadow = null)) }
                    }
                }
            }
        }
        Act(this@reorderSheet, "完了", "DONE") { closeSheet() }
    })
}
