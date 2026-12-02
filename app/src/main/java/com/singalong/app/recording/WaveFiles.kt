package com.singalong.app.recording

import com.singalong.core.*
import java.io.File
import java.io.RandomAccessFile
import java.nio.ByteBuffer
import java.nio.ByteOrder
import kotlin.math.floor

/** PCM files are written only on the recording worker. Checkpoints survive process death. */
internal class WaveWriter(file: File, val rate: Int, val channels: Int) : AutoCloseable {
    private val out = RandomAccessFile(file, "rw")
    var frames = 0L; private set
    init { require(rate in 8_000..192_000 && channels in 1..8); out.setLength(44); checkpoint() }
    fun append(bytes: ByteArray, count: Int = bytes.size) {
        require(count % (channels * 2) == 0)
        check(frames * 1000 / rate <= MAX_RECORDING_MS + 5000) { "The recording reached its length limit." }
        out.seek(44 + frames * channels * 2); out.write(bytes, 0, count)
        frames += count / (channels * 2)
    }
    fun checkpoint() {
        val size = frames * channels * 2
        out.seek(0)
        out.write(ByteBuffer.allocate(44).order(ByteOrder.LITTLE_ENDIAN).apply {
            put("RIFF".toByteArray()); putInt((36 + size).toInt()); put("WAVEfmt ".toByteArray())
            putInt(16); putShort(1); putShort(channels.toShort()); putInt(rate)
            putInt(rate * channels * 2); putShort((channels * 2).toShort()); putShort(16)
            put("data".toByteArray()); putInt(size.toInt())
        }.array())
        out.fd.sync()
    }
    override fun close() { try { checkpoint() } finally { out.close() } }
}

internal class WaveReader(file: File) : AutoCloseable {
    private val input = RandomAccessFile(file, "r")
    private val bytes = ByteArray(32768)
    private var blockStart = -1L
    private var blockSize = 0
    val rate: Int
    val channels: Int
    val frames: Long
    init {
        val header = ByteArray(44); input.readFully(header)
        val data = ByteBuffer.wrap(header).order(ByteOrder.LITTLE_ENDIAN)
        require(String(header, 0, 4) == "RIFF" && String(header, 8, 8) == "WAVEfmt " && data.getShort(20).toInt() == 1 &&
            data.getShort(34).toInt() == 16 && String(header, 36, 4) == "data")
        channels = data.getShort(22).toInt(); rate = data.getInt(24)
        require(channels in 1..8 && rate in 8000..192000)
        // A killed process may have written beyond the last checkpoint; recover complete frames.
        frames = ((input.length() - 44) / (channels * 2)).coerceAtMost((MAX_RECORDING_MS + 5000) * rate / 1000)
    }
    private fun value(frame: Long, channel: Int): Float {
        if (frame !in 0 until frames) return 0f
        val position = frame * channels * 2 + (channel.coerceAtMost(channels - 1)) * 2
        if (position < blockStart || position + 1 >= blockStart + blockSize) {
            blockStart = position / bytes.size * bytes.size
            input.seek(44 + blockStart); blockSize = input.read(bytes)
        }
        val index = (position - blockStart).toInt()
        return (((bytes[index].toInt() and 255) or (bytes[index + 1].toInt() shl 8)).toShort().toFloat() / 32768)
    }
    fun sample(frame: Double, channel: Int): Float {
        if (frame < 0 || frame >= frames) return 0f
        val at = floor(frame).toLong(); val fraction = (frame - at).toFloat()
        return value(at, channel) * (1 - fraction) + value(at + 1, channel) * fraction
    }
    override fun close() = input.close()
}

internal object WaveMixer {
    /** Stream/resample two retained sources; the backing is the output timeline. */
    fun mix(voice: File, backing: File?, destination: File, take: RecordingTake): Long {
        WaveReader(voice).use { mic ->
            val music = backing?.takeIf { it.length() > 44 }?.let(::WaveReader)
            try {
                val shift = if (music == null) 0L else vocalStartFrame(take.vocalStartNs, take.backingStartNs,
                    take.settings.vocalOffsetMs)
                val sourceFrames = (music?.let { minOf(it.frames * RECORDING_RATE / it.rate,
                    mic.frames * RECORDING_RATE / mic.rate + shift) }
                    ?: (mic.frames * RECORDING_RATE / mic.rate))
                require(sourceFrames > 0) { "The take contains no captured audio." }
                val effects = if (take.settings.effectsEnabled) VocalEffects(take.settings) else null
                val frames = (sourceFrames + if (effects != null) VOCAL_EFFECT_TAIL_MS * RECORDING_RATE / 1000 else 0)
                    .coerceAtMost(MAX_RECORDING_MS * RECORDING_RATE / 1000)
                WaveWriter(destination, RECORDING_RATE, 2).use { writer ->
                    val buffer = ByteBuffer.allocate(4096 * 4).order(ByteOrder.LITTLE_ENDIAN)
                    var at = 0L
                    while (at < frames) {
                        buffer.clear()
                        val count = minOf(4096L, frames - at).toInt()
                        repeat(count) { index ->
                            val frame = at + index
                            val vocal = if (frame < sourceFrames) mic.sample((frame - shift).toDouble() * mic.rate / RECORDING_RATE, 0) else 0f
                            effects?.process(vocal)
                            repeat(2) { channel ->
                                val song = if (frame < sourceFrames) music?.sample(frame.toDouble() * music.rate / RECORDING_RATE, channel) ?: 0f else 0f
                                val voiceSample = effects?.let { if (channel == 0) it.left else it.right } ?: vocal
                                buffer.putShort(limitedPcm(voiceSample * .7f + song * .7f))
                            }
                        }
                        writer.append(buffer.array(), count * 4); at += count
                    }
                }
                return frames * 1000 / RECORDING_RATE
            } finally { music?.close() }
        }
    }
}
