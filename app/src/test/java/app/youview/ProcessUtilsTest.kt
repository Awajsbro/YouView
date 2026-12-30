package app.youview

import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * Documents the main-process name rule used before creating GeckoRuntime.
 * Child Gecko processes are named like "<applicationId>:gpu…" / "<applicationId>:tab…".
 */
class ProcessUtilsTest {
    @Test
    fun mainProcessNameMatchesPackage() {
        assertTrue(
            isMainProcessName(
                "io.github.awajsbro.youview",
                "io.github.awajsbro.youview",
            ),
        )
    }

    @Test
    fun geckoChildProcessNamesAreNotMain() {
        val pkg = "io.github.awajsbro.youview"
        assertFalse(isMainProcessName(pkg, "$pkg:gpu_disable_art_image_"))
        assertFalse(isMainProcessName(pkg, "$pkg:sandboxed_tab_disable_art_image_15"))
        assertFalse(isMainProcessName(pkg, "$pkg:crashHelper"))
    }

    /** Mirrors ProcessUtils.isMainProcess name comparison without Android APIs. */
    private fun isMainProcessName(packageName: String, processName: String): Boolean =
        processName == packageName
}