package app.youview

import android.content.Context
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.graphics.Canvas
import android.graphics.Paint
import android.graphics.Path
import android.graphics.drawable.BitmapDrawable
import android.graphics.drawable.Drawable
import android.os.Handler
import android.os.Looper
import android.util.Log
import androidx.core.content.ContextCompat
import java.io.File
import java.io.FileOutputStream
import java.net.HttpURLConnection
import java.net.URL
import java.util.concurrent.Executors

/**
 * Caches the signed-in YouTube account avatar for the Vous / You bottom tab.
 * Falls back to the default person icon when signed out.
 */
class AccountAvatarStore(context: Context) {
    private val app = context.applicationContext
    private val prefs = app.getSharedPreferences(PREFS, Context.MODE_PRIVATE)
    private val file = File(app.filesDir, "account_avatar.jpg")
    private val executor = Executors.newSingleThreadExecutor()
    private val main = Handler(Looper.getMainLooper())

    @Volatile
    private var cachedUrl: String? = prefs.getString(KEY_URL, null)

    @Volatile
    private var cachedBitmap: Bitmap? = null

    fun loadCachedBitmap(): Bitmap? {
        cachedBitmap?.let { return it }
        if (!file.isFile) return null
        return try {
            BitmapFactory.decodeFile(file.absolutePath)?.also { cachedBitmap = it }
        } catch (_: Exception) {
            null
        }
    }

    fun cachedUrl(): String? = cachedUrl

    fun isSignedIn(): Boolean = !cachedUrl.isNullOrBlank() && file.isFile

    fun defaultIcon(): Drawable =
        ContextCompat.getDrawable(app, R.drawable.ic_tab_you)
            ?: ContextCompat.getDrawable(app, android.R.drawable.ic_menu_my_calendar)!!

    fun circularDrawable(bitmap: Bitmap, sizePx: Int): Drawable {
        val out = Bitmap.createBitmap(sizePx, sizePx, Bitmap.Config.ARGB_8888)
        val canvas = Canvas(out)
        val paint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            isFilterBitmap = true
        }
        val path = Path().apply {
            addCircle(sizePx / 2f, sizePx / 2f, sizePx / 2f, Path.Direction.CW)
        }
        canvas.save()
        canvas.clipPath(path)
        val scaled = Bitmap.createScaledBitmap(bitmap, sizePx, sizePx, true)
        canvas.drawBitmap(scaled, 0f, 0f, paint)
        canvas.restore()
        return BitmapDrawable(app.resources, out)
    }

    /**
     * Update from helper. Empty [url] clears the cache (signed out).
     */
    fun update(url: String?, onReady: (Drawable) -> Unit) {
        val next = url?.trim().orEmpty()
        if (next.isBlank()) {
            clear()
            main.post { onReady(defaultIcon()) }
            return
        }
        if (next == cachedUrl && file.isFile) {
            val bmp = loadCachedBitmap()
            if (bmp != null) {
                main.post {
                    val size = (24f * app.resources.displayMetrics.density).toInt().coerceAtLeast(48)
                    onReady(circularDrawable(bmp, size))
                }
                return
            }
        }
        executor.execute {
            val bmp = fetch(next)
            if (bmp == null) {
                Log.i(TAG, "avatarFetch failed url=$next")
                main.post { onReady(defaultIcon()) }
                return@execute
            }
            try {
                FileOutputStream(file).use { out ->
                    bmp.compress(Bitmap.CompressFormat.JPEG, 90, out)
                }
                prefs.edit().putString(KEY_URL, next).apply()
                cachedUrl = next
                cachedBitmap = bmp
                Log.i(TAG, "avatarCached url=$next")
                val size = (24f * app.resources.displayMetrics.density).toInt().coerceAtLeast(48)
                val drawable = circularDrawable(bmp, size)
                main.post { onReady(drawable) }
            } catch (error: Exception) {
                Log.w(TAG, "avatarSave failed: ${error.message}")
                main.post { onReady(defaultIcon()) }
            }
        }
    }

    fun clear() {
        cachedUrl = null
        cachedBitmap = null
        prefs.edit().remove(KEY_URL).apply()
        if (file.exists()) file.delete()
        Log.i(TAG, "avatarCleared")
    }

    private fun fetch(url: String): Bitmap? {
        var connection: HttpURLConnection? = null
        return try {
            connection = (URL(url).openConnection() as HttpURLConnection).apply {
                connectTimeout = 4_000
                readTimeout = 4_000
                instanceFollowRedirects = true
                setRequestProperty("User-Agent", "Mozilla/5.0 (Linux; Android 14) AppleWebKit/537.36")
            }
            if (connection.responseCode !in 200..299) return null
            connection.inputStream.use { BitmapFactory.decodeStream(it) }
        } catch (_: Exception) {
            null
        } finally {
            connection?.disconnect()
        }
    }

    companion object {
        private const val TAG = "YouViewNav"
        private const val PREFS = "youview_avatar"
        private const val KEY_URL = "url"
    }
}
