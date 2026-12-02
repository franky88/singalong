package com.singalong.app.recording

import android.Manifest
import android.content.Context
import android.content.pm.PackageManager
import android.media.*
import androidx.core.content.ContextCompat
import com.singalong.app.playback.NativeMidiBridge
import com.singalong.core.*
import kotlinx.coroutines.*
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import java.io.File
import java.nio.ByteBuffer
import java.nio.ByteOrder
import java.util.concurrent.atomic.AtomicBoolean
import kotlin.math.abs
import kotlin.math.pow

private object RecordingRuntime { val owned = AtomicBoolean(false) }

data class RecordingUiState(
    val settings: RecordingSettings = RecordingSettings(),
    val phase: CapturePhase = CapturePhase.IDLE, val elapsedMs: Long = 0, val peak: Float = 0f,
    val takes: List<RecordingTake> = emptyList(), val loading: Boolean = true, val busy: Boolean = false,
    val playingId: String? = null, val error: String? = null,
) { val active get() = phase != CapturePhase.IDLE }

/** An independent worker can finish a take after the Activity/ViewModel is disposed. */
internal class RecordingController(private val context: Context) {
    private val work = CoroutineScope(SupervisorJob() + Dispatchers.IO)
    private val preferences = context.getSharedPreferences("recording-settings", Context.MODE_PRIVATE)
    private val mutable = MutableStateFlow(RecordingUiState(settings = RecordingSettings(
        preferences.getInt("gain", 0).coerceIn(-12, 12), preferences.getInt("offset", 0).coerceIn(-500, 500),
        preferences.getInt("echo", 0).coerceIn(0, 50), preferences.getInt("reverb", 0).coerceIn(0, 50))))
    val state = mutable.asStateFlow()
    private val store = RecordingStore(context)
    private var preview: MediaPlayer? = null
    private class Session {
        val running = AtomicBoolean(true)
        val discard = AtomicBoolean(false)
        @Volatile var reason = ""
        @Volatile var capture: PlaybackCapture? = null
    }
    private var current: Session? = null // Main-thread commands only.

