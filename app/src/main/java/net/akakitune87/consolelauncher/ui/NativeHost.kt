package net.akakitune87.consolelauncher.ui

import android.widget.FrameLayout
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.wrapContentHeight
import androidx.compose.foundation.layout.consumeWindowInsets
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.safeDrawingPadding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.text.BasicText
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.ComposeView
import androidx.compose.ui.platform.ViewCompositionStrategy
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import kotlinx.coroutines.delay
import net.akakitune87.consolelauncher.HomeActivity
import org.json.JSONObject

/**
 * ネイティブ UI（Compose + AGSL）の入れ物。HomeActivity の root に載る。
 *  [背景 SurfaceView（AGSL）] の上に [ComposeView（透明）]。左下の SAFE タブは HomeActivity がさらに上に重ねる。
 */
class NativeHost(private val act: HomeActivity) {
    private val state = NodeState(act).also { it.load() }
    private val bg = NodeBackground(act, state)
    private val compose = ComposeView(act).apply {
        setViewCompositionStrategy(ViewCompositionStrategy.DisposeOnDetachedFromWindow)
        // 後ろに重なる SAFE タブにもインセット（ナビバーの高さ）が届くよう、ここで消費しない
        consumeWindowInsets = false
        setContent { NodeApp(state, bg, onFirstFrame = { act.onNativeFirstFrame() }) }
    }
    val view = FrameLayout(act).apply {
        addView(bg.view, FrameLayout.LayoutParams(-1, -1))
        addView(compose, FrameLayout.LayoutParams(-1, -1))
    }

    fun onEvent(type: String, data: JSONObject) = state.onEvent(type, data)

    fun dispose() {
        bg.release()
        compose.disposeComposition()
    }
}

@Composable
private fun NodeApp(s: NodeState, bg: NodeBackground, onFirstFrame: () -> Unit) {
    // 最初のコンポジションが例外なく終わったら起動完了（画面 OFF でフレームが来なくても判定できるように描画は待たない）
    LaunchedEffect(Unit) { onFirstFrame() }
    // 背景は表示中かつ画面 ON の時だけ動かす
    LaunchedEffect(s.visible, s.screenOn) { bg.setActive(s.visible && s.screenOn) }
    LaunchedEffect(s.fx) { bg.setQuality(s.fx) }
    // 端末情報は 15 秒ごと（表示中のみ）
    LaunchedEffect(s.visible) {
        while (s.visible) { delay(15_000); s.refreshDevice() }
    }
    Box(Modifier.fillMaxSize().nodeGestures(s)) {
        Hud(s)
        // #app: padding (inset+8) 12px
        Column(Modifier.fillMaxSize().safeDrawingPadding().padding(horizontal = 12.dp, vertical = 8.dp)) {
            AddressBar(s)
            Stage(s, Modifier.weight(1f).fillMaxWidth())
            Footer(s)
        }
        SheetHost(s)
        Toast(s, Modifier.align(Alignment.BottomCenter).safeDrawingPadding().padding(bottom = 110.dp))
    }
}

// ---------------------------------------------------------------- 未移植ノードの仮ページ

