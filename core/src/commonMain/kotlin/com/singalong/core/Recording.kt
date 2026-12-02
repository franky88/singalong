package com.singalong.core

const val RECORDING_RATE = 48_000
const val MAX_RECORDING_MS = 600_000L
const val VOCAL_EFFECT_TAIL_MS = 1_500L
enum class TakeStatus { CAPTURING, SAVING, READY, INTERRUPTED, FAILED }
enum class CapturePhase { IDLE, STARTING, RECORDING, SAVING }

data class RecordingSettings(val gainDb: Int = 0, val vocalOffsetMs: Int = 0,
    val echoPercent: Int = 0, val reverbPercent: Int = 0) {
    init { require(gainDb in -12..12 && vocalOffsetMs in -500..500 && echoPercent in 0..50 && reverbPercent in 0..50) }
    val effectsEnabled get() = echoPercent > 0 || reverbPercent > 0
}

data class RecordingTake(
    val id: String, val songId: String, val title: String, val createdAtMs: Long,
    val durationMs: Long = 0, val status: TakeStatus = TakeStatus.CAPTURING,
    val note: String = "", val settings: RecordingSettings = RecordingSettings(),
    val microphoneRate: Int = RECORDING_RATE, val backingRate: Int = RECORDING_RATE,
    val vocalStartNs: Long = 0, val backingStartNs: Long = 0,
    val hardwareTimestamp: Boolean = false, val limitedSamples: Long = 0,
    val generation: Long = 0, val hasM4a: Boolean = false,
)

/** Positive offsets place the voice later. Hardware and fallback clocks share MONOTONIC time. */
fun vocalStartFrame(vocalNs: Long, backingNs: Long, offsetMs: Int): Long =
    (vocalNs - backingNs) * RECORDING_RATE / 1_000_000_000L + offsetMs.toLong() * RECORDING_RATE / 1000

/** Peak limiter for the recorded signal only; never routed to live microphone monitoring. */
fun limitedPcm(sample: Float): Short =
    (sample.coerceIn(-0.95f, 0.95f) * 32767f).toInt().toShort()
