package app.mimi.player.ui.press

import android.graphics.Typeface
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.Immutable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.staticCompositionLocalOf
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.BlendMode
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.PlatformTextStyle
import androidx.compose.ui.text.TextLayoutResult
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.intl.LocaleList
import androidx.compose.ui.text.style.LineBreak
import androidx.compose.ui.text.style.LineHeightStyle
import androidx.compose.ui.text.style.TextMotion
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.em
import androidx.compose.ui.unit.sp
import java.util.Locale

@Immutable
data class PressColors(
    val canvas: Color,
    val paper: Color,
    val sleeve: Color,
    val inset: Color,
    val ink: Color,
    val sec: Color,
    val ter: Color,
    val hair: Color,
    val nickel: Color,
    val dark: Boolean,
) {
    val vinylBlend: BlendMode get() = if (dark) BlendMode.Screen else BlendMode.Multiply
    val vinylOpacity: Float get() = if (dark) .92f else 1f

    companion object {
        val Light = PressColors(
            Color(0xFFF1E8D8), Color(0xFFFBF5E9), Color(0xFFF7EEDC), Color(0xFFE7DEC9),
            Color(0xFF2B1C12), Color(0xFF7D6A57), Color(0xFFAD9C87), Color(0xFFD9CCB6),
            Color(0xFFBDB6AA), dark = false,
        )
        val Dark = PressColors(
            Color(0xFF1C140E), Color(0xFF2A1F16), Color(0xFF33271C), Color(0xFF140E0A),
            Color(0xFFF4EBDB), Color(0xFFB5A28C), Color(0xFF7F6E5C), Color(0xFF43352A),
            Color(0xFF8E867A), dark = true,
        )
    }
}

@Immutable
data class PressTintPair(val tint: Color, val deep: Color)

enum class PressTint(val light: PressTintPair, val dark: PressTintPair) {
    Persimmon(
        PressTintPair(Color(0xFFF25A1C), Color(0xFFB8320A)),
        PressTintPair(Color(0xFFFF7A3D), Color(0xFFF25A1C)),
    ),
    Bottle(
        PressTintPair(Color(0xFF0F8577), Color(0xFF075A52)),
        PressTintPair(Color(0xFF2FB3A2), Color(0xFF0F8577)),
    ),
    Plum(
        PressTintPair(Color(0xFF8E2F6B), Color(0xFF5C1643)),
        PressTintPair(Color(0xFFC458A0), Color(0xFF8E2F6B)),
    ),
    Citron(
        PressTintPair(Color(0xFFE3B505), Color(0xFFA97E00)),
        PressTintPair(Color(0xFFF2CB3A), Color(0xFFE3B505)),
    ),
    Cobalt(
        PressTintPair(Color(0xFF2D55C9), Color(0xFF173392)),
        PressTintPair(Color(0xFF6F8FF0), Color(0xFF2D55C9)),
    );

    fun colors(dark: Boolean): PressTintPair = if (dark) this.dark else light
}

object PressSpacing {
    val s1 = 4.dp
    val s2 = 8.dp
    val s3 = 12.dp
    val s4 = 16.dp
    val s5 = 20.dp
    val s6 = 24.dp
    val s7 = 32.dp
    val s8 = 40.dp
    val margin = 24.dp
    val chromeMargin = 20.dp
}

object PressRadii {
    val sleeve = 3.dp
    val small = 12.dp
    val card = 18.dp
    val sheet = 26.dp
    val pill = 999.dp
}

object PressSizes {
    val roundButton = 46.dp
    val largeRoundButton = 66.dp
    val pill = 46.dp
    val smallPill = 38.dp
    val chip = 34.dp
    val segment = 34.dp
    val switchWidth = 50.dp
    val switchHeight = 30.dp
    val search = 44.dp
    val tabs = 60.dp
    fun tabsBottom(safeAreaBottom: Dp): Dp = maxOf(8.dp, safeAreaBottom + 4.dp)
    fun tabsClear(safeAreaBottom: Dp): Dp = tabs + tabsBottom(safeAreaBottom) + 28.dp
}

enum class PressType { Display, Title, Section, Row, Body, Meta, Label, Numeral }

