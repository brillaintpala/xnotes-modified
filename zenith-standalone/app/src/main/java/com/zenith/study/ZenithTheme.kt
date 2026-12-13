package com.zenith.study

import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Shapes
import androidx.compose.material3.Typography
import androidx.compose.material3.darkColorScheme
import androidx.compose.material3.lightColorScheme
import androidx.compose.runtime.Composable
import androidx.compose.runtime.SideEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp

/** Shared Zenith palette. Hourly Calendar uses these same live tokens as every other Zenith page. */
internal object AppPalette {
    var isLight by mutableStateOf(false)
    val Background get() = if (isLight) Color(0xFFF5F3EE) else Color(0xFF0A0A0A)
    val Surface get() = if (isLight) Color(0xFFFFFFFF) else Color(0xFF121212)
    val SurfaceElevated get() = if (isLight) Color(0xFFF0EEE8) else Color(0xFF1A1A1A)
    val SurfaceVariant get() = if (isLight) Color(0xFFE8E5DD) else Color(0xFF222222)
    val Border get() = if (isLight) Color(0xFFD5D0C5) else Color(0xFF2A2A2A)
    val BorderSoft get() = if (isLight) Color(0xFFE7E2D8) else Color(0xFF1C1C1C)
    val TextPrimary get() = if (isLight) Color(0xFF25231E) else Color(0xFFEBE6D5)
    val TextMuted get() = if (isLight) Color(0xFF6D685C) else Color(0xFFC5C0A8)
    val TextFaint get() = if (isLight) Color(0xFF969082) else Color(0xFF5A6552)
    val TextSubtle get() = if (isLight) Color(0xFF777264) else Color(0xFF8A927F)
    val Accent get() = if (isLight) Color(0xFF88671F) else Color(0xFFC9A862)
    val AccentDeep get() = if (isLight) Color(0xFF6D5219) else Color(0xFFA88948)
    val AccentContainer get() = if (isLight) Color(0xFFF2E8CE) else Color(0xFF342D20)
    val OnAccent get() = if (isLight) Color.White else Color(0xFF0A0A0A)
    val Danger get() = if (isLight) Color(0xFF9F3931) else Color(0xFFDB887F)
    val DangerContainer get() = if (isLight) Color(0xFFF8E2DF) else Color(0xFF3A201E)
    val Warning get() = if (isLight) Color(0xFF86600A) else Color(0xFFE3C27E)
    val WarningContainer get() = if (isLight) Color(0xFFF5ECD4) else Color(0xFF352D1D)
}

