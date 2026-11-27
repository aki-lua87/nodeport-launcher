package net.akakitune87.consolelauncher.ui

import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.text.BasicText
import androidx.compose.foundation.text.BasicTextField
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.draw.drawWithContent
import androidx.compose.ui.focus.onFocusChanged
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.BlendMode
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.CompositingStrategy
import androidx.compose.ui.graphics.Outline
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.Shape
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.layout.layout
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Density
import androidx.compose.ui.unit.LayoutDirection
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import kotlin.math.tan

/** CSS の skewX（中心基準）。graphicsLayer に skew が無いので Canvas で傾けて描く */
fun Modifier.skewX(deg: Float) = this.drawWithContent {
    val k = tan(Math.toRadians(-deg.toDouble())).toFloat()
    drawContext.canvas.save()
    drawContext.canvas.translate(0f, size.height / 2)
    drawContext.canvas.skew(k, 0f)
    drawContext.canvas.translate(0f, -size.height / 2)
    drawContent()
    drawContext.canvas.restore()
}

/** .row .lab の右辺を斜めに（clip-path: polygon(0 0, 100% 0, calc(100% - 10px) 100%, 0 100%)） */
private object LabShape : Shape {
    override fun createOutline(size: Size, layoutDirection: LayoutDirection, density: Density): Outline {
        val k = 10 * density.density
        return Outline.Generic(Path().apply { moveTo(0f, 0f); lineTo(size.width, 0f); lineTo(size.width - k, size.height); lineTo(0f, size.height); close() })
    }
}

/** .page > .scroll の上下フェード（mask: 上 8px・下 18px） */
fun Modifier.scrollMask() = this
    .graphicsLayer { compositingStrategy = CompositingStrategy.Offscreen }
    .drawWithContent {
        drawContent()
        val h = size.height
        val top = (8.dp.toPx() / h).coerceIn(0f, .5f)
        val bot = 1f - (18.dp.toPx() / h).coerceIn(0f, .5f)
        drawRect(Brush.verticalGradient(0f to Color.Transparent, top to Color.Black, bot to Color.Black, 1f to Color.Transparent), blendMode = BlendMode.DstIn)
    }

/** [0,+1] アプリ一覧: 検索・カテゴリ絞り込み・行リスト（長押しでメニュー） */
@Composable
fun AppsPage(s: NodeState) {
    val list = rememberLazyListState()
    val cats = remember(s.apps) { listOf("ALL") + s.apps.map { it.category }.distinct() }
    val q = s.query.trim().lowercase()
    val shown = remember(s.apps, s.filter, q) {
        s.apps.filter { (s.filter == "ALL" || it.category == s.filter) && (q.isEmpty() || it.label.lowercase().contains(q) || it.pkg.lowercase().contains(q)) }
    }
    LazyColumn(
        state = list,
        modifier = Modifier.fillMaxSize().navScroller(s, "apps", list).scrollMask(),
        contentPadding = PaddingValues(start = 2.dp, end = 4.dp, bottom = 18.dp),
        verticalArrangement = Arrangement.spacedBy(5.dp),
    ) {
        item(key = "head") { PageHead("NODE://APPS", "アプリ", "ALL INSTALLED ACTIVITIES", count = s.apps.size.toString()) }
        item(key = "search") { SearchBox(s, "アプリを検索", s.query, { s.query = it }, "${shown.size}/${s.apps.size}", page = "apps") }
        item(key = "filters") {
            val fl = rememberLazyListState()
            LazyRow(
                state = fl,
                modifier = Modifier.fillMaxWidth().padding(bottom = 3.dp).navBlocker(s, "apps", fl),
                horizontalArrangement = Arrangement.spacedBy(4.dp),
                contentPadding = PaddingValues(horizontal = 3.dp),
            ) {
                items(cats.size) { i ->
                    val c = cats[i]
                    val on = c == s.filter
                    Box(
                        Modifier.skewX(-12f).background(if (on) N.ink else N.p(.84f)).border(1.dp, N.line)
                            .tap(s) { s.filter = c; s.haptic() }
                            .padding(horizontal = 8.dp, vertical = 3.dp)
                    ) { BasicText(c, style = mono(10f, if (on) N.mint else N.ink, bold = true).copy(shadow = null)) }
                }
            }
        }
        itemsIndexed(shown, key = { _, a -> a.key }) { i, a ->
            AppRow(s, i, a.category, "${(i + 1).toString().padStart(3, '0')} · ${if (a.shortcut) "WEB" else if (a.system) "SYS" else "USR"}",
                a.label, a.pkg, app = a, onLong = { s.appSheet(a) }) { s.launch(a) }
        }
    }
}

