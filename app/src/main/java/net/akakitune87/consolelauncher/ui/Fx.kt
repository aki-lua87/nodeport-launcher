package net.akakitune87.consolelauncher.ui

import android.graphics.Paint
import android.graphics.Path
import android.graphics.RectF
import android.graphics.Typeface
import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.CubicBezierEasing
import androidx.compose.animation.core.LinearEasing
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.tween
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.requiredSize
import androidx.compose.foundation.text.BasicText
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.runtime.snapshotFlow
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.drawscope.DrawScope
import androidx.compose.ui.graphics.drawscope.drawIntoCanvas
import androidx.compose.ui.graphics.drawscope.rotate
import androidx.compose.ui.graphics.drawscope.withTransform
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.graphics.nativeCanvas
import androidx.compose.ui.graphics.toArgb
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.unit.dp
import net.akakitune87.consolelauncher.R
import kotlin.math.PI
import kotlin.math.atan2
import kotlin.math.cos
import kotlin.math.sin

private val EaseCam = CubicBezierEasing(.6f, 0f, .3f, 1f)

/**
 * 背景の HUD（index.html の #hud: 回転するリング・曲線テキスト・照準）。
 * 各リングは中身を一度だけ描いて RenderNode に残し、毎フレームは回転角だけ変える（描き直さない）。
 * NODE では不透明度 .2、概要では非表示。GEO / PLACES では回転を止める。カメラに合わせて流れる。
 */
@Composable
fun Hud(s: NodeState) {
    val node = (s.map.all[s.nav.current] ?: s.map.all["overview"]!!)
    val ctx = LocalContext.current
    val big = remember { runCatching { ctx.resources.getFont(R.font.oxanium) }.getOrNull() ?: Typeface.DEFAULT_BOLD }
    val monoTf = remember { runCatching { ctx.resources.getFont(R.font.jetbrains_mono) }.getOrNull() ?: Typeface.MONOSPACE }
    val alpha by animateFloatAsState(if (s.nav.current == "overview") 0f else .2f, tween(600), label = "hudA")
    val camX by animateFloatAsState(node.x.toFloat(), tween(900, easing = EaseCam), label = "hudX")
    val camY by animateFloatAsState(node.y.toFloat(), tween(900, easing = EaseCam), label = "hudY")
    // 回転用の時計（GEO / PLACES では止める）
    var hudT by remember { mutableFloatStateOf(0f) }
    LaunchedEffect(Unit) {
        var last = s.time
        snapshotFlow { s.time }.collect { t ->
            val dt = (t - last).coerceIn(0f, .5f); last = t
            if (s.nav.current != "geo" && s.nav.current != "places") hudT += dt
        }
    }
    if (alpha <= .001f) return
    BoxWithConstraints(Modifier.fillMaxSize().graphicsLayer { this.alpha = alpha }) {
        val vmin = minOf(maxWidth, maxHeight)
        val size = vmin * 1.5f
        val cx = maxWidth / 2 - maxWidth * .38f * camX
        val cy = maxHeight * .46f - maxHeight * .30f * camY
        Box(Modifier.offset(cx - size / 2, cy - size / 2).requiredSize(size)) {
            // r1: 140s / r2: 90s 逆 / r3: 60s / r4: 30s 逆（graphicsLayer の回転だけで動かす）
            Ring(Modifier.graphicsLayer { rotationZ = hudT / 140f * 360f }) { k -> r1(k) }
            Ring(Modifier.graphicsLayer { rotationZ = -hudT / 90f * 360f }) { k -> curveText(k, "MEMORY · TRAJECTORY · SESSIONS · NETWORK · OVERVIEW · METRICS · ", 380f, true, big, 46f, 10f, .75f) }
            Ring(Modifier.graphicsLayer { rotationZ = hudT / 60f * 360f }) { k ->
                drawCircle(N.ink.copy(alpha = .5f), 300 * k, style = androidx.compose.ui.graphics.drawscope.Stroke(1 * k))
                val u = (2 * PI * 290 * k).toFloat() / 100f
                drawCircle(N.ink.copy(alpha = .85f), 290 * k, style = androidx.compose.ui.graphics.drawscope.Stroke(7 * k,
                    pathEffect = androidx.compose.ui.graphics.PathEffect.dashPathEffect(floatArrayOf(18 * u, 82 * u))))
                curveText(k, "01 LINK · 02 APPS · 03 STACK · 04 DEVICE · 05 CONFIG ·", 250f, false, monoTf, 15f, 4f, .6f)
            }
            Ring(Modifier.graphicsLayer { rotationZ = -hudT / 30f * 360f }) { k ->
                drawCircle(N.ink.copy(alpha = .5f), 180 * k, style = androidx.compose.ui.graphics.drawscope.Stroke(1 * k))
                drawCircle(N.ink.copy(alpha = .6f), 168 * k, style = androidx.compose.ui.graphics.drawscope.Stroke(2 * k,
                    pathEffect = androidx.compose.ui.graphics.PathEffect.dashPathEffect(floatArrayOf(30 * k, 10 * k, 4 * k, 10 * k))))
                drawCircle(N.red.copy(alpha = .9f), 40 * k, style = androidx.compose.ui.graphics.drawscope.Stroke(2 * k))
                drawCircle(N.ink.copy(alpha = .8f), 12 * k)
            }
            Ring(Modifier) { k ->
                val c = center
                for ((a, b) in listOf(Offset(-470f, 0f) to Offset(-410f, 0f), Offset(410f, 0f) to Offset(470f, 0f),
                    Offset(0f, -470f) to Offset(0f, -410f), Offset(0f, 410f) to Offset(0f, 470f))) {
                    drawLine(N.ink.copy(alpha = .5f), c + a * k, c + b * k, 2 * k)
                }
            }
        }
    }
}

