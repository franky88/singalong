package com.singalong.app

import androidx.test.platform.app.InstrumentationRegistry
import com.singalong.app.remote.*
import com.singalong.core.*
import kotlinx.coroutines.runBlocking
import org.json.JSONObject
import org.junit.Assert.*
import org.junit.Test
import java.net.Socket
import java.util.UUID

internal data class HttpResult(val status: Int, val headers: Map<String,String>, val body: String) {
    fun json() = JSONObject(body)
}
internal fun roomRequest(port: Int, path: String, body: JSONObject? = null, cookie: String = "", origin: String = "http://127.0.0.1:$port", host: String = "127.0.0.1:$port", method: String = if (body == null) "GET" else "POST"): HttpResult {
    Socket("127.0.0.1", port).use { socket ->
        socket.soTimeout = 15000
        val bytes = body?.toString()?.toByteArray() ?: ByteArray(0)
        val head = buildString {
            append("$method $path HTTP/1.1\r\nHost: $host\r\nOrigin: $origin\r\nConnection: close\r\n")
            if (cookie.isNotEmpty()) append("Cookie: $cookie\r\n")
            if (body != null) append("Content-Type: application/json\r\nContent-Length: ${bytes.size}\r\n")
            append("\r\n")
        }
        socket.getOutputStream().apply { write(head.toByteArray()); write(bytes); flush() }
        val input = socket.getInputStream().buffered()
        fun line(): String = buildString {
            while (true) {
                val value = input.read()
                check(value >= 0) { "Truncated HTTP response headers" }
                if (value == 10) break
                if (value != 13) append(value.toChar())
                check(length < 16_384) { "HTTP response header exceeds test budget" }
            }
        }
        val status = line().split(' ')[1].toInt()
        val headers = linkedMapOf<String, String>()
        while (true) {
            val field = line()
            if (field.isEmpty()) break
            headers[field.substringBefore(':').lowercase()] = field.substringAfter(':').trim()
        }
        // These endpoints return fixed-length messages. Do not read past the complete
        // response into a TCP reset after an early request/body rejection.
        val size = requireNotNull(headers["content-length"]).toInt()
        require(size in 0..1_048_576)
        val response = ByteArray(size)
        var offset = 0
        while (offset < size) {
            val count = input.read(response, offset, size - offset)
            check(count > 0) { "Truncated HTTP response body" }
            offset += count
        }
        return HttpResult(status, headers, response.toString(Charsets.UTF_8))
    }
}

class RoomProtocolTest {
    @Test fun pairingExpiresRateLimitsAndStopRevokesSessions() {
        var now = 1000L; var count = 0
        val access = RoomAccess({ count = it }, { now })
        repeat(5) { assertEquals(401, assertThrows(RoomFailure::class.java) { access.pair("bad", "000000", "Alex") }.status) }
        assertEquals(429, assertThrows(RoomFailure::class.java) { access.pair("bad", access.code, "Alex") }.status)
        val guest = access.pair("good", access.code, "  Alex  ")
        assertEquals("Alex", guest.name); assertEquals(1, count)
        val oldCode = access.code; now += 600001
        assertEquals(401, assertThrows(RoomFailure::class.java) { access.pair("new", oldCode, "Sam") }.status)
        access.rotateCode(); assertNotNull(access.guest(guest.token))
        repeat(120) { access.authorize(guest.token) }
        assertEquals(429, assertThrows(RoomFailure::class.java) { access.authorize(guest.token) }.status)
        now += 4 * 60 * 60_000L
        assertNull(access.guest(guest.token)); assertEquals(0, count)
        access.close(); assertEquals(503, assertThrows(RoomFailure::class.java) { access.pair("other", access.code, "Sam") }.status)
    }