/** ページ見出し（.phead）。align: left / right / center、count は輪郭だけの大きな数字 */
@Composable
fun PageHead(en: String, jp: String, sub: String, count: String? = null, align: String = "left") {
    val h = when (align) { "right" -> Alignment.End; "center" -> Alignment.CenterHorizontally; else -> Alignment.Start }
    val countStyle = { size: Float -> big(size, N.ink.copy(alpha = .85f)).copy(shadow = null,
        drawStyle = androidx.compose.ui.graphics.drawscope.Stroke(width = 2.6f)) }
    Box(Modifier.fillMaxWidth().padding(start = 4.dp, end = 4.dp, top = 2.dp, bottom = 12.dp)) {
        Column(Modifier.fillMaxWidth(), horizontalAlignment = h) {
            Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                Box(Modifier.size(22.dp, 2.dp).glow(N.c(.6f), 10f).background(N.ink))
                BasicText(en, style = mono(9f, N.muted, spacing = .14f))
            }
            Row(verticalAlignment = Alignment.Top) {
                BasicText(jp, style = BaseText.copy(fontFamily = FJpTitle, fontWeight = FontWeight.ExtraBold, fontSize = if (align == "center") 36.sp else 40.sp, color = N.hi,
                    // h1 { line-height: 1.08 }（明朝の既定の行送りは高すぎる）
                    lineHeight = if (align == "center") (36 * 1.08).sp else (40 * 1.08).sp,
                    lineHeightStyle = androidx.compose.ui.text.style.LineHeightStyle(
                        androidx.compose.ui.text.style.LineHeightStyle.Alignment.Center, androidx.compose.ui.text.style.LineHeightStyle.Trim.None),
                    letterSpacing = androidx.compose.ui.unit.TextUnit(.05f, androidx.compose.ui.unit.TextUnitType.Em),
                    shadow = androidx.compose.ui.graphics.Shadow(N.c(.45f), Offset.Zero, 32f)),
                    // 行の高さを font-size × 1.08 に固定し、字面は中央に（はみ出しは描画のみ）
                    modifier = Modifier.padding(top = 2.dp)
                        .height(if (align == "center") (36 * 1.08).dp else (40 * 1.08).dp)
                        .wrapContentHeight(Alignment.CenterVertically, unbounded = true)
                        .drawBehind {
                        // h1::after: 中ほどを横切る細い光の線
                        val y = size.height * .58f
                        drawRect(
                            androidx.compose.ui.graphics.Brush.horizontalGradient(
                                0f to Color.Transparent, .15f to N.cyan.copy(alpha = .75f), .7f to N.cyan.copy(alpha = .75f), 1f to Color.Transparent,
                                startX = -6.dp.toPx(), endX = size.width + 12.dp.toPx()),
                            topLeft = Offset(-6.dp.toPx(), y), size = Size(size.width + 18.dp.toPx(), 1.dp.toPx()))
                    })
                if (count != null && align == "center") BasicText(count, style = countStyle(22f), modifier = Modifier.padding(start = 8.dp, top = 4.dp))
            }
            BasicText(sub, style = mono(9f, N.muted, spacing = .08f), modifier = Modifier.padding(top = 3.dp), maxLines = 1,
                overflow = androidx.compose.ui.text.style.TextOverflow.Ellipsis)
        }
        if (count != null && align != "center") {
            BasicText(count, style = countStyle(46f), modifier = Modifier.align(if (align == "right") Alignment.BottomStart else Alignment.BottomEnd).padding(bottom = 12.dp))
        }
    }
}

@Composable
fun StubPage(s: NodeState, id: String) {
    val n = NODES[id]!!
    val title = if (id == "folder") s.nav.curFolder()?.name ?: n.jp else n.jp
    Column(Modifier.fillMaxSize()) {
        PageHead("NODE://" + s.nav.pathOf(id).uppercase(), title, "NOT PORTED YET · ネイティブ版は移植中")
        BasicText(
            "このノードはまだネイティブ版に移植していません。\nWebView 版に切り替えると今まで通り使えます。",
            style = BaseText.copy(color = N.hi, fontSize = 12.sp), modifier = Modifier.padding(horizontal = 4.dp, vertical = 8.dp),
        )
        StubButton(s, "WEB", "UI", "WebView UI に切り替え", "従来版（設定 → NATIVE でまた戻せます）") {
            s.haptic("confirm"); s.act.setUiMode("web")
        }
        if (id == "settings") {
            StubButton(s, "RETURN", "SAFE MODE", "普段のランチャーに戻す", "ネイティブのセーフモード画面を開く", danger = true) { s.escapeToStock() }
        }
    }
}

/** .row（左にラベル、右に本文） */
@Composable
private fun StubButton(s: NodeState, en: String, small: String, name: String, sub: String, danger: Boolean = false, onTap: () -> Unit) {
    Row(Modifier.fillMaxWidth().padding(top = 6.dp).tap(s, onTap = onTap)) {
        Column(
            Modifier.width(62.dp).background(if (danger) N.red else N.c(.14f))
                .drawBehind { if (!danger) drawRect(N.ink, size = Size(3.dp.toPx(), size.height)) }
                .padding(horizontal = 8.dp, vertical = 8.dp)
        ) {
            BasicText(en, style = mono(10f, if (danger) Color.White else N.ink, bold = true))
            BasicText(small, style = mono(8f, if (danger) Color.White else N.mint2))
        }
        Column(
            Modifier.weight(1f).background(N.p(.88f)).border(1.dp, N.i(.3f)).padding(horizontal = 10.dp, vertical = 8.dp)
        ) {
            BasicText(name, style = BaseText.copy(color = N.hi, fontWeight = FontWeight.Bold))
            BasicText(sub, style = mono(9f, N.muted))
        }
    }
}
