package dev.bugeye.runtime.theme

import androidx.compose.runtime.Immutable
import androidx.compose.ui.graphics.Color

/** Every colour the tools draw with. Surfaces are dark; [accent] is the single brand-style hue. */
@Immutable
internal data class Palette(
    val background: Color = Color(0xFF14141A),
    val surface: Color = Color(0xFF1B1B24),
    val surfaceRaised: Color = Color(0xFF23232E),
    val surfaceChip: Color = Color(0xFF33333F),
    val outline: Color = Color(0xFF44444F),
    val textPrimary: Color = Color(0xFFF2F2F5),
    val textSecondary: Color = Color(0xFF9E9EAC),
    val textMuted: Color = Color(0xFF8B8B99),
    val textValue: Color = Color(0xFFD7D7E0),
    val success: Color = Color(0xFF6BD98D),
    val warning: Color = Color(0xFFE8C468),
    val error: Color = Color(0xFFE87A7A),
    val accent: Color = DEFAULT_ACCENT,
    val onAccent: Color = Color(0xFF14141A),
    val highlight: Color = Color(0x66E8C468),
    val highlightActive: Color = Color(0xFFE8C468),
    val onHighlight: Color = Color(0xFF1A1A22),
    val jsonKey: Color = Color(0xFF89C4FF),
    val jsonString: Color = Color(0xFF9BE3A8),
    val jsonNumber: Color = Color(0xFFE8C468),
    val jsonKeyword: Color = Color(0xFFC9A7F5),
) {
    companion object {
        /** Teal accent used until the host app picks its own. */
        val DEFAULT_ACCENT = Color(0xFF2DD4BF)
    }
}
