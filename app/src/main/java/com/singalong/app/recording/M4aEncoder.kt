package com.singalong.app.recording

import android.media.MediaCodec
import android.media.MediaCodecInfo
import android.media.MediaFormat
import android.media.MediaMuxer
import java.io.File
import java.io.RandomAccessFile
import java.nio.ByteBuffer
import java.nio.ByteOrder

/** Encode the already verified stereo WAV. Never reopens the microphone. */
internal object M4aEncoder {
    fun encode(wave: File, destination: File) {
        val temporary = File(destination.parentFile, "${destination.name}.partial")
        var codec: MediaCodec? = null
        var muxer: MediaMuxer? = null
        var muxing = false
        try {
            RandomAccessFile(wave, "r").use { input ->
                val header = ByteArray(44); input.readFully(header)
                val formatBytes = ByteBuffer.wrap(header).order(ByteOrder.LITTLE_ENDIAN)
                require(String(header, 0, 4) == "RIFF" && formatBytes.getInt(24) == 48000 && formatBytes.getShort(22).toInt() == 2)
                var remaining = input.length() - 44
                require(remaining > 0 && remaining % 4 == 0L)
                val encoder = MediaCodec.createEncoderByType(MediaFormat.MIMETYPE_AUDIO_AAC); codec = encoder
                encoder.configure(MediaFormat.createAudioFormat(MediaFormat.MIMETYPE_AUDIO_AAC, 48000, 2).apply {
                    setInteger(MediaFormat.KEY_AAC_PROFILE, MediaCodecInfo.CodecProfileLevel.AACObjectLC)
                    setInteger(MediaFormat.KEY_BIT_RATE, 192000); setInteger(MediaFormat.KEY_MAX_INPUT_SIZE, 16384)
                }, null, null, MediaCodec.CONFIGURE_FLAG_ENCODE)
                val output = MediaMuxer(temporary.absolutePath, MediaMuxer.OutputFormat.MUXER_OUTPUT_MPEG_4); muxer = output
                encoder.start()
                val info = MediaCodec.BufferInfo()
                val bytes = ByteArray(16384)
                var sent = 0L; var eos = false; var done = false; var track = -1
                var lastProgress = System.nanoTime()
                while (!done) {
                    if (!eos) {
                        val index = encoder.dequeueInputBuffer(10000)
                        if (index >= 0) {
                            val buffer = encoder.getInputBuffer(index)!!; buffer.clear()
                            val count = minOf(remaining, bytes.size.toLong(), buffer.remaining().toLong()).toInt() / 4 * 4
                            if (count > 0) { input.readFully(bytes, 0, count); buffer.put(bytes, 0, count) }
                            encoder.queueInputBuffer(index, 0, count, sent / 4 * 1_000_000 / 48000,
                                if (count == 0) MediaCodec.BUFFER_FLAG_END_OF_STREAM else 0)
                            sent += count; remaining -= count; eos = count == 0; lastProgress = System.nanoTime()
                        }
                    }
                    val index = encoder.dequeueOutputBuffer(info, 10000)
                    if (index == MediaCodec.INFO_OUTPUT_FORMAT_CHANGED) {
                        check(!muxing); track = output.addTrack(encoder.outputFormat); output.start(); muxing = true
                        lastProgress = System.nanoTime()
                    } else if (index >= 0) {
                        val buffer = encoder.getOutputBuffer(index)!!
                        if (info.flags and MediaCodec.BUFFER_FLAG_CODEC_CONFIG == 0 && info.size > 0) {
                            check(muxing); buffer.position(info.offset); buffer.limit(info.offset + info.size)
                            output.writeSampleData(track, buffer, info)
                        }
                        done = info.flags and MediaCodec.BUFFER_FLAG_END_OF_STREAM != 0
                        encoder.releaseOutputBuffer(index, false); lastProgress = System.nanoTime()
                    }
                    check(System.nanoTime() - lastProgress < 10_000_000_000L) { "The M4A encoder stopped responding. Your WAV is preserved." }
                }
                check(muxing); output.stop(); muxing = false
                output.release(); muxer = null
            }
            check(temporary.length() > 0 && temporary.renameTo(destination)) { "The M4A export could not be saved." }
        } finally {
            runCatching { codec?.stop() }; codec?.release()
            if (muxing) runCatching { muxer?.stop() }
            muxer?.release(); temporary.delete()
        }
    }
}
