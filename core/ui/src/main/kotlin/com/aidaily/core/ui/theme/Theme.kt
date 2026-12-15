package com.aidaily.core.ui.theme

import androidx.compose.foundation.isSystemInDarkTheme
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Shapes
import androidx.compose.material3.Typography
import androidx.compose.material3.darkColorScheme
import androidx.compose.material3.lightColorScheme
import androidx.compose.runtime.Composable
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp

/** 日常的“纸与松针”色板：暖纸底、墨绿主色、陶土色只用于需要留意的风险。 */
object DailyPalette {
    val Paper = Color(0xFFF6F1E7)
    val PaperDeep = Color(0xFFECE5D6)
    val Card = Color(0xFFFFFDF8)
    val Ink = Color(0xFF1C2A23)
    val InkSoft = Color(0xFF5E6C62)
    val Pine = Color(0xFF245C44)
    val PineDeep = Color(0xFF173D2E)
    val PinePale = Color(0xFFDCE9DD)
    val Terracotta = Color(0xFFB45F40)
    val TerracottaPale = Color(0xFFF4DFD2)
    val Ochre = Color(0xFF9A7334)
    val OchrePale = Color(0xFFF3E7CE)
    val Danger = Color(0xFFB34038)
    val DangerPale = Color(0xFFF8DEDA)
    val Line = Color(0xFFDCD4C4)
    val Mist = Color(0xFFEFEADB)
    val Night = Color(0xFF111814)
    val NightSurface = Color(0xFF19231E)
    val NightRaised = Color(0xFF243129)
    val NightInk = Color(0xFFE8EDE4)
    val NightSoft = Color(0xFFB5C0B6)
    val NightPine = Color(0xFF93C6A8)
    val NightPineDeep = Color(0xFF214B39)
    val NightLine = Color(0xFF3A4A40)
}

private val LightColors = lightColorScheme(
    primary = DailyPalette.Pine,
    onPrimary = DailyPalette.Card,
    primaryContainer = DailyPalette.PinePale,
    onPrimaryContainer = DailyPalette.PineDeep,
    secondary = DailyPalette.Terracotta,
    onSecondary = Color.White,
    secondaryContainer = DailyPalette.TerracottaPale,
    onSecondaryContainer = Color(0xFF542A1B),
    tertiary = DailyPalette.Ochre,
    onTertiary = Color.White,
    tertiaryContainer = DailyPalette.OchrePale,
    onTertiaryContainer = Color(0xFF483312),
    background = DailyPalette.Paper,
    onBackground = DailyPalette.Ink,
    surface = DailyPalette.Card,
    onSurface = DailyPalette.Ink,
    surfaceVariant = DailyPalette.Mist,
    onSurfaceVariant = DailyPalette.InkSoft,
    surfaceContainer = DailyPalette.Card,
    surfaceContainerHigh = DailyPalette.Mist,
    surfaceContainerLow = DailyPalette.Card,
    surfaceContainerHighest = DailyPalette.PaperDeep,
    outline = DailyPalette.Line,
    outlineVariant = Color(0xFFE8E1D3),
    error = DailyPalette.Danger,
    onError = Color.White,
    errorContainer = DailyPalette.DangerPale,
    onErrorContainer = Color(0xFF4F1511),
    scrim = Color.Black,
)

private val DarkColors = darkColorScheme(
    primary = DailyPalette.NightPine,
    onPrimary = Color(0xFF0C2B1C),
    primaryContainer = DailyPalette.NightPineDeep,
    onPrimaryContainer = Color(0xFFC7EBD6),
    secondary = Color(0xFFE3A789),
    onSecondary = Color(0xFF432014),
    secondaryContainer = Color(0xFF4B2F25),
    onSecondaryContainer = Color(0xFFFBDCCD),
    tertiary = Color(0xFFDDBB7A),
    onTertiary = Color(0xFF3E2E0F),
    tertiaryContainer = Color(0xFF4A3A20),
    onTertiaryContainer = Color(0xFFF3E1BA),
    background = DailyPalette.Night,
    onBackground = DailyPalette.NightInk,
    surface = DailyPalette.NightSurface,
    onSurface = DailyPalette.NightInk,
    surfaceVariant = DailyPalette.NightRaised,
    onSurfaceVariant = DailyPalette.NightSoft,
    surfaceContainer = DailyPalette.NightSurface,
    surfaceContainerHigh = DailyPalette.NightRaised,
    surfaceContainerLow = DailyPalette.NightSurface,
    surfaceContainerHighest = Color(0xFF2E3D34),
    outline = DailyPalette.NightLine,
    outlineVariant = Color(0xFF2D3A32),
    error = Color(0xFFFFB4AB),
    onError = Color(0xFF690005),
    errorContainer = Color(0xFF7B2420),
    onErrorContainer = Color(0xFFFFDAD6),
    scrim = Color.Black,
)