    init { work.launch {
        try { if (!RecordingRuntime.owned.get()) store.recover(); refresh() }
        catch (_: Exception) { mutable.update { it.copy(error = "Recordings could not be opened. Existing files have been preserved.") } }
        finally { mutable.update { it.copy(loading = false) } }
    } }
    private fun refresh() { val takes = store.list(); mutable.update { it.copy(takes = takes) } }
    fun settings(value: RecordingSettings) {
        if (state.value.active) return
        mutable.update { it.copy(settings = value) }
        preferences.edit().putInt("gain", value.gainDb).putInt("offset", value.vocalOffsetMs)
            .putInt("echo", value.echoPercent).putInt("reverb", value.reverbPercent).apply()
    }
    fun start(song: Song, generation: Long, settings: RecordingSettings, armed: (PlaybackCapture) -> Unit) {
        if (state.value.active || state.value.loading || state.value.busy) return
        if (ContextCompat.checkSelfPermission(context, Manifest.permission.RECORD_AUDIO) != PackageManager.PERMISSION_GRANTED) {
            mutable.update { it.copy(error = "Allow microphone access to record a take.") }; return
        }
        if (!RecordingRuntime.owned.compareAndSet(false, true)) {
            mutable.update { it.copy(error = "The previous recording is still being saved. Try again shortly.") }; return
        }
        stopPreview()
        val session = Session(); current = session
        mutable.update { it.copy(phase = CapturePhase.STARTING, elapsedMs = 0, peak = 0f, error = null) }
        work.launch { capture(session, song, generation, settings, armed) }
    }
    fun observePlaying(positionMs: Long) { current?.capture?.observePlaying(positionMs) }
    val playbackStarted get() = current?.capture?.played == true
    fun stop(reason: String = "", discard: Boolean = false) {
        val session = current ?: return
        if (discard) session.discard.set(true)
        if (!session.running.compareAndSet(true, false)) return
        session.reason = reason
        mutable.update { it.copy(phase = CapturePhase.SAVING) }
    }
    private suspend fun capture(session: Session, song: Song, generation: Long, settings: RecordingSettings,
        armed: (PlaybackCapture) -> Unit) {
        lateinit var take: RecordingTake
        var hasTake = false
        var recorder: AudioRecord? = null
        var voice: WaveWriter? = null
        var backing: WaveWriter? = null
        var tap: PlaybackCapture? = null
        var failure = ""
        try {
            if (ContextCompat.checkSelfPermission(context, Manifest.permission.RECORD_AUDIO) != PackageManager.PERMISSION_GRANTED)
                throw SecurityException("Microphone access was revoked before capture started.")
            take = store.create(song, generation, settings)
            hasTake = true
            val rate = listOf(48_000, 44_100).firstOrNull {
                AudioRecord.getMinBufferSize(it, AudioFormat.CHANNEL_IN_MONO, AudioFormat.ENCODING_PCM_16BIT) > 0
            } ?: error("This microphone does not support PCM recording.")
            val minimum = AudioRecord.getMinBufferSize(rate, AudioFormat.CHANNEL_IN_MONO, AudioFormat.ENCODING_PCM_16BIT)
            recorder = AudioRecord.Builder().setAudioSource(MediaRecorder.AudioSource.VOICE_RECOGNITION)
                .setAudioFormat(AudioFormat.Builder().setSampleRate(rate).setChannelMask(AudioFormat.CHANNEL_IN_MONO)
                    .setEncoding(AudioFormat.ENCODING_PCM_16BIT).build())
                .setBufferSizeInBytes(maxOf(minimum * 2, rate / 5 * 2)).build()
            check(recorder.state == AudioRecord.STATE_INITIALIZED) { "The microphone is unavailable." }
            voice = WaveWriter(File(store.session(take.id), "voice.wav"), rate, 1)
            tap = PlaybackCapture(song.format == SongFormat.MIDI); session.capture = tap
            recorder.startRecording()
            check(recorder.recordingState == AudioRecord.RECORDSTATE_RECORDING) { "The microphone could not start." }
            val started = System.nanoTime()
            take = take.copy(microphoneRate = rate, vocalStartNs = started)
            store.save(take)
            withContext(Dispatchers.Main) { if (session.running.get()) armed(tap) }
            val samples = ShortArray(rate / 100)
            val micBytes = ByteBuffer.allocate(samples.size * 2).order(ByteOrder.LITTLE_ENDIAN)
            val native = ByteBuffer.allocateDirect(16384 * 4).order(ByteOrder.nativeOrder())
            val pcmBytes = ByteBuffer.allocate(16384 * 2).order(ByteOrder.LITTLE_ENDIAN)
            val stamp = AudioTimestamp()
            val gain = 10.0.pow(settings.gainDb / 20.0).toFloat()
            var micFrames = 0L
            var lastCheckpoint = 0L
            var lastUiFrame = 0L
            var lastRead = started
            var hardwareInput = false
            var hardwareOutput = false
            fun drain(): Int {
                if (tap.nativeId != 0L) {
                    val data = NativeMidiBridge.drainRecordingTap(tap.nativeId, native)
                    if (data[2] != 0L) { take = take.copy(backingStartNs = data[2]); hardwareOutput = data[4] != 0L }
                    check(data[3] == 0L) { "Backing capture could not keep up. The partial take was saved." }
                    val frames = data[0].toInt()
                    if (frames == 0) return 0
                    if (backing == null) backing = WaveWriter(File(store.session(take.id), "backing.wav"), data[1].toInt(), 2)
                    native.position(0); pcmBytes.clear()
                    repeat(frames * 2) { pcmBytes.putShort((native.float.coerceIn(-1f, 1f) * 32767).toInt().toShort()) }
                    backing!!.append(pcmBytes.array(), frames * 4)
                    return frames
                }
                var frames = 0
                while (true) {
                    val chunk = tap.queue.poll() ?: break
                    if (backing == null) backing = WaveWriter(File(store.session(take.id), "backing.wav"), chunk.rate, chunk.channels)
                    check(backing!!.rate == chunk.rate && backing!!.channels == chunk.channels) { "The backing audio format changed. The partial take was saved." }
                    backing!!.append(chunk.bytes); frames += chunk.bytes.size / (chunk.channels * 2)
                }
                if (tap.originNs != 0L) take = take.copy(backingStartNs = tap.originNs)
                check(tap.dropped.get() == 0L) { "Backing capture could not keep up. The partial take was saved." }
                return frames
            }
            while (session.running.get()) {
                val count = recorder.read(samples, 0, samples.size, AudioRecord.READ_NON_BLOCKING)
                check(count >= 0) { "Microphone disconnected or became unavailable. The partial take was saved." }
                if (count == 0) {
                    check(System.nanoTime() - lastRead < 2_000_000_000L) { "The microphone stopped delivering audio. The partial take was saved." }
                    delay(5)
                } else {
                    val now = System.nanoTime(); lastRead = now
                    micBytes.clear(); var peak = 0f; var limited = 0L
                    repeat(count) { index ->
                        val value = samples[index] / 32768f * gain
                        peak = maxOf(peak, abs(value)); if (abs(value) > .95f) limited++
                        micBytes.putShort(limitedPcm(value))
                    }
                    voice.append(micBytes.array(), count * 2); micFrames += count
                    if (recorder.getTimestamp(stamp, AudioTimestamp.TIMEBASE_MONOTONIC) == AudioRecord.SUCCESS && stamp.framePosition > 0) {
                        take = take.copy(vocalStartNs = stamp.nanoTime - stamp.framePosition * 1_000_000_000L / rate)
                        hardwareInput = true
                    } else if (!hardwareInput) take = take.copy(vocalStartNs = now - micFrames * 1_000_000_000L / rate)
                    take = take.copy(limitedSamples = take.limitedSamples + limited)
                    if (micFrames - lastUiFrame >= rate / 10) {
                        mutable.update { it.copy(phase = if (session.running.get()) CapturePhase.RECORDING else CapturePhase.SAVING,
                            elapsedMs = micFrames * 1000 / rate, peak = peak.coerceAtMost(1f)) }
                        lastUiFrame = micFrames
                    }
                }
                drain()
                val elapsed = (System.nanoTime() - started) / 1_000_000
                if (!tap.played && elapsed > 15_000) error("Playback did not start. The partial take was saved.")
                if (elapsed > MAX_RECORDING_MS) { session.reason = "Stopped at the ten-minute limit."; break }
                if (elapsed - lastCheckpoint >= 1000) {
                    check(store.hasSpace()) { "Storage is almost full. The partial take was saved." }
                    voice.checkpoint(); backing?.checkpoint()
                    take = take.copy(backingRate = backing?.rate ?: RECORDING_RATE, hardwareTimestamp = hardwareInput && hardwareOutput)
                    store.save(take); lastCheckpoint = elapsed
                }
            }
            tap.finish(); while (drain() > 0) { /* empty bounded queues */ }
        } catch (_: SecurityException) { failure = "Microphone access was revoked. Any captured audio has been preserved." }
        catch (error: Exception) { failure = error.message ?: "Recording was interrupted." }
        finally {
            tap?.finish()
            runCatching { recorder?.stop() }; recorder?.release()
            runCatching { voice?.close() }; runCatching { backing?.close() }; tap?.close()
        }
        mutable.update { it.copy(phase = CapturePhase.SAVING, peak = 0f) }
        if (hasTake) take.let { saved ->
            try {
                if (session.discard.get()) store.delete(saved.id)
                else store.finish(saved.copy(status = TakeStatus.SAVING, note = failure.ifBlank { session.reason }))
            } catch (_: Exception) {
                runCatching { store.save(saved.copy(status = TakeStatus.FAILED, note = "Take preserved. Free space and retry recovery.")) }
                if (failure.isBlank()) failure = "The take could not be mixed. Its captured files have been preserved."
            }
        }
        withContext(Dispatchers.Main) { if (current === session) current = null }
        refresh()
        mutable.update { it.copy(phase = CapturePhase.IDLE, error = failure.takeIf(String::isNotBlank)) }
        RecordingRuntime.owned.set(false)
    }
    fun clearError() { mutable.update { it.copy(error = null) } }
    fun stopPreview() { preview?.release(); preview = null; mutable.update { it.copy(playingId = null) } }
    fun preview(id: String) {
        if (state.value.active || state.value.busy) return
        if (state.value.playingId == id) { stopPreview(); return }
        stopPreview()
        try {
            preview = MediaPlayer().apply {
                setAudioAttributes(AudioAttributes.Builder().setUsage(AudioAttributes.USAGE_MEDIA).build())
                setDataSource(store.file(id).absolutePath)
                setOnCompletionListener { stopPreview() }
                setOnErrorListener { _, _, _ -> stopPreview(); mutable.update { it.copy(error = "This take could not be played.") }; true }
                setOnPreparedListener { if (preview === it && !state.value.active) it.start() }
                prepareAsync()
            }
            mutable.update { it.copy(playingId = id) }
        } catch (_: Exception) { stopPreview(); mutable.update { it.copy(error = "This take could not be played.") } }
    }
    fun delete(id: String) = edit { stopPreviewOnMain(); store.delete(id) }
    fun recover(id: String) = edit { store.retry(id) }
    private suspend fun stopPreviewOnMain() = withContext(Dispatchers.Main) { stopPreview() }
    fun export(id: String, complete: (File?) -> Unit) = edit {
        val target = store.file(id, true)
        if (!target.exists()) M4aEncoder.encode(store.file(id), target)
        withContext(Dispatchers.Main) { complete(target) }
    }
    fun wav(id: String): File? = store.file(id).takeIf { it.isFile && !state.value.active }
    private fun edit(action: suspend () -> Unit) {
        if (state.value.active || state.value.loading || state.value.busy) return
        mutable.update { it.copy(busy = true, error = null) }
        work.launch {
            try { action(); refresh() }
            catch (error: Exception) { mutable.update { it.copy(error = error.message ?: "The recording operation failed.") } }
            finally { mutable.update { it.copy(busy = false) } }
        }
    }
    fun close() { stopPreview(); stop("Recording finished when the screen closed.") }
}
