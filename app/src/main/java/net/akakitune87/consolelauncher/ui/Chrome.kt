package net.akakitune87.consolelauncher.ui

import android.os.SystemClock
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.core.tween
import androidx.compose.animation.expandVertically
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.shrinkVertically
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.BasicText
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.produceState
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.graphics.Outline
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.Shape
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.drawscope.drawIntoCanvas
import androidx.compose.ui.graphics.nativeCanvas
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.graphics.toArgb
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.input.pointer.positionChange
import androidx.compose.foundation.gestures.awaitEachGesture
import androidx.compose.foundation.gestures.awaitFirstDown
import androidx.compose.foundation.gestures.drag
import androidx.compose.ui.layout.onGloballyPositioned
import androidx.compose.ui.layout.positionInParent
import androidx.compose.animation.core.animateFloat
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Density
import androidx.compose.ui.unit.LayoutDirection
import androidx.compose.ui.unit.dp
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

// ---------------------------------------------------------------- 共通

/** タップ / 長押し（波紋なし。長押しは 430ms 相当の既定値＋触覚） */
fun Modifier.tap(s: NodeState, onLong: (() -> Unit)? = null, onTap: (() -> Unit)? = null) = this.pointerInput(onTap, onLong) {
    detectTapGestures(
        onTap = onTap?.let { f -> { _ -> f() } },
        onLongPress = onLong?.let { f -> { _ -> s.haptic("long"); f() } },
    )
}

/** CSS の box-shadow 0 0 R color 相当（形の外側にぼかした発光） */
fun Modifier.glow(color: Color, radius: Float, enabled: Boolean = true) = if (!enabled) this else this.drawBehind {
    drawIntoCanvas { c ->
        val p = androidx.compose.ui.graphics.Paint().asFrameworkPaint().apply {
            this.color = android.graphics.Color.TRANSPARENT
            setShadowLayer(radius * density, 0f, 0f, color.toArgb())
        }
        c.nativeCanvas.drawRect(0f, 0f, size.width, size.height, p)
    }
}

/** 角を斜めに落とした形（clip-path: polygon(14px 0, 100% 0, 100% calc(100%-14px), calc(100%-14px) 100%, 0 100%, 0 14px)） */
class Chamfer(private val cut: Float) : Shape {
    override fun createOutline(size: Size, layoutDirection: LayoutDirection, density: Density): Outline {
        val k = cut * density.density
        return Outline.Generic(Path().apply {
            moveTo(k, 0f); lineTo(size.width, 0f); lineTo(size.width, size.height - k)
            lineTo(size.width - k, size.height); lineTo(0f, size.height); lineTo(0f, k); close()
        })
    }
}

/** アプリアイコン（IO スレッドで読み込み、キャッシュ） */
@Composable
fun AppIcon(s: NodeState, a: App, size: Float, modifier: Modifier = Modifier, radius: Float = 12f, bg: Color = N.i(.08f)) {
    val img by produceState<ImageBitmap?>(s.iconCached(a)?.asImageBitmap(), a.key) {
        if (value == null) value = withContext(Dispatchers.IO) { s.loadIcon(a) }?.asImageBitmap()
    }
    Box(modifier.size(size.dp).clip(RoundedCornerShape(radius.dp)).background(bg)) {
        img?.let { Image(it, null, Modifier.size(size.dp)) }
    }
}

// ---------------------------------------------------------------- アドレスバー

/**
 * node://path（遷移時に共通部分まで消してから新しいパスを 16ms/文字で打つ。打っている間だけキャレット）。
 * タップ → 概要
 */
