package com.singalong.app.playback

import java.nio.ByteBuffer

/** Native handles are held in a shared-ownership registry; stale/released IDs are harmless. */
internal object NativeMidiBridge {
    init { System.loadLibrary("singalong_midi") }
    external fun create(path: String, timesUs: LongArray, messages: IntArray, durationUs: Long, capture: Long = 0): Long
    external fun createRecordingTap(): Long
    external fun drainRecordingTap(id: Long, buffer: ByteBuffer): LongArray
    external fun finishRecordingTap(id: Long)
    external fun closeRecordingTap(id: Long)
    external fun close(handle: Long)
    external fun start(handle: Long): Boolean
    external fun pause(handle: Long, suspendStream: Boolean = true)
    external fun setControls(handle: Long, transpose: Int, tempoPercent: Int, mutedChannel: Int = -1): Boolean
    external fun setEqualizer(handle: Long, settings: Int)
    external fun seek(handle: Long, positionMs: Long): Boolean
    external fun prepareResume(handle: Long): Boolean
    external fun snapshot(handle: Long): LongArray
    external fun inspectFont(path: String): Int
    external fun renderProbe(path: String, timesUs: LongArray, messages: IntArray, durationUs: Long,
        transpose: Int = 0, tempoPercent: Int = 100, mutedChannel: Int = -1, muteAtBlock: Int = 0,
        equalizer: Int = FLAT_EQ): DoubleArray
    external fun createPcmEqualizer(sampleRate: Int, channels: Int): Long
    external fun resetPcmEqualizer(handle: Long)
    external fun closePcmEqualizer(handle: Long)
    external fun processPcmEqualizer(handle: Long, input: ByteBuffer, offset: Int, output: ByteBuffer, bytes: Int, settings: Int): Boolean
}
