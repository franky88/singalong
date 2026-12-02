package com.singalong.core

import kotlin.test.*

class ReservationsTest {
    @Test fun movementKeepsDistinctReservationsAndTheirSingers() {
        val queue = listOf(QueueEntry("one", "song", "Pat"), QueueEntry("two", "song", "Sam"), QueueEntry("three", "other"))
        assertEquals(listOf("two", "one", "three"), queue.moveReservation("two", -1).map { it.id })
        assertEquals("Sam", queue.moveReservation("two", -1).first().singer)
        assertSame(queue, queue.moveReservation("one", -1))
        assertSame(queue, queue.moveReservation("missing", 1))
        assertEquals(queue, queue.moveReservation("one", 1).moveReservation("one", -1))
    }
    @Test fun singerNamesNormalizeSpacesAndRejectControlsAndOversize() {
        assertEquals("Pat Lee", singerName("  Pat   Lee  "))
        assertEquals("你好", singerName("你好"))
        assertFailsWith<IllegalArgumentException> { singerName("Pat\nLee") }
        assertFailsWith<IllegalArgumentException> { QueueEntry("id", "song", "x".repeat(41)) }
    }
    @Test fun requestIdentityIncludesTheWholeReservationPayload() {
        val request = ReservationRequest("a".repeat(32), "song", "Pat")
        assertEquals(request, request.copy())
        assertNotEquals(request, request.copy(singer = "Sam"))
        assertFailsWith<IllegalArgumentException> { request.copy(requestId = "bad") }
        assertFailsWith<IllegalArgumentException> { request.copy(singer = "") }
    }
}
