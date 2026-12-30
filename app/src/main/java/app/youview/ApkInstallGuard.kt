package app.youview

import android.content.Context
import android.content.pm.PackageInfo
import android.content.pm.PackageManager
import android.os.Build
import java.io.File
import java.security.MessageDigest

/**
 * Ensures a downloaded OTA APK matches the installed app package and signing certs
 * before handing it to the system installer.
 */
object ApkInstallGuard {
    fun verifyBeforeInstall(context: Context, apk: File) {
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
    }

    fun sha256Hex(bytes: ByteArray): String {
        val digest = MessageDigest.getInstance("SHA-256").digest(bytes)
        return digest.joinToString("") { "%02x".format(it) }
    }

    fun normalizeFingerprint(value: String): String =
        value.filter { it.isLetterOrDigit() }.uppercase()

    fun fingerprintsMatch(installed: Collection<String>, archive: Collection<String>): Boolean {
        val left = installed.map(::normalizeFingerprint).filter { it.length == 64 }.toSet()
        val right = archive.map(::normalizeFingerprint).filter { it.length == 64 }.toSet()
        if (left.isEmpty() || right.isEmpty()) return false
        return left.any { it in right }
    }

    private fun installedPackageInfo(pm: PackageManager, packageName: String): PackageInfo? =
        try {
            if (Build.VERSION.SDK_INT >= 28) {
                pm.getPackageInfo(packageName, PackageManager.GET_SIGNING_CERTIFICATES)
            } else {
                @Suppress("DEPRECATION")
                pm.getPackageInfo(packageName, PackageManager.GET_SIGNATURES)
            }
        } catch (_: PackageManager.NameNotFoundException) {
            null
        }

    private fun archivePackageInfo(pm: PackageManager, apk: File): PackageInfo? {
        val flags = if (Build.VERSION.SDK_INT >= 28) {
            PackageManager.GET_SIGNING_CERTIFICATES
        } else {
            @Suppress("DEPRECATION")
            PackageManager.GET_SIGNATURES
        }
        return pm.getPackageArchiveInfo(apk.absolutePath, flags)?.also { info ->
            info.applicationInfo?.sourceDir = apk.absolutePath
            info.applicationInfo?.publicSourceDir = apk.absolutePath
        }
    }

    private fun signingCertDigests(info: PackageInfo): List<String> {
        val signatures = if (Build.VERSION.SDK_INT >= 28) {
            val signingInfo = info.signingInfo ?: return emptyList()
            if (signingInfo.hasMultipleSigners()) {
                signingInfo.apkContentsSigners
            } else {
                signingInfo.signingCertificateHistory ?: signingInfo.apkContentsSigners
            }
        } else {
            @Suppress("DEPRECATION")
            info.signatures
        }
        if (signatures == null || signatures.isEmpty()) return emptyList()
        return signatures.map { sha256Hex(it.toByteArray()) }
    }
}
