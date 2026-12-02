package com.singalong.app.playback

import android.content.Context
import android.net.Uri
import android.util.AtomicFile
import androidx.core.net.toUri
import com.singalong.core.MidiParser
import com.singalong.core.SoundFont
import com.singalong.core.SoundFontValidator
import java.io.File
import java.io.InputStream
import java.io.OutputStream
import java.io.RandomAccessFile
import java.util.UUID
import com.singalong.app.data.ManagedFileLeases
import com.singalong.app.data.PackedSongFiles

internal object MidiAssets {
    fun readMidi(context: Context, uri: String) = open(context, uri).use { readBounded(it, MidiParser.MAX_FILE_BYTES) }
    fun resolveFont(context: Context, font: SoundFont): File {
        if (!font.path.startsWith("asset:///")) {
            val candidate = File(font.path)
            val root = File(context.filesDir, "soundfonts").canonicalFile
            require(candidate.canonicalFile.parentFile == root && candidate.isFile) { "Soundfont is missing. Choose it again." }
            return candidate
        }
        val cacheName = when (font.path) {
            SoundFont.DEFAULT_PATH -> "generaluser-gs-v1.sf2"
            SoundFont.LEGACY_BASIC_PATH -> "singalong-basic-v1.sf2"
            else -> error("Soundfont is missing. Choose it again.")
        }
        val directory = File(context.filesDir, "soundfonts").apply { mkdirs() }
        val target = File(directory, cacheName)
        synchronized(this) {
            if (!target.exists()) {
                open(context, font.path).use { source -> writeAtomic(target) { source.copyTo(it) } }
            }
        }
        return target
    }
    fun importFont(context: Context, uri: Uri, name: String): SoundFont {
        val directory = File(context.filesDir, "soundfonts").apply { mkdirs() }
        val file = File(directory, "${UUID.randomUUID()}.sf2")
        val lease = ManagedFileLeases.acquire(listOf(file.path))
        try {
            open(context, uri.toString()).use { source ->
                writeAtomic(file) { output ->
                    copyBounded(source, output, SoundFontValidator.MAX_BYTES, SoundFontValidator.MAX_SIZE_LABEL)
                }
            }
            validateFont(file)
            val presets = NativeMidiBridge.inspectFont(file.absolutePath)
            require(presets > 0) { "No playable presets were found in this soundfont." }
            return SoundFont(name, file.absolutePath, presets)
        } catch (error: Throwable) { file.delete(); throw error }
        finally { lease.close() }
    }
    fun validateFont(file: File) {
        RandomAccessFile(file, "r").use { source ->
            SoundFontValidator.validate(source.length()) { offset, buffer, length ->
                source.seek(offset.toLong())
                source.readFully(buffer, 0, length)
            }
        }
    }
    private fun open(context: Context, uri: String): InputStream =
        if (uri.startsWith("asset:///")) context.assets.open(uri.removePrefix("asset:///"))
        else if (uri.toUri().scheme == PackedSongFiles.SCHEME) PackedSongFiles.open(context, uri)
        else context.contentResolver.openInputStream(uri.toUri()) ?: error("The file could not be opened.")
    fun readBounded(stream: InputStream, limit: Int): ByteArray {
        val output = java.io.ByteArrayOutputStream()
        copyBounded(stream, output, limit)
        return output.toByteArray()
    }
    private fun copyBounded(stream: InputStream, output: OutputStream, limit: Int, sizeLabel: String = "${limit / (1024 * 1024)} MB") {
        val chunk = ByteArray(64 * 1024)
        var total = 0L
        while (true) {
            val count = stream.read(chunk)
            if (count < 0) break
            total += count
            require(total <= limit) { "File exceeds the $sizeLabel limit." }
            output.write(chunk,0,count)
        }
    }
    private fun writeAtomic(file: File, write: (java.io.FileOutputStream) -> Unit) {
        val atomic = AtomicFile(file)
        val output = atomic.startWrite()
        try { write(output); atomic.finishWrite(output) }
        catch (error: Throwable) { atomic.failWrite(output); throw error }
    }
}
