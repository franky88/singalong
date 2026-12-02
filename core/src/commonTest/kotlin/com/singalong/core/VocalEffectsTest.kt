package com.singalong.core

import kotlin.math.abs
import kotlin.math.sin
import kotlin.test.*

class VocalEffectsTest {
    @Test fun offPreservesEveryDrySampleInBothChannels() {
        val effect = VocalEffects(RecordingSettings())
        repeat(48_000) { frame ->
            val input = sin(frame * .057).toFloat() * .9f
            effect.process(input)
            assertEquals(input, effect.left)
            assertEquals(input, effect.right)
        }
        assertFailsWith<IllegalArgumentException> { RecordingSettings(echoPercent = 51) }
        assertFailsWith<IllegalArgumentException> { RecordingSettings(reverbPercent = -1) }
    }

    @Test fun echoArrivesAt240MsAndEachRepeatDecaysWithoutMovingTheDryAttack() {
        val effect = VocalEffects(RecordingSettings(echoPercent = 50))
        val delay = RECORDING_RATE * 240 / 1000
        var first = 0f
        repeat(delay * 3 + 1) { frame ->
            effect.process(if (frame == 0) 1f else 0f)
            when (frame) {
                0 -> assertEquals(2f / 3, effect.left, .00001f)
                delay -> { first = effect.left; assertTrue(first > .2f) }
                delay * 2 -> assertEquals(first * .35f, effect.left, .00001f)
                delay * 3 -> assertEquals(first * .35f * .35f, effect.left, .00001f)
                else -> assertEquals(0f, effect.left)
            }
            assertEquals(effect.left, effect.right)
        }
    }

    @Test fun roomCreatesAStereoTailThatDecaysToSilence() {
        val effect = VocalEffects(RecordingSettings(reverbPercent = 50))
        var earlyEnergy = 0.0
        var lateEnergy = 0.0
        var stereoDifference = 0.0
        repeat(RECORDING_RATE * 2) { frame ->
            effect.process(if (frame == 0) 1f else 0f)
            assertTrue(effect.left.isFinite() && effect.right.isFinite())
            if (frame in 1 until 1423) assertEquals(0f, effect.left)
            if (frame in 1423 until RECORDING_RATE / 2) earlyEnergy += effect.left * effect.left
            if (frame >= RECORDING_RATE) lateEnergy += effect.left * effect.left
            if (frame > 0) stereoDifference += abs(effect.left - effect.right)
        }
        assertTrue(earlyEnergy > .0001)
        assertTrue(lateEnergy < earlyEnergy / 1000)
        assertTrue(stereoDifference > .01)
    }

    @Test fun combinedEffectsRemainFiniteUnderSustainedMaximumLevelAndResetPerTake() {
        val effect = VocalEffects(RecordingSettings(echoPercent = 50, reverbPercent = 50))
        repeat(RECORDING_RATE * 3) { frame ->
            effect.process(if (frame < RECORDING_RATE) .95f else -.95f)
            assertTrue(effect.left.isFinite() && effect.right.isFinite())
            assertTrue(abs(limitedPcm(effect.left).toInt()) <= 31129)
            assertTrue(abs(limitedPcm(effect.right).toInt()) <= 31129)
        }
        val next = VocalEffects(RecordingSettings(echoPercent = 50, reverbPercent = 50))
        repeat(RECORDING_RATE) { next.process(0f); assertEquals(0f, next.left); assertEquals(0f, next.right) }
    }
}
