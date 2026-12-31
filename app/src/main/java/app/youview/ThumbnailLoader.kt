package app.youview

import android.content.Context
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.os.Handler
import android.os.Looper
import android.util.Log
import android.util.LruCache
import android.widget.ImageView
import java.io.File
import java.io.FileOutputStream
import java.net.HttpURLConnection
import java.net.URL
import java.util.concurrent.ConcurrentHashMap
import java.util.concurrent.Executors

/**
 * Queue thumbnail fetcher (ytimg). Memory + disk cache, parallel loads, no
 * flicker when the same videoId is rebound. Prefetch when items are queued.
 */
object ThumbnailLoader {
    private const val TAG = "YouViewNav"
    private val main = Handler(Looper.getMainLooper())
    private val executor = Executors.newFixedThreadPool(4)
    private val memory = object : LruCache<String, Bitmap>(
        (Runtime.getRuntime().maxMemory() / 12).toInt().coerceAtLeast(4 * 1024 * 1024),
    ) {
        override fun sizeOf(key: String, value: Bitmap): Int = value.byteCount
    }
    private val inFlight = ConcurrentHashMap.newKeySet<String>()
    @Volatile
    private var diskDir: File? = null

    fun init(context: Context) {
        val dir = File(context.applicationContext.cacheDir, "thumbs")
        if (!dir.exists()) dir.mkdirs()
        diskDir = dir
    }

    /** Memory/disk hit only — used for notification artwork without a wait. */
    fun cachedBitmap(videoId: String): Bitmap? {
        if (videoId.isBlank()) return null
        val url = UrlPolicy.thumbnailUrl(videoId)
        memory.get(url)?.let { return it }
        return readDisk(url)?.also { memory.put(url, it) }
    }

    /** Async load for media-notification artwork (hq when possible). */
    fun loadBitmap(videoId: String, onResult: (Bitmap?) -> Unit) {
        if (videoId.isBlank()) {
            main.post { onResult(null) }
            return
        }
        cachedBitmap(videoId)?.let { cached ->
            main.post { onResult(cached) }
            return
        }
        val url = UrlPolicy.thumbnailUrl(videoId)
        executor.execute {
            val started = System.nanoTime()
            val bitmap = loadBitmap(url, videoId, started, "mediaArt")
                ?: loadBitmap(
                    url.replace("/mqdefault.jpg", "/hqdefault.jpg"),
                    videoId,
                    started,
                    "mediaArtHq",
                )
            if (bitmap != null) memory.put(url, bitmap)
            main.post { onResult(bitmap) }
        }
    }

    /** Warm cache as soon as a video enters the queue. */
    fun prefetch(videoIds: Collection<String>) {
        videoIds.forEach { id ->
            if (id.isBlank()) return@forEach
            val url = UrlPolicy.thumbnailUrl(id)
            if (memory.get(url) != null) return@forEach
            if (!inFlight.add(url)) return@forEach
            val started = System.nanoTime()
            executor.execute {
                try {
                    val bitmap = loadBitmap(url, id, started, "prefetch")
                    if (bitmap != null) memory.put(url, bitmap)
                } finally {
                    inFlight.remove(url)
                }
            }
        }
    }

    fun load(view: ImageView, videoId: String) {
        if (videoId.isBlank()) {
            view.setImageDrawable(null)
            view.tag = null
            return
        }
        val url = UrlPolicy.thumbnailUrl(videoId)
        // Keep showing the current bitmap when rebinding the same URL (no flicker).
        if (view.tag == url && view.drawable != null) {
            memory.get(url)?.let { cached ->
                view.setImageBitmap(cached)
                return
            }
        }
        view.tag = url

        memory.get(url)?.let { cached ->
            view.setImageBitmap(cached)
            Log.i(TAG, "thumbLoad id=$videoId ms=0 source=memory")
            return
        }

        if (view.drawable == null) view.setImageDrawable(null)

        if (!inFlight.add(url)) {
            // Another worker is already fetching; poll memory when it lands.
            scheduleBind(view, url, videoId, System.nanoTime(), "wait")
            return
        }
        val started = System.nanoTime()
        executor.execute {
            try {
                val bitmap = loadBitmap(url, videoId, started, "network")
                if (bitmap != null) {
                    memory.put(url, bitmap)
                    main.post {
                        if (view.tag == url) view.setImageBitmap(bitmap)
                    }
                }
            } finally {
                inFlight.remove(url)
            }
        }
    }

