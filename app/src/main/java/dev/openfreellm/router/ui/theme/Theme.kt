package dev.openfreellm.router.ui.theme

import androidx.compose.foundation.isSystemInDarkTheme
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Typography
import androidx.compose.material3.darkColorScheme
import androidx.compose.material3.lightColorScheme
import androidx.compose.runtime.Composable
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.sp

// Exact FreeLLMAPI GitHub editorial palette (crisp white/black minimalist aesthetic)
val InkBlack = Color(0xFF0A0A0A)
val InkMuted = Color(0xFF6B7280)
val HairlineLight = Color(0xFFE5E7EB)
val SurfaceSubtleLight = Color(0xFFF8F9FA)

val EmeraldHealthy = Color(0xFF16A34A)
val ReliabilityGreen = Color(0xFF22C55E)
val SpeedBlue = Color(0xFF3B82F6)
val IntelPurple = Color(0xFF8B5CF6)
val ToolsBadgeBg = Color(0xFFF3E8FF)
val ToolsBadgeText = Color(0xFF7E22CE)
val VisionBadgeBg = Color(0xFFE0F2FE)
val VisionBadgeText = Color(0xFF0369A1)
val AmberPressure = Color(0xFFD97706)
val RoseIssue = Color(0xFFDC2626)

// Legacy aliases kept so existing imports stay clean
val EmeraldPrimary = EmeraldHealthy
val SkyAccent = SpeedBlue
val AmberWarning = AmberPressure
val RoseError = RoseIssue
val VioletFusion = IntelPurple

// Vibrant segment palette for the Monthly Token Budget stacked bar (matches github-hero.png)
val BudgetSegmentColors = listOf(
    Color(0xFFEF4444), // Red
    Color(0xFFF97316), // Orange
    Color(0xFF3B82F6), // Blue
    Color(0xFF0A0A0A), // Black
    Color(0xFF14B8A6), // Teal
    Color(0xFF8B5CF6), // Purple
    Color(0xFFEAB308), // Yellow
    Color(0xFF22C55E), // Green
    Color(0xFFEC4899), // Pink
    Color(0xFF06B6D4)  // Cyan
)

private val LightPalette = lightColorScheme(
    primary = InkBlack,
    onPrimary = Color.White,
    primaryContainer = Color(0xFF171717),
    onPrimaryContainer = Color.White,
    secondary = SpeedBlue,
    onSecondary = Color.White,
    secondaryContainer = Color(0xFFEFF6FF),
    onSecondaryContainer = Color(0xFF1D4ED8),
    tertiary = IntelPurple,
    onTertiary = Color.White,
    tertiaryContainer = ToolsBadgeBg,
    onTertiaryContainer = ToolsBadgeText,
    background = Color(0xFFFFFFFF),
    onBackground = InkBlack,
    surface = Color(0xFFFFFFFF),
    onSurface = InkBlack,
    surfaceVariant = Color(0xFFF3F4F6),
    onSurfaceVariant = InkMuted,
    outline = HairlineLight,
    error = RoseIssue,
    onError = Color.White
)

private val DarkPalette = darkColorScheme(
    primary = Color(0xFFFAFAFA),
    onPrimary = InkBlack,
    primaryContainer = Color(0xFF262626),
    onPrimaryContainer = Color(0xFFFAFAFA),
    secondary = Color(0xFF60A5FA),
    onSecondary = Color(0xFF0A0A0A),
    secondaryContainer = Color(0xFF1E3A5F),
    onSecondaryContainer = Color(0xFFBFDBFE),
    tertiary = Color(0xFFA78BFA),
    onTertiary = Color(0xFF0A0A0A),
    tertiaryContainer = Color(0xFF2E1065),
    onTertiaryContainer = Color(0xFFEDE9FE),
    background = Color(0xFF0A0A0A),
    onBackground = Color(0xFFFAFAFA),
    surface = Color(0xFF121212),
    onSurface = Color(0xFFFAFAFA),
    surfaceVariant = Color(0xFF1F1F23),
    onSurfaceVariant = Color(0xFFA1A1AA),
    outline = Color(0xFF27272A),
    error = Color(0xFFF87171),
    onError = InkBlack
)

private val AppTypography = Typography(
    headlineSmall = TextStyle(fontWeight = FontWeight.Bold, fontSize = 24.sp, letterSpacing = (-0.5).sp),
    titleLarge = TextStyle(fontWeight = FontWeight.Bold, fontSize = 20.sp, letterSpacing = (-0.3).sp),
    titleMedium = TextStyle(fontWeight = FontWeight.SemiBold, fontSize = 15.sp, letterSpacing = (-0.1).sp),
    titleSmall = TextStyle(fontWeight = FontWeight.SemiBold, fontSize = 13.sp),
    bodyMedium = TextStyle(fontSize = 14.sp, lineHeight = 20.sp),
    bodySmall = TextStyle(fontSize = 12.sp, lineHeight = 17.sp),
    labelMedium = TextStyle(fontWeight = FontWeight.Medium, fontSize = 12.sp, fontFamily = FontFamily.SansSerif),
    labelSmall = TextStyle(fontWeight = FontWeight.Medium, fontSize = 11.sp)
)

@Composable
fun FreeLlmApiTheme(
    themeMode: String = "light",
    content: @Composable () -> Unit
) {
    val useDark = when (themeMode.lowercase()) {
        "dark" -> true
        "light" -> false
        else -> isSystemInDarkTheme()
    }
    MaterialTheme(
        colorScheme = if (useDark) DarkPalette else LightPalette,
        typography = AppTypography,
        content = content
    )
}
