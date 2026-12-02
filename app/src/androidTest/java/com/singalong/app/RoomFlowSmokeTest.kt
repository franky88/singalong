package com.singalong.app

import androidx.compose.ui.test.*
import androidx.compose.ui.test.junit4.createAndroidComposeRule
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.ViewModelProvider
import com.singalong.app.data.LibraryStore
import com.singalong.core.*
import org.json.JSONObject
import org.junit.Assert.*
import org.junit.Rule
import org.junit.Test
import java.net.Socket
import java.util.concurrent.Executors
import java.util.concurrent.TimeUnit
import androidx.test.platform.app.InstrumentationRegistry
import android.graphics.Bitmap
import java.io.File
import com.singalong.app.data.LibraryDatabase
import com.singalong.app.data.LibraryStore.Companion.DATABASE_NAME

class RoomFlowSmokeTest {
    private val compose = createAndroidComposeRule<MainActivity>()
    @get:Rule val rules: org.junit.rules.RuleChain = org.junit.rules.RuleChain.outerRule(IsolatedLibraryRule()).around(compose)

    @Test fun concurrentGuestsRetryReorderSingerQueueClearRotationAndBackground() {
        lateinit var model: SingAlongViewModel
        compose.activityRule.scenario.onActivity { model = ViewModelProvider(it)[SingAlongViewModel::class.java] }
        compose.waitUntil(15000) { !model.state.value.loading }
        compose.activityRule.scenario.onActivity { model.clearQueue(); model.stop(); model.startTestRoom() }
        compose.waitUntil(15000) { model.state.value.room.active }
        val code = model.state.value.room.code
        fun pair(name: String) = roomRequest(18080, "/v1/pair", JSONObject().put("code", code).put("singer", name)).headers.getValue("set-cookie").substringBefore(';')
        val a = pair("Alex"); val b = pair("Sam")
        val song = model.state.value.library.songs.first { it.id == "demo-first-light" }
        val requestIds = listOf("d", "e").associateWith { java.util.UUID.randomUUID().toString().replace("-", "") }
        fun request(id: String, singer: String) = JSONObject().put("requestId", requestIds.getValue(id)).put("songId", song.id).put("singer", singer)
        val pool = Executors.newFixedThreadPool(2)
        try {
            val one = pool.submit<HttpResult> { roomRequest(18080, "/v1/queue", request("d", "Alex"), a) }
            val two = pool.submit<HttpResult> { roomRequest(18080, "/v1/queue", request("e", "Sam"), b) }
            assertEquals(200, one.get(15, TimeUnit.SECONDS).status); assertEquals(200, two.get(15, TimeUnit.SECONDS).status)
            compose.waitUntil { model.state.value.library.queue.size == 2 }
            val original = model.state.value.library.queue
            assertEquals(setOf("Alex", "Sam"), original.map { it.singer }.toSet())
            assertEquals(original, LibraryStore(compose.activity.applicationContext).read().queue)
            assertEquals(200, roomRequest(18080, "/v1/queue", request("d", "Alex"), a).status)
            assertEquals(409, roomRequest(18080, "/v1/queue", request("d", "Other"), a).status)
            assertEquals(2, model.state.value.library.queue.size)

            compose.onNodeWithText("Queue", useUnmergedTree = true).performClick()
            compose.waitUntil { model.state.value.room.guests == 2 }
            compose.onNodeWithText("Wi-Fi room · 2 guests").performClick()
            compose.onNodeWithContentDescription("Room address QR code").assertIsDisplayed()
            val context = InstrumentationRegistry.getInstrumentation().targetContext
            File(context.getExternalFilesDir(null), "room-0.6.png").outputStream().use { output ->
                InstrumentationRegistry.getInstrumentation().uiAutomation.takeScreenshot().compress(Bitmap.CompressFormat.PNG, 100, output)
            }
            compose.onNodeWithText("New code").performClick()
            assertEquals(200, roomRequest(18080, "/v1/state", cookie = a).status)
            compose.onNodeWithText("Close").performClick()
            compose.onAllNodesWithContentDescription("Queue options for ${song.title}").onFirst().performClick()
            compose.onNodeWithText("Move down").performClick()
            assertEquals(original.reversed(), model.state.value.library.queue)
            compose.onAllNodesWithContentDescription("Queue options for ${song.title}").onFirst().performClick()
            compose.onNodeWithText("Edit singer").performClick()
            compose.onNode(hasSetTextAction()).performTextReplacement("Taylor")
            compose.onNodeWithText("Save singer").performClick()
            assertEquals("Taylor", model.state.value.library.queue.first().singer)
            compose.activityRule.scenario.onActivity { model.next() }
            compose.waitUntil(15000) { model.state.value.isPlaying }
            assertEquals("Taylor", model.state.value.library.currentSinger)
            val roomUrl = model.state.value.room.url
            compose.activityRule.scenario.recreate(); compose.waitForIdle()
            assertEquals(roomUrl, model.state.value.room.url)
            assertEquals(200, roomRequest(18080, "/v1/state", cookie = a).status)

            // SSE reconnect always starts with a complete current snapshot, even with an old event ID.
            Socket("127.0.0.1", 18080).use { socket ->
                socket.soTimeout = 15000
                socket.getOutputStream().write("GET /v1/events HTTP/1.1\r\nHost: 127.0.0.1:18080\r\nCookie: $a\r\nAccept-Encoding: gzip\r\nLast-Event-ID: 0\r\n\r\n".toByteArray())
                val reader = socket.getInputStream().bufferedReader(); var data = ""
                repeat(40) { if (data.isEmpty()) { val line = reader.readLine(); assertFalse(line.lowercase().startsWith("content-encoding: gzip")); if (line.startsWith("data: ")) data = line.removePrefix("data: ") } }
                assertEquals(1, JSONObject(data).getJSONArray("queue").length())
                assertEquals("Taylor", JSONObject(data).getString("currentSinger"))
            }
            compose.onNodeWithText("Queue", useUnmergedTree = true).performClick()
            compose.onNodeWithText("Clear queue").performClick(); compose.onNodeWithText("Cancel").performClick()
            assertEquals(1, model.state.value.library.queue.size)
            compose.onNodeWithText("Clear queue").performClick(); compose.onNodeWithText("Clear all").performClick()
            assertTrue(model.state.value.library.queue.isEmpty()); assertTrue(model.state.value.isPlaying)
            assertEquals(200, roomRequest(18080, "/v1/queue", request("d", "Alex"), a).status)
            assertTrue(model.state.value.library.queue.isEmpty())
            compose.activityRule.scenario.moveToState(Lifecycle.State.CREATED)
            compose.waitUntil { !model.state.value.room.active && !model.state.value.isPlaying }
            compose.activityRule.scenario.moveToState(Lifecycle.State.RESUMED)
            assertFalse(model.state.value.room.active)
        } finally {
            pool.shutdownNow()
            compose.activityRule.scenario.onActivity { model.stopRoom(); model.clearQueue(); model.stop() }
        }
    }

