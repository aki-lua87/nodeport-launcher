package net.akakitune87.consolelauncher.ui

import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.tween
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.gestures.detectTapGestures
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
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.text.BasicText
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.derivedStateOf
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clipToBounds
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.draw.drawWithContent
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.BlendMode
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.CompositingStrategy
import androidx.compose.ui.graphics.PathEffect
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.drawscope.DrawScope
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.drawscope.drawIntoCanvas
import androidx.compose.ui.graphics.nativeCanvas
import androidx.compose.ui.graphics.drawscope.rotate
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.graphics.toArgb
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.platform.LocalConfiguration
import androidx.compose.ui.text.SpanStyle
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.buildAnnotatedString
import androidx.compose.ui.text.drawText
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.rememberTextMeasurer
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.text.withStyle
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.em
import androidx.compose.ui.unit.sp
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import java.util.Calendar
import java.util.Locale
import kotlin.math.PI
import kotlin.math.floor
import kotlin.math.hypot
import kotlin.math.min
import kotlin.math.roundToInt

private val DOW = arrayOf("SUN", "MON", "TUE", "WED", "THU", "FRI", "SAT")
private val QUAL = arrayOf("NONE", "POOR", "FAIR", "GOOD", "EXCELLENT")

/** bytes/s → 表示用（app.js fmtRate） */
private fun fmtRate(bps: Float): String = when {
    bps.isNaN() || bps < 0 -> "--"
    bps < 1000 -> "${bps.roundToInt()}B"
    bps < 1e6 -> if (bps < 1e4) String.format(Locale.US, "%.1fK", bps / 1e3) else "${(bps / 1e3).roundToInt()}K"
    else -> if (bps < 1e7) String.format(Locale.US, "%.1fM", bps / 1e6) else "${(bps / 1e6).roundToInt()}M"
}

private data class Quality(val txt: String, val v: Float, val warn: Boolean)
private fun netQuality(n: Net?): Quality = when {
    n == null || n.type == "OFFLINE" -> Quality("OFFLINE", 0f, true)
    !n.validated -> Quality("NO INTERNET", 0f, true)
    n.level < 0 -> Quality("SIGNAL --", 0f, false)
    else -> Quality(QUAL[n.level.coerceIn(0, 4)], n.level / 4f, n.level <= 1)
}

/** 経過時間の短い表記 */
private fun ago(now: Long, t: Long): String {
    val m = floor((now - t) / 60000.0).toInt()
    if (m < 1) return "NOW"
    if (m < 60) return "${m}分"
    val h = m / 60
    if (h < 24) return "${h}時間"
    return "${h / 24}日"
}

private val pad2 = { n: Int -> n.toString().padStart(2, '0') }

/** 衛星（四隅のリング）の中心（ハブ SVG の座標系 viewBox -190 -170 380 340） */
private val SATS = arrayOf(Offset(-136f, -106f), Offset(136f, -106f), Offset(-136f, 106f), Offset(136f, 106f))

@Composable
fun Overview(s: NodeState) {
    // 時計（コロンの点滅のため 0.5 秒刻み）。表示中だけ動かす
    LaunchedEffect(s.visible) {
        while (s.visible) {
            s.now = System.currentTimeMillis()
            delay(500 - s.now % 500)
        }
    }
    // 通信速度は 2 秒ごと（概要を表示中のみ）
    LaunchedEffect(s.visible) {
        s.resetNet()
        while (s.visible) { s.pollNet(); delay(2000) }
    }
    // 四隅のウィジェット（概要を表示中だけ。取り直しの間隔はウィジェットごと）
    LaunchedEffect(s.visible) {
        s.corners.invalidate()
        while (s.visible) { s.corners.tick(); delay(2000) }
    }
    val stepsOn = s.visible && "steps" in s.corners.slots
    androidx.compose.runtime.DisposableEffect(stepsOn, s.corners.stepsVer) {
        s.corners.stepSensorOn(stepsOn)
        onDispose { s.corners.stepSensorOn(false) }
    }
    Column(Modifier.fillMaxSize()) {
        Hub(s)
        NotifSection(s, Modifier.weight(1f).padding(bottom = 14.dp))
    }
}

