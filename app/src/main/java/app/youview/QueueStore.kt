package app.youview

import org.json.JSONArray
import org.json.JSONObject
import java.io.File

/**
 * Persistent play queue.
 *
 * Index 0 is always the "now playing" / most recently opened video.
 * [addAfterCurrent] appends other videos after that item. Opening a new video
 * via [ensureNowPlaying] moves or inserts it at index 0 without dropping the
 * rest of the queue.
 *
 * On load, any legacy queue that used a non-zero [currentIndex] is migrated so
 * the current item becomes index 0.
 */
class QueueStore(private val file: File) {
    private val items = mutableListOf<QueueItem>()
    var currentIndex: Int = -1
        private set

    init {
        load()
    }

    fun snapshot(): List<QueueItem> = items.toList()

    fun current(): QueueItem? = items.getOrNull(0)

    fun nowPlaying(): QueueItem? = items.getOrNull(0)

    /** Legacy alias: append only if not already present (kept for older tests). */
    fun add(item: QueueItem): Boolean = addAfterCurrent(item)

    /**
     * Queue a video that is not the one currently playing.
     * Inserts after the now-playing item (at the end of the remaining list).
     */
    fun addAfterCurrent(item: QueueItem): Boolean {
        if (item.videoId.isBlank()) return false
        if (items.any { it.videoId == item.videoId }) return false
        val queued = item.copy(queued = true)
        if (items.isEmpty()) {
            items.add(queued)
            currentIndex = 0
        } else {
            items.add(queued)
            currentIndex = 0
        }
        save()
        return true
    }

    /**
     * Make [item] the now-playing entry at index 0.
     * If it already exists elsewhere, move it to the front.
     * Other queued videos are preserved in their relative order.
     */
    fun ensureNowPlaying(item: QueueItem): QueueItem {
        require(item.videoId.isNotBlank())
        val incomingTitle = sanitizeStoredTitle(item.title)
        val previous = items.toList()
        val existing = previous.firstOrNull { it.videoId == item.videoId }
        // Keep only videos the user explicitly queued. An auto-opened now-playing
        // item must not survive when the user opens a different video.
        val kept = previous.filter { it.queued && it.videoId != item.videoId }
        val title = incomingTitle
            .ifBlank { sanitizeStoredTitle(existing?.title.orEmpty()) }
            .ifBlank { item.videoId }
        val now = (existing ?: item).copy(
            title = title,
            url = item.url.ifBlank { existing?.url ?: item.url },
            queued = existing?.queued == true || item.queued,
        )
        items.clear()
        items.add(now)
        items.addAll(kept)
        currentIndex = 0
        save()
        return items[0]
    }

    private fun sanitizeStoredTitle(title: String): String {
        val t = title.trim()
        if (t.isBlank() || t.equals("YouTube", ignoreCase = true)) return ""
        return t
    }

    fun removeAt(index: Int): QueueItem? {
        if (index !in items.indices) return null
        val removed = items.removeAt(index)
        currentIndex = when {
            items.isEmpty() -> -1
            else -> 0
        }
        save()
        return removed
    }

    /**
     * Reorder upcoming items. Index 0 (now playing) is pinned and cannot move
     * or be displaced. [from] and [to] must both be >= 1.
     */
    fun move(from: Int, to: Int): Boolean {
        if (from !in items.indices || to !in items.indices || from == to) return false
        // Now-playing stays first; upcoming items only.
        if (from == 0 || to == 0) return false
        val item = items.removeAt(from)
        items.add(to, item)
        currentIndex = if (items.isEmpty()) -1 else 0
        save()
        return true
    }

    fun setCurrentById(videoId: String) {
        val index = items.indexOfFirst { it.videoId == videoId }
        if (index < 0) return
        if (index != 0) {
            val item = items.removeAt(index)
            items.add(0, item)
        }
        currentIndex = 0
        save()
    }

    /** Update the title for a queued video once the real page title is known. */
    fun updateTitle(videoId: String, title: String): Boolean {
        if (videoId.isBlank() || title.isBlank()) return false
        if (title.equals("YouTube", ignoreCase = true)) return false
        val index = items.indexOfFirst { it.videoId == videoId }
        if (index < 0) return false
        if (items[index].title == title) return false
        items[index] = items[index].copy(title = title)
        save()
        return true
    }

    fun playNext(): QueueItem? {
        if (items.size < 2) return null
        // Drop the finished now-playing item and promote the next.
        items.removeAt(0)
        currentIndex = if (items.isEmpty()) -1 else 0
        save()
        return items.getOrNull(0)
    }

    fun playAt(index: Int): QueueItem? {
        if (index !in items.indices) return null
        if (index != 0) {
            val item = items.removeAt(index)
            items.add(0, item)
        }
        currentIndex = 0
        save()
        return items[0]
    }

    fun clear() {
        items.clear()
        currentIndex = -1
        save()
    }

    private fun load() {
        items.clear()
        currentIndex = -1
        if (!file.exists()) return
        try {
            val root = JSONObject(file.readText())
            var loadedIndex = root.optInt("currentIndex", -1)
            val array = root.optJSONArray("items") ?: JSONArray()
            for (i in 0 until array.length()) {
                val obj = array.getJSONObject(i)
                items.add(
                    QueueItem(
                        videoId = obj.getString("videoId"),
                        title = obj.optString("title"),
                        url = obj.optString("url").ifBlank { UrlPolicy.watchUrl(obj.getString("videoId")) },
                        queued = obj.optBoolean("queued", false),
                    ),
                )
            }
            if (items.isEmpty()) {
                currentIndex = -1
                return
            }
            // Migrate legacy queues where currentIndex pointed mid-list.
            if (loadedIndex !in items.indices) loadedIndex = 0
            if (loadedIndex != 0) {
                val current = items.removeAt(loadedIndex)
                items.add(0, current)
            }
            currentIndex = 0
            // Legacy files had no queued flag: treat every non-current row as explicit.
            if (root.optInt("schema", 0) < 3) {
                for (i in 1 until items.size) {
                    items[i] = items[i].copy(queued = true)
                }
            }
            save()
        } catch (_: Exception) {
            items.clear()
            currentIndex = -1
        }
    }

    private fun save() {
        file.parentFile?.mkdirs()
        val array = JSONArray()
        items.forEach { item ->
            array.put(
                JSONObject()
                    .put("videoId", item.videoId)
                    .put("title", item.title)
                    .put("url", item.url)
                    .put("queued", item.queued),
            )
        }
        val root = JSONObject()
            .put("currentIndex", currentIndex)
            .put("items", array)
            .put("schema", 3)
        file.writeText(root.toString())
    }
}
