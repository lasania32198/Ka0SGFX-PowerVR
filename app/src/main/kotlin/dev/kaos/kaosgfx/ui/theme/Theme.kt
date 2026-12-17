package dev.kaos.kaosgfx.ui.theme

import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.*
import androidx.compose.runtime.Composable
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp

val BgDark = Color(0xFF0D0F15)
val SurfaceDark = Color(0xFF161922)
val SurfaceVariantDark = Color(0xFF1E222E)
val PrimaryNeon = Color(0xFF00E5FF)
val PrimaryBlue = Color(0xFF4E80EE)
val AccentPurple = Color(0xFF7C4DFF)
val SuccessGreen = Color(0xFF00E676)
val WarningOrange = Color(0xFFFFAB00)
val ErrorRed = Color(0xFFFF5252)
val TextPrimary = Color(0xFFF0F2F8)
val TextSecondary = Color(0xFF8A93A6)

private val DarkColorScheme = darkColorScheme(
    primary = PrimaryNeon,
    onPrimary = Color.Black,
    primaryContainer = Color(0xFF004E5A),
    onPrimaryContainer = Color(0xFFB8F4FF),
    secondary = PrimaryBlue,
    onSecondary = Color.White,
    secondaryContainer = Color(0xFF22346B),
    onSecondaryContainer = Color(0xFFDDE5FF),
    tertiary = AccentPurple,
    onTertiary = Color.White,
    tertiaryContainer = Color(0xFF3A2480),
    onTertiaryContainer = Color(0xFFE6DEFF),
    background = BgDark,
    onBackground = TextPrimary,
    surface = SurfaceDark,
    onSurface = TextPrimary,
    surfaceVariant = SurfaceVariantDark,
    onSurfaceVariant = TextSecondary,
    surfaceContainerLowest = Color(0xFF0A0C11),
    surfaceContainerLow = Color(0xFF12151D),
    surfaceContainer = SurfaceDark,
    surfaceContainerHigh = SurfaceVariantDark,
    surfaceContainerHighest = Color(0xFF282D3B),
    outline = Color(0xFF5B6478),
    outlineVariant = Color(0xFF2E3445),
    error = ErrorRed,
    onError = Color.Black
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
private val ExpressiveTypography = Typography().let { base ->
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

@Composable
fun KaosGFXTheme(
    content: @Composable () -> Unit
) {
    MaterialTheme(
        colorScheme = DarkColorScheme,
        typography = ExpressiveTypography,
        shapes = ExpressiveShapes,
        content = content
    )
}