@Composable
private fun Hub(s: NodeState) {
    val tm = rememberTextMeasurer()
    val screenW = LocalConfiguration.current.screenWidthDp
    BoxWithConstraints(Modifier.fillMaxWidth(), contentAlignment = Alignment.TopCenter) {
        val w = min(maxWidth.value, 420f)
        Box(
            Modifier.size(w.dp, (w * 340f / 380f).dp)
                .pointerInput(Unit) {
                    // 衛星: タップ = ウィジェットの操作、長押し = 表示するものを選ぶ
                    fun slotAt(p: Offset): Int {
                        val k = size.width / 380f
                        val c = Offset(size.width / 2f, size.height / 2f)
                        return SATS.indexOfFirst { hypot(p.x - (c.x + it.x * k), p.y - (c.y + it.y * k)) < 48 * k }
                    }
                    detectTapGestures(
                        onTap = { p -> slotAt(p).takeIf { it >= 0 }?.let { s.corners.tap(it) } },
                        onLongPress = { p -> slotAt(p).takeIf { it >= 0 }?.let { s.haptic("long"); s.corners.sheet(it) } },
                    )
                }
        ) {
            // 回る装飾（背景と同じ fps 上限の時計で動かす）
            // 専用レイヤーにして、毎フレームの描き直しをこの Canvas だけに閉じ込める
            Canvas(Modifier.fillMaxSize().graphicsLayer()) { hubMotion(s.time) }
            // 値（データが変わった時・分が変わった時だけ描き直す）
            val minute by remember { derivedStateOf { s.now / 60000 } }
            // 発光（影）付きのリングと文字はテクスチャに焼いておき、毎フレームは貼るだけにする
            Canvas(Modifier.fillMaxSize().graphicsLayer { compositingStrategy = CompositingStrategy.Offscreen }) { hubStatic(s, tm, minute * 60000) }
            Clock(s, (screenW * .11f).coerceIn(34f, 48f), Modifier.align(Alignment.Center))
            // アイコンを出すウィジェット（好きなアプリ・最も近い登録地点）
            val kd = w / 380f
            val hubH = w * 340f / 380f
            for (i in 0..3) {
                val icon = s.corners.iconOf(i, minute) ?: continue
                val sz = 30f * kd
                Box(Modifier.align(Alignment.TopStart).offset((w / 2 + SATS[i].x * kd - sz / 2).dp, (hubH / 2 + (SATS[i].y - 4f) * kd - sz / 2).dp)) {
                    when (icon) {
                        is App -> AppIcon(s, icon, sz, radius = 8f * kd)
                        is org.json.JSONObject -> PlaceIcon(s, icon, sz, 8f * kd)
                    }
                }
            }
        }
    }
}

/** 中央の時計（タップ → OnePlus 時計）。コロンは 1 秒周期で点滅 */
@Composable
private fun Clock(s: NodeState, fs: Float, modifier: Modifier) {
            val c = remember(s.now / 500) { Calendar.getInstance().apply { timeInMillis = s.now } }
            val blinkOn = (s.now / 500) % 2 == 0L
            Row(
                modifier
                    .tap(s) { s.haptic(); s.openClock() }
                    .padding(horizontal = 6.dp, vertical = 2.dp),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                val st = big(fs).copy(shadow = androidx.compose.ui.graphics.Shadow(N.c(.6f), Offset.Zero, 20f))
                BasicText(pad2(c.get(Calendar.HOUR_OF_DAY)), style = st)
                BasicText(":", style = st, modifier = Modifier.graphicsLayer { alpha = if (blinkOn) 1f else 0f })
                BasicText(pad2(c.get(Calendar.MINUTE)), style = st)
            }
}

/** 中央コアの回転する破線・弧と、衛星への点線（dashflow） */
private fun DrawScope.hubMotion(t: Float) {
    val k = size.width / 380f
    val c = center
    // .links-l: stroke rgba(c,.55) 1, dasharray 3 4, 1.6s で -14 流れる
    val flow = -((t / 1.6f) % 1f) * 14f * k
    for (p in arrayOf(Offset(-128f, -100f), Offset(128f, -100f), Offset(-128f, 100f), Offset(128f, 100f))) {
        drawLine(N.c(.55f), c, c + p * k, 1f * k, pathEffect = PathEffect.dashPathEffect(floatArrayOf(3 * k, 4 * k), flow))
    }
    // .c-dash r122: ink 3, dasharray 2 6, opacity .7, 40s で 1 回転
    rotate(t / 40f * 360f, c) {
        drawCircle(N.ink.copy(alpha = .7f), 122 * k, c, style = Stroke(3 * k, pathEffect = PathEffect.dashPathEffect(floatArrayOf(2 * k, 6 * k))))
    }
    // .c-arc r132: pathLength 100, dasharray 22 8 4 66, opacity .85, 16s で逆回転
    val circ = (2 * PI * 132 * k).toFloat() / 100f
    rotate(-t / 16f * 360f, c) {
        drawCircle(N.ink.copy(alpha = .85f), 132 * k, c, style = Stroke(2 * k, pathEffect = PathEffect.dashPathEffect(floatArrayOf(22 * circ, 8 * circ, 4 * circ, 66 * circ))))
    }
}