    @Test fun httpRequiresPairingOriginAndHostAndExposesOnlyGuestMetadata() {
        val context = InstrumentationRegistry.getInstrumentation().targetContext
        val song = Song("safe", "<img src=x onerror=alert(1)>", "Artist", "content://private/path", "[00:00]Private lyrics")
        val server = RoomServer(context, "127.0.0.1", 0, UUID.randomUUID().toString(), {},
            { SongSearchPage(listOf(SongSearchItem(song.id, song.title, song.artist, song.format, false, false, true, true)), null, 0) },
            { request -> ReservationReceipt(request, "entry", 1000) })
        try {
            server.publish(Library(songs = listOf(song), currentSongId = song.id), true, 1500); server.start(5000, true)
            val port = server.listeningPort
            assertEquals(401, roomRequest(port, "/v1/state").status)
            assertEquals(401, roomRequest(port, "/v1/stage").status)
            assertEquals(403, roomRequest(port, "/v1/info", host = "evil.example").status)
            assertEquals(403, roomRequest(port, "/v1/pair", JSONObject(), origin = "http://evil.example").status)
            val paired = roomRequest(port, "/v1/pair", JSONObject().put("code", server.access.code).put("singer", "Alex"))
            assertEquals(200, paired.status)
            assertTrue(paired.headers.getValue("set-cookie").contains("HttpOnly")); assertFalse(paired.body.contains("token"))
            val cookie = paired.headers.getValue("set-cookie").substringBefore(';')
            val view = roomRequest(port, "/v1/state", cookie = cookie)
            assertEquals(200, view.status); assertTrue(view.body.contains("<img")); assertFalse(view.body.contains("content://")); assertFalse(view.body.contains("Private lyrics"))
            assertEquals(404, roomRequest(port, "/v1/play", JSONObject(), cookie).status)
            assertEquals(413, roomRequest(port, "/v1/queue", JSONObject().put("oversize", "x".repeat(2100)), cookie).status)
            val valid = JSONObject().put("requestId", "c".repeat(32)).put("songId", "safe").put("singer", "Alex")
            assertTrue(roomRequest(port, "/v1/queue", valid, cookie).json().getBoolean("accepted"))
            assertTrue(roomRequest(port, "/").headers.getValue("content-security-policy").contains("frame-ancestors 'none'"))
            assertEquals(200, roomRequest(port, "/v1/logout", JSONObject(), cookie).status)
            assertEquals(401, roomRequest(port, "/v1/state", cookie = cookie).status)
            assertEquals(401, roomRequest(port, "/v1/stage", cookie = cookie).status)
        } finally { server.closeRoom() }
    }

    @Test fun stageSharesOnlyTheBoundedActiveTimelineAndRetiresItOnHostChanges() {
        val context = InstrumentationRegistry.getInstrumentation().targetContext
        val server = RoomServer(context, "127.0.0.1", 0, "stage-room", {},
            { SongSearchPage(emptyList(), null, 0) }, { error("Unexpected reservation") })
        val active = Song("active", "Active song", "Artist", "content://hidden/active")
        val queued = Song("queued", "Queued song", "Artist", "content://hidden/queued", "[00:00]Queued words")
        val library = Library(songs = listOf(active, queued), currentSongId = active.id, queue = listOf(QueueEntry("q", queued.id)))
        val lyrics = Lyrics((0..100).map { LyricLine(it * 1_000L, if (it == 5) "<img src=x>" else "Cue $it") })
        val clock = RoomPlaybackClock(3, 1, PlaybackPhase.PLAYING, 5_650, 120_000,
            android.os.SystemClock.elapsedRealtime(), 125)
        try {
            server.start(5000, true)
            val port = server.listeningPort
            val cookie = roomRequest(port, "/v1/pair", JSONObject().put("code", server.access.code).put("singer", "Alex"))
                .headers.getValue("set-cookie").substringBefore(';')
            fun stage() = roomRequest(port, "/v1/stage", cookie = cookie)
            assertFalse(stage().json().getBoolean("enabled"))
            assertEquals(403, roomRequest(port, "/v1/stage", cookie = cookie, origin = "http://evil.example").status)

            val revision = server.stage.publish(true, active.id, lyrics, 500, clock)
            server.publish(library, true, clock.positionMs, revision)
            val response = stage()
            assertEquals(200, response.status)
            assertEquals("no-store", response.headers["cache-control"])
            assertFalse(response.body.contains("content://")); assertFalse(response.body.contains("Queued words"))
            val view = response.json()
            assertEquals(1, view.getInt("version"))
            assertEquals("stage-room", view.getString("roomId"))
            assertEquals(125, view.getInt("tempoPercent"))
            assertEquals(500, view.getInt("offsetMs"))
            assertEquals(16, view.getJSONArray("lines").length())
            assertEquals("<img src=x>", view.getJSONArray("lines").getJSONObject(0).getString("text"))
            assertEquals(21_000L, view.getLong("untilMs"))
            assertTrue(view.getLong("sentAtMs") >= view.getLong("receivedAtMs"))
            val room = roomRequest(port, "/v1/state", cookie = cookie)
            assertEquals(revision, room.json().getLong("stageRevision"))
            assertFalse(room.body.contains("<img"))
            assertEquals(revision, server.stage.publish(true, active.id, lyrics, 500, clock.copy(positionMs = 6_000)))

            val seek = clock.copy(operation = 2, phase = PlaybackPhase.PREPARING)
            assertTrue(server.stage.publish(true, active.id, lyrics, 500, seek) > revision)
            assertEquals(0, stage().json().getJSONArray("lines").length())
            server.stage.publish(false, active.id, lyrics, 500, clock)
            assertFalse(stage().json().has("lines"))
            assertEquals(404, roomRequest(port, "/v1/stage", JSONObject(), cookie).status)
        } finally { server.closeRoom() }
    }
}
