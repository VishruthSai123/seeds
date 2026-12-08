package com.openmausbot.companion.ui

import androidx.compose.foundation.isSystemInDarkTheme
import androidx.compose.foundation.shape.RoundedCornerShape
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
import androidx.compose.ui.text.style.TextDirection
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp

private val BrandGreen = Color(MausPalette.argb("green"))

/** The 2.0 accent, shared by dark and light so a button is the same blue in both. */
private val BrandBlue = Color(0xFF0071EA)
private val OnlineGreen = Color(0xFF34C77B)

private val LightScheme = lightColorScheme(
    primary = BrandBlue,
    onPrimary = Color.White,
    primaryContainer = Color(0xFFE5F1FF),
    onPrimaryContainer = Color(0xFF003E7A),
    secondary = Color(0xFF009957),
    onSecondary = Color.White,
    secondaryContainer = Color(0xFFE4F3EC),
    onSecondaryContainer = Color(0xFF065C3A),
    tertiary = Color(0xFF5D5D5D),
    onTertiary = Color.White,
    background = Color(0xFFF7F7F9),
    onBackground = Color(0xFF0D0D0F),
    surface = Color(0xFFF7F7F9),
    onSurface = Color(0xFF0D0D0F),
    surfaceVariant = Color(0xFFEDEDF1),
    onSurfaceVariant = Color(0xFF63636A),
    surfaceTint = Color.Transparent,
    surfaceContainerLowest = Color.White,
    surfaceContainerLow = Color(0xFFF2F2F5),
    surfaceContainer = Color(0xFFFFFFFF),
    surfaceContainerHigh = Color(0xFFF0F0F3),
    surfaceContainerHighest = Color(0xFFE5E5EA),
    outline = Color(0xFFD8D8DE),
    outlineVariant = Color(0xFFE8E8ED),
    error = Color(0xFFD93A31),
    onError = Color.White,
    errorContainer = Color(0xFFFCE9E7),
    onErrorContainer = Color(0xFF8C1D18),
    inverseSurface = Color(0xFF1B1B1D),
    inverseOnSurface = Color(0xFFF5F5F5),
    inversePrimary = Color.White,
    scrim = Color.Black,
)

private val DarkScheme = darkColorScheme(
    primary = BrandBlue,
    onPrimary = Color.White,
    primaryContainer = Color(0xFF102B4A),
    onPrimaryContainer = Color(0xFFD6E8FF),
    secondary = OnlineGreen,
    onSecondary = Color(0xFF002109),
    secondaryContainer = Color(0xFF10351B),
    onSecondaryContainer = Color(0xFFA9F0B7),
    tertiary = Color(0xFFB4B4B9),
    onTertiary = Color(0xFF1B1B1D),
    background = Color(0xFF121212),
    onBackground = Color(0xFFF5F5F7),
    surface = Color(0xFF121212),
    onSurface = Color(0xFFF5F5F7),
    surfaceVariant = Color(0xFF232326),
    onSurfaceVariant = Color(0xFFA8A8A8),
    surfaceTint = Color.Transparent,
    surfaceContainerLowest = Color(0xFF0E0E0E),
    surfaceContainerLow = Color(0xFF181818),
    surfaceContainer = Color(0xFF202020),
    surfaceContainerHigh = Color(0xFF282828),
    surfaceContainerHighest = Color(0xFF303035),
    outline = Color(0xFF343434),
    outlineVariant = Color(0xFF262626),
    error = Color(0xFFFF6961),
    onError = Color(0xFF2A0503),
    errorContainer = Color(0xFF3A0C09),
    onErrorContainer = Color(0xFFFFB4AB),
    inverseSurface = Color(0xFFF5F5F7),
    inverseOnSurface = Color(0xFF1B1B1D),
    inversePrimary = BrandBlue,
    scrim = Color.Black,
)

private val AppFont = FontFamily.SansSerif

private fun style(
    size: Int,
    lineHeight: Int,
    weight: FontWeight = FontWeight.Normal,
    tracking: Double = 0.0,
): TextStyle = TextStyle(
    fontFamily = AppFont,
    fontSize = size.sp,
    lineHeight = lineHeight.sp,
    fontWeight = weight,
    letterSpacing = tracking.sp,
    textDirection = TextDirection.ContentOrLtr,
)

private val AppTypography = Typography(
    displayLarge = style(40, 46, FontWeight.SemiBold, -0.6),
    displayMedium = style(36, 42, FontWeight.SemiBold, -0.5),
    displaySmall = style(30, 36, FontWeight.SemiBold, -0.4),
    headlineLarge = style(28, 34, FontWeight.SemiBold, -0.3),
    headlineMedium = style(24, 30, FontWeight.SemiBold, -0.3),
    headlineSmall = style(21, 27, FontWeight.SemiBold, -0.2),
    titleLarge = style(19, 25, FontWeight.SemiBold, -0.1),
    titleMedium = style(17, 23, FontWeight.SemiBold),
    titleSmall = style(15, 20, FontWeight.SemiBold),
    bodyLarge = style(16, 24),
    bodyMedium = style(14, 20),
    bodySmall = style(13, 18),
    labelLarge = style(14, 18, FontWeight.Medium),
    labelMedium = style(12, 16, FontWeight.Medium),
    labelSmall = style(11, 14, FontWeight.Medium),
)

private val AppShapes = Shapes(
    extraSmall = RoundedCornerShape(8.dp),
    small = RoundedCornerShape(12.dp),
    medium = RoundedCornerShape(16.dp),
    large = RoundedCornerShape(20.dp),
    extraLarge = RoundedCornerShape(28.dp),
)

@Composable
fun CompanionTheme(
    darkTheme: Boolean = isSystemInDarkTheme(),
    content: @Composable () -> Unit,
) {
    MaterialTheme(
        colorScheme = if (darkTheme) DarkScheme else LightScheme,
        typography = AppTypography,
        shapes = AppShapes,
        content = content,
    )
}

/** SwiftUI's `Color.secondary` — the muted foreground everything quiet uses. */
val secondaryTint: Color
    @Composable get() = MaterialTheme.colorScheme.onSurfaceVariant

/** The app's canvas. Kept as a name so screens read as one surface family. */
val appBackground: Color
    @Composable get() = MaterialTheme.colorScheme.background
