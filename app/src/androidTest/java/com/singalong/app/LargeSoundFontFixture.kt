package com.singalong.app

import android.net.Uri
import android.os.SystemClock
import androidx.compose.ui.test.junit4.createEmptyComposeRule
import androidx.lifecycle.ViewModelProvider
import androidx.test.core.app.ActivityScenario
import androidx.test.platform.app.InstrumentationRegistry
import com.singalong.app.data.LibraryStore
import com.singalong.app.playback.NativeMidiBridge
import com.singalong.core.SoundFont
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Assume.assumeTrue
import org.junit.Rule
import org.junit.Test
import java.io.File

/** Opt in with -e largeSoundFont true and place dreamsam.sf2 in the app's external files directory. */
class LargeSoundFontFixture {
    private val compose = createEmptyComposeRule()
    @get:Rule val rules: org.junit.rules.RuleChain = org.junit.rules.RuleChain.outerRule(IsolatedLibraryRule()).around(compose)

    @Test fun importDreamSamAndPlaySeekResume() {
        assumeTrue(InstrumentationRegistry.getArguments().getString("largeSoundFont") == "true")
        val context = InstrumentationRegistry.getInstrumentation().targetContext
        val source = File(context.getExternalFilesDir(null)!!, "dreamsam.sf2")
        assertEquals("Copy the DreamSAM reference bank to the app's external files directory", 1_323_085_196L, source.length())
        var imported: File? = null
        try {
            ActivityScenario.launch(MainActivity::class.java).use { scenario ->
                lateinit var model: SingAlongViewModel
                scenario.onActivity { model = ViewModelProvider(it)[SingAlongViewModel::class.java] }
                compose.waitUntil(30_000) { !model.state.value.loading }

                val started = SystemClock.elapsedRealtime()
                scenario.onActivity { model.chooseSoundFont(Uri.fromFile(source)) }
                compose.waitUntil(240_000) { !model.state.value.importingFont }
                val bank = model.state.value.library.soundFont
                assertTrue(model.state.value.message, bank.path != SoundFont.DEFAULT_PATH)
                imported = File(bank.path)
                assertEquals(source.length(), imported!!.length())
                assertEquals(488, bank.presets)
                compose.waitUntil(10_000) { LibraryStore(context).read().soundFont == bank }
                println("DreamSAM import took ${SystemClock.elapsedRealtime() - started} ms for ${bank.presets} presets")

                scenario.onActivity { model.play(model.state.value.library.songs.first { it.id == "demo-midi-first-light" }) }
                compose.waitUntil(30_000) {
                    val state = model.state.value
                    state.isPlaying && state.positionMs > 500 && (state.midiDiagnostics?.peak ?: 0) > 100
                }
                scenario.onActivity { model.toggle(); model.seek(4_000) }
                compose.waitUntil(30_000) {
                    val state = model.state.value
                    !state.isPreparing && !state.isPlaying && state.positionMs in 3_990..4_010
                }
                scenario.onActivity { model.toggle() }
                compose.waitUntil(30_000) {
                    val state = model.state.value
                    state.isPlaying && state.positionMs > 4_500 && (state.midiDiagnostics?.peak ?: 0) > 100
                }
                println("DreamSAM resumed with ${model.state.value.midiDiagnostics}")
                scenario.onActivity { model.stop(); model.useDefaultSoundFont() }
                assertTrue(imported!!.isFile)

                fun guitar(bankNumber: Int) = NativeMidiBridge.renderProbe(bank.path,
                    longArrayOf(500_000, 500_000, 750_000, 1_500_000),
                    intArrayOf(0xB0 or (bankNumber shl 16), 0xC0 or (25 shl 8),
                        0x90 or (60 shl 8) or (100 shl 16), 0x80 or (60 shl 8)), 1_500_000)
                val standard = guitar(0)
                val variation = guitar(8)
                assertTrue("Both selected presets must produce PCM", standard[1] > .001 && variation[1] > .001)
                assertFalse("Bank selection must change the preset", standard.contentEquals(variation))
            }
        } finally { imported?.delete() }
    }
}