@Immutable
class PressTypography(
    colors: PressColors,
    serif: FontFamily = FontFamily.Serif,
    sans: FontFamily = FontFamily.SansSerif,
    mono: FontFamily = FontFamily.Monospace,
    numeralMono: FontFamily = mono,
) {
    private val base = TextStyle(
        platformStyle = PlatformTextStyle(includeFontPadding = false),
        lineHeightStyle = LineHeightStyle(LineHeightStyle.Alignment.Center, LineHeightStyle.Trim.None),
        lineBreak = LineBreak.Simple,
        localeList = LocaleList("zh-CN"),
        textMotion = TextMotion.Animated,
    )

    val display = base.copy(
        color = colors.ink, fontFamily = serif, fontWeight = FontWeight.Normal,
        fontSize = 38.sp, lineHeight = 41.8.sp, letterSpacing = (-.9).sp,
    )
    val title = display.copy(fontSize = 28.sp, lineHeight = 32.2.sp, letterSpacing = (-.5).sp)
    val section = display.copy(fontSize = 19.sp, lineHeight = 23.75.sp, letterSpacing = 0.sp)
    val row = display.copy(fontSize = 18.sp, lineHeight = 23.04.sp, letterSpacing = (-.2).sp)
    val body = base.copy(
        color = colors.ink, fontFamily = sans, fontWeight = FontWeight.Normal,
        fontSize = 15.5.sp, lineHeight = 23.25.sp, letterSpacing = 0.sp,
    )
    val meta = body.copy(color = colors.sec, fontSize = 13.5.sp, lineHeight = 18.9.sp)
    val label = base.copy(
        color = colors.sec, fontFamily = mono, fontWeight = FontWeight.SemiBold,
        fontSize = 11.sp, lineHeight = 11.sp, letterSpacing = .14.em,
    )
    val time = label.copy(letterSpacing = .04.em, fontFeatureSettings = "tnum")
    val numeral = label.copy(
        color = colors.ink, fontFamily = numeralMono, fontWeight = FontWeight.Medium, fontSize = 42.sp,
        lineHeight = 42.sp, letterSpacing = (-.04).em, fontFeatureSettings = "tnum",
    )

    operator fun get(role: PressType): TextStyle = when (role) {
        PressType.Display -> display
        PressType.Title -> title
        PressType.Section -> section
        PressType.Row -> row
        PressType.Body -> body
        PressType.Meta -> meta
        PressType.Label -> label
        PressType.Numeral -> numeral
    }
}

val LocalPressColors = staticCompositionLocalOf { PressColors.Light }
val LocalPressTypography = staticCompositionLocalOf { PressTypography(PressColors.Light) }
val LocalPressTint = staticCompositionLocalOf { PressTint.Persimmon.light }

object PressTheme {
    val colors: PressColors @Composable get() = LocalPressColors.current
    val typography: PressTypography @Composable get() = LocalPressTypography.current
    val tint: PressTintPair @Composable get() = LocalPressTint.current
    val resources: PressResources? @Composable get() = LocalPressResources.current
    val spacing get() = PressSpacing
    val radii get() = PressRadii
    val sizes get() = PressSizes
}

private val lightTypography = PressTypography(PressColors.Light)
private val darkTypography = PressTypography(PressColors.Dark)

@Composable
fun PressTheme(
    dark: Boolean,
    tint: PressTint = PressTint.Persimmon,
    content: @Composable () -> Unit,
) {
    val resources = LocalPressResources.current ?: loadedPressResources.collectAsState().value
    if (resources == null) {
        val context = LocalContext.current.applicationContext
        LaunchedEffect(context) { preloadPressResources(context) }
    }
    val typography = if (dark) resources?.darkTypography ?: darkTypography
        else resources?.lightTypography ?: lightTypography
    CompositionLocalProvider(
        LocalPressColors provides if (dark) PressColors.Dark else PressColors.Light,
        LocalPressTypography provides typography,
        LocalPressTint provides tint.colors(dark),
        LocalPressResources provides resources,
        LocalPressSerifTypeface provides (resources?.serif ?: Typeface.SERIF),
        content = content,
    )
}

@Composable
fun PressText(
    text: String,
    role: PressType,
    modifier: Modifier = Modifier,
    color: Color = Color.Unspecified,
    maxLines: Int = Int.MAX_VALUE,
    overflow: TextOverflow = TextOverflow.Clip,
    onTextLayout: ((TextLayoutResult) -> Unit)? = null,
) {
    val style = PressTheme.typography[role]
    PressStyledText(
        text = if (role == PressType.Label) text.uppercase(Locale.ROOT) else text,
        modifier = modifier,
        style = if (color == Color.Unspecified) style else style.copy(color = color),
        maxLines = maxLines,
        overflow = overflow,
        onTextLayout = onTextLayout,
    )
}
