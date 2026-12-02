package com.singalong.app.data

import android.content.Context
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.graphics.Matrix
import android.media.ExifInterface
import android.media.MediaMetadataRetriever
import android.net.Uri
import com.singalong.core.BackgroundKind
import com.singalong.core.StageBackground
import java.io.File
import java.io.FileOutputStream
import java.util.UUID

internal object StageBackgroundFiles {
    const val MAX_BYTES = 128L * 1024 * 1024

    fun import(context: Context, uri: Uri, name: String, check: () -> Unit): StageBackground {
        val root = File(context.filesDir, "restored/${UUID.randomUUID()}")
        val file = File(root, "media/0.bin")
        ManagedFileLeases.acquire(listOf(root.path)).use {
            try {
                kotlin.check(file.parentFile!!.mkdirs())
                val input = context.contentResolver.openInputStream(uri) ?: error("This background cannot be opened.")
                input.use { source -> FileOutputStream(file).use { output ->
                    val buffer = ByteArray(64 * 1024)
                    var total = 0L
                    while (true) {
                        check()
                        val count = source.read(buffer)
                        if (count < 0) break
                        total += count
                        require(total <= MAX_BYTES) { "Choose a background smaller than 128 MiB." }
                        output.write(buffer, 0, count)
                    }
                    require(total > 0) { "This background is empty." }
                    output.fd.sync()
                } }
                val bounds = BitmapFactory.Options().apply { inJustDecodeBounds = true }
                BitmapFactory.decodeFile(file.path, bounds)
                val kind = if (bounds.outWidth > 0 && bounds.outHeight > 0) BackgroundKind.IMAGE else BackgroundKind.VIDEO
                validate(file, kind)
                check()
                return StageBackground(Uri.fromFile(file).toString(), name.take(200).ifBlank { "Stage background" }, kind)
            } catch (error: Throwable) { root.deleteRecursively(); throw error }
        }
    }

    fun validate(file: File, kind: BackgroundKind) {
        require(file.length() in 1..MAX_BYTES) { "Choose a background smaller than 128 MiB." }
        if (kind == BackgroundKind.IMAGE) {
            val options = BitmapFactory.Options().apply { inJustDecodeBounds = true }
            BitmapFactory.decodeFile(file.path, options)
            require(options.outWidth in 1..16_384 && options.outHeight in 1..16_384) { "Choose a readable image up to 16,384 pixels per side." }
        } else {
            val media = MediaMetadataRetriever()
            try {
                media.setDataSource(file.path)
                val width = media.extractMetadata(MediaMetadataRetriever.METADATA_KEY_VIDEO_WIDTH)?.toIntOrNull() ?: 0
                val height = media.extractMetadata(MediaMetadataRetriever.METADATA_KEY_VIDEO_HEIGHT)?.toIntOrNull() ?: 0
                require(width > 0 && height > 0 && width.toLong() * height <= 1920L * 1080) { "Choose a video background up to 1080p." }
            } finally { media.release() }
        }
    }

    /** Decode with a pixel bound on a worker thread, including the image's orientation. */
    fun image(background: StageBackground): Bitmap {
        val file = File(requireNotNull(Uri.parse(background.uri).path))
        validate(file, BackgroundKind.IMAGE)
        val options = BitmapFactory.Options().apply { inJustDecodeBounds = true }
        BitmapFactory.decodeFile(file.path, options)
        options.inSampleSize = 1
        while (maxOf(options.outWidth, options.outHeight) / options.inSampleSize > 2048) options.inSampleSize *= 2
        options.inJustDecodeBounds = false
        val bitmap = requireNotNull(BitmapFactory.decodeFile(file.path, options)) { "This image cannot be decoded." }
        val orientation = runCatching { ExifInterface(file.path).getAttributeInt(ExifInterface.TAG_ORIENTATION, 1) }.getOrDefault(1)
        val transform = Matrix().apply {
            when (orientation) {
                2 -> setScale(-1f, 1f)
                3 -> setRotate(180f)
                4 -> setScale(1f, -1f)
                5 -> { setRotate(90f); postScale(-1f, 1f) }
                6 -> setRotate(90f)
                7 -> { setRotate(270f); postScale(-1f, 1f) }
                8 -> setRotate(270f)
            }
        }
        return if (transform.isIdentity) bitmap else Bitmap.createBitmap(bitmap, 0, 0, bitmap.width, bitmap.height, transform, true)
    }
}