/** ゲージの円弧（12 時から時計回り）＋ drop-shadow の発光 */
private fun DrawScope.ring(c: Offset, r: Float, w: Float, v: Float, warn: Boolean) {
    drawCircle(N.i(.14f), r, c, style = Stroke(w))
    if (v <= 0f) return
    val col = if (warn) N.red else N.ink
    val glow = if (warn) Color(255, 80, 60).copy(alpha = .8f) else N.c(.85f)
    drawIntoCanvas { cv ->
        val p = androidx.compose.ui.graphics.Paint().asFrameworkPaint().apply {
            isAntiAlias = true; style = android.graphics.Paint.Style.STROKE; strokeWidth = w
            color = col.toArgb(); setShadowLayer(4 * density, 0f, 0f, glow.toArgb())
        }
        cv.nativeCanvas.drawArc(c.x - r, c.y - r, c.x + r, c.y + r, -90f, 360f * v.coerceIn(0f, 1f), false, p)
    }
}

private fun DrawScope.hubStatic(s: NodeState, tm: androidx.compose.ui.text.TextMeasurer, now: Long) {
    val k = size.width / 380f
    val c = center
    val cal = Calendar.getInstance().apply { timeInMillis = now }
    val dayV = (cal.get(Calendar.HOUR_OF_DAY) * 60 + cal.get(Calendar.MINUTE)) / 1440f

    // コア
    drawCircle(N.c(.07f), 104 * k, c)
    drawCircle(N.i(.5f), 112 * k, c, style = Stroke(1 * k))
    ring(c, 96 * k, 6 * k, dayV, false)
    drawCircle(N.p(.78f), 84 * k, c)
    drawCircle(N.i(.35f), 84 * k, c, style = Stroke(1 * k))

    val bat = s.battery
    val net = s.net
    val q = netQuality(net)
    val unread = s.notifs.count { it.active }
    val sats = s.corners.slots.mapIndexed { i, id ->
        when (id) {
            "battery" -> Corners.Sat((bat?.level ?: 0) / 100f, bat != null && bat.level in 0..19, "BATTERY", "${bat?.level?.takeIf { it >= 0 } ?: "--"}%",
                if (bat?.charging == true) "⚡ " + bat.plugged.ifEmpty { "CHG" } else "DISCHARGE",
                if (bat != null && bat.temp != 0.0) String.format(Locale.US, "%.1f°C", bat.temp) else "")
            "date" -> Corners.Sat(dayV, false, cal.get(Calendar.YEAR).toString(), "${pad2(cal.get(Calendar.MONTH) + 1)}/${pad2(cal.get(Calendar.DAY_OF_MONTH))}",
                DOW[cal.get(Calendar.DAY_OF_WEEK) - 1], "CALENDAR")
            "notify" -> Corners.Sat(min(1f, unread / 10f), false, "NOTIFY", if (s.notifAccess) unread.toString() else "OFF", if (s.notifAccess) "UNREAD" else "TAP TO ALLOW", "")
            "net" -> Corners.Sat(q.v, q.warn, net?.type ?: "--", "↓" + fmtRate(s.rateDown), q.txt, "↑" + fmtRate(s.rateUp) + "/s")
            else -> s.corners.sat(id, i, now) ?: Corners.Sat(0f, false, "", "", "", "", empty = true)
        }
    }
    val lab = TextStyle(fontFamily = FMono, fontSize = (7 * k).toSp(), color = N.muted, letterSpacing = .12.em)
    val valSt = TextStyle(fontFamily = FBig, fontWeight = FontWeight.Bold, fontSize = (16 * k).toSp(), color = N.hi)
    val subSt = TextStyle(fontFamily = FMono, fontSize = (7 * k).toSp(), color = N.ink.copy(alpha = .8f))
    val labHi = lab.copy(color = N.hi, letterSpacing = .04.em)
    for ((i, sat) in sats.withIndex()) {
        val p = c + SATS[i] * k
        drawCircle(N.p(.82f), 44 * k, p)
        drawCircle(N.i(.3f), 44 * k, p, style = Stroke(1 * k))
        ring(p, 38 * k, 4 * k, sat.v, sat.warn)
        drawCircle(N.i(.4f), 48 * k, p, style = Stroke(2 * k, pathEffect = PathEffect.dashPathEffect(floatArrayOf(1 * k, 5 * k))))
        if (sat.empty) continue
        val wMax = 62 * k
        if (sat.icon != null) {
            // アイコン（Hub 側で重ねる）の上下に文字
            text(tm, sat.top, lab, p, -23 * k, wMax)
            text(tm, sat.lab, labHi, p, 24 * k, wMax)
            continue
        }
        text(tm, sat.top, lab, p, -18 * k, wMax)
        text(tm, sat.value, valSt, p, 5 * k, 68 * k)
        text(tm, sat.lab, lab, p, 19 * k, wMax)
        if (sat.sub.isNotEmpty()) text(tm, sat.sub, subSt, p, 29 * k, 52 * k)
    }
}