private val Sans = FontFamily.SansSerif
private val Serif = FontFamily.Serif

private val DailyTypography = Typography(
    displayLarge = TextStyle(
        fontFamily = Serif, fontWeight = FontWeight.Medium,
        fontSize = 44.sp, lineHeight = 52.sp, letterSpacing = (-0.5).sp,
    ),
    displayMedium = TextStyle(
        fontFamily = Serif, fontWeight = FontWeight.Medium,
        fontSize = 36.sp, lineHeight = 44.sp, letterSpacing = (-0.2).sp,
    ),
    displaySmall = TextStyle(
        fontFamily = Serif, fontWeight = FontWeight.Medium,
        fontSize = 30.sp, lineHeight = 38.sp,
    ),
    headlineLarge = TextStyle(
        fontFamily = Serif, fontWeight = FontWeight.Medium,
        fontSize = 29.sp, lineHeight = 38.sp,
    ),
    headlineMedium = TextStyle(
        fontFamily = Serif, fontWeight = FontWeight.Medium,
        fontSize = 25.sp, lineHeight = 34.sp,
    ),
    headlineSmall = TextStyle(
        fontFamily = Serif, fontWeight = FontWeight.Medium,
        fontSize = 22.sp, lineHeight = 30.sp,
    ),
    titleLarge = TextStyle(
        fontFamily = Sans, fontWeight = FontWeight.Bold,
        fontSize = 20.sp, lineHeight = 28.sp,
    ),
    titleMedium = TextStyle(
        fontFamily = Sans, fontWeight = FontWeight.SemiBold,
        fontSize = 16.sp, lineHeight = 24.sp,
    ),
    titleSmall = TextStyle(
        fontFamily = Sans, fontWeight = FontWeight.SemiBold,
        fontSize = 14.sp, lineHeight = 20.sp,
    ),
    bodyLarge = TextStyle(
        fontFamily = Sans, fontWeight = FontWeight.Normal,
        fontSize = 16.sp, lineHeight = 26.sp,
    ),
    bodyMedium = TextStyle(
        fontFamily = Sans, fontWeight = FontWeight.Normal,
        fontSize = 14.sp, lineHeight = 22.sp,
    ),
    bodySmall = TextStyle(
        fontFamily = Sans, fontWeight = FontWeight.Normal,
        fontSize = 12.sp, lineHeight = 18.sp,
    ),
    labelLarge = TextStyle(
        fontFamily = Sans, fontWeight = FontWeight.SemiBold,
        fontSize = 14.sp, lineHeight = 20.sp,
    ),
    labelMedium = TextStyle(
        fontFamily = Sans, fontWeight = FontWeight.SemiBold,
        fontSize = 12.sp, lineHeight = 16.sp, letterSpacing = 0.2.sp,
    ),
    labelSmall = TextStyle(
        fontFamily = Sans, fontWeight = FontWeight.Medium,
        fontSize = 11.sp, lineHeight = 15.sp, letterSpacing = 0.4.sp,
    ),
)

private val DailyShapes = Shapes(
    extraSmall = androidx.compose.foundation.shape.RoundedCornerShape(8.dp),
    small = androidx.compose.foundation.shape.RoundedCornerShape(12.dp),
    medium = androidx.compose.foundation.shape.RoundedCornerShape(18.dp),
    large = androidx.compose.foundation.shape.RoundedCornerShape(26.dp),
    extraLarge = androidx.compose.foundation.shape.RoundedCornerShape(32.dp),
)

@Composable
fun DailyTheme(
    darkTheme: Boolean = isSystemInDarkTheme(),
    content: @Composable () -> Unit,
) {
    MaterialTheme(
        colorScheme = if (darkTheme) DarkColors else LightColors,
        typography = DailyTypography,
        shapes = DailyShapes,
        content = content,
    )
}