/** 検索欄（.search）: 入力中はノード移動のスワイプを奪わない */
@Composable
fun SearchBox(s: NodeState, placeholder: String, value: String, onChange: (String) -> Unit, count: String, page: String) {
    var focused by remember { mutableStateOf(false) }
    Row(Modifier.fillMaxWidth().padding(bottom = 3.dp), verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(6.dp)) {
        Box(
            Modifier.weight(1f).glow(N.c(.6f), 10f, focused).background(N.p(.85f)).border(1.dp, N.line)
                .navBlocker(s, page, null).padding(horizontal = 10.dp, vertical = 7.dp)
        ) {
            if (value.isEmpty()) BasicText(placeholder, style = BaseText.copy(color = N.muted, shadow = null))
            BasicTextField(
                value, onChange, singleLine = true,
                textStyle = BaseText.copy(color = N.hi, shadow = null),
                cursorBrush = SolidColor(N.ink),
                modifier = Modifier.fillMaxWidth().onFocusChanged { focused = it.isFocused },
            )
        }
        BasicText(count, style = mono(10f, N.ink))
    }
}

/**
 * 行（.row）: 左に斜めに切ったラベル、右に本文。3 行に 1 行は濃い青のグラデーション。
 * 押している間は本文が反転する（.row:active）。
 */
@Composable
fun AppRow(
    s: NodeState, index: Int, labB: String, labSmall: String, name: String, sub: String,
    app: App? = null, arrow: String = "▶", danger: Boolean = false, glyph: String? = null,
    icon: (@Composable () -> Unit)? = null,
    onLong: (() -> Unit)? = null, onTap: () -> Unit,
) {
    var down by remember { mutableStateOf(false) }
    val hiRow = index % 3 == 0
    Row(
        Modifier.fillMaxWidth().heightIn(min = 46.dp).pointerInput(onTap, onLong) {
            detectTapGestures(
                onPress = { down = true; tryAwaitRelease(); down = false },
                onLongPress = onLong?.let { f -> { _ -> s.haptic("long"); f() } },
                onTap = { onTap() },
            )
        }
    ) {
        // .lab
        Column(
            Modifier.width(92.dp).heightIn(min = 46.dp).graphicsLayer { shape = LabShape; clip = true }
                .background(if (danger) N.red else N.c(.14f))
                .drawBehind { if (!danger) drawRect(N.ink, size = Size(3.dp.toPx(), size.height)) }
                .padding(start = 8.dp, end = 14.dp, top = 5.dp, bottom = 4.dp),
            verticalArrangement = Arrangement.Center,
        ) {
            BasicText(labB, style = cond(13f, if (danger) Color.White else N.ink, FontWeight.ExtraBold, italic = true, spacing = .04f), maxLines = 1, overflow = TextOverflow.Ellipsis)
            BasicText(labSmall, style = mono(8.5f, if (danger) Color.White else N.mint2).copy(shadow = null), maxLines = 1, modifier = Modifier.graphicsLayer { alpha = .9f })
        }
        // .body（左に 10px 潜り込む）
        Row(
            Modifier.weight(1f).heightIn(min = 46.dp)
                // margin-left: -10px（ラベルの斜めの下に潜り込む）
                .layout { m, c ->
                    val k = 10.dp.roundToPx()
                    val p = m.measure(c.copy(minWidth = c.minWidth + k, maxWidth = c.maxWidth + k))
                    layout(p.width - k, p.height) { p.place(-k, 0) }
                }
                .background(
                    when {
                        down -> SolidColor(N.ink)
                        hiRow -> Brush.horizontalGradient(listOf(N.m(.94f), N.ml(.9f)))
                        else -> SolidColor(N.p(.88f))
                    }
                )
                .border(1.dp, N.i(.3f))
                .padding(start = 20.dp, end = 10.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(10.dp),
        ) {
            if (icon != null) icon()
            else if (app != null) AppIcon(s, app, 30f, radius = 8f, bg = N.i(.08f))
            else if (glyph != null) Box(Modifier.width(30.dp).clip(androidx.compose.foundation.shape.RoundedCornerShape(8.dp)).background(N.c(.22f)), contentAlignment = Alignment.Center) {
                BasicText(glyph, style = big(15f).copy(shadow = null))
            }
            Column(Modifier.weight(1f).padding(vertical = 6.dp)) {
                BasicText(name, style = BaseText.copy(fontSize = 14.sp, fontWeight = FontWeight.ExtraBold, color = if (down) N.paper else N.hi), maxLines = 1, overflow = TextOverflow.Ellipsis)
                BasicText(sub, style = mono(8.5f, if (down) N.mint2 else N.muted), maxLines = 1, overflow = TextOverflow.Ellipsis)
            }
            BasicText(arrow, style = mono(12f, N.muted), modifier = Modifier.padding(end = 0.dp))
        }
    }
}

