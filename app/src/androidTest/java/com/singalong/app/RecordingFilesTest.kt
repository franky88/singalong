package com.singalong.app

import android.media.MediaCodec
import android.media.MediaExtractor
import android.media.MediaFormat
import android.Manifest
import android.content.ContextWrapper
import android.content.pm.PackageManager
import androidx.core.content.FileProvider
import androidx.test.platform.app.InstrumentationRegistry
import com.singalong.app.recording.*
import com.singalong.core.*
import org.junit.Assert.*
import org.junit.Test
import java.io.File
import java.io.RandomAccessFile
import java.nio.ByteBuffer
import java.nio.ByteOrder
import java.util.UUID
import kotlin.math.abs
import kotlin.math.sin
import org.json.JSONObject

class RecordingFilesTest {
    private val context get() = InstrumentationRegistry.getInstrumentation().targetContext
    private fun folder() = File(context.cacheDir, "recording-test-${UUID.randomUUID()}").apply { mkdirs() }
    private fun wave(file: File, rate: Int, frames: Int, sample: (Int) -> Float) {
        WaveWriter(file, rate, 1).use { writer ->
            val bytes = ByteBuffer.allocate(frames * 2).order(ByteOrder.LITTLE_ENDIAN)
            repeat(frames) { bytes.putShort((sample(it) * 32767).toInt().toShort()) }
            writer.append(bytes.array())
        }
    }
    @Test fun knownOffsetsResamplingAndOverloadProduceTheExpectedStereoWave() {
        val dir = folder()
        try {
            val voice = File(dir, "voice.wav"); val backing = File(dir, "backing.wav"); val mix = File(dir, "mix.wav")
            wave(voice, 24000, 24000) { if (it in 2400..2447) 1f else 0f }
            wave(backing, 48000, 48000) { 0f }
            val take = RecordingTake(UUID.randomUUID().toString(), "test", "Known timing", 1,
                settings = RecordingSettings(vocalOffsetMs = 50), vocalStartNs = 1_000_000_000, backingStartNs = 1_000_000_000)
            assertEquals(1000L, WaveMixer.mix(voice, backing, mix, take))
            WaveReader(mix).use {
                assertEquals(2, it.channels); assertEquals(48000, it.rate); assertEquals(48000L, it.frames)
                assertEquals(0f, it.sample(7198.0, 0), .001f)
                assertEquals(.7f, it.sample(7200.0, 0), .002f)
                assertEquals(it.sample(7200.0, 0), it.sample(7200.0, 1), .001f)
            }
            wave(voice, 48000, 48000) { 1f }; wave(backing, 48000, 48000) { 1f }
            WaveMixer.mix(voice, backing, mix, take.copy(settings = RecordingSettings()))
            WaveReader(mix).use { assertEquals(.95f, it.sample(100.0, 0), .001f) }
        } finally { dir.deleteRecursively() }
    }
    @Test fun effectsPersistPerTakeAndLegacyManifestsKeepDryAudio() {
        val dir = folder()
        try {
            val store = RecordingStore(context, dir)
            val settings = RecordingSettings(3, 20, 25, 30)
            val take = store.create(Song("effects", "Effects", "Test", "file:///test.wav"), 1, settings)
            assertEquals(settings, store.list().single().settings)
            val manifest = File(store.session(take.id), "take.json")
            val old = JSONObject(manifest.readText()).apply { remove("echo"); remove("reverb") }
            manifest.writeText(old.toString())
            val legacy = store.list().single()
            assertEquals(RecordingSettings(3, 20), legacy.settings)
            assertEquals(take.id, legacy.id)
        } finally { dir.deleteRecursively() }
    }

    @Test fun savedEffectsOnlyChangeTheVoiceAndRecoveryKeepsTheChosenSound() {
        val dir = folder()
        try {
            val voice = File(dir, "voice.wav"); val backing = File(dir, "backing.wav")
            wave(voice, 48000, 48000) { if (it == 4800) .5f else 0f }
            wave(backing, 48000, 48000) { .1f }
            val before = voice.readBytes()
            val take = RecordingTake(UUID.randomUUID().toString(), "echo", "Echo", 1,
                settings = RecordingSettings(vocalOffsetMs = 50, echoPercent = 50),
                vocalStartNs = 1_000_000_000, backingStartNs = 1_000_000_000)
            val destination = File(dir, "mix.wav")
            assertEquals(2500L, WaveMixer.mix(voice, backing, destination, take))
            assertArrayEquals(before, voice.readBytes())
            WaveReader(destination).use { mix ->
                assertEquals(.07f, mix.sample(5000.0, 0), .001f)
                assertEquals(.07f, mix.sample(7199.0, 0), .001f)
                assertTrue(mix.sample(7200.0, 0) > .29f)
                assertTrue(mix.sample((7200 + 11520).toDouble(), 0) > .14f)
                assertEquals(120_000L, mix.frames)
            }
            val store = RecordingStore(context, File(dir, "recover"))
            val saved = store.create(Song("recover-effects", "Recover", "Test", "file:///test.wav"), 2,
                RecordingSettings(reverbPercent = 40))
            wave(File(store.session(saved.id), "voice.wav"), 48000, 24000) { if (it == 200) .7f else 0f }
            store.recover()
            val recovered = store.list().single()
            assertEquals(TakeStatus.INTERRUPTED, recovered.status)
            assertEquals(saved.settings, recovered.settings)
            assertEquals(2000L, recovered.durationMs)
            WaveReader(store.file(saved.id)).use { mix ->
                assertTrue((1700 until 24_000).any { abs(mix.sample(it.toDouble(), 0)) > .0001f })
            }
        } finally { dir.deleteRecursively() }
    }

