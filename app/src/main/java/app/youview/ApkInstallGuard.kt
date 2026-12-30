package app.youview

import android.content.Context
import android.content.pm.PackageInfo
import android.content.pm.PackageManager
import android.os.Build
import android.util.Log
import java.io.File
import java.security.MessageDigest

/**
 * Ensures a downloaded OTA APK matches the installed app package and signing certs
 * before handing it to the system installer.
 */
object ApkInstallGuard {
    private const val TAG = "YouViewUpdate"

    fun verifyBeforeInstall(context: Context, apk: File) {
        try {
            val pm = context.packageManager
            val installed = installedPackageInfo(pm, context.packageName)
                ?: throw IllegalStateException("Installed package info unavailable")
            val archive = archivePackageInfo(pm, apk)
                ?: throw IllegalStateException("Downloaded APK is not a readable package")

            val archivePackage = archive.packageName
                ?: throw IllegalStateException("Downloaded APK has no package name")
            if (archivePackage != context.packageName) {
                throw IllegalStateException(
                    "APK package mismatch: expected ${context.packageName}, got $archivePackage",
                )
            }

            val installedCerts = signingCertDigests(installed)
            val archiveCerts = signingCertDigests(archive)
            if (installedCerts.isEmpty() || archiveCerts.isEmpty()) {
                throw IllegalStateException("Missing signing certificates for install verification")
            }
            if (!fingerprintsMatch(installedCerts, archiveCerts)) {
                throw IllegalStateException("APK signer does not match the installed app")
            }
            Log.i(
                TAG,
                "APK install guard accepted package=$archivePackage signers=${installedCerts.size}",
            )
        } catch (error: Exception) {
            Log.w(TAG, "APK install guard rejected: ${error.message}")
            throw error
        }
    }

    fun sha256Hex(bytes: ByteArray): String {
        val digest = MessageDigest.getInstance("SHA-256").digest(bytes)
        return digest.joinToString("") { "%02x".format(it) }
    }

    fun normalizeFingerprint(value: String): String =
        value.filter { it.isLetterOrDigit() }.uppercase()

    /** Current signer sets must be equal (not a partial overlap with cert history). */
    fun fingerprintsMatch(installed: Collection<String>, archive: Collection<String>): Boolean {
        val left = installed.map(::normalizeFingerprint).filter { it.length == 64 }.toSet()
        val right = archive.map(::normalizeFingerprint).filter { it.length == 64 }.toSet()
        if (left.isEmpty() || right.isEmpty()) return false
        return left == right
    }

    private fun packageInfoFlags(): Int {
        @Suppress("DEPRECATION")
        return if (Build.VERSION.SDK_INT >= 28) {
            // API 28–29 archive queries often leave signingInfo null unless GET_SIGNATURES
            // is also requested; keep both so we can fall back to legacy signatures.
            PackageManager.GET_SIGNING_CERTIFICATES or PackageManager.GET_SIGNATURES
        } else {
            PackageManager.GET_SIGNATURES
        }
    }

    private fun installedPackageInfo(pm: PackageManager, packageName: String): PackageInfo? =
        try {
            pm.getPackageInfo(packageName, packageInfoFlags())
        } catch (_: PackageManager.NameNotFoundException) {
            null
        }

    private fun archivePackageInfo(pm: PackageManager, apk: File): PackageInfo? =
        pm.getPackageArchiveInfo(apk.absolutePath, packageInfoFlags())?.also { info ->
            info.applicationInfo?.sourceDir = apk.absolutePath
            info.applicationInfo?.publicSourceDir = apk.absolutePath
        }

    /**
     * Digests of the APK's current signers ([SigningInfo.apkContentsSigners]), not the
     * rotation history. Falls back to legacy [PackageInfo.signatures] when signingInfo is null.
     */
    private fun signingCertDigests(info: PackageInfo): List<String> {
        if (Build.VERSION.SDK_INT >= 28) {
            val signingInfo = info.signingInfo
            val current = signingInfo?.apkContentsSigners
            if (current != null && current.isNotEmpty()) {
                return current.map { sha256Hex(it.toByteArray()) }
            }
        }
        @Suppress("DEPRECATION")
        val legacy = info.signatures
        if (legacy == null || legacy.isEmpty()) return emptyList()
        return legacy.map { sha256Hex(it.toByteArray()) }
    }
}
