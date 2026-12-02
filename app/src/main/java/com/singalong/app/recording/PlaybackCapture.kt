package com.singalong.app.recording

import com.singalong.app.playback.NativeMidiBridge
import java.nio.ByteBuffer
import java.util.concurrent.ArrayBlockingQueue
import java.util.concurrent.atomic.AtomicBoolean
import java.util.concurrent.atomic.AtomicLong

internal data class PcmChunk(val bytes: ByteArray, val rate: Int, val channels: Int)

/** Playback threads only copy into bounded queues. The capture worker owns files and JNI drains. */
internal class PlaybackCapture(val midi: Boolean) {
    val nativeId = if (midi) NativeMidiBridge.createRecordingTap() else 0L
    val queue = ArrayBlockingQueue<PcmChunk>(128)
    val accepting = AtomicBoolean(true)
    val dropped = AtomicLong()
    @Volatile var originNs = 0L
    @Volatile var played = false
    fun offer(input: ByteBuffer, rate: Int, channels: Int) {
        if (!accepting.get()) return
        val copy = input.duplicate()
        while (copy.hasRemaining() && accepting.get()) {
            val count = minOf(copy.remaining(), 4096 * channels * 2)
            val bytes = ByteArray(count); copy.get(bytes)
            if (!queue.offer(PcmChunk(bytes, rate, channels))) dropped.incrementAndGet()
        }
    }
    fun observePlaying(positionMs: Long) {
        if (originNs == 0L) originNs = System.nanoTime() - positionMs * 1_000_000
        played = true
    }
    fun finish() {
        accepting.set(false)
        if (nativeId != 0L) NativeMidiBridge.finishRecordingTap(nativeId)
    }
    fun close() { finish(); if (nativeId != 0L) NativeMidiBridge.closeRecordingTap(nativeId) }
}
