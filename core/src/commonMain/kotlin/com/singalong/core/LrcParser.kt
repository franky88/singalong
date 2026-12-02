package com.singalong.core

data class LyricSpan(val startMs: Long, val text: String)
data class LyricLine(val startMs: Long, val text: String, val spans: List<LyricSpan> = emptyList())

data class Lyrics(
    val lines: List<LyricLine>,
    val title: String? = null,
    val artist: String? = null,
) {
    /** Positive offsets delay words; offsets are in the source song timeline. */
    fun activeIndexAt(songPositionMs: Long, offsetMs: Int) = activeIndex(songPositionMs - offsetMs)
    /** Last cue at or before the transport position; no lyric before the first cue. */
    fun activeIndex(positionMs: Long): Int {
        var low = 0
        var high = lines.lastIndex
        var found = -1
        while (low <= high) {
            val middle = low + (high - low) / 2
            if (lines[middle].startMs <= positionMs) {
                found = middle
                low = middle + 1
            } else {
                high = middle - 1
            }
        }
        return found
    }
}

object LrcParser {
    private val timestamp = Regex("\\[(\\d{1,6}):([0-5]\\d)(?:[.:](\\d{1,3}))?]")
    private val offsetTag = Regex("\\[offset:([+-]?\\d{1,9})]", RegexOption.IGNORE_CASE)
    private val titleTag = Regex("\\[ti:([^]\\r\\n]*)]", RegexOption.IGNORE_CASE)
    private val artistTag = Regex("\\[ar:([^]\\r\\n]*)]", RegexOption.IGNORE_CASE)

    fun parse(text: String): Lyrics {
        require(text.length <= 1_048_576) { "Lyrics file must be 1 MB or smaller." }
        val offset = offsetTag.findAll(text).lastOrNull()?.groupValues?.get(1)?.toLongOrNull() ?: 0L
        val lines = text.lineSequence().flatMap { line ->
            val stamps = timestamp.findAll(line).toList()
            val words = if (stamps.isEmpty()) "" else line.substring(stamps.last().range.last + 1).trim()
            stamps.asSequence().map { stamp ->
                val fraction = stamp.groupValues[3].padEnd(3, '0').toLongOrNull() ?: 0L
                val time = stamp.groupValues[1].toLong() * 60_000 +
                    stamp.groupValues[2].toLong() * 1_000 + fraction
                LyricLine((time + offset).coerceAtLeast(0L), words)
            }
        }.sortedBy { it.startMs }.toList()
        return Lyrics(
            lines,
            titleTag.find(text)?.groupValues?.get(1)?.trim()?.ifBlank { null },
            artistTag.find(text)?.groupValues?.get(1)?.trim()?.ifBlank { null },
        )
    }
}
