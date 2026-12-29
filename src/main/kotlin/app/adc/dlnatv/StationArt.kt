package app.adc.dlnatv

import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.os.Handler
import android.os.Looper
import android.util.LruCache
import android.view.View
import android.widget.ImageView
import java.net.HttpURLConnection
import java.net.URL
import java.util.Collections
import java.util.concurrent.Executors

/**
 * Station logos from the web, kept in memory while the app runs. A logo sits on a white tile; one that won't load leaves
 * the view hidden, so the coloured letter tile behind it shows instead.
 */
class StationArt {
    private val main = Handler(Looper.getMainLooper())
    private val work = Executors.newFixedThreadPool(3)
    private val failed = Collections.synchronizedSet(HashSet<String>())
    private val cache = object : LruCache<String, Bitmap>(24 * 1024 * 1024) {
        override fun sizeOf(key: String, value: Bitmap) = value.byteCount
    }

    /** Shows the logo at [url] in [view] (its tag remembers which one, so late answers for reused views are dropped). */
    fun into(view: ImageView, url: String) {
        view.tag = url
        view.setImageDrawable(null)
        view.visibility = View.INVISIBLE
        if (url.isBlank() || url in failed) {
            return
        }
        cache.get(url)?.let {
            view.setImageBitmap(it)
            view.visibility = View.VISIBLE
            return
        }
        work.execute {
            val bitmap = runCatching { load(url) }.getOrNull()
            if (bitmap == null) {
                failed += url
                return@execute
            }
            cache.put(url, bitmap)
            main.post {
                if (view.tag == url) {
                    view.setImageBitmap(bitmap)
                    view.visibility = View.VISIBLE
                }
            }
        }
    }

    fun release() {
        work.shutdownNow()
    }

    private fun load(url: String): Bitmap? {
        val c = URL(url).openConnection() as HttpURLConnection
        try {
            c.connectTimeout = 6000
            c.readTimeout = 8000
            c.instanceFollowRedirects = true
            c.setRequestProperty("User-Agent", "LanStream/0.1")
            val bytes = c.inputStream.use { it.readBytes() }
            if (bytes.size > MAX_BYTES) {
                return null
            }
            // Shrunk to about 256 px: big enough for the cards and Now Playing
            val bounds = BitmapFactory.Options().apply { inJustDecodeBounds = true }
            BitmapFactory.decodeByteArray(bytes, 0, bytes.size, bounds)
            if (bounds.outWidth <= 0 || bounds.outHeight <= 0) {
                return null
            }
            var sample = 1
            while (bounds.outWidth / (sample * 2) >= 256 && bounds.outHeight / (sample * 2) >= 256) {
                sample *= 2
            }
            val options = BitmapFactory.Options().apply { inSampleSize = sample }
            return BitmapFactory.decodeByteArray(bytes, 0, bytes.size, options)
        } finally {
            c.disconnect()
        }
    }

    companion object {
        private const val MAX_BYTES = 3 * 1024 * 1024
    }
}
