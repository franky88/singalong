package com.singalong.core

/** Packed channel message: status | data1 << 8 | data2 << 16. Times are source microseconds. */
data class MidiEvent(val timeUs: Long, val message: Int)
enum class MidiWarning { INCOMPLETE_LYRICS, IGNORED_TRAILING_NOTE_OFF }
data class MidiSequence(val events: List<MidiEvent>, val durationUs: Long, val title: String?,
    val lyrics: Lyrics = Lyrics(emptyList()), val lyricEncoding: String? = null,
    val warnings: Set<MidiWarning> = emptySet(), val melody: MidiMelody = MidiMelody(),
    val interludeMarkers: List<InterludeMarker> = emptyList())

/** Bounded SMF type 0/1 parser. The native renderer consumes this single merged timeline. */
object MidiParser {
    const val MAX_FILE_BYTES = 8 * 1024 * 1024
    const val MAX_EVENTS = 150_000
    private const val MAX_DURATION_US = 3_600_000_000L
    private const val MAX_LYRIC_BYTES = 1_048_576
    private const val MAX_LYRIC_EVENTS = 20_000
    private data class TickEvent(val tick: Long, val order: Int, val message: Int = 0, val tempo: Int = 0,
        val lyric: ByteArray? = null, val lyricType: Int = 0, val track: Int = 0,
        val interlude: InterludeBoundary? = null)
    private data class TrailingOff(val event: TickEvent, val precedingTick: Long)
    private data class SkippedLyrics(val count: Int, val bytes: Int)
    private class InvalidVlq : IllegalStateException("MIDI variable-length value exceeds four bytes.")

