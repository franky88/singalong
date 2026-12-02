package com.singalong.app.playback

import android.content.Context
import androidx.media3.common.AudioAttributes
import androidx.media3.common.C
import androidx.media3.common.MediaItem
import androidx.media3.common.Player
import androidx.media3.exoplayer.ExoPlayer
import androidx.media3.exoplayer.DefaultRenderersFactory
import androidx.media3.exoplayer.audio.DefaultAudioSink
import androidx.annotation.OptIn
import androidx.media3.common.util.UnstableApi
import com.singalong.core.*
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.launch
import kotlinx.coroutines.yield
import com.singalong.app.data.ManagedFileLeases
import java.io.Closeable

/** Main-thread command boundary. Both adapters share session generations and terminal events. */
@OptIn(UnstableApi::class)
class AndroidAudioEngine(context: Context, private val scope: CoroutineScope) {
    private val midi = MidiPlaybackEngine(context, scope)
    private val sessions = PlaybackSessionCoordinator()
    private var midiActive = false
    private var changing = false
    private var foreground = true
    var soundFont = SoundFont()
    var onMidiLyrics: (String, Lyrics, String?) -> Unit = { _, _, _ -> }
    private val audioEq = EqualizerAudioProcessor()
    private val renderers = object : DefaultRenderersFactory(context) {
        override fun buildAudioSink(context: Context, enableFloatOutput: Boolean, enableAudioTrackPlaybackParams: Boolean) =
            DefaultAudioSink.Builder(context).setAudioProcessors(arrayOf(audioEq))
                .setEnableAudioTrackPlaybackParams(enableAudioTrackPlaybackParams).build()
    }
    private val player = ExoPlayer.Builder(context, renderers).build().apply {
        setAudioAttributes(AudioAttributes.Builder().setUsage(C.USAGE_MEDIA)
            .setContentType(C.AUDIO_CONTENT_TYPE_MUSIC).build(), true)
        setHandleAudioBecomingNoisy(true)
    }
    val videoPlayer: Player get() = player
    var onChanged: () -> Unit = {}
    var onEnded: () -> Unit = {}
    var onError: (String) -> Unit = {}
    private var assetLease: Closeable? = null

    init {
        midi.onChanged = { if (midiActive && !changing) onChanged() }
        player.addListener(object : Player.Listener {
            override fun onEvents(player: Player, events: Player.Events) {
                val token = sessions.token ?: return
                if (midiActive || changing || player.currentMediaItem?.mediaId != token.generation.toString()) return
                // Read coherent current state after the batch of individual player callbacks.
                if (player.playerError != null) failed(token, "Can't play this file. It may be missing, inaccessible, or unsupported. Try importing it again.")
                else {
                    onChanged()
                    if (player.playbackState == Player.STATE_ENDED) ended(token)
                }
            }
        })
    }

    private fun bindMidi(token: PlaybackToken?) {
        midi.onEnded = { if (token != null) ended(token) }
        midi.onError = { if (token != null) failed(token, it) }
        midi.onLyrics = { uri, lyrics, encoding ->
            if (midiActive && token != null && sessions.isCurrent(token)) onMidiLyrics(uri, lyrics, encoding)
        }
    }
    private fun ended(token: PlaybackToken) {
        scope.launch {
            yield()
            if (sessions.complete(token)) { onChanged(); onEnded() }
        }
    }
    private fun failed(token: PlaybackToken, message: String) {
        if (sessions.fail(token)) { onChanged(); onError(message) }
    }
    private inline fun command(action: () -> Unit) {
        changing = true
        try { action() } finally { changing = false }
        onChanged()
    }

    fun snapshot(): TransportSnapshot {
        val snapshot = if (midiActive) midi.snapshot() else TransportSnapshot(
            player.currentPosition.coerceAtLeast(0), player.duration.takeIf { it != C.TIME_UNSET }?.coerceAtLeast(0) ?: 0L,
            player.isPlaying, player.playbackState == Player.STATE_BUFFERING, equalizerAvailable = audioEq.hasPcm)
        sessions.token?.let { sessions.observe(it, snapshot.isPlaying, snapshot.isPreparing) }
        val token = sessions.token
        return snapshot.copy(sessionGeneration = token?.generation ?: 0, sessionPhase = sessions.phase,
            sessionOperation = token?.operation ?: 0)
    }
    internal fun load(uri: String, play: Boolean, format: SongFormat = SongFormat.AUDIO, key: Int = 0, tempo: Int = 100,
        melody: MelodySettings = MelodySettings(), capture: com.singalong.app.recording.PlaybackCapture? = null) = command {
        val nextLease = ManagedFileLeases.acquire(listOfNotNull(ManagedFileLeases.songPath(uri),
            if (format == SongFormat.MIDI) ManagedFileLeases.fontPath(soundFont.path) else null))
        assetLease?.close(); assetLease = nextLease
        midiActive = format == SongFormat.MIDI
        val token = sessions.load(if (midiActive) PlaybackBackend.MIDI else PlaybackBackend.AUDIO, play && foreground)
        bindMidi(token)
        midi.stop()
        player.stop(); player.clearMediaItems()
        audioEq.capture = capture?.takeUnless { midiActive }
        if (midiActive) midi.load(uri, soundFont, play && foreground, key, tempo, melody, capture?.nativeId ?: 0L)
        else {
            player.setMediaItem(MediaItem.Builder().setUri(uri).setMediaId(token.generation.toString()).build())
            player.playWhenReady = play && foreground
            player.prepare()
        }
    }
    fun toggle() = command {
        if (!foreground || sessions.token == null) return@command
        val current = snapshot()
        if (current.isPlaying || (current.isPreparing && sessions.playRequested)) {
            bindMidi(sessions.pause())
            if (midiActive) midi.pause() else player.pause()
        } else {
            bindMidi(sessions.resume())
            if (midiActive) midi.toggle()
            else {
                if (player.playbackState == Player.STATE_ENDED) player.seekTo(0)
                if (player.playbackState == Player.STATE_IDLE) player.prepare()
                player.play()
            }
        }
    }
    fun pause() = command {
        bindMidi(sessions.pause())
        if (midiActive) midi.pause() else player.pause()
    }
    fun setMidiControls(key: Int, tempo: Int) { if (midiActive) midi.setControls(key, tempo) }
    fun setMidiMelody(settings: MelodySettings) { if (midiActive) midi.setMelody(settings) }
    fun setEqualizer(settings: EqualizerSettings) {
        val packed = settings.pack()
        audioEq.settings = packed
        midi.setEqualizer(packed)
    }
    fun seek(positionMs: Long) = command {
        bindMidi(sessions.seek())
        val target = positionMs.coerceIn(0, snapshot().durationMs)
        if (midiActive) midi.seek(target) else player.seekTo(target)
    }
    fun setForeground(value: Boolean) {
        foreground = value
        if (!value) pause()
        midi.setForeground(value)
    }
    fun stop() = command {
        sessions.stop(); bindMidi(null)
        midi.stop(); midiActive = false
        player.stop(); player.clearMediaItems()
        assetLease?.close(); assetLease = null
    }
    fun release() {
        sessions.stop(); bindMidi(null)
        midi.release(); player.release(); assetLease?.close(); assetLease = null
    }
}
