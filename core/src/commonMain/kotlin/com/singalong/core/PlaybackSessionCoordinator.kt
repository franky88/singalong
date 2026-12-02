package com.singalong.core

enum class PlaybackBackend { AUDIO, MIDI }
enum class PlaybackPhase { IDLE, PREPARING, PLAYING, PAUSED, ENDED, ERROR }
data class PlaybackToken(val generation: Long, val operation: Long, val backend: PlaybackBackend)

/** One command/event fence for both audio adapters; calls belong to the host thread. */
class PlaybackSessionCoordinator {
    private var generation = 0L
    var token: PlaybackToken? = null
        private set
    var phase = PlaybackPhase.IDLE
        private set
    var playRequested = false
        private set

    fun load(backend: PlaybackBackend, play: Boolean): PlaybackToken {
        playRequested = play
        phase = PlaybackPhase.PREPARING
        return PlaybackToken(++generation, 0, backend).also { token = it }
    }
    fun isCurrent(candidate: PlaybackToken) = candidate == token
    private fun revise(): PlaybackToken? = token?.let { it.copy(operation = it.operation + 1) }?.also { token = it }
    fun pause(): PlaybackToken? {
        playRequested = false
        if (token != null && phase != PlaybackPhase.ERROR && phase != PlaybackPhase.ENDED) phase = PlaybackPhase.PAUSED
        return revise()
    }
    fun resume(): PlaybackToken? {
        if (token == null) return null
        playRequested = true
        if (phase == PlaybackPhase.ENDED || phase == PlaybackPhase.ERROR) phase = PlaybackPhase.PREPARING
        return revise()
    }
    fun seek(): PlaybackToken? {
        if (token == null) return null
        phase = PlaybackPhase.PREPARING
        return revise()
    }
    fun observe(candidate: PlaybackToken, playing: Boolean, preparing: Boolean) {
        if (!isCurrent(candidate) || phase == PlaybackPhase.ENDED || phase == PlaybackPhase.ERROR) return
        phase = if (preparing) PlaybackPhase.PREPARING else if (playing) PlaybackPhase.PLAYING else PlaybackPhase.PAUSED
    }
    fun complete(candidate: PlaybackToken): Boolean {
        if (!isCurrent(candidate) || !playRequested || phase == PlaybackPhase.ENDED || phase == PlaybackPhase.ERROR) return false
        phase = PlaybackPhase.ENDED
        playRequested = false
        return true
    }
    fun fail(candidate: PlaybackToken): Boolean {
        if (!isCurrent(candidate) || phase == PlaybackPhase.ENDED || phase == PlaybackPhase.ERROR) return false
        phase = PlaybackPhase.ERROR
        playRequested = false
        return true
    }
    fun stop() {
        ++generation
        token = null
        phase = PlaybackPhase.IDLE
        playRequested = false
    }
}
