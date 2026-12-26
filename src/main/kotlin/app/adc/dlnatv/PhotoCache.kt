package app.adc.dlnatv

import android.content.Context
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.graphics.Matrix
import androidx.exifinterface.media.ExifInterface
import java.io.ByteArrayInputStream
import java.io.File
import java.net.HttpURLConnection
import java.net.URL

/**
 * Loads photos for the screen and keeps the last [KEEP] shown on the device, so the slideshow goes on with those when
 * the server isn't available.
 */
class PhotoCache(context: Context) {
    private val folder = File(context.filesDir, "recent").apply { mkdirs() }

    /** Downloads a photo, scaled to fit the screen, and keeps a copy among the recent ones. Also gives its original size. */
    fun load(url: String, maxWidth: Int, maxHeight: Int): Pair<Bitmap, String>? {
        val bytes = download(url) ?: return null
        val bitmap = decode(bytes, maxWidth, maxHeight) ?: return null
        remember(url, bitmap)
        return bitmap to originalSize(bytes)
    }

    /** "4000 × 3000" as the photo is seen (sideways photos counted the right way up). */
    private fun originalSize(bytes: ByteArray): String {
        val bounds = BitmapFactory.Options().apply { inJustDecodeBounds = true }
        BitmapFactory.decodeByteArray(bytes, 0, bytes.size, bounds)
        val turned = orientation(bytes).let {
            it == ExifInterface.ORIENTATION_ROTATE_90 || it == ExifInterface.ORIENTATION_ROTATE_270
        }
        val w = if (turned) bounds.outHeight else bounds.outWidth
        val h = if (turned) bounds.outWidth else bounds.outHeight
        return if (w > 0 && h > 0) "$w × $h" else ""
    }

    /** The kept photos, newest first. */
    fun recent(): List<File> = folder.listFiles { f -> f.name.endsWith(".jpg") }
        ?.sortedByDescending { it.lastModified() }
        ?: emptyList()

    fun loadRecent(file: File, maxWidth: Int, maxHeight: Int): Bitmap? = runCatching {
        decode(file.readBytes(), maxWidth, maxHeight)
    }.getOrNull()

    private fun remember(url: String, bitmap: Bitmap) {
        runCatching {
            val file = File(folder, "${url.hashCode().toUInt()}.jpg")
            file.outputStream().use { bitmap.compress(Bitmap.CompressFormat.JPEG, 88, it) }
            file.setLastModified(System.currentTimeMillis())
            recent().drop(KEEP).forEach { it.delete() }
        }
    }

    private fun download(url: String): ByteArray? = runCatching {
        val c = URL(url).openConnection() as HttpURLConnection
        c.connectTimeout = 6000
        c.readTimeout = 20000
        c.setRequestProperty("User-Agent", "DlnaTV/0.1 UPnP/1.0")
        try {
            if (c.contentLengthLong > MAX_BYTES) {
                return@runCatching null
            }
            c.inputStream.use { it.readBytes() }
        } finally {
            c.disconnect()
        }
    }.onFailure { android.util.Log.w("DlnaTV", "Download failed: $url", it) }.getOrNull()

    /** Decodes at a size close to the screen (never much bigger), so large camera photos don't use up the memory. */
    private fun decode(bytes: ByteArray, maxWidth: Int, maxHeight: Int): Bitmap? {
        val bounds = BitmapFactory.Options().apply { inJustDecodeBounds = true }
        BitmapFactory.decodeByteArray(bytes, 0, bytes.size, bounds)
        if (bounds.outWidth <= 0 || bounds.outHeight <= 0) {
            return null
        }
        var sample = 1
        while (bounds.outWidth / (sample * 2) >= maxWidth && bounds.outHeight / (sample * 2) >= maxHeight) {
            sample *= 2
        }
        val options = BitmapFactory.Options().apply { inSampleSize = sample }
        val bitmap = BitmapFactory.decodeByteArray(bytes, 0, bytes.size, options) ?: return null
        return upright(bitmap, bytes)
    }

    /** Turns a camera photo the right way up (cameras often store it sideways with a rotation note). */
    private fun upright(bitmap: Bitmap, bytes: ByteArray): Bitmap {
        val matrix = Matrix()
        when (orientation(bytes)) {
            ExifInterface.ORIENTATION_ROTATE_90 -> matrix.postRotate(90f)
            ExifInterface.ORIENTATION_ROTATE_180 -> matrix.postRotate(180f)
            ExifInterface.ORIENTATION_ROTATE_270 -> matrix.postRotate(270f)
            ExifInterface.ORIENTATION_FLIP_HORIZONTAL -> matrix.postScale(-1f, 1f)
            ExifInterface.ORIENTATION_FLIP_VERTICAL -> matrix.postScale(1f, -1f)
            else -> return bitmap
        }
        return Bitmap.createBitmap(bitmap, 0, 0, bitmap.width, bitmap.height, matrix, true)
    }

    private fun orientation(bytes: ByteArray): Int = runCatching {
        ExifInterface(ByteArrayInputStream(bytes)).getAttributeInt(ExifInterface.TAG_ORIENTATION, ExifInterface.ORIENTATION_NORMAL)
    }.getOrDefault(ExifInterface.ORIENTATION_NORMAL)

    companion object {
        const val KEEP = 10
        private const val MAX_BYTES = 40L * 1024 * 1024
    }
}