@Composable
fun AddressBar(s: NodeState) {
    val nav = s.nav
    val node = (s.map.all[nav.current] ?: s.map.all["overview"]!!)
    val target = nav.pathOf(nav.current)
    var shown by remember { mutableStateOf(target) }
    var typing by remember { mutableStateOf(false) }
    LaunchedEffect(target) {
        if (shown == target) return@LaunchedEffect
        typing = true
        var common = 0
        while (common < shown.length && common < target.length && shown[common] == target[common]) common++
        while (shown.length > common) { shown = shown.dropLast(1); delay(16) }
        while (shown.length < target.length) { shown = target.take(shown.length + 1); delay(16) }
        typing = false
    }
    val sgn = { v: Int -> (if (v >= 0) "+" else "-") + kotlin.math.abs(v) }
    Row(
        Modifier.fillMaxWidth().padding(vertical = 2.dp).height(24.dp)
            .glow(N.c(.55f), 14f, typing)
            .background(N.p(.55f))
            .border(1.dp, N.line)
            .drawBehind { drawRect(N.ink, size = Size(3.dp.toPx(), size.height)) }
            .tap(s) { s.haptic(); nav.home() }
            .padding(start = 11.dp, end = 8.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        BasicText("node://", style = mono(11f, N.muted).copy(shadow = null))
        BasicText(shown, style = mono(11f, if (typing) N.cyan else N.hi, bold = true).copy(shadow = null), maxLines = 1, overflow = TextOverflow.Ellipsis)
        if (typing) Box(Modifier.padding(start = 2.dp).size(7.dp, 13.dp).background(N.ink))
        Spacer(Modifier.weight(1f))
        // 中の階層（フォルダの中身）は親の座標 ›フォルダ番号
        val depth = if (node.id == "folder") "›" + (s.folders.indexOfFirst { it.id == nav.folderId } + 1).toString().padStart(2, '0') else if (node.id == "map") "›MAP" else ""
        BasicText("[${sgn(node.x)},${sgn(-node.y)}]$depth", style = mono(9f, N.muted).copy(shadow = null), modifier = Modifier.padding(start = 8.dp))
    }
}

// ---------------------------------------------------------------- フッター（ティッカー＋ドック）

@Composable
fun Footer(s: NodeState) {
    Column(Modifier.fillMaxWidth().padding(top = 4.dp, bottom = 14.dp)) {
        // ティッカー: 最新のイベントと直前 3 件
        Row(
            Modifier.fillMaxWidth().height(18.dp).drawBehind {
                drawLine(N.line, Offset.Zero, Offset(size.width, 0f), 1.dp.toPx())
            }.padding(top = 3.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Canvas(Modifier.size(60.dp, 8.dp)) {
                // repeating-linear-gradient(90deg, ink 0 2px, transparent 2px 4px, ink 4px 5px, transparent 5px 8px)
                val u = 1.dp.toPx()
                var x = 0f
                while (x < size.width) {
                    drawRect(N.ink, Offset(x, 0f), Size(2 * u, size.height))
                    drawRect(N.ink, Offset(x + 4 * u, 0f), Size(u, size.height))
                    x += 8 * u
                }
            }
            val ev = s.events
            val txt = if (ev.isEmpty()) "" else ev[0] + "   " + ev.drop(1).take(3).joinToString("  ") { it.split(' ').take(2).joinToString(" ") }
            BasicText(txt, style = mono(9f).copy(shadow = null), maxLines = 1, overflow = TextOverflow.Ellipsis, modifier = Modifier.padding(start = 8.dp))
        }
        // ドックは概要画面だけ
        AnimatedVisibility(
            visible = s.nav.current == "overview",
            enter = expandVertically(tween(320)) + fadeIn(tween(200)),
            exit = shrinkVertically(tween(320)) + fadeOut(tween(200)),
        ) { Dock(s) }
    }
}

@Composable
private fun Dock(s: NodeState) {
    val shape = remember { Chamfer(14f) }
    val apps = s.dock.mapNotNull { s.byKey[it] }
    val edit = s.dockEdit
    // 編集中: ゆらゆら（wobble ±3deg, .3s alternate）
    val wob = if (edit) {
        val t = androidx.compose.animation.core.rememberInfiniteTransition(label = "wobble")
        t.animateFloat(-3f, 3f, androidx.compose.animation.core.infiniteRepeatable(tween(300), androidx.compose.animation.core.RepeatMode.Reverse), label = "w")
    } else null
    var dragKey by remember { mutableStateOf<String?>(null) }
    var dragDx by remember { mutableStateOf(0f) }
    /** 各アイコンの x 位置（並べ替えで隣と入れ替える距離） */
    val xs = remember { HashMap<String, Float>() }
    // ---- 左右スワイプで切り替える 3 枚のパネル: [-1 最近使った] [0 ドック] [+1 最近入れた]
    // pos = パネル位置（px）。ドラッグ中は指に付いて動き、離すと一番近いパネルへ寄る
    val pos = remember { androidx.compose.animation.core.Animatable(0f) }
    var width by remember { mutableStateOf(1f) }
    val scope = androidx.compose.runtime.rememberCoroutineScope()
    LaunchedEffect(s.dockPanel, width) {
        val target = s.dockPanel * width
        if (pos.value != target) pos.animateTo(target, tween(300, easing = androidx.compose.animation.core.CubicBezierEasing(.22f, .8f, .24f, 1f)))
    }
    Box(
        Modifier.padding(top = 6.dp).fillMaxWidth()
            .glow(N.c(.5f), 18f, edit)
            .clip(shape).background(N.d(.86f))
            .drawBehind { drawOutlineStroke(this, shape, if (edit) N.ink else N.i(.3f)) }
            // ドックの上で始まったスワイプはノード移動にしない（パネル切替・並べ替えに使う）
            .navBlocker(s, "*", null, horizontalOnly = !edit)
            .onGloballyPositioned { width = it.size.width.toFloat().coerceAtLeast(1f) }
            .then(if (edit) Modifier else Modifier.pointerInput(Unit) {
                awaitEachGesture {
                    val down = awaitFirstDown(requireUnconsumed = false, pass = androidx.compose.ui.input.pointer.PointerEventPass.Initial)
                    val start = down.position; val t0 = down.uptimeMillis
                    val base = s.dockPanel * width
                    var mode = 0
                    var last = start
                    while (true) {
                        val ev = awaitPointerEvent(androidx.compose.ui.input.pointer.PointerEventPass.Initial)
                        val ch = ev.changes.firstOrNull { it.id == down.id } ?: break
                        last = ch.position
                        val d = ch.position - start
                        if (mode == 0 && d.getDistance() > viewConfiguration.touchSlop) mode = if (kotlin.math.abs(d.x) > kotlin.math.abs(d.y)) 1 else -1
                        if (mode == 1) {
                            ch.consume()
                            // 端のパネルより先へはゴムのように少しだけ
                            var dx = d.x
                            if ((s.dockPanel == -1 && dx > 0) || (s.dockPanel == 1 && dx < 0)) dx *= .3f
                            scope.launch { pos.snapTo(base - dx) }
                        }
                        if (!ch.pressed) break
                    }
                    if (mode != 1) return@awaitEachGesture
                    val dx = last.x - start.x
                    val dist = kotlin.math.abs(dx) / density
                    val fling = dist > 30 && dist / maxOf(SystemClock.uptimeMillis() - t0, 1) > .5f
                    val next = if (dist > 60 || fling) (s.dockPanel - kotlin.math.sign(dx).toInt()).coerceIn(-1, 1) else s.dockPanel
                    if (next != s.dockPanel) { s.dockPanel = next; s.haptic(); s.log("DOCK", when (next) { -1 -> "RECENT"; 1 -> "NEW"; else -> "MAIN" }) }
                    else scope.launch { pos.animateTo(next * width, tween(250)) }
                }
            }),
    ) {
        // 左: 最近使った（起動履歴）/ 右: 最近入れた（インストール日時の新しい順、ショートカットは除く）
        val recentApps = s.recent.mapNotNull { s.byKey[it] }.take(5)
        val newApps = remember(s.apps) { s.apps.filter { !it.shortcut }.sortedByDescending { it.installed }.take(5) }
        DockPanel(s, Modifier.graphicsLayer { translationX = -width - pos.value }, "RECENT", "最近使った", recentApps)
        DockPanel(s, Modifier.graphicsLayer { translationX = width - pos.value }, "NEW", "最近入れた", newApps)
        // ページ位置の目印（3 つの点）
        Row(Modifier.align(Alignment.BottomCenter).padding(bottom = 2.dp), horizontalArrangement = Arrangement.spacedBy(4.dp)) {
            for (i in -1..1) Box(Modifier.size(4.dp).background(if (i == s.dockPanel) N.ink else N.i(.25f)))
        }
    Row(
        Modifier.fillMaxWidth().graphicsLayer { translationX = -pos.value }
            .padding(horizontal = 10.dp, vertical = 8.dp),
        horizontalArrangement = Arrangement.SpaceAround,
        verticalAlignment = Alignment.CenterVertically,
    ) {
        if (apps.isEmpty()) BasicText("長押し → 「ドックに追加」", style = mono(10f, N.mint2).copy(shadow = null), modifier = Modifier.padding(vertical = 14.dp).graphicsLayer { alpha = .7f })
        for ((i, a) in apps.withIndex()) androidx.compose.runtime.key(a.key) {
            val dragging = dragKey == a.key
            Column(
                Modifier.width(54.dp)
                    .graphicsLayer {
                        if (dragging) { translationX = dragDx; scaleX = 1.15f; scaleY = 1.15f }
                        else if (wob != null) rotationZ = if (i % 2 == 0) wob.value else -wob.value
                    }
                    .then(
                        if (edit) Modifier.pointerInput(a.key, apps.size) {
                            // ドラッグで並べ替え: 隣の枠の半分を越えたら入れ替える（SpaceAround なので枠幅 = 行幅 / 個数）
                            awaitEachGesture {
                                val down = awaitFirstDown()
                                dragKey = a.key; dragDx = 0f; s.haptic()
                                var dx = 0f
                                drag(down.id) { ch ->
                                    dx += ch.positionChange().x; ch.consume()
                                    val cur = s.dock.indexOf(a.key)
                                    val me = xs[a.key] ?: 0f
                                    val next = s.dock.getOrNull(cur + 1)?.let { xs[it] }
                                    val prev = s.dock.getOrNull(cur - 1)?.let { xs[it] }
                                    if (next != null && dx > (next - me) / 2) {
                                        val slot = next - me
                                        s.dock = s.dock.toMutableList().apply { add(cur + 1, removeAt(cur)) }; dx -= slot; s.haptic()
                                        xs[a.key] = next; xs[s.dock[cur]] = me
                                    } else if (prev != null && dx < -(me - prev) / 2) {
                                        val slot = me - prev
                                        s.dock = s.dock.toMutableList().apply { add(cur - 1, removeAt(cur)) }; dx += slot; s.haptic()
                                        xs[a.key] = prev; xs[s.dock[cur]] = me
                                    }
                                    dragDx = dx
                                }
                                dragKey = null; dragDx = 0f
                                s.saveDock()
                            }
                        } else Modifier.tap(s, onLong = { s.appSheet(a) }) { s.launch(a) }
                    )
                    .onGloballyPositioned { xs[a.key] = it.positionInParent().x },
                horizontalAlignment = Alignment.CenterHorizontally,
                verticalArrangement = Arrangement.spacedBy(4.dp),
            ) {
                AppIcon(s, a, 42f)
                BasicText(a.label, style = BaseText.copy(fontSize = androidx.compose.ui.unit.TextUnit(8.5f, androidx.compose.ui.unit.TextUnitType.Sp), color = N.mint2, shadow = null), maxLines = 1, overflow = TextOverflow.Ellipsis)
            }
        }
        if (edit) {
            Box(Modifier.background(N.ink).tap(s) { s.dockEdit = false }.padding(8.dp)) {
                BasicText("DONE", style = mono(10f, N.paper, bold = true).copy(shadow = null))
            }
        }
    }
    }
}

/** ドックの左右のパネル（最近使った / 最近入れた）。タップで起動、長押しでいつものメニュー */
@Composable
private fun DockPanel(s: NodeState, m: Modifier, en: String, jp: String, apps: List<App>) {
    Row(
        m.fillMaxWidth().padding(start = 4.dp, end = 10.dp, top = 8.dp, bottom = 8.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        // 縦書きの見出し
        Column(Modifier.verticalText(-90f), horizontalAlignment = Alignment.CenterHorizontally) {
            BasicText(en, style = cond(9f, N.ink, spacing = .2f).copy(shadow = null))
            BasicText(jp, style = BaseText.copy(fontSize = androidx.compose.ui.unit.TextUnit(7f, androidx.compose.ui.unit.TextUnitType.Sp), color = N.muted, shadow = null))
        }
        Row(Modifier.weight(1f), horizontalArrangement = Arrangement.SpaceAround, verticalAlignment = Alignment.CenterVertically) {
            if (apps.isEmpty()) BasicText("まだありません", style = mono(10f, N.mint2).copy(shadow = null), modifier = Modifier.padding(vertical = 14.dp).graphicsLayer { alpha = .7f })
            for (a in apps) androidx.compose.runtime.key(a.key) {
                Column(
                    Modifier.width(54.dp).tap(s, onLong = { s.appSheet(a) }) { s.launch(a) },
                    horizontalAlignment = Alignment.CenterHorizontally,
                    verticalArrangement = Arrangement.spacedBy(4.dp),
                ) {
                    AppIcon(s, a, 42f)
                    BasicText(a.label, style = BaseText.copy(fontSize = androidx.compose.ui.unit.TextUnit(8.5f, androidx.compose.ui.unit.TextUnitType.Sp), color = N.mint2, shadow = null), maxLines = 1, overflow = TextOverflow.Ellipsis)
                }
            }
        }
    }
}


/** --edge: inset 0 0 0 1px rgba(159,211,255,.3)（矩形の内側線。clip-path で斜めの角は線が切れる＝ CSS と同じ） */
@Suppress("UNUSED_PARAMETER")
private fun drawOutlineStroke(scope: androidx.compose.ui.graphics.drawscope.DrawScope, shape: Shape, color: Color) = with(scope) {
    val w = 1.dp.toPx()
    drawRect(color, topLeft = Offset(w / 2, w / 2), size = Size(size.width - w, size.height - w), style = Stroke(w))
}

// ---------------------------------------------------------------- トースト

@Composable
fun Toast(s: NodeState, modifier: Modifier = Modifier) {
    val msg = s.toastMsg
    var show by remember { mutableStateOf(false) }
    LaunchedEffect(msg) {
        if (msg == null) return@LaunchedEffect
        show = true
        delay(1800 - (SystemClock.uptimeMillis() - msg.second).coerceAtMost(1800))
        show = false
    }
    if (msg != null && show) {
        Box(
            modifier.graphicsLayer {
                // skewX(-8deg) の代わりに少しだけ傾ける
                rotationZ = 0f
            }.glow(N.c(.6f), 10f).background(N.ink).padding(horizontal = 12.dp, vertical = 6.dp)
        ) {
            BasicText(msg.first, style = mono(11f, N.mint).copy(shadow = null), maxLines = 1, overflow = TextOverflow.Ellipsis)
        }
    }
}
