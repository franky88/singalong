package com.singalong.app.data

import android.content.Context
import android.content.ContentValues
import android.database.DatabaseErrorHandler
import android.database.sqlite.SQLiteDatabase
import android.database.sqlite.SQLiteDatabaseCorruptException
import android.database.sqlite.SQLiteOpenHelper

internal class LibraryDatabase(private val context: Context, name: String) : SQLiteOpenHelper(
    context, name, null, 9,
    DatabaseErrorHandler { throw SQLiteDatabaseCorruptException("The library database is damaged. Its files have been preserved.") },
) {
    init { setWriteAheadLoggingEnabled(true) }

    override fun onConfigure(db: SQLiteDatabase) {
        db.setForeignKeyConstraintsEnabled(true)
        db.execSQL("PRAGMA synchronous=FULL")
    }

    override fun onCreate(db: SQLiteDatabase) {
        for (version in 1..9) executeSchema(db, version)
    }

    private fun executeSchema(db: SQLiteDatabase, version: Int) {
        // This controlled DDL has no semicolons inside strings or trigger bodies.
        context.assets.open("schema/library-$version.sql").bufferedReader().use { it.readText() }
            .split(';').map(String::trim).filter(String::isNotEmpty).forEach(db::execSQL)
    }

    override fun onUpgrade(db: SQLiteDatabase, oldVersion: Int, newVersion: Int) {
        check(oldVersion in 1..8 && newVersion == 9) { "No library migration from database $oldVersion to $newVersion is available. The database was preserved." }
        for (version in oldVersion + 1..newVersion) executeSchema(db, version)
        if (oldVersion >= 4) return
        // Kotlin's locale-independent Unicode casing also handles non-ASCII song names.
        db.rawQuery("SELECT id,title,artist FROM songs", null).use { rows ->
            while (rows.moveToNext()) db.update("songs", ContentValues().apply {
                put("search_title", rows.getString(1).lowercase())
                put("search_artist", rows.getString(2).lowercase())
            }, "id=?", arrayOf(rows.getString(0)))
        }
    }
}