private val EditorialTypography = Typography().let { base ->
    base.copy(
        displayLarge = TextStyle(fontFamily = FontFamily.Serif, fontWeight = FontWeight.Normal, fontSize = 44.sp, lineHeight = 48.sp, letterSpacing = (-0.8).sp),
        displayMedium = TextStyle(fontFamily = FontFamily.Serif, fontWeight = FontWeight.Normal, fontSize = 40.sp, lineHeight = 44.sp, letterSpacing = (-0.8).sp),
        displaySmall = TextStyle(fontFamily = FontFamily.Serif, fontWeight = FontWeight.Normal, fontSize = 30.sp, lineHeight = 34.sp, letterSpacing = (-0.7).sp),
        headlineLarge = TextStyle(fontFamily = FontFamily.Serif, fontWeight = FontWeight.Normal, fontSize = 30.sp, lineHeight = 34.sp, letterSpacing = (-0.7).sp),
        headlineMedium = TextStyle(fontFamily = FontFamily.Serif, fontWeight = FontWeight.Normal, fontSize = 26.sp, lineHeight = 31.sp, letterSpacing = (-0.5).sp),
        headlineSmall = TextStyle(fontFamily = FontFamily.Serif, fontWeight = FontWeight.Normal, fontSize = 23.sp, lineHeight = 29.sp, letterSpacing = (-0.35).sp),
        titleLarge = TextStyle(fontFamily = FontFamily.Serif, fontWeight = FontWeight.Normal, fontSize = 22.sp, lineHeight = 26.sp, letterSpacing = (-0.25).sp),
        titleMedium = TextStyle(fontFamily = FontFamily.SansSerif, fontWeight = FontWeight.Medium, fontSize = 15.sp, lineHeight = 21.sp, letterSpacing = 0.sp),
        titleSmall = TextStyle(fontFamily = FontFamily.SansSerif, fontWeight = FontWeight.Medium, fontSize = 14.sp, lineHeight = 20.sp, letterSpacing = 0.sp),
        bodyLarge = TextStyle(fontFamily = FontFamily.SansSerif, fontWeight = FontWeight.Normal, fontSize = 15.sp, lineHeight = 26.sp, letterSpacing = 0.sp),
        bodyMedium = TextStyle(fontFamily = FontFamily.SansSerif, fontWeight = FontWeight.Normal, fontSize = 14.sp, lineHeight = 22.sp, letterSpacing = 0.sp),
        bodySmall = TextStyle(fontFamily = FontFamily.SansSerif, fontWeight = FontWeight.Normal, fontSize = 13.sp, lineHeight = 20.sp, letterSpacing = 0.sp),
        labelLarge = TextStyle(fontFamily = FontFamily.Monospace, fontWeight = FontWeight.Medium, fontSize = 10.sp, lineHeight = 15.sp, letterSpacing = 1.6.sp),
        labelMedium = TextStyle(fontFamily = FontFamily.Monospace, fontWeight = FontWeight.Normal, fontSize = 9.sp, lineHeight = 14.sp, letterSpacing = 1.7.sp),
        labelSmall = TextStyle(fontFamily = FontFamily.Monospace, fontWeight = FontWeight.Normal, fontSize = 9.sp, lineHeight = 14.sp, letterSpacing = 1.8.sp),
    )
}

private val EditorialShapes = Shapes(
    extraSmall = RoundedCornerShape(2.dp), small = RoundedCornerShape(2.dp), medium = RoundedCornerShape(2.dp),
    large = RoundedCornerShape(2.dp), extraLarge = RoundedCornerShape(2.dp),
)

@Composable
internal fun ZenithTheme(isLight: Boolean = false, content: @Composable () -> Unit) {
    SideEffect { AppPalette.isLight = isLight }
    val scheme = if (isLight) lightColorScheme(
        primary = AppPalette.Accent, onPrimary = AppPalette.OnAccent, primaryContainer = AppPalette.AccentContainer,
        onPrimaryContainer = AppPalette.TextPrimary, secondary = AppPalette.TextMuted, onSecondary = AppPalette.OnAccent,
        secondaryContainer = AppPalette.SurfaceVariant, onSecondaryContainer = AppPalette.TextPrimary,
        tertiary = AppPalette.AccentDeep, background = AppPalette.Background, onBackground = AppPalette.TextPrimary,
        surface = AppPalette.Surface, onSurface = AppPalette.TextPrimary, surfaceVariant = AppPalette.SurfaceVariant,
        onSurfaceVariant = AppPalette.TextMuted, outline = AppPalette.Border, outlineVariant = AppPalette.BorderSoft,
        error = AppPalette.Danger, errorContainer = AppPalette.DangerContainer,
    ) else darkColorScheme(
        primary = AppPalette.Accent, onPrimary = AppPalette.OnAccent, primaryContainer = AppPalette.AccentContainer,
        onPrimaryContainer = AppPalette.TextPrimary, secondary = AppPalette.TextMuted, onSecondary = AppPalette.OnAccent,
        secondaryContainer = AppPalette.SurfaceVariant, onSecondaryContainer = AppPalette.TextPrimary,
        tertiary = AppPalette.AccentDeep, background = AppPalette.Background, onBackground = AppPalette.TextPrimary,
        surface = AppPalette.Surface, onSurface = AppPalette.TextPrimary, surfaceVariant = AppPalette.SurfaceVariant,
        onSurfaceVariant = AppPalette.TextMuted, outline = AppPalette.Border, outlineVariant = AppPalette.BorderSoft,
        error = AppPalette.Danger, errorContainer = AppPalette.DangerContainer,
    )
    MaterialTheme(colorScheme = scheme, typography = EditorialTypography, shapes = EditorialShapes, content = content)
}
