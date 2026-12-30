package app.youview

import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.File

/**
 * Guards queue index label refresh after auto-advance.
 * DiffUtil must treat position shifts as content changes so "En cours", 2, 3…
 * never sticks as "En cours", 3, 4… after the head item advances.
 */
class QueueAdapterIndexContractTest {
    @Test
    fun submitTreatsPositionShiftAsContentChange() {
        val source = readQueueAdapter()
        assertTrue(
            "areContentsTheSame must compare absolute positions for index labels",
            source.contains("oldItemPosition == newItemPosition"),
        )
        assertTrue(
            "submit() must refresh index payloads after DiffUtil dispatch",
            source.contains("PAYLOAD_INDEX"),
        )
        assertTrue(source.contains("notifyItemRangeChanged(0, items.size, PAYLOAD_INDEX)"))
    }

    private fun readQueueAdapter(): String {
        var dir = File("").absoluteFile
        repeat(8) {
            val candidate = File(dir, "app/src/main/java/app/youview/QueueAdapter.kt")
            if (candidate.isFile) return candidate.readText()
            dir = dir.parentFile ?: return@repeat
        }
        val fromModule = File("src/main/java/app/youview/QueueAdapter.kt")
        assertTrue("Could not locate QueueAdapter.kt", fromModule.isFile)
        return fromModule.readText()
    }
}
