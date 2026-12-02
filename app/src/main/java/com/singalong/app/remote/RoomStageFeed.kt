package com.singalong.app.remote

import android.os.SystemClock
import com.singalong.core.Lyrics
import com.singalong.core.PlaybackPhase
import com.singalong.core.RoomPlaybackClock
import com.singalong.core.roomWindow
import org.json.JSONArray
import org.json.JSONObject
import java.util.concurrent.atomic.AtomicReference

internal class RoomStageFeed(private val roomId: String) {
    private data class Stage(
        val revision: Long = 0,
        val enabled: Boolean = false,
        val songId: String? = null,
        val lyrics: Lyrics? = null,
        val offsetMs: Int = 0,
        val clock: RoomPlaybackClock = RoomPlaybackClock(),
    )
    private val latest = AtomicReference(Stage())

    /** One host-thread writer, with a coherent immutable view for each request. */
    fun publish(enabled: Boolean, songId: String?, lyrics: Lyrics, offsetMs: Int, clock: RoomPlaybackClock): Long {
        val old = latest.get()
        if (!enabled && !old.enabled) return old.revision
        val next = if (enabled) Stage(old.revision, true, songId, lyrics.takeIf { songId != null }, offsetMs, clock)
            else Stage(revision = old.revision)
        val changed = old.enabled != next.enabled || old.songId != next.songId || old.lyrics !== next.lyrics ||
            old.offsetMs != next.offsetMs || !old.clock.sameTimeline(next.clock)
        val revision = if (changed) old.revision + 1 else old.revision
        latest.set(next.copy(revision = revision))
        return revision
    }

    fun read(receivedAtMs: Long): JSONObject {
        val stage = latest.get()
        val clock = stage.clock
        val payload = JSONObject().put("version", 1).put("roomId", roomId).put("revision", stage.revision)
            .put("enabled", stage.enabled)
        if (!stage.enabled) return payload
        val window = if (clock.durationMs > 0 && (clock.phase == PlaybackPhase.PLAYING || clock.phase == PlaybackPhase.PAUSED))
            stage.lyrics?.roomWindow(clock.positionMs - stage.offsetMs) else null
        val lines = JSONArray()
        window?.lines?.forEach { line ->
            val spans = JSONArray()
            line.spans.forEach { span -> spans.put(JSONObject().put("atMs", span.startMs).put("text", span.text)) }
            lines.put(JSONObject().put("atMs", line.startMs).put("text", line.text).put("spans", spans))
        }
        return payload.put("songId", stage.songId ?: JSONObject.NULL)
            .put("generation", clock.generation).put("operation", clock.operation).put("phase", clock.phase.name)
            .put("positionMs", clock.positionMs).put("durationMs", clock.durationMs)
            .put("sampledAtMs", clock.sampledAtMs).put("tempoPercent", clock.tempoPercent)
            .put("offsetMs", stage.offsetMs).put("lines", lines).put("untilMs", window?.untilMs ?: JSONObject.NULL)
            .put("receivedAtMs", receivedAtMs).put("sentAtMs", SystemClock.elapsedRealtime())
    }
}
