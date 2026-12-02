package com.singalong.core

data class RoomPlaybackClock(
    val generation: Long = 0,
    val operation: Long = 0,
    val phase: PlaybackPhase = PlaybackPhase.IDLE,
    val positionMs: Long = 0,
    val durationMs: Long = 0,
    val sampledAtMs: Long = 0,
    val tempoPercent: Int = 100,
) {
    fun sameTimeline(other: RoomPlaybackClock): Boolean = generation == other.generation &&
        operation == other.operation && phase == other.phase && tempoPercent == other.tempoPercent && durationMs == other.durationMs
}

private const val MAX_ROOM_LINES = 16
private const val MAX_ROOM_LINE_CHARS = 384
private const val MAX_ROOM_SPANS = 32

data class RoomLyricWindow(val lines: List<LyricLine>, val untilMs: Long?)

/** Include the current cue and a bounded lookahead, using the Stage's last-cue-wins rule. */
fun Lyrics.roomWindow(positionMs: Long): RoomLyricWindow {
    var index = activeIndex(positionMs).coerceAtLeast(0)
    val visible = buildList {
        repeat(MAX_ROOM_LINES) {
            val first = lines.getOrNull(index) ?: return@buildList
            val last = activeIndex(first.startMs)
            val line = lines[last]
            val text = line.text.take(MAX_ROOM_LINE_CHARS).let { if (it.lastOrNull()?.isHighSurrogate() == true) it.dropLast(1) else it }
            val spans = line.spans.takeIf { it.size <= MAX_ROOM_SPANS && it.sumOf { span -> span.text.length.toLong() } <= MAX_ROOM_LINE_CHARS }
            add(LyricLine(line.startMs, text, spans.orEmpty()))
            index = last + 1
        }
    }
    return RoomLyricWindow(visible, lines.getOrNull(index)?.startMs)
}
