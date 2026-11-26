@file:OptIn(androidx.compose.ui.text.ExperimentalTextApi::class)

package net.akakitune87.consolelauncher.ui

import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Shadow
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.Font
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontStyle
import androidx.compose.ui.text.font.FontVariation
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.em
import androidx.compose.ui.unit.sp
import net.akakitune87.consolelauncher.R

/**
 * NODE テーマのデザイントークン（style.css の html[data-theme="node"] から）。
 * CSS の px はそのまま dp / sp として扱う（WebView も 1 CSS px = 1 dp）。
 */
object N {
    // --c-rgb / --i-rgb / --p-rgb / --m-rgb / --ml-rgb / --d-rgb
    fun c(a: Float) = Color(57, 170, 255).copy(alpha = a)
    fun i(a: Float) = Color(159, 211, 255).copy(alpha = a)
    fun p(a: Float) = Color(3, 10, 28).copy(alpha = a)
    fun m(a: Float) = Color(12, 42, 92).copy(alpha = a)
    fun ml(a: Float) = Color(6, 20, 48).copy(alpha = a)
    fun d(a: Float) = Color(1, 6, 18).copy(alpha = a)

    val bgc = Color(0xFF010614)
    val ink = Color(0xFF9FD3FF)
    val ink2 = Color(0xFF62B4FF)
    val paper = Color(0xFF030A1C)
    val mint = Color(0xFF0C2A5C)
    val mint2 = Color(0xFF4CB8FF)
    val red = Color(0xFFFF5A3C)
    val muted = Color(0xFF4F72A0)
    val line = i(.4f)
    val cyan = Color(0xFF3AA8FF)
    val hi = Color(0xFFEAF5FF)
}

/** --f-big: Oxanium（可変フォント） */
val FBig = FontFamily(
    Font(R.font.oxanium, FontWeight.Medium, variationSettings = FontVariation.Settings(FontVariation.weight(500))),
    Font(R.font.oxanium, FontWeight.Bold, variationSettings = FontVariation.Settings(FontVariation.weight(700))),
    Font(R.font.oxanium, FontWeight.ExtraBold, variationSettings = FontVariation.Settings(FontVariation.weight(800))),
)

/** --f-cond: Chakra Petch */
val FCond = FontFamily(
    Font(R.font.chakra_petch_medium, FontWeight.Medium),
    Font(R.font.chakra_petch_bold, FontWeight.Bold),
    Font(R.font.chakra_petch_semibold_italic, FontWeight.SemiBold, FontStyle.Italic),
    Font(R.font.chakra_petch_bold_italic, FontWeight.Bold, FontStyle.Italic),
    // CSS の 800 italic は手元に無いので Bold Italic で代用（ブラウザも同じ合成をする）
    Font(R.font.chakra_petch_bold_italic, FontWeight.ExtraBold, FontStyle.Italic),
)

/** --f-mono: JetBrains Mono（可変フォント） */
val FMono = FontFamily(
    Font(R.font.jetbrains_mono, FontWeight.Normal, variationSettings = FontVariation.Settings(FontVariation.weight(400))),
    Font(R.font.jetbrains_mono, FontWeight.Bold, variationSettings = FontVariation.Settings(FontVariation.weight(700))),
)

/** --f-jp: 端末の Noto Sans CJK / --f-jp-title: 明朝（端末の Noto Serif CJK） */
val FJp = FontFamily.Default
val FJpTitle = FontFamily.Serif

/** .dark .page { text-shadow: 0 1px 3px rgba(0,0,0,.75) } */
val PageShadow = Shadow(Color.Black.copy(alpha = .75f), Offset(0f, 3f), 9f)

/** body の基本（13px, letter-spacing .03em, palt） */
val BaseText = TextStyle(
    color = N.ink,
    fontFamily = FJp,
    fontSize = 13.sp,
    letterSpacing = .03.em,
    fontFeatureSettings = "palt",
    shadow = PageShadow,
)

fun mono(size: Float, color: Color = N.ink, bold: Boolean = false, spacing: Float = 0f) = BaseText.copy(
    fontFamily = FMono, fontSize = size.sp, color = color,
    fontWeight = if (bold) FontWeight.Bold else FontWeight.Normal,
    letterSpacing = spacing.em, fontFeatureSettings = null,
)

fun big(size: Float, color: Color = N.hi, weight: FontWeight = FontWeight.Bold) = BaseText.copy(
    fontFamily = FBig, fontSize = size.sp, color = color, fontWeight = weight, letterSpacing = 0.em, fontFeatureSettings = null,
)

fun cond(size: Float, color: Color = N.ink, weight: FontWeight = FontWeight.Bold, italic: Boolean = false, spacing: Float = .12f) = BaseText.copy(
    fontFamily = FCond, fontSize = size.sp, color = color, fontWeight = weight,
    fontStyle = if (italic) FontStyle.Italic else FontStyle.Normal, letterSpacing = spacing.em, fontFeatureSettings = null,
)
