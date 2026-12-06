package dev.bugeye.runtime.theme

import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.graphics.Color

/** Reads are snapshot-aware, so changing [palette] or [accent] recomposes any screen showing. */
internal object BugeyeTheme {

    var palette: Palette by mutableStateOf(Palette())

    var accent: Color
        get() = palette.accent
        set(value) {
            palette = palette.copy(accent = value)
        }

    /** Applies the accent convention: [config] first, then [host], then teal. */
    fun resolveAccent(config: Int?, host: Int?) {
        val result = AccentResolver.resolve(config, host)
        palette = palette.copy(accent = Color(result.accent), onAccent = Color(result.onAccent))
    }

    val background: Color get() = palette.background
    val surface: Color get() = palette.surface
    val surfaceRaised: Color get() = palette.surfaceRaised
    val surfaceChip: Color get() = palette.surfaceChip
    val outline: Color get() = palette.outline
    val textPrimary: Color get() = palette.textPrimary
    val textSecondary: Color get() = palette.textSecondary
    val textMuted: Color get() = palette.textMuted
    val textValue: Color get() = palette.textValue
    val success: Color get() = palette.success
    val warning: Color get() = palette.warning
    val error: Color get() = palette.error
    val onAccent: Color get() = palette.onAccent
    val highlight: Color get() = palette.highlight
    val highlightActive: Color get() = palette.highlightActive
    val onHighlight: Color get() = palette.onHighlight
    val jsonKey: Color get() = palette.jsonKey
    val jsonString: Color get() = palette.jsonString
    val jsonNumber: Color get() = palette.jsonNumber
    val jsonKeyword: Color get() = palette.jsonKeyword
}
