package app.youview

import android.app.Activity
import android.content.Intent
import android.net.Uri
import android.os.Build
import android.provider.Settings
import android.widget.Toast
import androidx.appcompat.app.AlertDialog
import androidx.core.content.FileProvider
import java.io.File
import java.security.MessageDigest
import kotlin.concurrent.thread

class UpdateChecker(private val activity: Activity) {
    fun check(interactiveIfNone: Boolean = false) {
        val manifestUrl = BuildConfig.UPDATE_MANIFEST_URL.trim()
        if (manifestUrl.isEmpty()) {
            if (interactiveIfNone) {
                Toast.makeText(activity, R.string.update_not_configured, Toast.LENGTH_LONG).show()
            }
            return
        }
        thread {
            try {
                val body = httpGet(manifestUrl)
                val manifest = UpdateManifest.parse(body)
                if (manifest.versionCode <= BuildConfig.VERSION_CODE) {
                    if (interactiveIfNone) {
                        activity.runOnUiThread {
                            Toast.makeText(activity, R.string.update_none, Toast.LENGTH_SHORT).show()
                        }
                    }
                    return@thread
                }
                activity.runOnUiThread { prompt(manifest) }
            } catch (error: Exception) {
                if (interactiveIfNone) {
                    activity.runOnUiThread {
                        Toast.makeText(activity, activity.getString(R.string.update_error, error.message ?: ""), Toast.LENGTH_LONG).show()
                    }
                }
            }
        }
    }

    private fun prompt(manifest: UpdateManifest) {
        AlertDialog.Builder(activity)
            .setTitle(R.string.update_available_title)
            .setMessage(activity.getString(R.string.update_available_message, manifest.versionName.ifBlank { manifest.versionCode.toString() }))
            .setPositiveButton(R.string.update_install) { _, _ -> downloadAndInstall(manifest) }
            .setNegativeButton(R.string.update_later, null)
            .show()
    }

    private fun downloadAndInstall(manifest: UpdateManifest) {
        thread {
            try {
                val dir = File(activity.cacheDir, "updates").apply { mkdirs() }
                val apk = File(dir, "youview-update.apk")
                download(manifest.apkUrl, apk)
                val actual = sha256(apk)
                if (!actual.equals(manifest.sha256, ignoreCase = true)) {
                    apk.delete()
                    throw IllegalStateException("SHA-256 mismatch")
                }
                try {
                    ApkInstallGuard.verifyBeforeInstall(activity, apk)
                } catch (error: Exception) {
                    apk.delete()
                    throw error
                }
                activity.runOnUiThread { launchInstaller(apk) }
            } catch (error: Exception) {
                activity.runOnUiThread {
                    Toast.makeText(activity, activity.getString(R.string.update_error, error.message ?: ""), Toast.LENGTH_LONG).show()
                }
            }
        }
    }

    private fun launchInstaller(apk: File) {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O && !activity.packageManager.canRequestPackageInstalls()) {
            activity.startActivity(
                Intent(Settings.ACTION_MANAGE_UNKNOWN_APP_SOURCES, Uri.parse("package:${activity.packageName}")),
            )
            Toast.makeText(activity, R.string.update_allow_unknown, Toast.LENGTH_LONG).show()
            return
        }
        val uri = FileProvider.getUriForFile(activity, "${activity.packageName}.files", apk)
        val intent = Intent(Intent.ACTION_VIEW).apply {
            setDataAndType(uri, "application/vnd.android.package-archive")
            addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
            addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
        }
        activity.startActivity(intent)
    }

    private fun httpGet(url: String): String {
        val connection = HttpRedirects.open(url, connectTimeoutMs = 15000, readTimeoutMs = 15000)
        try {
            connection.inputStream.bufferedReader().use { return it.readText() }
        } finally {
            connection.disconnect()
        }
    }

    private fun download(url: String, dest: File) {
        val connection = HttpRedirects.open(url, connectTimeoutMs = 20000, readTimeoutMs = 60000)
        try {
            connection.inputStream.use { input ->
                dest.outputStream().use { output -> input.copyTo(output) }
            }
        } finally {
            connection.disconnect()
        }
    }

    private fun sha256(file: File): String {
        val digest = MessageDigest.getInstance("SHA-256")
        file.inputStream().use { input ->
            val buffer = ByteArray(8192)
            while (true) {
                val read = input.read(buffer)
                if (read <= 0) break
                digest.update(buffer, 0, read)
            }
        }
        return digest.digest().joinToString("") { "%02x".format(it) }
    }
}
