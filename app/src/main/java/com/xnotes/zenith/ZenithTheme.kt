package com.xnotes.zenith

import androidx.compose.runtime.Composable
import androidx.compose.ui.graphics.Color
import com.xnotes.ui.theme.LocalPalette
import com.xnotes.ui.theme.toComposeColor

/**
 * The small slice of theme tokens the Zenith UI draws with, derived from xnotes' own
 * [Palette] so Zenith always matches the surrounding app (dark, light or OLED) and any
 * user-chosen accent. The reference app carried its own Nocturne palette; here we borrow
 * the host theme instead.
 */
data class ZPalette(
    val accent: Color,
    val onAccent: Color,
    val surface: Color,
    val surfaceVariant: Color,
    val border: Color,
    val text: Color,
    val textMuted: Color,
    val danger: Color,
    val warning: Color,
)

@Composable
internal fun zenithPalette(): ZPalette {
    val palette = LocalPalette.current
    return ZPalette(
        accent = palette.accent.toComposeColor(),
        onAccent = palette.onAccent.toComposeColor(),
        surface = palette.surface.toComposeColor(),
        surfaceVariant = palette.surfaceHi.toComposeColor(),
        border = palette.border.toComposeColor(),
        text = palette.text.toComposeColor(),
        textMuted = palette.textDim.toComposeColor(),
        danger = palette.danger.toComposeColor(),
        warning = palette.accent.toComposeColor(),
    )
}