    fun parse(bytes: ByteArray): MidiSequence {
        require(bytes.size <= MAX_FILE_BYTES) { "MIDI files must be 8 MB or smaller." }
        val input = Cursor(bytes, 0, bytes.size)
        require(input.tag() == "MThd") { "Not a standard MIDI file." }
        val headerSize = input.length()
        require(headerSize >= 6 && headerSize <= input.remaining) { "Invalid MIDI header." }
        val format = input.u16()
        require(format == 0 || format == 1) { "Only MIDI types 0 and 1 are supported." }
        val trackCount = input.u16()
        require(trackCount in 1..64 && (format != 0 || trackCount == 1)) { "Invalid MIDI track count." }
        val ppq = input.u16()
        require(ppq and 0x8000 == 0 && ppq > 0) { "SMPTE MIDI timing isn't supported yet; use a PPQ MIDI file." }
        input.skip(headerSize - 6)
        val timeline = mutableListOf<TickEvent>()
        val markers = mutableListOf<TickEvent>()
        var order = 0
        val trackEnds = LongArray(trackCount)
        val trackNames = arrayOfNulls<String>(trackCount)
        val trackNoteChannels = IntArray(trackCount)
        val trailingOffs = mutableMapOf<Int, TrailingOff>()
        val noteOnKeys = BooleanArray(16 * 128)
        val warnings = mutableSetOf<MidiWarning>()
        var title: String? = null
        var textBytes = 0
        var lyricCount = 0
        repeat(trackCount) { trackIndex ->
            require(input.tag() == "MTrk") { "Missing MIDI track." }
            val length = input.length()
            val track = input.slice(length)
            var tick = 0L
            var running = 0
            var finished = false
            var lastOff: TrailingOff? = null
            while (track.remaining > 0 && !finished) {
                val precedingTick = tick
                val deltaStart = track.at
                val delta = try { track.vlq() } catch (error: InvalidVlq) {
                    // Some exporters wrap a negative lyric delta into a five-byte unsigned value.
                    // Recover only a completely validated FF05-only suffix ending at the chunk boundary.
                    val skipped = brokenLyricTail(Cursor(bytes, deltaStart, track.end),
                        MAX_LYRIC_EVENTS - lyricCount, MAX_LYRIC_BYTES - textBytes) ?: throw error
                    lyricCount += skipped.count
                    textBytes += skipped.bytes
                    warnings += MidiWarning.INCOMPLETE_LYRICS
                    track.skip(track.remaining)
                    break
                }
                tick += delta
                val first = track.byte()
                val status: Int
                var firstData: Int? = null
                if (first < 0x80) {
                    require(running in 0x80..0xEF) { "MIDI running status has no preceding channel message." }
                    status = running
                    firstData = first
                } else status = first
                when {
                    status in 0x80..0xEF -> {
                        running = status
                        val a = firstData ?: track.byte()
                        val b = if (status and 0xE0 == 0xC0) 0 else track.byte()
                        require(a < 128 && b < 128) { "Invalid MIDI message data." }
                        val event = TickEvent(tick, order++, status or (a shl 8) or (b shl 16), track = trackIndex)
                        timeline += event
                        if (status and 0xF0 == 0x90 && b > 0) {
                            val channel = status and 15
                            noteOnKeys[channel * 128 + a] = true
                            trackNoteChannels[trackIndex] = trackNoteChannels[trackIndex] or (1 shl channel)
                        }
                        lastOff = if (status and 0xF0 == 0x80 || (status and 0xF0 == 0x90 && b == 0))
                            TrailingOff(event, precedingTick) else null
                    }
                    status == 0xFF -> {
                        running = 0
                        val type = track.byte()
                        val size = track.vlq()
                        require(size <= track.remaining) { "Truncated MIDI metadata." }
                        when (type) {
                            0x51 -> {
                                require(size == 3) { "Invalid MIDI tempo event." }
                                val tempo = (track.byte() shl 16) or (track.byte() shl 8) or track.byte()
                                require(tempo > 0) { "MIDI tempo cannot be zero." }
                                timeline += TickEvent(tick, order++, tempo = tempo)
                            }
                            0x2F -> {
                                require(size == 0) { "Invalid MIDI end-of-track event." }
                                if (delta == 0 && track.remaining == 0) lastOff?.let { trailingOffs[it.event.order] = it }
                                finished = true
                            }
                            0x03 -> {
                                val text = track.bytes(size).decodeToString().trim().take(200)
                                if (text.isNotBlank()) {
                                    if (title == null) title = text
                                    if (trackNames[trackIndex] == null) trackNames[trackIndex] = text
                                }
                            }
                            0x01, 0x05 -> {
                                textBytes += size
                                require(textBytes <= MAX_LYRIC_BYTES && lyricCount++ < MAX_LYRIC_EVENTS) { "MIDI lyric metadata is too large." }
                                val text=track.bytes(size)
                                if (text.isNotEmpty()) timeline += TickEvent(tick,order++,lyric=text,lyricType=type,track=trackIndex)
                            }
                            0x06 -> {
                                if (size in 1..64 && markers.size < 128) {
                                    val label = track.bytes(size).decodeToString().trimEnd('\u0000')
                                    interludeBoundary(label)?.let { markers += TickEvent(tick, order++, interlude = it) }
                                } else track.skip(size)
                            }
                            else -> track.skip(size)
                        }
                        lastOff = null
                    }
                    status == 0xF0 || status == 0xF7 -> {
                        running = 0
                        lastOff = null
                        track.skip(track.vlq()) // SysEx is preserved in the source, not sent to the SF2 synth.
                    }
                    else -> error("Unsupported MIDI system message 0x${status.toString(16)}.")
                }
                require(timeline.size <= MAX_EVENTS) { "This MIDI has too many events for the prototype." }
            }
            trackEnds[trackIndex] = tick
        }
        require(timeline.any { it.message and 0xF0 == 0x90 && (it.message shr 16) and 127 > 0 }) {
            "This MIDI contains no playable notes."
        }
        val sorted = (if (markers.isEmpty()) timeline else timeline + markers)
            .sortedWith(compareBy<TickEvent> { it.tick }.thenBy { it.order })
        var tick = 0L
        var time = 0L
        var remainder = 0L
        var tempo = 500_000
        fun fits(target: Long): Boolean {
            val delta = target - tick
            return delta <= MAX_DURATION_US * ppq / tempo &&
                time + (delta * tempo + remainder) / ppq <= MAX_DURATION_US
        }
        fun advance(target: Long) {
            val delta = target - tick
            require(fits(target)) { "MIDI duration exceeds one hour. The source contains events or silence beyond the supported limit." }
            val numerator = delta * tempo + remainder
            time += numerator / ppq
            remainder = numerator % ppq
            tick = target
        }
        val cues = mutableListOf<MidiLyricCue>()
        val interludes = mutableListOf<InterludeMarker>()
        val events = sorted.mapNotNull { event ->
            val tail = trailingOffs[event.order]
            val key = (event.message and 15) * 128 + ((event.message shr 8) and 127)
            if (tail != null && !noteOnKeys[key] && !fits(event.tick)) {
                // A final note-off for a key never played cannot affect this renderer. Preserve all
                // real notes, controls and declared silence; only this proven no-op gets recovery.
                trackEnds[event.track] = tail.precedingTick
                warnings += MidiWarning.IGNORED_TRAILING_NOTE_OFF
                null
            } else {
                advance(event.tick)
                if (event.tempo > 0) { tempo = event.tempo; null }
                else if (event.lyric != null) { cues += MidiLyricCue(time,event.track,event.lyricType,event.lyric); null }
                else if (event.interlude != null) { interludes += InterludeMarker(time / 1000, event.interlude); null }
                else MidiEvent(time, event.message)
            }
        }
        advance(trackEnds.max())
        var windowStart = 0
        events.forEachIndexed { index, event ->
            while (event.timeUs - events[windowStart].timeUs >= 10_000) windowStart++
            require(index - windowStart < 512) { "This MIDI's event density exceeds the prototype's limit." }
        }
        val embedded = EmbeddedLyrics.extract(cues,title)
        return MidiSequence(events, maxOf(time, 1_000L), title, embedded.lyrics, embedded.encoding, warnings,
            midiMelody(format, trackNames, trackNoteChannels), interludes)
    }

