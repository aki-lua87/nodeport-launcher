package net.akakitune87.consolelauncher.ui

import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.core.CubicBezierEasing
import androidx.compose.animation.core.tween
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.slideInVertically
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ColumnScope
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.safeDrawingPadding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.text.BasicText
import androidx.compose.foundation.text.BasicTextField
import androidx.compose.foundation.text.KeyboardActions
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.verticalScroll
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.platform.LocalConfiguration
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import kotlinx.coroutines.delay

/** アクションシートの中身（app.js openSheet と同じ: 見出し＋本文） */
class SheetSpec(val title: String, val sub: String = "", val app: App? = null, val body: @Composable ColumnScope.() -> Unit)

private val EaseSheet = CubicBezierEasing(.2f, .9f, .2f, 1f)

/** 画面下に出るシート。背景（スクリム）タップで閉じる */
@Composable
fun SheetHost(s: NodeState) {
    val spec = s.sheet
    AnimatedVisibility(spec != null, enter = fadeIn(tween(150)), exit = fadeOut(tween(120))) {
        Box(Modifier.fillMaxSize().background(N.d(.55f)).pointerInput(Unit) {
            awaitPointerEventScope { while (true) { val e = awaitPointerEvent(); if (e.changes.all { !it.pressed && it.previousPressed }) { if (e.changes.none { it.isConsumed }) s.closeSheet() } } }
        })
    }
    if (spec == null) return
    val maxH = LocalConfiguration.current.screenHeightDp * .7f
    Box(Modifier.fillMaxSize().safeDrawingPadding().padding(12.dp), contentAlignment = Alignment.BottomCenter) {
        // key: 中身が入れ替わる（シートからシートへ）たびに出現アニメーションをやり直す
        androidx.compose.runtime.key(spec) {
            var shown by remember { mutableStateOf(false) }
            LaunchedEffect(Unit) { shown = true }
            AnimatedVisibility(shown, enter = slideInVertically(tween(280, easing = EaseSheet)) { it / 8 } + fadeIn(tween(280, easing = EaseSheet))) {
                Column(
                    Modifier.fillMaxWidth().heightIn(max = maxH.dp)
                        .glow(N.c(.25f), 30f)
                        .background(N.paper)
                        .border(2.dp, N.ink)
                        // シート内のタップがスクリムに抜けないように
                        .pointerInput(Unit) { awaitPointerEventScope { while (true) { awaitPointerEvent().changes.forEach { if (!it.pressed) it.consume() } } } }
                        .verticalScroll(rememberScrollState())
                ) {
                    Row(
                        Modifier.fillMaxWidth().background(N.c(.12f)).padding(horizontal = 12.dp, vertical = 10.dp),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(10.dp),
                    ) {
                        spec.app?.let { AppIcon(s, it, 36f, radius = 9f) }
                        Column(Modifier.weight(1f)) {
                            BasicText(spec.title, style = BaseText.copy(fontSize = 15.sp, fontWeight = FontWeight.Bold, color = N.hi, shadow = null), maxLines = 1, overflow = TextOverflow.Ellipsis)
                            // .sheet-head small は NODE でも --mint（濃紺）のまま＝ほぼ見えない（現行どおり）
                            if (spec.sub.isNotEmpty()) BasicText(spec.sub, style = mono(9f, N.mint).copy(shadow = null), maxLines = 1, overflow = TextOverflow.Ellipsis)
                        }
                    }
                    Column(Modifier.fillMaxWidth().padding(8.dp), verticalArrangement = Arrangement.spacedBy(5.dp)) { spec.body(this) }
                }
            }
        }
    }
}

/** シートの行ボタン（#shBody .act） */
@Composable
fun Act(s: NodeState, label: String, sub: String, red: Boolean = false, onClick: () -> Unit) {
    var down by remember { mutableStateOf(false) }
    Row(
        Modifier.fillMaxWidth()
            .then(if (red) Modifier.glow(Color(255, 70, 60).copy(alpha = .4f), 12f) else Modifier)
            .background(if (red) N.red else if (down) N.ink else N.p(.84f))
            .border(1.dp, if (red) N.red else N.line)
            .pointerInput(onClick) {
                detectTapGestures(
                    onPress = { down = true; tryAwaitRelease(); down = false },
                    onTap = { s.haptic(); onClick() },
                )
            }
            .padding(horizontal = 12.dp, vertical = 11.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.SpaceBetween,
    ) {
        val fg = if (red) Color.White else if (down) N.mint else N.hi
        BasicText(label, style = BaseText.copy(fontSize = 13.sp, fontWeight = FontWeight.ExtraBold, color = fg, shadow = null), maxLines = 1, overflow = TextOverflow.Ellipsis, modifier = Modifier.weight(1f, fill = false))
        BasicText(sub, style = mono(9f, if (red) Color.White else N.muted).copy(shadow = null), modifier = Modifier.padding(start = 8.dp))
    }
}

/** シート内の入力欄（#shBody input）。開いた時にフォーカス */
@Composable
fun SheetInput(value: String, onChange: (String) -> Unit, placeholder: String, max: Int, focus: Boolean = true, onDone: (() -> Unit)? = null) {
    val fr = remember { FocusRequester() }
    if (focus) LaunchedEffect(Unit) { delay(50); runCatching { fr.requestFocus() } }
    Box(Modifier.fillMaxWidth().background(N.p(.85f)).border(1.dp, N.line).padding(10.dp)) {
        if (value.isEmpty()) BasicText(placeholder, style = BaseText.copy(fontSize = 14.sp, color = N.muted, shadow = null))
        BasicTextField(
            value, { onChange(it.take(max)) },
            singleLine = true,
            textStyle = BaseText.copy(fontSize = 14.sp, color = N.hi, shadow = null),
            cursorBrush = SolidColor(N.ink),
            keyboardOptions = KeyboardOptions(imeAction = ImeAction.Done),
            keyboardActions = KeyboardActions(onDone = { onDone?.invoke() }),
            modifier = Modifier.fillMaxWidth().focusRequester(fr),
        )
    }
}