    private fun scheduleBind(
        view: ImageView,
        url: String,
        videoId: String,
        started: Long,
        source: String,
    ) {
        main.postDelayed({
            if (view.tag != url) return@postDelayed
            memory.get(url)?.let {
                view.setImageBitmap(it)
                val ms = ((System.nanoTime() - started) / 1_000_000L).coerceAtLeast(0)
                Log.i(TAG, "thumbLoad id=$videoId ms=$ms source=$source")
            }
        }, 40)
    }

    private fun loadBitmap(url: String, videoId: String, startedNs: Long, reason: String): Bitmap? {
        readDisk(url)?.let { disk ->
            val ms = ((System.nanoTime() - startedNs) / 1_000_000L).coerceAtLeast(0)
            Log.i(TAG, "thumbLoad id=$videoId ms=$ms source=disk reason=$reason")
            return disk
        }
        // Prefer small CDN variants for near-instant rows; fall back if missing.
        val candidates = listOf(
            url,
            url.replace("/mqdefault.jpg", "/default.jpg"),
            url.replace("/mqdefault.jpg", "/hqdefault.jpg"),
        ).distinct()
        for (candidate in candidates) {
            val fetched = fetch(candidate) ?: continue
            writeDisk(url, fetched)
            val ms = ((System.nanoTime() - startedNs) / 1_000_000L).coerceAtLeast(0)
            Log.i(TAG, "thumbLoad id=$videoId ms=$ms source=network file=${candidate.substringAfterLast('/')} reason=$reason")
            return fetched
        }
        val ms = ((System.nanoTime() - startedNs) / 1_000_000L).coerceAtLeast(0)
        Log.i(TAG, "thumbLoad id=$videoId ms=$ms source=miss reason=$reason")
        return null
    }

    private fun diskFile(url: String): File? {
        val dir = diskDir ?: return null
        val name = url.substringAfterLast('/').substringBefore('?')
        val id = url.substringAfter("/vi/").substringBefore('/')
        if (id.isBlank()) return null
        return File(dir, "${id}_$name")
    }

    private fun readDisk(url: String): Bitmap? {
        val file = diskFile(url) ?: return null
        if (!file.isFile) return null
        return try {
            BitmapFactory.decodeFile(file.absolutePath)
        } catch (_: Exception) {
            null
        }
    }

    private fun writeDisk(url: String, bitmap: Bitmap) {
        val file = diskFile(url) ?: return
        try {
            FileOutputStream(file).use { out ->
                bitmap.compress(Bitmap.CompressFormat.JPEG, 85, out)
            }
        } catch (_: Exception) {
        }
    }

    private fun fetch(url: String): Bitmap? {
        var connection: HttpURLConnection? = null
        return try {
            connection = (URL(url).openConnection() as HttpURLConnection).apply {
                connectTimeout = 3_000
                readTimeout = 3_000
                instanceFollowRedirects = true
                setRequestProperty("Accept", "image/webp,image/apng,image/*,*/*;q=0.8")
                setRequestProperty("User-Agent", "Mozilla/5.0 (Linux; Android 14) AppleWebKit/537.36")
            }
            if (connection.responseCode !in 200..299) return null
            // Decode at queue-row size (~144×80 px @2x) to cut memory and decode time.
            val bytes = connection.inputStream.use { it.readBytes() }
            if (bytes.isEmpty()) return null
            val bounds = BitmapFactory.Options().apply { inJustDecodeBounds = true }
            BitmapFactory.decodeByteArray(bytes, 0, bytes.size, bounds)
            val sample = sampleSize(bounds.outWidth, bounds.outHeight, 144, 80)
            val opts = BitmapFactory.Options().apply {
                inSampleSize = sample
                inPreferredConfig = Bitmap.Config.RGB_565
            }
            BitmapFactory.decodeByteArray(bytes, 0, bytes.size, opts)
        } catch (_: Exception) {
            null
        } finally {
            connection?.disconnect()
        }
    }

    private fun sampleSize(width: Int, height: Int, reqW: Int, reqH: Int): Int {
        if (width <= 0 || height <= 0) return 1
        var sample = 1
        while (width / sample > reqW * 2 || height / sample > reqH * 2) {
            sample *= 2
        }
        return sample.coerceAtLeast(1)
    }
}