/** viewBox -500..500 の 1 リング。中身はサイズが変わらない限り描き直されない */
@Composable
private fun Ring(m: Modifier, draw: DrawScope.(Float) -> Unit) {
    Canvas(Modifier.fillMaxSize().then(m)) { draw(size.width / 1000f) }
}

private fun DrawScope.r1(k: Float) {
    val st = { w: Float -> androidx.compose.ui.graphics.drawscope.Stroke(w * k) }
    drawCircle(N.ink.copy(alpha = .5f), 430 * k, style = st(1f))
    drawCircle(N.ink.copy(alpha = .55f), 415 * k, style = androidx.compose.ui.graphics.drawscope.Stroke(6 * k,
        pathEffect = androidx.compose.ui.graphics.PathEffect.dashPathEffect(floatArrayOf(1 * k, 7 * k))))
    for (i in 0 until 72) {
        val a = i / 72f * 2 * PI.toFloat()
        val l = if (i % 6 == 0) 26f else 10f
        val d = Offset(cos(a), sin(a))
        drawLine(N.ink.copy(alpha = .6f), center + d * (440 * k), center + d * ((440 + l) * k), 2 * k)
    }
}

/** 円周に沿った文字（SVG textPath）。cw: 上から時計回り（ringText）/ false: 上から反時計回り（ringText2） */
private fun DrawScope.curveText(k: Float, text: String, r: Float, cw: Boolean, tf: Typeface, size: Float, spacing: Float, a: Float) {
    drawIntoCanvas { cv ->
        val p = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            typeface = tf; textSize = size * k; color = N.ink.copy(alpha = a).toArgb()
            letterSpacing = spacing / size; isFakeBoldText = !cw
        }
        val path = Path()
        val rr = r * k
        val oval = RectF(center.x - rr, center.y - rr, center.x + rr, center.y + rr)
        // 12 時から開始
        path.addArc(oval, -90f, if (cw) 359.9f else -359.9f)
        cv.nativeCanvas.drawTextOnPath(text, path, 0f, 0f, p)
    }
}

