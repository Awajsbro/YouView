package app.youview

import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * Documents the main-process name rule used before creating GeckoRuntime.
 * Child Gecko processes are named like "app.youview:gpu…" / "app.youview:tab…".
 */
class ProcessUtilsTest {
    @Test
    fun mainProcessNameMatchesPackage() {
        assertTrue(isMainProcessName("app.youview", "app.youview"))
    }

    @Test
    fun geckoChildProcessNamesAreNotMain() {
        assertFalse(isMainProcessName("app.youview", "app.youview:gpu_disable_art_image_"))
        assertFalse(isMainProcessName("app.youview", "app.youview:sandboxed_tab_disable_art_image_15"))
        assertFalse(isMainProcessName("app.youview", "app.youview:crashHelper"))
    }

    /** Mirrors ProcessUtils.isMainProcess name comparison without Android APIs. */
    private fun isMainProcessName(packageName: String, processName: String): Boolean =
        processName == packageName
}