    /** Never resynchronize arbitrary bytes or reinterpret broken deltas as musical timing. */
    private fun brokenLyricTail(input: Cursor, lyricBudget: Int, byteBudget: Int): SkippedLyrics? = try {
        var count = 0
        var sizeTotal = 0
        var first = true
        var ended = false
        while (input.remaining > 0 && !ended) {
            var delta = 0L
            var width = 0
            var part: Int
            do {
                part = input.byte()
                delta = (delta shl 7) or (part and 127).toLong()
                width++
                require(width <= 5)
            } while (part and 128 != 0)
            if (width == 5) require(delta in 0x80000000L..0xFFFFFFFFL)
            if (first) { require(width == 5); first = false }
            require(input.byte() == 0xFF)
            val type = input.byte()
            val size = input.vlq()
            if (type == 0x2F) {
                require(size == 0 && delta == 0L && count > 0 && input.remaining == 0)
                ended = true
            } else {
                require(type == 0x05)
                count++
                require(size <= byteBudget - sizeTotal)
                sizeTotal += size
                require(count <= lyricBudget)
                input.skip(size)
            }
        }
        if (ended) SkippedLyrics(count, sizeTotal) else null
    } catch (_: IllegalArgumentException) { null } catch (_: InvalidVlq) { null }

    private class Cursor(val data: ByteArray, var at: Int, val end: Int) {
        val remaining get() = end - at
        fun byte(): Int { require(at < end) { "Truncated MIDI file." }; return data[at++].toInt() and 255 }
        fun u16() = (byte() shl 8) or byte()
        fun tag() = bytes(4).decodeToString()
        fun length(): Int {
            val n = (byte().toLong() shl 24) or (byte().toLong() shl 16) or (byte().toLong() shl 8) or byte().toLong()
            require(n <= Int.MAX_VALUE) { "MIDI chunk is too large." }
            return n.toInt()
        }
        fun skip(count: Int) { require(count in 0..remaining) { "Truncated MIDI chunk." }; at += count }
        fun bytes(count: Int): ByteArray { val start = at; skip(count); return data.copyOfRange(start, at) }
        fun slice(count: Int): Cursor { val start = at; skip(count); return Cursor(data, start, at) }
        fun vlq(): Int {
            var value = 0
            repeat(4) {
                val b = byte()
                value = (value shl 7) or (b and 127)
                if (b and 128 == 0) return value
            }
            throw InvalidVlq()
        }
    }
}
