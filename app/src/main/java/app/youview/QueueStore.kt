package app.youview

import org.json.JSONArray
import org.json.JSONObject
import java.io.File

/**
 * Persistent play queue. Videos play one after another in list order.
 */
class QueueStore(private val file: File) {
    private val items = mutableListOf<QueueItem>()
    var currentIndex: Int = -1
        private set

    init {
        load()
    }

    fun snapshot(): List<QueueItem> = items.toList()

    fun current(): QueueItem? = items.getOrNull(currentIndex)

    fun add(item: QueueItem): Boolean {
        if (item.videoId.isBlank()) return false
        if (items.any { it.videoId == item.videoId }) return false
        items.add(item)
        if (currentIndex < 0) currentIndex = 0
        save()
        return true
    }

    fun removeAt(index: Int): QueueItem? {
        if (index !in items.indices) return null
        val removed = items.removeAt(index)
        currentIndex = when {
            items.isEmpty() -> -1
            index < currentIndex -> currentIndex - 1
            currentIndex >= items.size -> items.lastIndex
            else -> currentIndex
        }
        save()
        return removed
    }

    fun move(from: Int, to: Int): Boolean {
        if (from !in items.indices || to !in items.indices || from == to) return false
        val item = items.removeAt(from)
        items.add(to, item)
        currentIndex = when (currentIndex) {
            from -> to
            in (minOf(from, to)..maxOf(from, to)) -> {
                if (from < to) currentIndex - 1 else currentIndex + 1
            }
            else -> currentIndex
        }
        save()
        return true
    }

    fun setCurrentById(videoId: String) {
        val index = items.indexOfFirst { it.videoId == videoId }
        if (index >= 0) {
            currentIndex = index
            save()
        }
    }

    fun playNext(): QueueItem? {
        if (items.isEmpty()) return null
        val next = currentIndex + 1
        if (next !in items.indices) return null
        currentIndex = next
        save()
        return items[currentIndex]
    }

    fun playAt(index: Int): QueueItem? {
        if (index !in items.indices) return null
        currentIndex = index
        save()
        return items[index]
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
            currentIndex = root.optInt("currentIndex", -1)
            val array = root.optJSONArray("items") ?: JSONArray()
            for (i in 0 until array.length()) {
                val obj = array.getJSONObject(i)
                items.add(
                    QueueItem(
                        videoId = obj.getString("videoId"),
                        title = obj.optString("title"),
                        url = obj.optString("url").ifBlank { UrlPolicy.watchUrl(obj.getString("videoId")) },
                    ),
                )
            }
            if (currentIndex !in items.indices) {
                currentIndex = if (items.isEmpty()) -1 else 0
            }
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
                    .put("url", item.url),
            )
        }
        val root = JSONObject()
            .put("currentIndex", currentIndex)
            .put("items", array)
        file.writeText(root.toString())
    }
}
