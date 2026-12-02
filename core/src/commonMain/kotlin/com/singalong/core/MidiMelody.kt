package com.singalong.core

data class MelodySettings(val channel: Int? = null, val muted: Boolean = false) {
    init { require(channel == null || (channel in 0..15 && channel != MIDI_DRUM_CHANNEL)) { "Invalid melody channel." } }
}

data class MidiMelodyChannel(val number: Int, val trackName: String?)

data class MidiMelody(val channels: List<MidiMelodyChannel> = emptyList(), val detectedChannel: Int? = null) {
    fun selectedChannel(settings: MelodySettings): Int? =
        (settings.channel ?: detectedChannel)?.takeIf { number -> channels.any { it.number == number } }
}

private const val MIDI_DRUM_CHANNEL = 9
private val melodyLabels = setOf("melody", "main melody", "guide melody", "melody guide", "vocal melody", "vocal guide", "lead vocal", "lead vocals")
private val melodyWithKey = Regex("melody\\s+[mf]?\\s*/\\s*[a-g][#b]?m?")

/** Only note-bearing tracks count. A tagged channel must be exclusive to the melody tracks. */
internal fun midiMelody(format: Int, names: Array<String?>, noteChannels: IntArray): MidiMelody {
    val all = noteChannels.fold(0) { mask, track -> mask or track }
    val channels = (0..15).filter { it != MIDI_DRUM_CHANNEL && all and (1 shl it) != 0 }.map { channel ->
        val owners = noteChannels.indices.filter { noteChannels[it] and (1 shl channel) != 0 }
        val name = owners.singleOrNull()?.takeIf { noteChannels[it].countOneBits() == 1 }?.let { names[it] }
        MidiMelodyChannel(channel, name)
    }
    if (format != 1) return MidiMelody(channels)
    val tagged = noteChannels.indices.filter { index ->
        val label = names[index]?.lowercase()?.trim { !it.isLetterOrDigit() }.orEmpty()
        index > 0 && noteChannels[index] != 0 && (label in melodyLabels || melodyWithKey.matches(label))
    }
    val taggedMask = tagged.map { noteChannels[it] }.distinct().singleOrNull()
    val automatic = channels.firstOrNull { channel ->
        val bit = 1 shl channel.number
        bit == taggedMask && noteChannels.indices.all { index -> noteChannels[index] and bit == 0 || index in tagged }
    }?.number
    return MidiMelody(channels, automatic)
}
