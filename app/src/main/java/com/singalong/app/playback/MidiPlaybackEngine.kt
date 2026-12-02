package com.singalong.app.playback

import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.content.IntentFilter
import android.media.AudioAttributes
import android.media.AudioFocusRequest
import android.media.AudioManager
import android.os.Build
import android.os.Handler
import android.os.Looper
import androidx.core.content.ContextCompat
import com.singalong.core.MidiParser
import com.singalong.core.MidiWarning
import com.singalong.core.PlaybackPhase
import com.singalong.core.SoundFont
import com.singalong.core.Lyrics
import com.singalong.core.MelodySettings
import com.singalong.core.MidiMelody
import com.singalong.core.InterludeMarker
import kotlinx.coroutines.*
import java.util.concurrent.Executors
import com.singalong.app.data.ManagedFileLeases

data class MidiDiagnostics(val sampleRate: Int, val bufferFrames: Int, val xruns: Int, val peak: Int,
    val streamStarts: Long = 0, val callbacks: Long = 0, val streamState: Long = -1)
data class TransportSnapshot(val positionMs: Long = 0, val durationMs: Long = 0,
    val isPlaying: Boolean = false, val isPreparing: Boolean = false, val midi: MidiDiagnostics? = null,
    val warnings: Set<MidiWarning> = emptySet(), val sessionGeneration: Long = 0,
    val sessionPhase: PlaybackPhase = PlaybackPhase.IDLE, val melody: MidiMelody? = null,
    val interludeMarkers: List<InterludeMarker> = emptyList(), val equalizerAvailable: Boolean = false,
    val sessionOperation: Long = 0)

/** Serial native control/loading work, independent of a screen's coroutine lifetime. */
internal object MidiWork {
    val dispatcher = Executors.newSingleThreadExecutor { task ->
        Thread(task, "SingAlong-MIDI-control").apply { isDaemon = true }
    }.asCoroutineDispatcher()
    private val cleanup = CoroutineScope(SupervisorJob() + dispatcher)
    fun close(handle: Long) { if (handle != 0L) cleanup.launch { NativeMidiBridge.close(handle) } }
}

internal class MidiPlaybackEngine(private val context: Context, private val scope: CoroutineScope) {
    var onChanged: () -> Unit = {}
    var onEnded: () -> Unit = {}
    var onError: (String) -> Unit = {}
    var onLyrics: (String, Lyrics, String?) -> Unit = { _,_,_ -> }
    private var handle = 0L
    private var generation = 0L
    private var operation = 0L
    private var prepared: Job? = null
    private var seeking: Job? = null
    private var preparing = false
    private var desiredPlay = false
    private var foreground = true
    private var endedReported = false
    private var errorReported = false
    private var warnings: Set<MidiWarning> = emptySet()
    private var uri: String? = null
    private var font = SoundFont()
    private var transpose = 0
    private var tempoPercent = 100
    private var melodySettings = MelodySettings()
    private var melody: MidiMelody? = null
    private var interludeMarkers = emptyList<InterludeMarker>()
    private var equalizer = FLAT_EQ
    private val audio = context.getSystemService(AudioManager::class.java)
    private val focusListener = AudioManager.OnAudioFocusChangeListener { change ->
        if (change != AudioManager.AUDIOFOCUS_GAIN) pause()
    }
    private val focusRequest: AudioFocusRequest? = if (Build.VERSION.SDK_INT >= 26) {
        AudioFocusRequest.Builder(AudioManager.AUDIOFOCUS_GAIN)
            .setAudioAttributes(AudioAttributes.Builder().setUsage(AudioAttributes.USAGE_MEDIA)
                .setContentType(AudioAttributes.CONTENT_TYPE_MUSIC).build())
            .setOnAudioFocusChangeListener(focusListener, Handler(Looper.getMainLooper())).build()
    } else null
    private val noisy = object : BroadcastReceiver() {
        override fun onReceive(context: Context?, intent: Intent?) = pause()
    }
    init {
        ContextCompat.registerReceiver(context, noisy, IntentFilter(AudioManager.ACTION_AUDIO_BECOMING_NOISY),
            ContextCompat.RECEIVER_NOT_EXPORTED)
    }

    fun load(songUri: String, soundFont: SoundFont, play: Boolean, key: Int = 0, tempo: Int = 100,
        guide: MelodySettings = MelodySettings(), capture: Long = 0) {
        stop()
        transpose=key; tempoPercent=tempo
        melodySettings = guide
        uri = songUri; font = soundFont
        preparing = true; desiredPlay = play && foreground
        val token = generation
        prepared = scope.launch {
            var localHandle = 0L
            var embedded = Lyrics(emptyList())
            var encoding: String? = null
            var parsedWarnings: Set<MidiWarning> = emptySet()
            var parsedMelody: MidiMelody? = null
            var parsedInterludes = emptyList<InterludeMarker>()
            try {
                withContext(MidiWork.dispatcher) {
                    ensureActive()
                    ManagedFileLeases.acquire(listOfNotNull(ManagedFileLeases.songPath(songUri),
                        ManagedFileLeases.fontPath(soundFont.path))).use {
                        val sequence = MidiParser.parse(MidiAssets.readMidi(context, songUri))
                        embedded=sequence.lyrics; encoding=sequence.lyricEncoding
                        parsedWarnings = sequence.warnings
                        parsedMelody = sequence.melody
                        parsedInterludes = sequence.interludeMarkers
                        val file = MidiAssets.resolveFont(context, soundFont)
                        localHandle = NativeMidiBridge.create(file.absolutePath,
                            sequence.events.map { it.timeUs }.toLongArray(),
                            sequence.events.map { it.message }.toIntArray(), sequence.durationUs, capture)
                    }
                }
                ensureActive()
                if (token == generation) {
                    handle = localHandle; localHandle = 0
                    melody = parsedMelody
                    interludeMarkers = parsedInterludes
                    publishControls()
                    NativeMidiBridge.setEqualizer(handle, equalizer)
                    preparing = false
                    warnings = parsedWarnings
                    onLyrics(songUri,embedded,encoding)
                    if (desiredPlay && foreground) start()
                    onChanged()
                }
            } catch (cancelled: CancellationException) { throw cancelled }
            catch (error: Exception) {
                if (token == generation) {
                    preparing = false; desiredPlay = false
                    onError(error.message ?: "MIDI could not be prepared."); onChanged()
                }
            } finally { MidiWork.close(localHandle) }
        }
    }