/** SVG の <text text-anchor="middle" y=baseline> 相当 */
private fun DrawScope.text(tm: androidx.compose.ui.text.TextMeasurer, s: String, st: TextStyle, at: Offset, baseline: Float, maxW: Float = Float.NaN) {
    if (s.isEmpty()) return
    val r = if (maxW.isNaN()) tm.measure(s, st, maxLines = 1)
        else tm.measure(s, st, maxLines = 1, overflow = TextOverflow.Ellipsis, softWrap = false,
            constraints = androidx.compose.ui.unit.Constraints(maxWidth = maxW.toInt()))
    drawText(r, topLeft = Offset(at.x - r.size.width / 2f, at.y + baseline - r.firstBaseline))
}

// ---------------------------------------------------------------- 通知（概要の下段）

/** 概要の下段: 最新 5 件だけ（スクロールなし）。見出しのタップで ↖ NOTIFY（全件）へ */
@Composable
private fun NotifSection(s: NodeState, modifier: Modifier) {
    val minute by remember { derivedStateOf { s.now / 60000 } }
    Column(modifier.fillMaxWidth().padding(horizontal = 4.dp).clipToBounds()) {
        // .sec-h（CLEAR 以外の部分をタップ → 通知ノードへ斜めに移動）
        Row(
            Modifier.fillMaxWidth().tap(s) { s.haptic(); if (!s.notifAccess) s.bridge.openNotificationAccess() else s.nav.go("notify") }
                .padding(top = 6.dp, bottom = 6.dp),
            verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(6.dp),
        ) {
            BasicText("NOTIFY", style = cond(14f, N.ink, FontWeight.ExtraBold, italic = true, spacing = .14f))
            BasicText("通知", style = mono(9f, N.muted, spacing = .05f))
            Box(Modifier.weight(1f).height(1.dp).background(N.line))
            if (s.notifAccess && s.notifs.isNotEmpty()) {
                BasicText(s.notifs.size.toString(), style = mono(11f, N.hi))
                ClearButton(s)
            }
        }
        if (!s.notifAccess) { AllowBox(s); return@Column }
        if (s.notifs.isEmpty()) {
            BasicText("通知はありません", style = BaseText.copy(fontSize = 10.sp, color = N.muted), modifier = Modifier.padding(vertical = 8.dp))
            return@Column
        }
        Column(verticalArrangement = Arrangement.spacedBy(3.dp)) {
            for (n in s.notifs.take(5)) androidx.compose.runtime.key(n.id) { NotifRow(s, n, minute * 60000) }
        }
    }
}

@Composable
private fun ClearButton(s: NodeState) {
    BasicText("CLEAR", style = mono(9f, N.ink, spacing = .12f),
        modifier = Modifier.border(1.dp, N.line).tap(s) { s.haptic(); s.bridge.dismissAllNotifications(); s.log("NOTIFY", "CLEAR_ALL") }
            .padding(horizontal = 8.dp, vertical = 3.dp))
}

