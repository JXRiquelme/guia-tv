package cl.jxr.aeriolite

import android.content.Context
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.os.Handler
import android.os.Looper
import android.util.LruCache
import android.widget.ImageView
import java.io.File
import java.security.MessageDigest
import java.util.concurrent.Executors

/** Very small logo loader: memory LRU + disk cache, downsampled to TV list size. */
class Logos(context: Context) {
    private val dir = File(context.cacheDir, "logos").apply { mkdirs() }
    // big enough for the posters of a long catalog scroll (it used to hold ~25 and reload the rest)
    private val memory = object : LruCache<String, Bitmap>(
        (Runtime.getRuntime().maxMemory() / 6).coerceIn(12L * 1024 * 1024, 96L * 1024 * 1024).toInt()) {
        override fun sizeOf(key: String, value: Bitmap) = value.byteCount
    }
    private val pool = Executors.newFixedThreadPool(3)
    private val main = Handler(Looper.getMainLooper())
    private val failed = HashSet<String>()

    fun load(url: String, view: ImageView) {
        if (view.tag == url && view.drawable != null) return
        view.tag = url
        if (url.isEmpty()) {
            view.setImageDrawable(null)
            return
        }
        memory.get(url)?.let {
            view.setImageBitmap(it)
            return
        }
        view.setImageDrawable(null)
        if (url in failed) return
        pool.execute {
            val bmp = try {
                fetch(url)
            } catch (e: Throwable) {
                null
            }
            main.post {
                if (bmp == null) {
                    failed.add(url)
                } else {
                    memory.put(url, bmp)
                    if (view.tag == url) view.setImageBitmap(bmp)
                }
            }
        }
    }

    /** Cached bitmap for custom-drawn views; starts loading and calls [onReady] when it arrives. */
    fun bitmap(url: String, onReady: () -> Unit): Bitmap? {
        if (url.isEmpty()) return null
        memory.get(url)?.let { return it }
        if (url in failed || !pending.add(url)) return null
        pool.execute {
            val bmp = try { fetch(url) } catch (e: Throwable) { null }
            main.post {
                pending.remove(url)
                if (bmp == null) failed.add(url) else { memory.put(url, bmp); onReady() }
            }
        }
        return null
    }

    private val pending = HashSet<String>()

    fun hasFailed(url: String) = url in failed

    private fun fetch(url: String): Bitmap? {
        val file = File(dir, md5(url))
        if (!file.exists() || file.length() == 0L) Net.download(url, file)
        val bounds = BitmapFactory.Options().apply { inJustDecodeBounds = true }
        BitmapFactory.decodeFile(file.path, bounds)
        var sample = 1
        while (bounds.outWidth / (sample * 2) >= 200 && bounds.outHeight / (sample * 2) >= 100) sample *= 2
        // RGB_565 (half the memory) when there is no transparency to keep
        val bmp = BitmapFactory.decodeFile(file.path, BitmapFactory.Options().apply {
            inSampleSize = sample
            if (bounds.outMimeType == "image/jpeg") inPreferredConfig = Bitmap.Config.RGB_565
        }) ?: return null
        return trim(bmp)
    }

    /** Cuts away empty transparent margins, so every logo fills its space the same way. */
    private fun trim(bmp: Bitmap): Bitmap {
        if (!bmp.hasAlpha()) return bmp
        val w = bmp.width
        val h = bmp.height
        if (w < 4 || h < 4) return bmp
        val px = IntArray(w * h)
        bmp.getPixels(px, 0, w, 0, 0, w, h)
        var left = w; var right = -1; var top = h; var bottom = -1
        for (y in 0 until h) {
            val row = y * w
            for (x in 0 until w) {
                if ((px[row + x] ushr 24) > 24) {
                    if (x < left) left = x
                    if (x > right) right = x
                    if (y < top) top = y
                    if (y > bottom) bottom = y
                }
            }
        }
        if (right < left || bottom < top) return bmp
        val tw = right - left + 1
        val th = bottom - top + 1
        if (tw >= w - 2 && th >= h - 2) return bmp
        return try { Bitmap.createBitmap(bmp, left, top, tw, th) } catch (e: Throwable) { bmp }
    }

    private fun md5(s: String): String =
        MessageDigest.getInstance("MD5").digest(s.toByteArray()).joinToString("") { "%02x".format(it) }
}
