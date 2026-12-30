package app.youview

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class ApkInstallGuardTest {
    @Test
    fun normalizeFingerprintStripsColonsAndCase() {
        assertEquals(
            "5A2E504D0332EFDA942A1D461B41C99437B8BFADDDEC75F21FE6B4FB4C1DFE0D",
            ApkInstallGuard.normalizeFingerprint(
                "5a:2e:50:4d:03:32:ef:da:94:2a:1d:46:1b:41:c9:94:37:b8:bf:ad:dd:ec:75:f2:1f:e6:b4:fb:4c:1d:fe:0d",
            ),
        )
    }

    @Test
    fun fingerprintsMatchRequiresEqualSignerSets() {
        val certA =
            "5A:2E:50:4D:03:32:EF:DA:94:2A:1D:46:1B:41:C9:94:37:B8:BF:AD:DD:EC:75:F2:1F:E6:B4:FB:4C:1D:FE:0D"
        val certANorm =
            "5a2e504d0332efda942a1d461b41c99437b8bfadddec75f21fe6b4fb4c1dfe0d"
        val certB =
            "0000000000000000000000000000000000000000000000000000000000000000"
        assertTrue(ApkInstallGuard.fingerprintsMatch(listOf(certA), listOf(certANorm)))
        // Overlap with an extra history cert must not count as a match.
        assertFalse(ApkInstallGuard.fingerprintsMatch(listOf(certA, certB), listOf(certA)))
        assertFalse(ApkInstallGuard.fingerprintsMatch(listOf(certA), listOf(certB)))
        assertFalse(ApkInstallGuard.fingerprintsMatch(emptyList(), listOf(certANorm)))
    }

    @Test
    fun sha256HexIsStable() {
        assertEquals(
            "e3b0c44298fc1c149afbf4c8996fb92427ae41e4649b934ca495991b7852b855",
            ApkInstallGuard.sha256Hex(ByteArray(0)),
        )
    }
}