@Composable
private fun AllowBox(s: NodeState) {
    Column(
        Modifier.fillMaxWidth().drawBehind {
            drawRect(N.line, style = Stroke(1.dp.toPx(), pathEffect = PathEffect.dashPathEffect(floatArrayOf(3.dp.toPx(), 3.dp.toPx()))))
        }.tap(s) { s.haptic(); s.bridge.openNotificationAccess() }.padding(12.dp),
        verticalArrangement = Arrangement.spacedBy(3.dp),
    ) {
        BasicText("通知へのアクセスを許可", style = BaseText.copy(color = N.hi, fontWeight = FontWeight.Bold))
        BasicText("設定 →「NodeportLauncher」を ON（内容は端末内で読むだけ）", style = mono(9f, N.muted))
    }
}

// ---------------------------------------------------------------- [-1,-1] NOTIFY: 通知の履歴（最新 100 件）

@Composable
fun NotifyPage(s: NodeState) {
    val minute by remember { derivedStateOf { s.now / 60000 } }
    // 概要以外でも「◯分前」を更新する
    LaunchedEffect(s.visible) { while (s.visible) { s.now = System.currentTimeMillis(); delay(30_000) } }
    val list = rememberLazyListState()
    LazyColumn(
        state = list,
        modifier = Modifier.fillMaxSize().navScroller(s, "notify", list).scrollMask(),
        contentPadding = androidx.compose.foundation.layout.PaddingValues(start = 2.dp, end = 4.dp, bottom = 18.dp),
        verticalArrangement = Arrangement.spacedBy(3.dp),
    ) {
        item(key = "head") {
            PageHead("NODE://NOTIFY", "通知", "HISTORY · 最新 100 件 · TAP → OPEN · HOLD → DISMISS",
                count = if (s.notifAccess) s.notifs.size.toString() else null)
        }
        if (!s.notifAccess) { item(key = "allow") { AllowBox(s) }; return@LazyColumn }
        item(key = "ctl") {
            Row(Modifier.fillMaxWidth().padding(bottom = 5.dp), verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                val unread = s.notifs.count { it.active }
                BasicText("UNREAD $unread · READ ${s.notifs.size - unread}", style = mono(9f, N.muted, spacing = .08f), modifier = Modifier.weight(1f))
                if (s.notifs.isNotEmpty()) ClearButton(s)
            }
        }
        if (s.notifs.isEmpty()) item(key = "empty") {
            BasicText("通知はありません", style = BaseText.copy(fontSize = 10.sp, color = N.muted), modifier = Modifier.padding(vertical = 8.dp))
        }
        items(s.notifs, key = { it.id }) { n -> NotifRow(s, n, minute * 60000) }
    }
}

@Composable
private fun NotifRow(s: NodeState, n: Notif, now: Long) {
    var gone by remember { mutableStateOf(false) }
    val a by animateFloatAsState(if (gone) 0f else 1f, tween(180), label = "gone")
    LaunchedEffect(gone) { if (gone) { delay(180); s.bridge.dismissNotification(n.id) } }
    val read = !n.active
    Row(
        Modifier.fillMaxWidth()
            .graphicsLayer { alpha = a * (if (read) .55f else 1f); translationX = (1 - a) * -30 * density }
            .background(N.p(.55f))
            .drawBehind { drawRect(if (read) N.i(.25f) else N.c(.6f), size = size.copy(width = 2.dp.toPx())) }
            .tap(s, onLong = { gone = true; s.log("NOTIFY", "DISMISS") }) { s.haptic(); s.log("NOTIFY", "OPEN"); s.bridge.openNotification(n.id) }
            .padding(horizontal = 8.dp, vertical = 7.dp),
        horizontalArrangement = Arrangement.spacedBy(8.dp),
    ) {
        BasicText(n.app, style = mono(9f, N.ink, spacing = .04f), maxLines = 1, overflow = TextOverflow.Ellipsis,
            modifier = Modifier.width(62.dp).alignByBaseline())
        BasicText(
            buildAnnotatedString {
                if (n.title.isNotEmpty()) { withStyle(SpanStyle(fontWeight = FontWeight.Bold)) { append(n.title) }; append("  ") }
                append(n.text)
            },
            style = BaseText.copy(fontSize = 12.5.sp, color = N.hi), maxLines = 1, overflow = TextOverflow.Ellipsis,
            modifier = Modifier.weight(1f).alignByBaseline(),
        )
        BasicText(ago(maxOf(now, System.currentTimeMillis()), n.time), style = mono(9f, N.muted), modifier = Modifier.alignByBaseline())
    }
}
