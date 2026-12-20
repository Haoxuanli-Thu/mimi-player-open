package app.mimi.player.ui.press

import android.content.Context
import android.content.res.Resources
import android.graphics.Paint
import android.graphics.Typeface
import android.graphics.fonts.Font
import android.graphics.fonts.FontFamily as AndroidFontFamily
import android.graphics.fonts.FontStyle
import android.os.Trace
import androidx.annotation.FontRes
import androidx.compose.runtime.Immutable
import androidx.compose.runtime.staticCompositionLocalOf
import androidx.compose.ui.text.ExperimentalTextApi
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.font.createFontFamilyResolver
import app.mimi.player.R
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.async
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock

@Immutable
class PressResources internal constructor(
    val serif: Typeface,
    val fieldItalic: Typeface,
    val mono500: Typeface,
    val mono600: Typeface,
    val zcool: Typeface,
    fontResolver: FontFamily.Resolver,
) {
    internal val serifFamily = FontFamily(serif)
    internal val mono500Family = FontFamily(mono500)
    internal val mono600Family = FontFamily(mono600)
    val zcoolFamily = FontFamily(zcool)

    private val warmTypefaces = listOf(
        serifFamily to FontWeight.Normal,
        mono500Family to FontWeight.Medium,
        mono600Family to FontWeight.SemiBold,
        zcoolFamily to FontWeight.Normal,
        FontFamily.SansSerif to FontWeight.Normal,
        FontFamily.SansSerif to FontWeight.Medium,
        FontFamily.SansSerif to FontWeight.SemiBold,
    ).associateWith { (family, weight) -> fontResolver.resolve(family, weight).value as Typeface }

    internal val lightTypography = typographyFor(PressColors.Light)
    internal val darkTypography = typographyFor(PressColors.Dark)

    private fun typographyFor(colors: PressColors) = PressTypography(
        colors, serif = serifFamily, mono = mono600Family, numeralMono = mono500Family,
    )

    internal fun typefaceFor(family: FontFamily?): Typeface? = when (family) {
        serifFamily -> serif
        mono500Family -> mono500
        mono600Family -> mono600
        zcoolFamily -> zcool
        else -> null
    }

    internal fun warmedTypeface(family: FontFamily?, weight: FontWeight): Typeface? =
        family?.let { warmTypefaces[it to weight] }
}

internal val LocalPressResources = staticCompositionLocalOf<PressResources?> { null }
internal val LocalPressSerifTypeface = staticCompositionLocalOf { Typeface.SERIF }
internal val loadedPressResources = MutableStateFlow<PressResources?>(null)
private val pressResourceLock = Mutex()

/** Starts during app startup. Font creation, bitmap decoding and drawable inflation run off-main. */
@OptIn(ExperimentalTextApi::class)
suspend fun preloadPressResources(context: Context): PressResources = pressResourceLock.withLock {
    loadedPressResources.value ?: coroutineScope {
        val app = context.applicationContext
        val typefaces = async(Dispatchers.IO) {
            Trace.beginSection("Mimi.Press.ResolveFonts")
            try {
                // Resolving a Typeface alone does not load the system CJK fallback used by
                // shelf labels. Shape a short label on this worker before the first measure.
                Paint(Paint.ANTI_ALIAS_FLAG).apply {
                    typeface = Typeface.SANS_SERIF
                    textLocale = java.util.Locale.SIMPLIFIED_CHINESE
                }.measureText("\u539f\u58f0")
                val resources = app.resources
                val serif = resources.pressTypeface(R.font.noto_serif_sc_400, 400, "serif")
                PressResources(
                    serif = serif,
                    fieldItalic = Typeface.create(serif, Typeface.ITALIC),
                    mono500 = resources.pressTypeface(R.font.jetbrains_mono_500, 500, "monospace"),
                    mono600 = resources.pressTypeface(R.font.jetbrains_mono_600, 600, "monospace"),
                    zcool = resources.pressTypeface(R.font.zcool_kuaile_regular, 400, "sans-serif"),
                    fontResolver = createFontFamilyResolver(app, Dispatchers.IO),
                )
            } finally {
                Trace.endSection()
            }
        }
        launch { preloadPressGrain(app) }
        launch { preloadCommonPressIcons(app) }
        launch { warmPressSurfaces(app.resources.displayMetrics.density, entryOnly = true) }
        typefaces.await()
    }.also { loadedPressResources.value = it }
}

private fun Resources.pressTypeface(@FontRes resource: Int, weight: Int, fallback: String): Typeface {
    val font = Font.Builder(this, resource).setWeight(weight).build()
    val family = AndroidFontFamily.Builder(font).build()
    return Typeface.CustomFallbackBuilder(family)
        .setSystemFallback(fallback)
        .setStyle(FontStyle(weight, FontStyle.FONT_SLANT_UPRIGHT))
        .build()
}
