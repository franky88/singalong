package com.singalong.core

/** Structural admission checks before handing an SF2 to native code. SF3/compressed samples are rejected. */
object SoundFontValidator {
    const val MAX_BYTES = 1536 * 1024 * 1024
    const val MAX_SIZE_LABEL = "1.5 GiB"
    fun validate(bytes: ByteArray) = validate(bytes.size.toLong()) { offset, buffer, length ->
        bytes.copyInto(buffer, startIndex = offset, endIndex = offset + length)
    }

    /** The reader fills the requested byte count from the given offset. */
    fun validate(length: Long, readFully: (offset: Int, buffer: ByteArray, count: Int) -> Unit) {
        require(length in 12L..MAX_BYTES.toLong()) { "Choose an SF2 soundfont no larger than $MAX_SIZE_LABEL." }
        val size = length.toInt()
        val buffer = ByteArray(8192)
        var bufferStart = -1
        var bufferEnd = -1
        fun u8(at: Int): Int {
            require(at in 0 until size) { "Truncated SF2 data." }
            if (at < bufferStart || at >= bufferEnd) {
                bufferStart = at - at % buffer.size
                bufferEnd = minOf(bufferStart + buffer.size, size)
                readFully(bufferStart, buffer, bufferEnd - bufferStart)
            }
            return buffer[at - bufferStart].toInt() and 255
        }
        fun tag(at: Int) = CharArray(4) { u8(at + it).toChar() }.concatToString()
        fun u16(at: Int) = u8(at) or (u8(at + 1) shl 8)
        fun u32(at: Int): Long = (0..3).fold(0L) { n, i -> n or (u8(at+i).toLong() shl (i*8)) }
        require(tag(0) == "RIFF" && tag(8) == "sfbk" && u32(4) == length - 8L) { "Not a complete SF2 soundfont." }
        val chunks = mutableMapOf<String, Pair<Int,Int>>()
        fun walk(start: Int, end: Int, depth: Int) {
            require(depth <= 3) { "Invalid SF2 nesting." }
            var at = start
            while (at < end) {
                require(end - at >= 8) { "Truncated SF2 chunk." }
                val size = u32(at + 4)
                require(size <= end - at - 8L) { "Truncated SF2 data." }
                val kind = tag(at)
                val data = at + 8
                if (kind == "LIST") {
                    require(size >= 4) { "Invalid SF2 list." }
                    walk(data + 4, data + size.toInt(), depth + 1)
                } else {
                    require(chunks.size < 256) { "Too many SF2 chunks." }
                    require(!chunks.containsKey(kind)) { "Duplicate SF2 chunk: $kind" }
                    chunks[kind] = data to size.toInt()
                }
                val next = data.toLong() + size + (size and 1)
                require(next <= end) { "Missing SF2 chunk padding." }
                at = next.toInt()
            }
        }
        walk(12, size, 0)
        fun table(name: String, stride: Int, minimum: Int = 1): Pair<Int,Int> {
            val (at,size) = chunks[name] ?: error("Missing SF2 $name table.")
            require(size % stride == 0 && size / stride >= minimum) { "Invalid SF2 $name table." }
            return at to size / stride
        }
        val (sampleAt, sampleBytes) = chunks["smpl"] ?: error("SF2 has no PCM samples.")
        require(size - sampleBytes - (chunks["sm24"]?.second ?: 0) <= 16 * 1024 * 1024) { "SF2 metadata exceeds 16 MiB." }
        require(sampleBytes >= 4 && sampleBytes % 2 == 0 && tag(sampleAt) != "OggS") { "Compressed SF3 fonts aren't supported." }
        val (ph, presets) = table("phdr",38,2)
        val (pb, pbCount) = table("pbag",4)
        val (pg, pgCount) = table("pgen",4)
        val (_, pmCount) = table("pmod",10)
        val (ins, instruments) = table("inst",22,2)
        val (ib, ibCount) = table("ibag",4)
        val (ig, igCount) = table("igen",4)
        val (_, imCount) = table("imod",10)
        val (sh, samples) = table("shdr",46,2)
        fun indices(base: Int, count: Int, stride: Int, offset: Int, limit: Int) {
            var previous = 0
            repeat(count) { index ->
                val value = u16(base + index * stride + offset)
                require(value >= previous && value < limit) { "Invalid SF2 table reference." }
                previous = value
            }
        }
        indices(ph,presets,38,24,pbCount)
        indices(ins,instruments,22,20,ibCount)
        indices(pb,pbCount,4,0,pgCount); indices(pb,pbCount,4,2,pmCount)
        indices(ib,ibCount,4,0,igCount); indices(ib,ibCount,4,2,imCount)
        repeat(pgCount) { i -> if (u16(pg+i*4) == 41) require(u16(pg+i*4+2) < instruments-1) { "Invalid SF2 instrument." } }
        repeat(igCount) { i -> if (u16(ig+i*4) == 53) require(u16(ig+i*4+2) < samples-1) { "Invalid SF2 sample." } }
        repeat(samples-1) { i ->
            val at = sh+i*46
            val start=u32(at+20); val end=u32(at+24); val loopStart=u32(at+28); val loopEnd=u32(at+32)
            // FluidSynth clamps loops to the sample. GeneralUser GS has one endpoint a sample past its boundary.
            val lastLoopEnd = minOf(end + 1, sampleBytes / 2L)
            require(start < end && end <= sampleBytes/2 && loopStart in start..end && loopEnd in loopStart..lastLoopEnd &&
                u32(at+36) in 400..384_000 && (u16(at+44) and 0x8010) == 0) { "Invalid, compressed or ROM-backed SF2 sample." }
        }
    }
}
