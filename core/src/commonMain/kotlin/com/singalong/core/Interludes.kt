package com.singalong.core

enum class InterludeBoundary { START, END }

data class InterludeMarker(val positionMs: Long, val boundary: InterludeBoundary)

data class Interlude(val startMs: Long, val endMs: Long) {
    fun skipTargetAt(positionMs: Long, durationMs: Long): Long? {
        val target = endMs - 2_000
        return target.takeIf { endMs <= durationMs && positionMs >= startMs && target - positionMs >= 1_000 }
    }
}

internal fun interludeBoundary(label: String): InterludeBoundary? = when (label.trim().lowercase()) {
    "interlude", "interlude start", "instrumental", "instrumental start", "instrumental break" -> InterludeBoundary.START
    "interlude end", "end interlude", "instrumental end", "end instrumental", "end instrumental break" -> InterludeBoundary.END
    else -> null
}

/** Brackets distinguish deliberate lyric annotations from sung words. */
internal fun lyricInterludeBoundary(text: String): InterludeBoundary? {
    val label = text.trim()
    return if (label.startsWith('[') && label.endsWith(']')) interludeBoundary(label.substring(1, label.lastIndex)) else null
}

private enum class InterludeEvent { END, START, VOCAL }

/** A marked start can end at an explicit end or at the first returning vocal cue. */
fun Lyrics.interludes(midiMarkers: List<InterludeMarker>, lyricOffsetMs: Int): List<Interlude> {
    val events = mutableListOf<Pair<Long, InterludeEvent>>()
    fun mark(positionMs: Long, boundary: InterludeBoundary) {
        events += positionMs to if (boundary == InterludeBoundary.START) InterludeEvent.START else InterludeEvent.END
    }
    midiMarkers.forEach { mark(it.positionMs, it.boundary) }
    lines.forEach { line ->
        val boundary = lyricInterludeBoundary(line.text)
        if (boundary != null) mark(line.startMs + lyricOffsetMs, boundary)
    }
    if (events.none { it.second == InterludeEvent.START }) return emptyList()
    lines.forEach { line ->
        if (lyricInterludeBoundary(line.text) != null) return@forEach
        if (line.spans.isEmpty()) {
            if (line.text.any(Char::isLetterOrDigit)) events += (line.startMs + lyricOffsetMs) to InterludeEvent.VOCAL
        } else line.spans.forEach { span ->
            if (span.text.any(Char::isLetterOrDigit)) events += (span.startMs + lyricOffsetMs) to InterludeEvent.VOCAL
        }
    }
    events.sortWith(compareBy<Pair<Long, InterludeEvent>> { it.first }.thenBy { it.second })
    var start: Long? = null
    return buildList {
        events.forEach { (position, event) ->
            if (event == InterludeEvent.START) {
                if (start == null) start = position.coerceAtLeast(0)
            } else {
                start?.let { if (position - it >= 5_000) add(Interlude(it, position)) }
                start = null
            }
        }
    }
}