    @Test fun failedHostCommitCanRetryWithoutLosingConcurrentLocalEdits() {
        lateinit var model: SingAlongViewModel
        compose.activityRule.scenario.onActivity { model = ViewModelProvider(it)[SingAlongViewModel::class.java] }
        compose.waitUntil(15000) { !model.state.value.loading }
        compose.activityRule.scenario.onActivity { model.clearQueue(); model.startTestRoom() }
        compose.waitUntil(15000) { model.state.value.room.active }
        val context = compose.activity.applicationContext
        val cookie = roomRequest(18080, "/v1/pair", JSONObject().put("code", model.state.value.room.code).put("singer", "Sam")).headers.getValue("set-cookie").substringBefore(';')
        val song = model.state.value.library.songs.first()
        val request = JSONObject().put("requestId", java.util.UUID.randomUUID().toString().replace("-", "")).put("songId", song.id).put("singer", "FAIL")
        LibraryDatabase(context, DATABASE_NAME).use { it.writableDatabase.execSQL("CREATE TRIGGER reject_remote BEFORE INSERT ON queue_entries WHEN NEW.singer='FAIL' BEGIN SELECT RAISE(ABORT,'injected remote failure'); END") }
        try {
            assertEquals(503, roomRequest(18080, "/v1/queue", request, cookie).status)
            compose.activityRule.scenario.onActivity { model.reserve(song) }
            compose.waitUntil(10000) { LibraryStore(context).read().queue.size == 1 }
            assertEquals("", LibraryStore(context).read().queue.single().singer)
            LibraryDatabase(context, DATABASE_NAME).use { it.writableDatabase.execSQL("DROP TRIGGER reject_remote") }
            assertEquals(200, roomRequest(18080, "/v1/queue", request, cookie).status)
            assertEquals(2, LibraryStore(context).read().queue.size)
            assertEquals(1, LibraryStore(context).read().queue.count { it.singer == "FAIL" })
        } finally {
            LibraryDatabase(context, DATABASE_NAME).use { it.writableDatabase.execSQL("DROP TRIGGER IF EXISTS reject_remote") }
            compose.activityRule.scenario.onActivity { model.stopRoom(); model.clearQueue() }
        }
    }
}