    @Test fun effectsTailCannotExceedTheTenMinuteOutputLimit() {
        val dir = folder()
        try {
            val voice = File(dir, "long.wav")
            wave(voice, RECORDING_RATE, 1) { 0f }
            RandomAccessFile(voice, "rw").use { it.setLength(44 + MAX_RECORDING_MS * RECORDING_RATE / 1000 * 2) }
            val destination = File(dir, "long-mix.wav")
            val take = RecordingTake(UUID.randomUUID().toString(), "long", "Long", 1,
                settings = RecordingSettings(echoPercent = 50, reverbPercent = 50))
            assertEquals(MAX_RECORDING_MS, WaveMixer.mix(voice, null, destination, take))
            WaveReader(destination).use { assertEquals(MAX_RECORDING_MS * RECORDING_RATE / 1000, it.frames) }
        } finally { dir.deleteRecursively() }
    }
    @Test fun interruptedCaptureRecoversCompleteFramesWithoutChangingSongIdentity() {
        val dir = folder()
        try {
            val store = RecordingStore(context, dir)
            val song = Song(id = "original-id", title = "Recovery fixture", artist = "Test", uri = "file:///test.wav")
            val take = store.create(song, 78, RecordingSettings(gainDb = 3))
            wave(File(store.session(take.id), "voice.wav"), 48000, 24000) { .25f }
            // Simulate a stale header checkpoint after process death.
            RandomAccessFile(File(store.session(take.id), "voice.wav"), "rw").use { it.seek(40); it.writeInt(0) }
            store.recover()
            val saved = store.list().single()
            assertEquals(TakeStatus.INTERRUPTED, saved.status); assertEquals(take.id, saved.id)
            assertEquals("original-id", saved.songId); assertEquals(78L, saved.generation)
            assertEquals(500L, saved.durationMs); assertTrue(saved.note.contains("Voice only"))
            WaveReader(store.file(saved.id)).use { assertTrue(it.sample(100.0, 0) > .1f) }
            assertFalse(File(store.session(take.id), "voice.wav").exists())
            assertThrows(IllegalArgumentException::class.java) { store.delete("../outside") }
            store.delete(take.id); assertTrue(store.list().isEmpty()); assertFalse(store.file(take.id).exists())
        } finally { dir.deleteRecursively() }
    }
    @Test fun missingOrBrokenCaptureRemainsVisibleAndFailedInsteadOfBeingDiscarded() {
        val dir = folder()
        try {
            val store = RecordingStore(context, dir)
            val take = store.create(Song("broken", "Broken", "Test", "file:///test.wav"), 1, RecordingSettings())
            File(store.session(take.id), "voice.wav").writeBytes(byteArrayOf(1, 2, 3))
            store.recover()
            assertEquals(TakeStatus.FAILED, store.list().single().status)
            assertTrue(File(store.session(take.id), "voice.wav").exists())
        } finally { dir.deleteRecursively() }
    }
    @Test fun failedPublicationRetainsSourcesAndSucceedsAfterStorageIsAvailable() {
        val dir = folder()
        try {
            val store = RecordingStore(context, dir)
            val take = store.create(Song("retry", "Retry", "Test", "file:///test.wav"), 1, RecordingSettings())
            val voice = File(store.session(take.id), "voice.wav")
            wave(voice, 48000, 24000) { .25f }
            store.file(take.id).mkdirs() // Filesystem refuses publishing a file over a directory.
            assertThrows(Exception::class.java) { store.finish(take) }
            assertTrue(voice.exists()); assertFalse(File(store.exports, "${take.id}.wav.partial").exists())
            store.file(take.id).delete()
            store.finish(take)
            assertEquals(TakeStatus.READY, store.list().single().status)
            assertTrue(store.file(take.id).length() > 44)
        } finally { dir.deleteRecursively() }
    }
    @Test fun backingQueueIsBoundedAndStopsAcceptingAfterCaptureFinishes() {
        val tap = PlaybackCapture(false)
        val buffer = ByteBuffer.allocate(4096)
        repeat(160) { tap.offer(buffer, 48000, 2) }
        assertEquals(128, tap.queue.size); assertEquals(32L, tap.dropped.get())
        tap.finish(); tap.queue.clear(); tap.offer(buffer, 48000, 2)
        assertTrue(tap.queue.isEmpty()); tap.close()
    }
    @Test fun deniedPermissionNeverArmsTheMicrophoneAndProviderOnlyExposesExports() {
        val denied = object : ContextWrapper(context) {
            override fun checkPermission(permission: String, pid: Int, uid: Int) =
                if (permission == Manifest.permission.RECORD_AUDIO) PackageManager.PERMISSION_DENIED else super.checkPermission(permission, pid, uid)
        }
        val controller = RecordingController(denied)
        try {
            val deadline = System.nanoTime() + 5_000_000_000
            while (controller.state.value.loading && System.nanoTime() < deadline) Thread.sleep(10)
            var armed = false
            controller.start(Song("denied", "Denied", "Test", "file:///test.wav"), 1, RecordingSettings()) { armed = true }
            assertFalse(armed); assertEquals(CapturePhase.IDLE, controller.state.value.phase)
            assertTrue(controller.state.value.error!!.contains("microphone access"))
            val provider = context.packageManager.resolveContentProvider("${context.packageName}.recordings", 0)!!
            assertFalse(provider.exported); assertTrue(provider.grantUriPermissions)
            assertThrows(IllegalArgumentException::class.java) {
                FileProvider.getUriForFile(context, "${context.packageName}.recordings", File(context.filesDir, "recordings/sessions/private.wav"))
            }
        } finally { controller.close() }
    }
    @Test fun m4aExportDecodesTheKnownToneWithMatchingDurationAndNoSourceChanges() {
        val dir = folder()
        try {
            val voice = File(dir, "voice.wav"); val wave = File(dir, "mix.wav"); val m4a = File(dir, "mix.m4a")
            wave(voice, 48000, 48000) { (.3 * sin(2 * Math.PI * 440 * it / 48000)).toFloat() }
            WaveMixer.mix(voice, null, wave, RecordingTake(UUID.randomUUID().toString(), "tone", "Tone", 1,
                settings = RecordingSettings(echoPercent = 25, reverbPercent = 30)))
            val original = wave.readBytes()
            M4aEncoder.encode(wave, m4a)
            assertArrayEquals(original, wave.readBytes()); assertTrue(m4a.length() < wave.length())
            val extractor = MediaExtractor()
            try {
                extractor.setDataSource(m4a.absolutePath); assertEquals(1, extractor.trackCount)
                val format = extractor.getTrackFormat(0)
                assertEquals("audio/mp4a-latm", format.getString(MediaFormat.KEY_MIME))
                assertEquals(2, format.getInteger(MediaFormat.KEY_CHANNEL_COUNT))
                assertTrue(abs(format.getLong(MediaFormat.KEY_DURATION) - 2_500_000) < 100_000)
                extractor.selectTrack(0)
                val decoder = MediaCodec.createDecoderByType(format.getString(MediaFormat.KEY_MIME)!!)
                try {
                    decoder.configure(format, null, null, 0); decoder.start()
                    var sentEnd = false; var ended = false; var peak = 0; var frames = 0L
                    val info = MediaCodec.BufferInfo(); val deadline = System.nanoTime() + 10_000_000_000
                    while (!ended && System.nanoTime() < deadline) {
                        if (!sentEnd) {
                            val index = decoder.dequeueInputBuffer(10000)
                            if (index >= 0) {
                                val buffer = decoder.getInputBuffer(index)!!
                                val count = extractor.readSampleData(buffer, 0)
                                decoder.queueInputBuffer(index, 0, maxOf(0, count), if (count < 0) 0 else extractor.sampleTime,
                                    if (count < 0) MediaCodec.BUFFER_FLAG_END_OF_STREAM else 0)
                                if (count < 0) sentEnd = true else extractor.advance()
                            }
                        }
                        val index = decoder.dequeueOutputBuffer(info, 10000)
                        if (index >= 0) {
                            val buffer = decoder.getOutputBuffer(index)!!.order(ByteOrder.LITTLE_ENDIAN)
                            buffer.position(info.offset); buffer.limit(info.offset + info.size)
                            while (buffer.remaining() >= 2) peak = maxOf(peak, abs(buffer.short.toInt()))
                            frames += info.size / 4
                            ended = info.flags and MediaCodec.BUFFER_FLAG_END_OF_STREAM != 0
                            decoder.releaseOutputBuffer(index, false)
                        }
                    }
                    assertTrue(ended); assertTrue(frames in 119000..125000); assertTrue(peak in 2000..20000)
                } finally { runCatching { decoder.stop() }; decoder.release() }
            } finally { extractor.release() }
            assertFalse(File(dir, "mix.m4a.partial").exists())
        } finally { dir.deleteRecursively() }
    }
}
