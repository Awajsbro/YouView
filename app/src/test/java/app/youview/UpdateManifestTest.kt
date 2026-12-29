package app.youview

import org.junit.Assert.assertEquals
import org.junit.Test

class UpdateManifestTest {
    @Test
    fun parsesValidManifest() {
        val manifest = UpdateManifest.parse(
            """
            {
              "versionCode": 4,
              "versionName": "1.0.3",
              "apkUrl": "https://example.test/youview.apk",
              "sha256": "aaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaa"
            }
            """.trimIndent(),
        )
        assertEquals(4, manifest.versionCode)
        assertEquals("1.0.3", manifest.versionName)
    }

    @Test(expected = IllegalArgumentException::class)
    fun rejectsHttpApk() {
        UpdateManifest.parse(
            """{"versionCode":2,"apkUrl":"http://example.test/a.apk","sha256":"aaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaa"}""",
        )
    }
}
