package com.singalong.core

enum class LyricFont { SANS, SERIF, MONO }
enum class LyricSize { COMPACT, STANDARD, LARGE }
enum class LyricPalette { CLASSIC, COOL, HIGH_CONTRAST }
enum class LyricPosition { TOP, CENTER, BOTTOM }
enum class LyricCountIn(val seconds: Int) { OFF(0), THREE(3), FIVE(5) }

data class StageSettings(
    val font: LyricFont = LyricFont.SANS,
    val size: LyricSize = LyricSize.STANDARD,
    val palette: LyricPalette = LyricPalette.CLASSIC,
    val position: LyricPosition = LyricPosition.CENTER,
    val outline: Boolean = false,
    val countIn: LyricCountIn = LyricCountIn.THREE,
)

data class VocalCue(val startMs: Long, val text: String) {
    /** The cue uses the same position and offset as the active lyric line. */
    fun countInAt(songPositionMs: Long, offsetMs: Int, countIn: LyricCountIn, durationMs: Long): Int? {
        val targetMs = startMs + offsetMs
        if (targetMs > durationMs) return null
        val remainingMs = targetMs - songPositionMs
        return if (remainingMs in 1L..countIn.seconds * 1000L) ((remainingMs + 999) / 1000).toInt() else null
    }
}

/** Blank lines and music symbols can mark instrumental passages. */
fun Lyrics.firstVocalCue(): VocalCue? {
    val line = lines.firstOrNull { lyricInterludeBoundary(it.text) == null && it.text.any(Char::isLetterOrDigit) } ?: return null
    val firstWord = line.spans.firstOrNull { it.text.any(Char::isLetterOrDigit) }
    return VocalCue(firstWord?.startMs ?: line.startMs, line.text)
}
