package com.singalong.app

import android.database.sqlite.SQLiteDatabase
import androidx.test.platform.app.InstrumentationRegistry
import com.singalong.app.data.LibraryDatabase
import com.singalong.app.data.LibraryStore
import java.io.Closeable
import java.io.File
import java.util.UUID

/** Every storage test owns a separate database and source file, never the running app's library. */
internal class StoreFixture : Closeable {
    val context = InstrumentationRegistry.getInstrumentation().targetContext
    val name = "storage-test-${UUID.randomUUID()}.db"
    val legacy = File(context.cacheDir, "$name.json")
    val database get() = context.getDatabasePath(name)
    val store = newStore()
    fun newStore() = LibraryStore(context, name, legacy)
    fun <T> sql(block: (SQLiteDatabase) -> T): T = LibraryDatabase(context, name).use { block(it.writableDatabase) }
    fun count(table: String): Long = sql { db -> db.rawQuery("SELECT count(*) FROM $table", null).use { it.moveToFirst(); it.getLong(0) } }
    override fun close() {
        context.deleteDatabase(name)
        legacy.delete(); File(legacy.path + ".bak").delete(); File(legacy.path + ".new").delete()
    }
}
