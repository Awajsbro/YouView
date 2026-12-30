package app.youview

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.File

/**
 * Guards window.__youviewCompat.probe() shape used by tools/healthcheck/run.mjs.
 * PR #6 briefly reduced probe() to { strategy, videoId }, which fails CI with
 * "watch page has no <video>" even when a real <video> is on the page.
 */
class CompatProbeContractTest {
    @Test
    fun probeReturnsHasVideoAndLegacyFieldsPlusStrategy() {
        val compat = readCompatContentJs()
        val bundled = readBundledHelperContentJs()
        assertEquals(
            "compat/content.js and youview-helper/content.js must stay in sync",
            compat,
            bundled,
        )

        val probeBody = extractProbeBody(compat)
        val required = listOf(
            "hasVideo",
            "hasPlayer",
            "hasTitle",
            "hasHomeLinks",
            "hasCommentsRoot",
            "hasPivotBar",
            "pivotHidden",
            "hasMenuQueueItem",
            "hasPullHandle",
            "commentCount",
            "commentSearch",
            "videoId",
            "paused",
            "ended",
            "readyState",
            "strategy",
        )
        required.forEach { key ->
            assertTrue(
                "probe() must expose $key (healthcheck / native diagnostics depend on it)",
                probeBody.contains("$key:"),
            )
        }
    }

    private fun extractProbeBody(source: String): String {
        val marker = "probe() {"
        val start = source.lastIndexOf(marker)
        assertTrue("probe() missing from content.js", start >= 0)
        val fromProbe = source.substring(start)
        val end = fromProbe.indexOf("},\n  };")
        assertTrue("could not find end of probe()", end > 0)
        return fromProbe.substring(0, end)
    }

    private fun readCompatContentJs(): String {
        val root = File("").absoluteFile.let { current ->
            generateSequence(current) { it.parentFile }
                .first { File(it, "compat/content.js").exists() }
        }
        return File(root, "compat/content.js").readText()
    }

    private fun readBundledHelperContentJs(): String {
        var dir = File("").absoluteFile
        repeat(8) {
            val candidate = File(dir, "app/src/main/assets/extensions/youview-helper/content.js")
            if (candidate.isFile) return candidate.readText()
            dir = dir.parentFile ?: return@repeat
        }
        val fromModule = File("src/main/assets/extensions/youview-helper/content.js")
        assertTrue("Could not locate youview-helper/content.js", fromModule.isFile)
        return fromModule.readText()
    }
}
