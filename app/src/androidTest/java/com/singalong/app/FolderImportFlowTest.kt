package com.singalong.app

import android.content.ContentValues
import android.net.Uri
import android.provider.MediaStore
import androidx.compose.ui.test.*
import androidx.compose.ui.test.junit4.createAndroidComposeRule
import androidx.lifecycle.ViewModelProvider
import androidx.test.filters.SdkSuppress
import androidx.test.platform.app.InstrumentationRegistry
import androidx.test.uiautomator.By
import androidx.test.uiautomator.BySelector
import androidx.test.uiautomator.UiDevice
import androidx.test.uiautomator.Until
import com.singalong.app.data.LibraryStore
import org.junit.Assert.*
import org.junit.Rule
import org.junit.Test
import java.util.UUID
import java.util.regex.Pattern

@SdkSuppress(minSdkVersion = 29)
class FolderImportFlowTest {
    private val compose = createAndroidComposeRule<MainActivity>()
    @get:Rule val rules: org.junit.rules.RuleChain = org.junit.rules.RuleChain.outerRule(IsolatedLibraryRule()).around(compose)

    @Test fun pickerReviewRescanAndRecoveryKeepTheSongIdentity() {
        val context = compose.activity.applicationContext
        val resolver = context.contentResolver
        val folderName = "SingAlongFolder-${UUID.randomUUID().toString().take(8)}"
        val files = mutableListOf<Uri>()
        fun add(name: String): Uri {
            val uri = resolver.insert(MediaStore.Downloads.EXTERNAL_CONTENT_URI, ContentValues().apply {
                put(MediaStore.MediaColumns.DISPLAY_NAME, name)
                put(MediaStore.MediaColumns.MIME_TYPE, "audio/midi")
                put(MediaStore.MediaColumns.RELATIVE_PATH, "Download/$folderName/")
                put(MediaStore.MediaColumns.IS_PENDING, 1)
            })!!
            files.add(uri)
            resolver.openOutputStream(uri)!!.use { output -> context.assets.open("first_light.mid").use { it.copyTo(output) } }
            resolver.update(uri, ContentValues().apply { put(MediaStore.MediaColumns.IS_PENDING, 0) }, null, null)
            return uri
        }
        lateinit var model: SingAlongViewModel
        compose.activityRule.scenario.onActivity { model = ViewModelProvider(it)[SingAlongViewModel::class.java] }
        val device = UiDevice.getInstance(InstrumentationRegistry.getInstrumentation())
        fun click(selector: BySelector) {
            val item = device.wait(Until.findObject(selector), 10_000)
            requireNotNull(item) { "Folder picker could not find $selector" }.click()
        }
        fun openFolders() {
            compose.onNodeWithTag("song-library").performScrollToNode(hasText("Folders"))
            compose.onNodeWithText("Folders").performClick()
        }
        fun rescan() {
            openFolders()
            compose.onNodeWithText("Rescan").performClick()
            compose.waitUntil(20_000) { model.state.value.folderReview != null }
        }
        fun apply() {
            compose.onNodeWithText("Apply folder changes").performClick()
            compose.waitUntil(20_000) { model.state.value.folderStatus == null }
        }
        try {
            val first = add("a.mid")
            val duplicate = add("duplicate.mid")
            // Keep the provider directory present after the song files are removed.
            add("keep.mid")
            resolver.openOutputStream(files.last(), "wt")!!.use { it.write(byteArrayOf(0)) }
            compose.waitUntil(15_000) { !model.state.value.loading && !model.state.value.search.loading }
            openFolders()
            compose.onNodeWithText("Choose folder").performClick()
            device.wait(Until.findObject(By.desc("Show roots")), 3_000)?.click()
            val downloads = device.wait(Until.findObject(By.res("android:id/title").text("Downloads")), 3_000)
            downloads?.click()
            click(By.text(folderName))
            click(By.text(Pattern.compile("(?i)use this folder|select|allow access to .+")))
            device.wait(Until.findObject(By.text(Pattern.compile("(?i)allow"))), 3_000)?.click()

            compose.waitUntil(20_000) { model.state.value.folderReview != null }
            val review = model.state.value.folderReview!!
            assertEquals(1, review.added)
            assertEquals(1, review.duplicates)
            assertEquals(1, review.unreadable)
            assertTrue(LibraryStore(context).read().folders.isEmpty())
            apply()
            val initial = LibraryStore(context).read()
            val song = initial.songs.single { it.folderTrack != null }
            val folder = initial.folders.single()
            assertTrue(resolver.persistedUriPermissions.any { it.isReadPermission && it.uri.toString() == folder.treeUri })

            resolver.delete(first, null, null)
            resolver.delete(duplicate, null, null)
            rescan()
            assertEquals(1, model.state.value.folderReview!!.missing)
            compose.onNode(hasText("Cancel") and hasAnyAncestor(isDialog())).performClick()
            assertFalse(LibraryStore(context).read().songs.first { it.id == song.id }.folderTrack!!.missing)
            rescan()
            apply()
            assertTrue(LibraryStore(context).read().songs.first { it.id == song.id }.folderTrack!!.missing)

            add("recovered.mid")
            rescan()
            assertEquals(1, model.state.value.folderReview!!.updated)
            apply()
            val restored = LibraryStore(context).read().songs.single { it.folderTrack != null }
            assertEquals(song.id, restored.id)
            assertEquals(song.code, restored.code)
            assertFalse(restored.folderTrack!!.missing)
        } finally {
            files.forEach { resolver.delete(it, null, null) }
            LibraryStore(context).read().folders.forEach {
                runCatching { resolver.releasePersistableUriPermission(Uri.parse(it.treeUri), android.content.Intent.FLAG_GRANT_READ_URI_PERMISSION) }
            }
        }
    }
}
