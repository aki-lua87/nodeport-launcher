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
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Density
import androidx.compose.ui.unit.LayoutDirection
import androidx.compose.ui.unit.dp
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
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
 * タップ → 概要 / 長押し → セーフモード（脱出経路）
 */
@Composable
fun AddressBar(s: NodeState) {
    val nav = s.nav
    val node = NODES[nav.current]!!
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
            .tap(s, onLong = { s.escapeToStock() }) { s.haptic(); nav.home() }
            .padding(start = 11.dp, end = 8.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        BasicText("node://", style = mono(11f, N.muted).copy(shadow = null))
        BasicText(shown, style = mono(11f, if (typing) N.cyan else N.hi, bold = true).copy(shadow = null), maxLines = 1, overflow = TextOverflow.Ellipsis)
        if (typing) Box(Modifier.padding(start = 2.dp).size(7.dp, 13.dp).background(N.ink))
        Spacer(Modifier.weight(1f))
        BasicText("[${sgn(node.x)},${sgn(-node.y)}]", style = mono(9f, N.muted).copy(shadow = null), modifier = Modifier.padding(start = 8.dp))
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
    Row(
        Modifier.padding(top = 6.dp).fillMaxWidth()
            .clip(shape).background(N.d(.86f))
            .drawBehind { drawOutlineStroke(this, shape) }
            .padding(horizontal = 10.dp, vertical = 8.dp),
        horizontalArrangement = Arrangement.SpaceAround,
        verticalAlignment = Alignment.CenterVertically,
    ) {
        if (apps.isEmpty()) BasicText("長押し → 「ドックに追加」", style = mono(10f, N.mint2).copy(shadow = null), modifier = Modifier.padding(vertical = 14.dp).graphicsLayer { alpha = .7f })
        for (a in apps) {
            Column(
                Modifier.width(54.dp).tap(s, onLong = { s.toast("アプリのメニューは次の段階で移植します") }) { s.launch(a) },
                horizontalAlignment = Alignment.CenterHorizontally,
                verticalArrangement = Arrangement.spacedBy(4.dp),
            ) {
                AppIcon(s, a, 42f)
                BasicText(a.label, style = BaseText.copy(fontSize = androidx.compose.ui.unit.TextUnit(8.5f, androidx.compose.ui.unit.TextUnitType.Sp), color = N.mint2, shadow = null), maxLines = 1, overflow = TextOverflow.Ellipsis)
            }
        }
    }
}

/** --edge: inset 0 0 0 1px rgba(159,211,255,.3)（矩形の内側線。clip-path で斜めの角は線が切れる＝ CSS と同じ） */
@Suppress("UNUSED_PARAMETER")
private fun drawOutlineStroke(scope: androidx.compose.ui.graphics.drawscope.DrawScope, shape: Shape) = with(scope) {
    val w = 1.dp.toPx()
    drawRect(N.i(.3f), topLeft = Offset(w / 2, w / 2), size = Size(size.width - w, size.height - w), style = Stroke(w))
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
