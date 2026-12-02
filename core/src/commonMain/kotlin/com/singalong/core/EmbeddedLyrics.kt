package com.singalong.core

internal data class MidiLyricCue(val timeUs: Long, val track: Int, val type: Int, val bytes: ByteArray)
internal data class EmbeddedLyricResult(val lyrics: Lyrics, val encoding: String?)

/** Common FF05 lyric and Soft Karaoke FF01 conventions; one deterministic lyric track is selected. */
internal object EmbeddedLyrics {
    fun extract(cues: List<MidiLyricCue>, fallbackTitle: String?): EmbeddedLyricResult {
        fun decode(bytes: ByteArray, utf8: Boolean): String {
            if (utf8) return bytes.decodeToString().removePrefix("\uFEFF").trimEnd('\u0000')
            val c1 = "€\uFFFD‚ƒ„…†‡ˆ‰Š‹Œ\uFFFDŽ\uFFFD\uFFFD‘’“”•–—˜™š›œ\uFFFDžŸ"
            return buildString { bytes.forEach { b ->
                val value = b.toInt() and 255
                append(if (value in 128..159) c1[value-128] else value.toChar())
            } }.trimEnd('\u0000')
        }
        fun useful(text: String) = text.isNotBlank() && !text.trimStart().startsWith('@')
        val groups = cues.filter { it.bytes.isNotEmpty() }.groupBy { it.track to it.type }
        val decoded = groups.map { (key, group) ->
            val utf8 = group.all { runCatching { it.bytes.decodeToString(throwOnInvalidSequence = true) }.isSuccess }
            Triple(key,group.map { it.timeUs / 1000 to decode(it.bytes,utf8) },if (utf8) "UTF-8" else "Windows-1252")
        }
        val lyricGroups = decoded.filter { it.first.second == 5 && it.second.any { cue -> useful(cue.second) } }
        val candidates = lyricGroups.ifEmpty {
            decoded.filter { it.first.second == 1 && it.second.any { cue ->
                cue.second.startsWith("@K",ignoreCase = true) || cue.second.any { it == '/' || it == '\\' || it == '\r' || it == '\n' }
            } && it.second.any { cue -> useful(cue.second) } }
        }
        val selected = candidates.sortedWith(compareByDescending<Triple<Pair<Int,Int>,List<Pair<Long,String>>,String>> {
            it.second.count { cue -> useful(cue.second) }
        }.thenBy { it.first.first }).firstOrNull() ?: return EmbeddedLyricResult(Lyrics(emptyList()),null)
        val headers = selected.second.map { it.second.trim() }.filter { it.startsWith("@T",true) }
            .map { it.drop(2).trim() }.filter { it.isNotBlank() }
        val lines = mutableListOf<LyricLine>()
        val spans = mutableListOf<LyricSpan>()
        var length = 0
        fun flush() {
            if (spans.isEmpty()) return
            val text = spans.joinToString("") { it.text }.trimEnd()
            if (text.isNotBlank()) {
                val line = LyricLine(spans.first().startMs,text,spans.toList())
                val previous = lines.lastOrNull()
                if (previous != null && previous.startMs == line.startMs) {
                    lines[lines.lastIndex] = previous.copy(text=previous.text+"\n"+line.text,
                        spans=previous.spans+LyricSpan(line.startMs,"\n")+line.spans)
                } else lines += line
            }
            spans.clear(); length=0
        }
        selected.second.forEach { (time,text) ->
            if (!text.trimStart().startsWith('@')) {
                val part = StringBuilder()
                fun appendPart() {
                    if (part.isEmpty()) return
                    val words=part.toString().replace('_',' ')
                    if (length+words.length>160 && spans.isNotEmpty()) flush()
                    spans += LyricSpan(time,words); length+=words.length; part.clear()
                }
                text.forEach { character ->
                    when (character) {
                        '/', '\\', '\r', '\n', '\u000C' -> { appendPart(); flush() }
                        '\u0000' -> Unit
                        else -> if (character >= ' ' || character == '\t') part.append(character)
                    }
                }
                appendPart()
            }
        }
        flush()
        return EmbeddedLyricResult(Lyrics(lines,headers.firstOrNull() ?: fallbackTitle,headers.getOrNull(1)), selected.third)
    }
}
