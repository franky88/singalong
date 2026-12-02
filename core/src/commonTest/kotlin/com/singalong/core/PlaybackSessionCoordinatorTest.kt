package com.singalong.core

import kotlin.test.*

class PlaybackSessionCoordinatorTest {
    @Test fun naturalEndIsConsumedExactlyOnceAndHistoryCannotBeFinishedAgainByError() {
        val coordinator = PlaybackSessionCoordinator()
        val token = coordinator.load(PlaybackBackend.AUDIO, true)
        coordinator.observe(token, true, false)
        assertEquals(PlaybackPhase.PLAYING, coordinator.phase)
        assertTrue(coordinator.complete(token))
        assertFalse(coordinator.complete(token)); assertFalse(coordinator.fail(token))
        coordinator.observe(token, false, false)
        assertEquals(PlaybackPhase.ENDED, coordinator.phase)
    }
    @Test fun oldAudioAndMidiCompletionsCannotConsumeANewerReservation() {
        val coordinator = PlaybackSessionCoordinator()
        val audio = coordinator.load(PlaybackBackend.AUDIO, true)
        val midi = coordinator.load(PlaybackBackend.MIDI, true)
        assertFalse(coordinator.complete(audio)); assertFalse(coordinator.fail(audio))
        assertTrue(coordinator.complete(midi))
        val next = coordinator.load(PlaybackBackend.AUDIO, true)
        assertFalse(coordinator.complete(midi)); assertTrue(coordinator.complete(next))
    }
    @Test fun seekAndPauseInvalidatePendingTerminalEvents() {
        val coordinator = PlaybackSessionCoordinator()
        val original = coordinator.load(PlaybackBackend.MIDI, true)
        val seek = coordinator.seek()!!
        assertFalse(coordinator.complete(original))
        val paused = coordinator.pause()!!
        assertFalse(coordinator.complete(seek)); assertFalse(coordinator.complete(paused))
        val resumed = coordinator.resume()!!
        assertEquals(original.generation, resumed.generation)
        assertTrue(coordinator.complete(resumed))
    }
    @Test fun restoredPausedSongsAndStoppedSessionsCannotAdvance() {
        val coordinator = PlaybackSessionCoordinator()
        val paused = coordinator.load(PlaybackBackend.AUDIO, false)
        coordinator.observe(paused, false, false)
        assertEquals(PlaybackPhase.PAUSED, coordinator.phase)
        assertFalse(coordinator.complete(paused))
        coordinator.stop()
        assertFalse(coordinator.complete(paused)); assertFalse(coordinator.fail(paused))
        assertEquals(PlaybackPhase.IDLE, coordinator.phase)
        assertNull(coordinator.resume()); assertNull(coordinator.seek())
    }
    @Test fun replayAndRetryHaveFreshOperationTokensWithinTheSameSelection() {
        val coordinator = PlaybackSessionCoordinator()
        val original = coordinator.load(PlaybackBackend.AUDIO, true)
        assertTrue(coordinator.fail(original)); assertFalse(coordinator.fail(original))
        val retry = coordinator.resume()!!
        assertFalse(coordinator.fail(original)); assertTrue(coordinator.complete(retry))
        val replay = coordinator.resume()!!
        assertFalse(coordinator.complete(retry)); assertTrue(coordinator.complete(replay))
        assertEquals(original.generation, replay.generation)
    }
}
