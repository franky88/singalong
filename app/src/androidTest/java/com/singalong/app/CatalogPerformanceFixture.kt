package com.singalong.app

import android.os.Debug
import android.os.SystemClock
import androidx.compose.ui.test.junit4.createEmptyComposeRule
import androidx.lifecycle.ViewModelProvider
import androidx.test.core.app.ActivityScenario
import androidx.test.platform.app.InstrumentationRegistry
import com.singalong.app.data.LibraryStore
import com.singalong.core.QueueEntry
import com.singalong.core.SongSearchRequest
import org.json.JSONArray
import org.json.JSONObject
import org.junit.Assert.*
import org.junit.Assume.assumeTrue
import org.junit.Rule
import org.junit.Test
import java.io.File
import java.util.concurrent.atomic.AtomicBoolean
import java.util.concurrent.atomic.AtomicLong

/** Opt-in measurements against real metadata; mutations use a separate disposable database. */
class CatalogPerformanceFixture {
    @get:Rule val compose = createEmptyComposeRule()

    @Test fun profileInstalledCatalogStartupQueriesAndSnapshotWrites() {
        val args = InstrumentationRegistry.getArguments()
        assumeTrue(args.getString("profileCatalog") == "true")
        val label = args.getString("profileLabel") ?: "current"
        require(label.matches(Regex("[a-zA-Z0-9._-]+")))
        val context = InstrumentationRegistry.getInstrumentation().targetContext
        val report = JSONObject().put("label", label).put("device", android.os.Build.MODEL)
            .put("api", android.os.Build.VERSION.SDK_INT)
        val sampling = AtomicBoolean(true)
        val peakJava = AtomicLong()
        val peakNative = AtomicLong()
        val peakPss = AtomicLong()
        val sampler = Thread {
            while (sampling.get()) {
                val runtime = Runtime.getRuntime()
                peakJava.accumulateAndGet(runtime.totalMemory() - runtime.freeMemory(), ::maxOf)
                peakNative.accumulateAndGet(Debug.getNativeHeapAllocatedSize(), ::maxOf)
                val info = Debug.MemoryInfo(); Debug.getMemoryInfo(info)
                peakPss.accumulateAndGet(info.totalPss.toLong() * 1024, ::maxOf)
                Thread.sleep(250)
            }
        }.apply { isDaemon = true; start() }
        try {
            val launched = SystemClock.elapsedRealtime()
            var library = com.singalong.core.Library()
            ActivityScenario.launch(MainActivity::class.java).use { scenario ->
                lateinit var model: SingAlongViewModel
                scenario.onActivity { model = ViewModelProvider(it)[SingAlongViewModel::class.java] }
                compose.waitUntil(90_000) { !model.state.value.loading && !model.state.value.search.loading }
                report.put("instrumented_activity_catalog_ready_ms", SystemClock.elapsedRealtime() - launched)
                library = model.state.value.library
                assertTrue("Install the complete collection before profiling", library.songs.size >= 47_904)
                assertFalse(model.state.value.isPlaying)
                report.put("catalog_rows", library.songs.size)
                report.put("startup_peak_java_bytes", peakJava.get()).put("startup_peak_native_bytes", peakNative.get())
                    .put("startup_peak_pss_bytes", peakPss.get())
            }
            StoreFixture().use { fixture ->
                val seeded = SystemClock.elapsedRealtime()
                fixture.store.save(library)
                report.put("fixture_seed_ms", SystemClock.elapsedRealtime() - seeded)
                fun samples(count: Int, action: (Int) -> Unit): JSONArray = JSONArray().apply {
                    repeat(count) { index -> val start = SystemClock.elapsedRealtimeNanos(); action(index); put((SystemClock.elapsedRealtimeNanos() - start) / 1_000_000.0) }
                }
                report.put("fresh_store_read_ms", samples(3) { assertEquals(library.songs.size, fixture.newStore().read().songs.size) })
                val requests = listOf(SongSearchRequest(), SongSearchRequest("Dream On Depeche Mode"),
                    SongSearchRequest("Ikaw"), SongSearchRequest("no-such-catalog-fixture"), SongSearchRequest(favoritesOnly = true))
                report.put("query_ms", samples(15) { assertTrue(fixture.store.searchSongs(requests[it % requests.size]).items.size <= 50) })
                var current = fixture.store.read()
                report.put("queue_snapshot_save_ms", samples(6) { index ->
                    current = current.copy(queue = if (index % 2 == 0) current.queue + QueueEntry("profile-$index", current.songs.first().id) else current.queue.dropLast(1))
                    fixture.store.save(current)
                })
                val target = current.songs[current.songs.size / 2].id
                report.put("favorite_snapshot_save_ms", samples(6) {
                    current = current.copy(songs = current.songs.map { if (it.id == target) it.copy(favorite = !it.favorite) else it })
                    fixture.store.save(current)
                })
                assertEquals(library, fixture.newStore().read())
            }
            report.put("whole_fixture_peak_java_bytes", peakJava.get()).put("whole_fixture_peak_native_bytes", peakNative.get())
                .put("whole_fixture_peak_pss_bytes", peakPss.get())
            File(context.getExternalFilesDir(null), "catalog-performance-$label.json").writeText(report.toString(2))
            println("CATALOG PERFORMANCE: $report")
        } finally { sampling.set(false); sampler.join(2000) }
    }
}
