package com.singalong.core

import kotlin.test.*

class RecordingTest {
    @Test fun alignsKnownClocksAndManualOffsetWithTheDocumentedSign() {
        assertEquals(-4800, vocalStartFrame(2_000_000_000, 2_100_000_000, 0))
        assertEquals(0, vocalStartFrame(2_000_000_000, 2_100_000_000, 100))
        assertEquals(2400, vocalStartFrame(2_000_000_000, 2_000_000_000, 50))
    }
    @Test fun overloadsStayBelowFullScaleAndNegativeSamplesRemainNegative() {
        assertEquals(limitedPcm(.95f), limitedPcm(10f))
        assertEquals(limitedPcm(-.95f), limitedPcm(-10f))
        assertTrue(limitedPcm(-.2f) < 0)
        assertEquals(0, limitedPcm(0f).toInt())
        assertFailsWith<IllegalArgumentException> { RecordingSettings(gainDb = 13) }
        assertFailsWith<IllegalArgumentException> { RecordingSettings(vocalOffsetMs = 501) }
    }
}
