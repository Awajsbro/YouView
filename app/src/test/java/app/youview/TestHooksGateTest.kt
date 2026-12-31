package app.youview

import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.File
import java.util.Properties

/**
 * Production version names from [scripts/ci-release-version.sh] / version.properties
 * must never enable BuildConfig.ENABLE_TEST_HOOKS. Test APKs use -pr / test markers.
 */
class TestHooksGateTest {
    @Test
    fun productionVersionNameNeverEnablesTestHooks() {
        val props = Properties()
        locateVersionProperties().inputStream().use { props.load(it) }
        val name = props.getProperty("VERSION_NAME").orEmpty()
        assertTrue("VERSION_NAME missing", name.isNotBlank())
        assertFalse(
            "production VERSION_NAME=$name must not enable ENABLE_TEST_HOOKS",
            enablesTestHooks(name),
        )
        // Plain semver / 1.0.<versionCode> variants that ci-release-version.sh emits.
        listOf("1.0.0", "1.0.1", "1.0.52", "2.3.4").forEach { candidate ->
            assertFalse(candidate, enablesTestHooks(candidate))
        }
    }

    @Test
    fun testApkVersionNamesEnableTestHooks() {
        listOf("1.0.0-pr6", "1.0.0-pr6-test", "pr6-test", "1.0.0.test").forEach { candidate ->
            assertTrue(candidate, enablesTestHooks(candidate))
        }
    }

    @Test
    fun gradleGateMatchesPredicate() {
        val buildGradle = locateAppBuildGradle().readText()
        assertTrue(buildGradle.contains("contains(\"-pr\""))
        assertTrue(buildGradle.contains("contains(\"test\""))
        assertFalse(
            "loose contains(\"pr\") must not return — it would match non-pr names",
            buildGradle.contains("contains(\"pr\", ignoreCase = true)"),
        )
    }

    companion object {
        /** Mirrors app/build.gradle.kts ENABLE_TEST_HOOKS gate. */
        fun enablesTestHooks(versionName: String): Boolean =
            versionName.contains("-pr", ignoreCase = true) ||
                versionName.contains(".pr", ignoreCase = true) ||
                versionName.contains("test", ignoreCase = true)

        private fun locateVersionProperties(): File {
            var dir = File("").absoluteFile
            repeat(8) {
                val candidate = File(dir, "version.properties")
                if (candidate.isFile) return candidate
                dir = dir.parentFile ?: return@repeat
            }
            error("Could not locate version.properties")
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
}
