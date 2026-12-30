package app.youview

import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.File

/**
 * Guards the aapt ignoreAssetsPattern that must keep WebExtension _locales/.
 * Without it, bundled uBlock/bgplay/YCS become "Extension is invalid" at runtime.
 */
class ExtensionAssetsPackagingTest {
    @Test
    fun sourceTreeContainsLocalePacks() {
        val assets = locateAssetsExtensions()
        assertTrue(File(assets, "ublock/_locales/en/messages.json").isFile)
        assertTrue(File(assets, "bgplay/_locales/en/messages.json").isFile)
        assertTrue(File(assets, "ycs/_locales/en/messages.json").isFile)
    }

    @Test
    fun gradleKeepsUnderscorePrefixedAssets() {
        val buildGradle = locateAppBuildGradle().readText()
        assertTrue(
            "androidResources.ignoreAssetsPattern must be set so _locales is packaged",
            buildGradle.contains("ignoreAssetsPattern"),
        )
        assertFalse(
            "default aapt pattern that drops '_' prefixes must not be restored",
            buildGradle.contains(":!_"),
        )
        assertTrue(buildGradle.contains("_locales"))
    }

    private fun locateAssetsExtensions(): File {
        var dir = File("").absoluteFile
        repeat(8) {
            val candidate = File(dir, "app/src/main/assets/extensions")
            if (candidate.isDirectory) return candidate
            dir = dir.parentFile ?: return@repeat
        }
        // Gradle runs tests with module dir as CWD.
        val fromModule = File("src/main/assets/extensions")
        assertTrue("Could not locate assets/extensions", fromModule.isDirectory)
        return fromModule
    }

    private fun locateAppBuildGradle(): File {
        var dir = File("").absoluteFile
        repeat(8) {
            val candidate = File(dir, "app/build.gradle.kts")
            if (candidate.isFile) return candidate
            dir = dir.parentFile ?: return@repeat
        }
        val fromModule = File("build.gradle.kts")
        assertTrue("Could not locate app/build.gradle.kts", fromModule.isFile)
        return fromModule
    }
}
