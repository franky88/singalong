package com.singalong.app.remote

import android.content.Context
import android.os.SystemClock
import com.singalong.core.*
import fi.iki.elonen.NanoHTTPD
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withTimeout
import org.json.JSONArray
import org.json.JSONObject
import java.io.ByteArrayInputStream
import java.io.InputStream
import java.util.concurrent.ConcurrentHashMap
import java.util.concurrent.Executors
import java.util.concurrent.RejectedExecutionException
import java.util.concurrent.SynchronousQueue
import java.util.concurrent.ThreadPoolExecutor
import java.util.concurrent.TimeUnit
import java.util.concurrent.atomic.AtomicBoolean
import java.util.concurrent.atomic.AtomicLong
import java.util.concurrent.atomic.AtomicReference

internal data class RoomSnapshot(val revision: Long, val library: Library, val playing: Boolean, val positionMs: Long,
    val stageRevision: Long = 0)

internal class RoomServer(
    context: Context, private val bindAddress: String, port: Int, val roomId: String,
    guestCount: (Int) -> Unit, private val search: (SongSearchRequest) -> SongSearchPage,
    private val reserve: suspend (ReservationRequest) -> ReservationReceipt,
) : NanoHTTPD(bindAddress, port) {
    val access = RoomAccess(guestCount)
    val stage = RoomStageFeed(roomId)
    private val sequence = AtomicLong()
    private val snapshot = AtomicReference(RoomSnapshot(0, Library(), false, 0))
    private val streams = ConcurrentHashMap.newKeySet<EventInput>()
    private val cacheLock = Any()
    private var cachedSongs: List<Song>? = null
    private var songIndex = emptyMap<String, Song>()
    private var cachedJson: Pair<Long,String>? = null
    private val assets = mapOf(
        "/" to ("text/html; charset=utf-8" to "remote/index.html"),
        "/remote.css" to ("text/css; charset=utf-8" to "remote/remote.css"),
        "/remote.js" to ("text/javascript; charset=utf-8" to "remote/remote.js"),
        "/stage.js" to ("text/javascript; charset=utf-8" to "remote/stage.js"),
    ).mapValues { (_, value) -> value.first to context.assets.open(value.second).use { it.readBytes() } }
    private val runner = BoundedRunner()
    val url get() = "http://$bindAddress:$listeningPort/"
    private val authority get() = "$bindAddress:$listeningPort"
    private val origin get() = "http://$authority"
    init { setAsyncRunner(runner) }

    // NanoHTTPD's default gzip buffers an unbounded event stream until completion.
    override fun useGzipWhenAccepted(response: Response): Boolean =
        !response.mimeType.orEmpty().startsWith("text/event-stream") && super.useGzipWhenAccepted(response)

    fun publish(library: Library, playing: Boolean, positionMs: Long, stageRevision: Long = 0) {
        snapshot.set(RoomSnapshot(sequence.incrementAndGet(), library, playing, positionMs, stageRevision))
    }

    fun closeRoom() {
        access.close()
        streams.toList().forEach { it.close() }
        stop()
    }

    override fun serve(session: IHTTPSession): Response {
        val receivedAtMs = SystemClock.elapsedRealtime()
        try {
            if (!access.active) throw RoomFailure(503, "This room is closed.")
            if (session.headers["host"] != authority) throw RoomFailure(403, "Use the address shown on the host screen.")
            if (session.uri.length > 512) throw RoomFailure(414, "The request address is too long.")
            val incomingOrigin = session.headers["origin"]
            if (incomingOrigin != null && incomingOrigin != origin) throw RoomFailure(403, "This origin is not allowed.")
            val token = session.headers["cookie"]?.split(';')?.map { it.trim() }?.firstOrNull { it.startsWith("singalong_session=") }?.substringAfter('=')
            if (session.method == Method.GET && session.uri in assets) {
                val (mime, data) = assets.getValue(session.uri)
                return secure(newFixedLengthResponse(Response.Status.OK, mime, ByteArrayInputStream(data), data.size.toLong()))
            }
            if (session.method == Method.GET && session.uri == "/favicon.ico") return json(200, JSONObject())
            if (session.method == Method.GET && session.uri == "/v1/info") {
                val guest = access.guest(token)
                return json(200, JSONObject().put("protocol", 1).put("roomId", roomId).put("paired", guest != null).put("name", guest?.name ?: ""))
            }
            if (session.method == Method.POST) {
                if (incomingOrigin != origin) throw RoomFailure(403, "This request must come from the room page.")
                val body = body(session)
                if (session.uri == "/v1/pair") {
                    val guest = access.pair(session.remoteIpAddress, body.optString("code"), body.optString("singer"))
                    return json(200, JSONObject().put("roomId", roomId).put("name", guest.name)).apply {
                        addHeader("Set-Cookie", "singalong_session=${guest.token}; Path=/; Max-Age=14400; HttpOnly; SameSite=Strict")
                    }
                }
                access.authorize(token)
                if (session.uri == "/v1/logout") {
                    access.leave(token)
                    return json(200, JSONObject()).apply { addHeader("Set-Cookie", "singalong_session=; Path=/; Max-Age=0; HttpOnly; SameSite=Strict") }
                }
                if (session.uri == "/v1/queue") {
                    val request = ReservationRequest(body.optString("requestId"), body.optString("songId"), singerName(body.optString("singer")))
                    val receipt = runBlocking { withTimeout(8000) { reserve(request) } }
                    return json(200, JSONObject().put("requestId", receipt.request.requestId).put("entryId", receipt.entryId).put("accepted", true))
                }
                throw RoomFailure(404, "Guests can reserve songs from the room page.")
            }
            if (session.method != Method.GET) throw RoomFailure(405, "This method is not supported.")
            access.authorize(token)
            return when (session.uri) {
                "/v1/state" -> textJson(state(snapshot.get()))
                "/v1/stage" -> json(200, stage.read(receivedAtMs))
                "/v1/songs" -> {
                    val query = session.parameters["q"]?.firstOrNull().orEmpty().trim()
                    val offsetText = session.parameters["offset"]?.firstOrNull()
                    val revisionText = session.parameters["revision"]?.firstOrNull()
                    val offset = offsetText?.toIntOrNull() ?: if (offsetText == null) 0 else throw RoomFailure(400, "Invalid search page.")
                    val revision = revisionText?.toLongOrNull() ?: if (revisionText == null) null else throw RoomFailure(400, "Invalid search revision.")
                    val page = search(SongSearchRequest(query, offset = offset, revision = revision))
                    val songs = page.items.map { item -> JSONObject().put("id", item.id).put("title", item.title.take(300))
                        .put("artist", item.artist.take(200)).put("format", item.format.name) }
                    json(200, JSONObject().put("songs", JSONArray(songs)).put("limit", SEARCH_PAGE_SIZE)
                        .put("nextOffset", page.nextOffset ?: JSONObject.NULL).put("revision", page.revision))
                }
                "/v1/events" -> {
                    synchronized(streams) {
                        if (streams.size >= 8) throw RoomFailure(503, "Live views are full. Reconnecting shortly.")
                        val input = EventInput(token!!)
                        streams.add(input)
                        secure(newChunkedResponse(Response.Status.OK, "text/event-stream; charset=utf-8", input))
                    }
                }
                else -> throw RoomFailure(404, "This page was not found.")
            }
        } catch (error: RoomFailure) { return json(error.status, JSONObject().put("error", error.message)) }
        catch (error: CatalogChangedException) { return json(409, JSONObject().put("error", error.message)) }
        catch (_: IllegalArgumentException) { return json(400, JSONObject().put("error", "Check the singer name, song and request details.")) }
        catch (_: org.json.JSONException) { return json(400, JSONObject().put("error", "Send a valid room request.")) }
        catch (_: Exception) { return json(503, JSONObject().put("error", "The request could not be confirmed. Retry with the same request ID.")) }
    }

    private fun body(session: IHTTPSession): JSONObject {
        if (session.headers["transfer-encoding"] != null || session.headers["content-type"]?.substringBefore(';')?.trim() != "application/json") throw RoomFailure(415, "Use a JSON room request.")
        val size = session.headers["content-length"]?.toIntOrNull() ?: throw RoomFailure(411, "Request length is required.")
        if (size !in 2..2048) throw RoomFailure(413, "Room requests must be 2 KB or smaller.")
        val bytes = ByteArray(size)
        var at = 0
        while (at < size) { val count = session.inputStream.read(bytes, at, size-at); if (count < 0) throw RoomFailure(400, "The request was interrupted."); at += count }
        val value = bytes.decodeToString(throwOnInvalidSequence = true)
        var depth = 0; var quoted = false; var escaped = false
        value.forEach { c ->
            if (quoted) { if (escaped) escaped = false else if (c == '\\') escaped = true else if (c == '"') quoted = false }
            else when (c) { '"' -> quoted = true; '{', '[' -> { if (++depth > 8) throw RoomFailure(400, "The request is too complex.") }; '}', ']' -> depth-- }
        }
        if (depth != 0 || quoted) throw RoomFailure(400, "The request was interrupted.")
        return JSONObject(value)
    }

    private fun songJson(song: Song) = JSONObject().put("id", song.id).put("title", song.title.take(300)).put("artist", song.artist.take(200)).put("format", song.format.name)
    private fun state(view: RoomSnapshot): String = synchronized(cacheLock) {
        cachedJson?.takeIf { it.first == view.revision }?.second ?: run {
            if (cachedSongs !== view.library.songs) { cachedSongs = view.library.songs; songIndex = view.library.songs.associateBy { it.id } }
            val current = songIndex[view.library.currentSongId]
            val value = JSONObject().put("roomId", roomId).put("revision", view.revision).put("playing", view.playing)
                .put("positionMs", view.positionMs).put("currentSinger", view.library.currentSinger)
                .put("stageRevision", view.stageRevision)
                .put("current", current?.let(::songJson) ?: JSONObject.NULL)
                .put("queue", JSONArray(view.library.queue.mapIndexed { index, entry ->
                    JSONObject().put("id", entry.id).put("singer", entry.singer).put("position", index + 1)
                        .put("song", songIndex[entry.songId]?.let(::songJson) ?: JSONObject.NULL)
                })).toString()
            cachedJson = view.revision to value
            value
        }
    }

    private fun json(code: Int, data: JSONObject) = secure(newFixedLengthResponse(Response.Status.lookup(code) ?: Response.Status.INTERNAL_ERROR, "application/json; charset=utf-8", data.toString()))
    private fun textJson(data: String) = secure(newFixedLengthResponse(Response.Status.OK, "application/json; charset=utf-8", data))
    private fun secure(response: Response): Response = response.apply {
        closeConnection(true)
        addHeader("Cache-Control", "no-store")
        addHeader("X-Content-Type-Options", "nosniff")
        addHeader("X-Frame-Options", "DENY")
        addHeader("Referrer-Policy", "no-referrer")
        addHeader("Content-Security-Policy", "default-src 'self'; script-src 'self'; style-src 'self'; img-src 'self' data:; connect-src 'self'; frame-ancestors 'none'; base-uri 'none'; form-action 'self'")
    }

    private inner class EventInput(private val token: String) : InputStream() {
        private val closed = AtomicBoolean()
        private var bytes = ByteArray(0)
        private var at = 0
        private var revision = -1L
        private var heartbeat = System.nanoTime()
        override fun read(): Int { val one = ByteArray(1); return if (read(one, 0, 1) < 0) -1 else one[0].toInt() and 255 }
        override fun read(output: ByteArray, offset: Int, length: Int): Int {
            if (length == 0) return 0
            while (at >= bytes.size) {
                if (closed.get() || !access.active) return -1
                if (access.guest(token) == null) { close(); bytes = "event: expired\ndata: {}\n\n".toByteArray(); at = 0; break }
                val view = snapshot.get()
                if (revision != view.revision) { revision = view.revision; bytes = "id: $revision\nevent: state\ndata: ${state(view)}\n\n".toByteArray(); at = 0; heartbeat = System.nanoTime(); break }
                if (System.nanoTime() - heartbeat > 10_000_000_000L) { bytes = ": keepalive\n\n".toByteArray(); at = 0; heartbeat = System.nanoTime(); break }
                try { Thread.sleep(200) } catch (_: InterruptedException) { close(); return -1 }
            }
            val count = minOf(length, bytes.size-at)
            bytes.copyInto(output, offset, at, at + count); at += count
            return count
        }
        override fun close() { if (closed.compareAndSet(false, true)) streams.remove(this) }
    }

    private class BoundedRunner : AsyncRunner {
        private val clients = ConcurrentHashMap.newKeySet<ClientHandler>()
        private val executor = ThreadPoolExecutor(0, 16, 30, TimeUnit.SECONDS, SynchronousQueue(), Executors.defaultThreadFactory().let { factory ->
            java.util.concurrent.ThreadFactory { task -> factory.newThread(task).apply { name = "SingAlong-room"; isDaemon = true } }
        })
        override fun exec(handler: ClientHandler) {
            clients.add(handler)
            try { executor.execute(handler) } catch (_: RejectedExecutionException) { clients.remove(handler); handler.close() }
        }
        override fun closed(handler: ClientHandler) { clients.remove(handler) }
        override fun closeAll() { clients.toList().forEach { it.close() }; clients.clear(); executor.shutdownNow() }
    }
}