// ---------------------------------------------------------------- 遷移演出（#warp）

/** 遷移の演出: 進行方向へ走るビーム + グリッド + ルートログ（0.55〜0.6 秒） */
@Composable
fun Warp(s: NodeState) {
    val w = s.nav.warp ?: return
    val p = remember(w.id) { Animatable(0f) }
    LaunchedEffect(w.id) { p.snapTo(0f); p.animateTo(1f, tween(600, easing = LinearEasing)) }
    val t = p.value
    if (t >= 1f) return
    val ms = t * 600f
    // warpFade .55s: 70% まで 1 → 0
    val fade = if (ms < 385f) 1f else (1f - (ms - 385f) / 165f).coerceIn(0f, 1f)
    if (fade <= 0f) return
    Box(Modifier.fillMaxSize().graphicsLayer { alpha = fade }) {
        Canvas(Modifier.fillMaxSize()) {
            // grid: 22px 格子。gridPan .6s（進行方向から寄って消える）、下へ向けてフェード
            val g = CubicBezierEasing(.2f, .9f, .2f, 1f).transform((ms / 600f).coerceIn(0f, 1f))
            val sc = 1.3f - .3f * g
            val ox = w.dx * .3f * size.width * (1 - g); val oy = w.dy * .3f * size.height * (1 - g)
            val ga = .9f * (1 - g)
            if (ga > .01f) withTransform({ translate(ox, oy); scale(sc, sc, center) }) {
                val step = 22.dp.toPx()
                var y = 0f
                while (y < size.height) { val m = (1 - y / (size.height * .85f)).coerceIn(0f, 1f); drawLine(N.c(.26f * ga * m), Offset(0f, y), Offset(size.width, y), 1.dp.toPx()); y += step }
                var x = 0f
                while (x < size.width) { drawLine(Brush.verticalGradient(0f to N.c(.2f * ga), .85f to Color.Transparent), Offset(x, 0f), Offset(x, size.height), 1.dp.toPx()); x += step }
            }
            // beam .55s: 進行方向の角度で中心から伸びる光の線
            if (w.dx != 0 || w.dy != 0) {
                val bt = CubicBezierEasing(.3f, .7f, .2f, 1f).transform((ms / 550f).coerceIn(0f, 1f))
                val ba = if (ms / 550f < .3f) (ms / 550f) / .3f * bt.coerceAtLeast(.3f) else (1 - bt)
                val ang = Math.toDegrees(atan2(w.dy.toDouble(), w.dx.toDouble())).toFloat()
                val len = size.width * 1.4f
                rotate(ang, center) {
                    withTransform({ translate(center.x - len * .7f * (1 - bt), center.y) }) {
                        val l = len * (.1f + .9f * bt)
                        drawRect(Brush.horizontalGradient(0f to Color.Transparent, .4f to N.c(1f), .5f to Color.White, .6f to N.c(1f), 1f to Color.Transparent, endX = l),
                            topLeft = Offset(0f, -1.dp.toPx()), size = Size(l, 2.dp.toPx()), alpha = ba.coerceIn(0f, 1f))
                        drawRect(N.c(.35f * ba.coerceIn(0f, 1f)), topLeft = Offset(l * .3f, -5.dp.toPx()), size = Size(l * .4f, 10.dp.toPx()))
                    }
                }
            }
        }
        BasicText(w.code, style = mono(10f, N.hi).copy(lineHeight = androidx.compose.ui.unit.TextUnit(13.5f, androidx.compose.ui.unit.TextUnitType.Sp),
            shadow = androidx.compose.ui.graphics.Shadow(N.c(.9f), Offset.Zero, 12f)),
            modifier = Modifier.align(Alignment.BottomStart).padding(start = 6.dp, bottom = 34.dp))
    }
}

/** 遷移演出 1 回分（Nav.go で作る） */
class WarpSpec(val id: Int, val dx: Int, val dy: Int, val code: String)
