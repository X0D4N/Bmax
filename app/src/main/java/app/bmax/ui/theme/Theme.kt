package app.bmax.ui.theme

import androidx.compose.animation.core.CubicBezierEasing
import androidx.compose.animation.core.Spring
import androidx.compose.animation.core.spring
import androidx.compose.animation.core.tween
import androidx.compose.foundation.isSystemInDarkTheme
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.darkColorScheme
import androidx.compose.material3.lightColorScheme
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.Immutable
import androidx.compose.runtime.staticCompositionLocalOf
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.ExperimentalTextApi
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.Font
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontVariation
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.em
import androidx.compose.ui.unit.sp
import app.bmax.R

@Immutable
data class Palette(
    val bg: Color,
    val surface: Color,
    val raised: Color,
    val ink: Color,
    val muted: Color,
    val faint: Color,
    val line: Color,
    val accent: Color,
    val onAccent: Color,
    val good: Color,
    val dark: Boolean,
)

private val Light = Palette(
    bg = Color(0xFFF2F0E9), surface = Color(0xFFFAF9F4), raised = Color(0xFFE8E5DA),
    ink = Color(0xFF141412), muted = Color(0xFF6B6961), faint = Color(0xFFA3A096), line = Color(0xFFDAD6CA),
    accent = Color(0xFFFF4F1A), onAccent = Color(0xFFFFFFFF), good = Color(0xFF2E7A4D), dark = false,
)

private val Dark = Palette(
    bg = Color(0xFF0C0C0B), surface = Color(0xFF151513), raised = Color(0xFF1F1E1B),
    ink = Color(0xFFEEECE4), muted = Color(0xFF8F8D84), faint = Color(0xFF5A5852), line = Color(0xFF2A2925),
    accent = Color(0xFFFF6A3D), onAccent = Color(0xFF0C0C0B), good = Color(0xFF5DC48B), dark = true,
)

@OptIn(ExperimentalTextApi::class)
private fun sans(weight: Int) = Font(
    R.font.instrument_sans, FontWeight(weight),
    variationSettings = FontVariation.Settings(FontVariation.weight(weight)),
)

@OptIn(ExperimentalTextApi::class)
private fun mono(weight: Int) = Font(
    R.font.jetbrains_mono, FontWeight(weight),
    variationSettings = FontVariation.Settings(FontVariation.weight(weight)),
)

val Sans = FontFamily(sans(400), sans(500), sans(600), sans(700))
val Mono = FontFamily(mono(400), mono(500), mono(600))

@Immutable
data class Type(
    val display: TextStyle = TextStyle(fontFamily = Sans, fontWeight = FontWeight(640), fontSize = 54.sp, lineHeight = 54.sp, letterSpacing = (-0.045).em),
    val title: TextStyle = TextStyle(fontFamily = Sans, fontWeight = FontWeight.SemiBold, fontSize = 32.sp, lineHeight = 34.sp, letterSpacing = (-0.03).em),
    val heading: TextStyle = TextStyle(fontFamily = Sans, fontWeight = FontWeight.SemiBold, fontSize = 21.sp, lineHeight = 26.sp, letterSpacing = (-0.015).em),
    val body: TextStyle = TextStyle(fontFamily = Sans, fontWeight = FontWeight.Normal, fontSize = 16.sp, lineHeight = 24.sp),
    val bodyStrong: TextStyle = TextStyle(fontFamily = Sans, fontWeight = FontWeight.Medium, fontSize = 16.sp, lineHeight = 22.sp),
    val label: TextStyle = TextStyle(fontFamily = Sans, fontWeight = FontWeight.Medium, fontSize = 14.sp, lineHeight = 18.sp),
    val small: TextStyle = TextStyle(fontFamily = Sans, fontWeight = FontWeight.Normal, fontSize = 13.sp, lineHeight = 18.sp),
    val meta: TextStyle = TextStyle(fontFamily = Mono, fontWeight = FontWeight.Medium, fontSize = 11.sp, lineHeight = 14.sp, letterSpacing = 0.06.em),
    val data: TextStyle = TextStyle(fontFamily = Mono, fontWeight = FontWeight.Normal, fontSize = 13.sp, lineHeight = 19.sp),
)

object Motion {
    val easeOut = CubicBezierEasing(0.22f, 1f, 0.36f, 1f)
    fun <T> snappy() = spring<T>(dampingRatio = 0.86f, stiffness = 420f)
    fun <T> soft() = spring<T>(dampingRatio = Spring.DampingRatioLowBouncy, stiffness = Spring.StiffnessMediumLow)
    fun <T> fade(ms: Int = 240) = tween<T>(ms, easing = easeOut)
}

val LocalPalette = staticCompositionLocalOf { Light }
val LocalType = staticCompositionLocalOf { Type() }

object Bmax {
    val colors: Palette @Composable get() = LocalPalette.current
    val type: Type @Composable get() = LocalType.current
}

@Composable
fun BmaxTheme(dark: Boolean = isSystemInDarkTheme(), content: @Composable () -> Unit) {
    val p = if (dark) Dark else Light
    val scheme = if (dark) darkColorScheme(primary = p.accent, onPrimary = p.onAccent, background = p.bg, surface = p.surface, onSurface = p.ink, onBackground = p.ink, outline = p.line)
                 else lightColorScheme(primary = p.accent, onPrimary = p.onAccent, background = p.bg, surface = p.surface, onSurface = p.ink, onBackground = p.ink, outline = p.line)
    CompositionLocalProvider(LocalPalette provides p, LocalType provides Type()) {
        MaterialTheme(colorScheme = scheme, content = content)
    }
}
