package com.singalong.app.recording

import android.content.Context
import android.util.AtomicFile
import com.singalong.core.*
import org.json.JSONObject
import java.io.File
import java.util.UUID

/** Separate from portable song backups. No automatic take deletion. All paths derive from UUIDs. */
internal class RecordingStore(context: Context, private val root: File = File(context.filesDir, "recordings")) {
    private val sessions = File(root, "sessions").apply { mkdirs() }
    val exports = File(root, "exports").apply { mkdirs() }
    fun session(id: String): File { require(UUID.fromString(id).toString() == id); return File(sessions, id) }
    fun file(id: String, m4a: Boolean = false) = File(exports, "$id.${if (m4a) "m4a" else "wav"}").also { session(id) }
    fun create(song: Song, generation: Long, settings: RecordingSettings): RecordingTake {
        val existing = list()
        require(existing.size < 50 && root.walkTopDown().filter { it.isFile }.sumOf { it.length() } < 1024L * 1024 * 1024) {
            "The recordings library is full. Delete or share some takes first."
        }
        require(android.os.StatFs(root.absolutePath).availableBytes > 64L * 1024 * 1024) { "Free at least 64 MiB before recording." }
        val take = RecordingTake(UUID.randomUUID().toString(), song.id, song.title.take(256),
            System.currentTimeMillis(), settings = settings, generation = generation)
        session(take.id).mkdirs(); save(take); return take
    }
    fun save(take: RecordingTake) {
        val json = JSONObject().put("id", take.id).put("songId", take.songId).put("title", take.title)
            .put("created", take.createdAtMs).put("duration", take.durationMs).put("status", take.status.name)
            .put("note", take.note).put("gain", take.settings.gainDb).put("offset", take.settings.vocalOffsetMs)
            .put("echo", take.settings.echoPercent).put("reverb", take.settings.reverbPercent)
            .put("micRate", take.microphoneRate).put("backingRate", take.backingRate)
            .put("vocalStart", take.vocalStartNs).put("backingStart", take.backingStartNs)
            .put("hardware", take.hardwareTimestamp).put("limited", take.limitedSamples).put("generation", take.generation)
        val atomic = AtomicFile(File(session(take.id), "take.json"))
        val output = atomic.startWrite()
        try { output.write(json.toString().toByteArray()); atomic.finishWrite(output) }
        catch (error: Exception) { atomic.failWrite(output); throw error }
    }
    fun list(): List<RecordingTake> = sessions.listFiles().orEmpty().take(100).mapNotNull { directory ->
        runCatching {
            val bytes = AtomicFile(File(session(directory.name), "take.json")).openRead().use { it.readBytes() }
            require(bytes.size < 16384)
            val json = JSONObject(String(bytes))
            RecordingTake(directory.name, json.getString("songId"), json.getString("title"), json.getLong("created"),
                json.optLong("duration"), TakeStatus.valueOf(json.getString("status")), json.optString("note"),
                RecordingSettings(json.optInt("gain"), json.optInt("offset"), json.optInt("echo"), json.optInt("reverb")), json.optInt("micRate", RECORDING_RATE),
                json.optInt("backingRate", RECORDING_RATE), json.optLong("vocalStart"), json.optLong("backingStart"),
                json.optBoolean("hardware"), json.optLong("limited"), json.optLong("generation"), file(directory.name, true).exists())
        }.getOrNull()
    }.sortedByDescending { it.createdAtMs }
    fun finish(take: RecordingTake, interrupted: Boolean = false): RecordingTake {
        val directory = session(take.id)
        val temporary = File(exports, "${take.id}.wav.partial")
        try {
            val music = File(directory, "backing.wav").takeIf { it.length() > 44 && take.backingStartNs > 0 }
            val duration = WaveMixer.mix(File(directory, "voice.wav"), music, temporary, take)
            check(temporary.renameTo(file(take.id))) { "The recording could not be saved." }
            val result = take.copy(durationMs = duration, status = if (interrupted) TakeStatus.INTERRUPTED else TakeStatus.READY,
                note = if (music == null) "${take.note} Voice only; no backing audio was captured.".trim() else take.note)
            save(result)
            File(directory, "voice.wav").delete(); File(directory, "backing.wav").delete()
            return result
        } finally { temporary.delete() }
    }
    fun recover() {
        list().filter { it.status in listOf(TakeStatus.CAPTURING, TakeStatus.SAVING) }.forEach { take ->
            try {
                if (file(take.id).exists()) save(take.copy(status = TakeStatus.INTERRUPTED, note = "Recovered after the app closed."))
                else finish(take.copy(note = "Recovered after the app closed."), interrupted = true)
            } catch (_: Exception) { save(take.copy(status = TakeStatus.FAILED, note = "Capture interrupted. Free space and retry recovery, or delete this take.")) }
        }
        exports.listFiles().orEmpty().filter { it.name.endsWith(".partial") }.forEach { it.delete() }
    }
    fun retry(id: String) { list().find { it.id == id && it.status == TakeStatus.FAILED }?.let { finish(it, interrupted = true) } }
    fun delete(id: String) {
        session(id).deleteRecursively(); file(id).delete(); file(id, true).delete()
    }
    fun hasSpace() = android.os.StatFs(root.absolutePath).availableBytes > 16L * 1024 * 1024
}
