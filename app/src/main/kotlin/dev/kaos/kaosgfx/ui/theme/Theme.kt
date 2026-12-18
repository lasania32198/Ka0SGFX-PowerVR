package dev.kaos.kaosgfx.ui.theme

import android.app.Activity
import android.os.Build
import androidx.compose.foundation.isSystemInDarkTheme
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.*
import androidx.compose.runtime.Composable
import androidx.compose.runtime.SideEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalView
import androidx.compose.ui.text.ExperimentalTextApi
import androidx.compose.ui.text.font.Font
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontVariation
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.core.view.WindowCompat
import dev.kaos.kaosgfx.R

/**
 * Live palette. The names below are kept from the original fixed theme so every screen
 * keeps compiling, but they now read from the active (Monet / dynamic) colour scheme.
 */
private object Palette {
    var scheme: ColorScheme by mutableStateOf(NeonDarkScheme)
}

val BgDark: Color get() = Palette.scheme.background
val SurfaceDark: Color get() = Palette.scheme.surfaceContainer
val SurfaceVariantDark: Color get() = Palette.scheme.surfaceContainerHigh
val PrimaryNeon: Color get() = Palette.scheme.primary
val OnNeon: Color get() = Palette.scheme.onPrimary
val PrimaryBlue: Color get() = Palette.scheme.secondary
val AccentPurple: Color get() = Palette.scheme.tertiary
val TextPrimary: Color get() = Palette.scheme.onSurface
val TextSecondary: Color get() = Palette.scheme.onSurfaceVariant
val SuccessGreen = Color(0xFF00C853)
val WarningOrange = Color(0xFFFFAB00)
val ErrorRed = Color(0xFFFF5252)

/** Fallback when the device has no dynamic colour (Android 11 and older). */
private val NeonDarkScheme = darkColorScheme(
    primary = Color(0xFF00E5FF),
    onPrimary = Color.Black,
    primaryContainer = Color(0xFF004E5A),
    onPrimaryContainer = Color(0xFFB8F4FF),
    secondary = Color(0xFF4E80EE),
    onSecondary = Color.White,
    secondaryContainer = Color(0xFF22346B),
    onSecondaryContainer = Color(0xFFDDE5FF),
    tertiary = Color(0xFF7C4DFF),
    onTertiary = Color.White,
    tertiaryContainer = Color(0xFF3A2480),
    onTertiaryContainer = Color(0xFFE6DEFF),
    background = Color(0xFF0D0F15),
    onBackground = Color(0xFFF0F2F8),
    surface = Color(0xFF161922),
    onSurface = Color(0xFFF0F2F8),
    surfaceVariant = Color(0xFF1E222E),
    onSurfaceVariant = Color(0xFF8A93A6),
    surfaceContainerLowest = Color(0xFF0A0C11),
    surfaceContainerLow = Color(0xFF12151D),
    surfaceContainer = Color(0xFF161922),
    surfaceContainerHigh = Color(0xFF1E222E),
    surfaceContainerHighest = Color(0xFF282D3B),
    outline = Color(0xFF5B6478),
    outlineVariant = Color(0xFF2E3445),
    error = ErrorRed,
    onError = Color.Black
)

private val NeonLightScheme = lightColorScheme(
    primary = Color(0xFF006874),
    onPrimary = Color.White,
    primaryContainer = Color(0xFF97F0FF),
    onPrimaryContainer = Color(0xFF001F24),
    secondary = Color(0xFF3F5FB5),
    tertiary = Color(0xFF6A3FD8)
)

/** Big, friendly corners: the Expressive shape scale. */
private val ExpressiveShapes = Shapes(
    extraSmall = RoundedCornerShape(10.dp),
    small = RoundedCornerShape(16.dp),
    medium = RoundedCornerShape(24.dp),
    large = RoundedCornerShape(32.dp),
    extraLarge = RoundedCornerShape(44.dp)
)

/** Heavier, more emphasised type. */
@OptIn(ExperimentalTextApi::class)
private val AppFont = FontFamily(
    listOf(400, 500, 700, 800).map { w ->
        Font(
            resId = R.font.google_sans_flex,
            weight = FontWeight(w),
            variationSettings = FontVariation.Settings(FontVariation.weight(w), FontVariation.Setting("ROND", 0f))
        )
    }
)

private val ExpressiveTypography = Typography().withFont(AppFont).let { base ->
    base.copy(
        displaySmall = base.displaySmall.copy(fontWeight = FontWeight.Black),
        headlineLarge = base.headlineLarge.copy(fontWeight = FontWeight.ExtraBold),
        headlineMedium = base.headlineMedium.copy(fontWeight = FontWeight.ExtraBold),
        headlineSmall = base.headlineSmall.copy(fontWeight = FontWeight.Bold),
        titleLarge = base.titleLarge.copy(fontWeight = FontWeight.Bold),
        titleMedium = base.titleMedium.copy(fontWeight = FontWeight.Bold),
        titleSmall = base.titleSmall.copy(fontWeight = FontWeight.SemiBold),
        labelLarge = base.labelLarge.copy(fontWeight = FontWeight.Bold),
        labelMedium = base.labelMedium.copy(fontWeight = FontWeight.SemiBold)
    )
}

/** Applies [family] to every text style. */
private fun Typography.withFont(family: FontFamily) = copy(
    displayLarge = displayLarge.copy(fontFamily = family),
    displayMedium = displayMedium.copy(fontFamily = family),
    displaySmall = displaySmall.copy(fontFamily = family),
    headlineLarge = headlineLarge.copy(fontFamily = family),
    headlineMedium = headlineMedium.copy(fontFamily = family),
    headlineSmall = headlineSmall.copy(fontFamily = family),
    titleLarge = titleLarge.copy(fontFamily = family),
    titleMedium = titleMedium.copy(fontFamily = family),
    titleSmall = titleSmall.copy(fontFamily = family),
    bodyLarge = bodyLarge.copy(fontFamily = family),
    bodyMedium = bodyMedium.copy(fontFamily = family),
    bodySmall = bodySmall.copy(fontFamily = family),
    labelLarge = labelLarge.copy(fontFamily = family),
    labelMedium = labelMedium.copy(fontFamily = family),
    labelSmall = labelSmall.copy(fontFamily = family)
)

@Composable
fun KaosGFXTheme(
    content: @Composable () -> Unit
) {
    val dark = isSystemInDarkTheme()
    val context = LocalContext.current
    val scheme = when {
        Build.VERSION.SDK_INT >= Build.VERSION_CODES.S ->
            if (dark) dynamicDarkColorScheme(context) else dynamicLightColorScheme(context)
        dark -> NeonDarkScheme
        else -> NeonLightScheme
    }
    // Set before content so children read the new palette in the same frame.
    if (Palette.scheme != scheme) Palette.scheme = scheme

    val view = LocalView.current
    if (!view.isInEditMode) {
        SideEffect {
            val window = (view.context as? Activity)?.window
            if (window != null) {
                val controller = WindowCompat.getInsetsController(window, view)
                controller.isAppearanceLightStatusBars = !dark
                controller.isAppearanceLightNavigationBars = !dark
            }
        }
    }

    MaterialTheme(
        colorScheme = scheme,
        typography = ExpressiveTypography,
        shapes = ExpressiveShapes,
        content = content
    )
}
