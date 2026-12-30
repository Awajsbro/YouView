package app.youview

import org.json.JSONObject
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.File

class CompatSelectorsTest {
    @Test
    fun requiredYouTubeHooksArePresent() {
        val root = File("").absoluteFile.let { current ->
            generateSequence(current) { it.parentFile }
                .first { File(it, "compat/selectors.json").exists() }
        }
        val json = JSONObject(File(root, "compat/selectors.json").readText())
        val required = listOf(
            "pivotBar",
            "menuButton",
            "menuItem",
            "menuSheet",
            "videoCard",
            "watchActions",
            "fullscreenButton",
            "player",
            "homeVideoLinks",
            "miniHide",
            "accountAvatar",
        )
        required.forEach { key ->
            val value = json.optString(key)
            assertTrue("missing selector $key", value.isNotBlank())
        }

        val commentNodes = json.getString("commentNodes")
        assertTrue(
            "commentNodes must target thread roots",
            commentNodes.contains("ytm-comment-thread-renderer") ||
                commentNodes.contains("yt-comment-thread-view-model"),
        )
        assertTrue(
            "commentNodes must not count teasers or the composer",
            !commentNodes.contains("teaser") && !commentNodes.contains("simplebox"),
        )
        val commentMore = json.getString("commentMore")
        assertTrue(
            "commentMore must stay inside continuation items (no generic ytm-button-renderer)",
            commentMore.contains("continuation-item-renderer") &&
                !commentMore.contains("ytm-button-renderer"),
        )
    }
}
