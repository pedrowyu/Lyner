package com.music.bitchord.ui.tv.personalization

import com.music.bitchord.ui.tv.i18n.L

import androidx.compose.runtime.Immutable
import androidx.compose.ui.graphics.Color
import java.text.BreakIterator

enum class AppThemeOption(
    val id: String,
    val title: String,
    val description: String,
) {
    // The phone app's two looks, under the same names (ThemeMode in AppSettings).
    DYNAMIC_ARTWORK(
        id = "dynamic_artwork",
        title = L("Vibrant"),
        description = L("Violet and black, like Lyner on your phone."),
    ),
    PURE_BLACK(
        id = "pure_black",
        title = L("Monochrome"),
        description = L("Black and white."),
    );

    companion object {
        fun fromId(id: String?): AppThemeOption = when (id?.lowercase()) {
            "pure_black", "oled" -> PURE_BLACK
            else -> DYNAMIC_ARTWORK
        }
    }
}

@Immutable
data class TvThemePalette(
    val background: Color,
    val backgroundElevated: Color,
    val surface: Color,
    val surfaceVariant: Color,
    val surfaceFocused: Color,
    val surfaceSelected: Color,
    val textPrimary: Color,
    val textSecondary: Color,
    val textMuted: Color,
    val accent: Color,
    val accentGlow: Color,
    val borderFocused: Color,
)

fun AppThemeOption.getPalette(): TvThemePalette = when (this) {
    AppThemeOption.DYNAMIC_ARTWORK -> TvThemePalette(
        background = Color(0xFF07040D),
        backgroundElevated = Color(0xFF110A1C),
        surface = Color(0xFF1A1027),
        surfaceVariant = Color(0xFF24163A),
        surfaceFocused = Color(0xFF3B2360),
        surfaceSelected = Color(0xFF4C1D95),
        textPrimary = Color(0xFFFFFFFF),
        textSecondary = Color(0xFFC4B5FD),
        textMuted = Color(0xFF8B7FA6),
        accent = Color(0xFFC084FC),
        accentGlow = Color(0x66A78BFA),
        borderFocused = Color(0xFFFFFFFF),
    )
    AppThemeOption.PURE_BLACK -> TvThemePalette(
        background = Color(0xFF000000),
        backgroundElevated = Color(0xFF080808),
        surface = Color(0xFF121212),
        surfaceVariant = Color(0xFF1E1E1E),
        surfaceFocused = Color(0xFF2C2C2C),
        surfaceSelected = Color(0xFF202020),
        textPrimary = Color(0xFFFFFFFF),
        textSecondary = Color(0xFFB0B0B0),
        textMuted = Color(0xFF707070),
        accent = Color(0xFFFFFFFF),
        accentGlow = Color(0x66FFFFFF),
        borderFocused = Color(0xFFFFFFFF),
    )
}

sealed class NicknameValidationResult {
    data object Valid : NicknameValidationResult()
    data class Invalid(val reason: String) : NicknameValidationResult()
}

object NicknamePolicy {
    const val MIN_GRAPHEMES = 1
    const val MAX_GRAPHEMES = 24
    const val DEFAULT_NICKNAME = "Listener"

    fun validate(raw: String): NicknameValidationResult {
        val trimmed = raw.trim()
        if (trimmed.isEmpty()) {
            return NicknameValidationResult.Invalid(L("Nickname cannot be empty"))
        }
        if (trimmed.contains('\n') || trimmed.contains('\r') || trimmed.contains('\t')) {
            return NicknameValidationResult.Invalid(L("No line breaks allowed"))
        }
        val count = getGraphemeCount(trimmed)
        if (count > MAX_GRAPHEMES) {
            return NicknameValidationResult.Invalid(L("Must be 24 characters or less (%1\$s/%2\$s)", count, MAX_GRAPHEMES))
        }
        return NicknameValidationResult.Valid
    }

    fun getGraphemeCount(text: String): Int {
        if (text.isEmpty()) return 0
        val it = BreakIterator.getCharacterInstance()
        it.setText(text)
        var count = 0
        while (it.next() != BreakIterator.DONE) {
            count++
        }
        return count
    }

    /**
     * Unicode-safe backspace that deletes exactly one grapheme cluster before cursor without splitting emoji.
     */
    fun deletePreviousGrapheme(text: String, cursorIndex: Int): Pair<String, Int> {
        if (text.isEmpty() || cursorIndex <= 0) return Pair(text, cursorIndex)
        val it = BreakIterator.getCharacterInstance()
        it.setText(text)
        val prevBoundary = it.preceding(cursorIndex)
        if (prevBoundary == BreakIterator.DONE) return Pair(text, cursorIndex)
        val newText = text.substring(0, prevBoundary) + text.substring(cursorIndex)
        return Pair(newText, prevBoundary)
    }

    /**
     * Unicode-safe cursor movement to the left by one grapheme cluster.
     */
    fun moveCursorLeft(text: String, cursorIndex: Int): Int {
        if (text.isEmpty() || cursorIndex <= 0) return 0
        val it = BreakIterator.getCharacterInstance()
        it.setText(text)
        val prev = it.preceding(cursorIndex)
        return if (prev != BreakIterator.DONE) prev else 0
    }

    /**
     * Unicode-safe cursor movement to the right by one grapheme cluster.
     */
    fun moveCursorRight(text: String, cursorIndex: Int): Int {
        if (text.isEmpty() || cursorIndex >= text.length) return text.length
        val it = BreakIterator.getCharacterInstance()
        it.setText(text)
        val next = it.following(cursorIndex)
        return if (next != BreakIterator.DONE) next else text.length
    }
}
