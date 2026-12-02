package com.singalong.app

import androidx.test.platform.app.InstrumentationRegistry
import com.singalong.app.data.LegacyLibraryImporter
import com.singalong.app.data.LibraryStore
import com.singalong.app.data.ManagedFileLeases
import com.singalong.core.Library
import org.junit.rules.ExternalResource
import java.io.Closeable
import java.io.File
import java.util.UUID

/** Wrap outside the Activity rule: fresh demo state per UI test, original library restored afterward. */
internal class IsolatedLibraryRule : ExternalResource() {
    private var original: Library? = null
    private var lease: Closeable? = null
    private lateinit var store: LibraryStore
    override fun before() {
        val context = InstrumentationRegistry.getInstrumentation().targetContext
        store = LibraryStore(context)
        val saved = store.read()
        lease = ManagedFileLeases.acquire(ManagedFileLeases.libraryPaths(saved))
        original = saved
        try {
            val absentSource = File(context.cacheDir, "fresh-ui-${UUID.randomUUID()}.json")
            store.save(LegacyLibraryImporter(context, absentSource).read())
        } catch (error: Throwable) { lease?.close(); throw error }
    }
    override fun after() {
        try { original?.let(store::save) } finally { lease?.close() }
    }
}