    private fun start() {
        if (handle == 0L || !foreground) return
        @Suppress("DEPRECATION")
        val focus = if (Build.VERSION.SDK_INT >= 26) audio.requestAudioFocus(focusRequest!!)
            else audio.requestAudioFocus(focusListener, AudioManager.STREAM_MUSIC, AudioManager.AUDIOFOCUS_GAIN)
        if (focus != AudioManager.AUDIOFOCUS_REQUEST_GRANTED || !NativeMidiBridge.start(handle)) {
            desiredPlay = false; abandonFocus(); onError("Audio output is unavailable. Try playing again.")
        }
        onChanged()
    }
    fun toggle() {
        if (desiredPlay) pause() else {
            desiredPlay = true
            val values = if (handle != 0L) NativeMidiBridge.snapshot(handle) else null
            if ((!preparing && handle == 0L) || (values != null && (values[3] != 0L || values[8] != 0L))) {
                uri?.let { load(it, font, true, transpose, tempoPercent, melodySettings) }
            } else if (!preparing) prepare(positionMs = null)
        }
    }
    fun pause() {
        desiredPlay = false
        if (handle != 0L) NativeMidiBridge.pause(handle)
        abandonFocus(); onChanged()
    }
    fun setControls(key: Int, tempo: Int) {
        require(key in -12..12 && tempo in 50..150)
        transpose=key; tempoPercent=tempo
        publishControls()
    }

    fun setMelody(settings: MelodySettings) {
        melodySettings = settings
        publishControls()
    }

    fun setEqualizer(settings: Int) {
        equalizer = settings
        if (handle != 0L) NativeMidiBridge.setEqualizer(handle, settings)
    }

    private fun publishControls() {
        if (handle == 0L) return
        val muted = if (melodySettings.muted) melody?.selectedChannel(melodySettings) else null
        NativeMidiBridge.setControls(handle, transpose, tempoPercent, muted ?: -1)
    }
    fun seek(positionMs: Long) = prepare(positionMs)

    private fun prepare(positionMs: Long?) {
        val id = handle
        if (id == 0L) return
        seeking?.cancel()
        val token = ++operation
        val generationToken = generation
        preparing = true
        NativeMidiBridge.pause(id, suspendStream = false)
        seeking = scope.launch {
            try {
                val success = withContext(MidiWork.dispatcher) {
                    if (positionMs == null) NativeMidiBridge.prepareResume(id)
                    else NativeMidiBridge.seek(id, positionMs)
                }
                if (generationToken == generation && token == operation) {
                    preparing = false; endedReported = false
                    if (!success) {
                        desiredPlay = false
                        NativeMidiBridge.pause(id)
                        onError("This audio output couldn't be prepared. Reload the song.")
                    }
                    else if (desiredPlay && foreground) start()
                    else NativeMidiBridge.pause(id)
                    onChanged()
                }
            } catch (cancelled: CancellationException) { throw cancelled }
            catch (error: Exception) {
                if (generationToken == generation && token == operation) {
                    preparing = false; desiredPlay = false
                    NativeMidiBridge.pause(id)
                    onError(error.message ?: "MIDI output preparation failed.")
                }
            }
        }
    }
    fun snapshot(): TransportSnapshot {
        if (handle == 0L) return TransportSnapshot(isPreparing = preparing, warnings = warnings)
        val values = NativeMidiBridge.snapshot(handle)
        if (values[8] != 0L && !errorReported) {
            errorReported = true; desiredPlay = false; abandonFocus()
            val token = generation
            val callback = onError
            scope.launch { if (token == generation) callback("The audio device disconnected. Reload the song to reconnect.") }
        }
        if (values[3] != 0L && !endedReported && !preparing) {
            endedReported = true; desiredPlay = false; abandonFocus()
            val token = generation
            val endOperation = operation
            val callback = onEnded
            scope.launch { if (token == generation && endOperation == operation && !preparing) callback() }
        }
        return TransportSnapshot(values[0], values[1], values[2] != 0L && !preparing, preparing,
            MidiDiagnostics(values[4].toInt(), values[5].toInt(), values[6].toInt(), values[7].toInt(),
                values[9], values[10], values[11]), warnings, melody = melody,
            interludeMarkers = interludeMarkers, equalizerAvailable = true)
    }
    fun setForeground(value: Boolean) { foreground = value; if (!value) pause() }
    fun stop() {
        generation++; operation++
        prepared?.cancel(); seeking?.cancel()
        preparing = false; desiredPlay = false; endedReported = false; errorReported = false
        warnings = emptySet()
        melody = null
        interludeMarkers = emptyList()
        val old = handle; handle = 0
        if (old != 0L) NativeMidiBridge.pause(old)
        MidiWork.close(old); abandonFocus()
    }
    @Suppress("DEPRECATION")
    private fun abandonFocus() {
        if (Build.VERSION.SDK_INT >= 26) audio.abandonAudioFocusRequest(focusRequest!!)
        else audio.abandonAudioFocus(focusListener)
    }
    fun release() { stop(); context.unregisterReceiver(noisy) }
}
