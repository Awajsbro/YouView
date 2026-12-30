package app.youview

import android.content.Context
import android.content.Intent
import android.util.Log
import androidx.appcompat.app.AlertDialog
import java.io.File
import java.io.PrintWriter
import java.io.StringWriter
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

/**
 * Persists the last uncaught exception so the next launch can offer to share it.
 */
object CrashReport {
    private const val TAG = "YouViewCrash"
    private const val FILE_NAME = "last_crash.txt"
    private const val MAX_CHARS = 100_000

    fun install(app: Context) {
        val previous = Thread.getDefaultUncaughtExceptionHandler()
        Thread.setDefaultUncaughtExceptionHandler { thread, error ->
            try {
                save(app.applicationContext, error)
            } catch (saveError: Exception) {
                Log.e(TAG, "Failed to persist crash report", saveError)
            }
            previous?.uncaughtException(thread, error) ?: run {
                Log.e(TAG, "Uncaught exception on ${thread.name}", error)
                android.os.Process.killProcess(android.os.Process.myPid())
                kotlin.system.exitProcess(10)
            }
        }
    }

    fun save(context: Context, error: Throwable) {
        val stamp = SimpleDateFormat("yyyy-MM-dd HH:mm:ss.SSS Z", Locale.US).format(Date())
        val body = buildString {
            appendLine("youView crash report")
            appendLine("time: $stamp")
            appendLine("versionName: ${BuildConfig.VERSION_NAME}")
            appendLine("versionCode: ${BuildConfig.VERSION_CODE}")
            appendLine("thread: ${Thread.currentThread().name}")
            appendLine()
            append(stackTraceOf(error))
        }.take(MAX_CHARS)
        reportFile(context).writeText(body)
    }

    fun read(context: Context): String? {
        val file = reportFile(context)
        if (!file.isFile || file.length() == 0L) return null
        return try {
            file.readText()
        } catch (_: Exception) {
            null
        }
    }

    fun clear(context: Context) {
        reportFile(context).delete()
    }

    fun promptIfPresent(activity: Context) {
        val report = read(activity) ?: return
        AlertDialog.Builder(activity)
            .setTitle(R.string.crash_report_title)
            .setMessage(R.string.crash_report_message)
            .setPositiveButton(R.string.crash_report_share) { _, _ ->
                share(activity, report)
                clear(activity)
            }
            .setNeutralButton(R.string.crash_report_copy) { _, _ ->
                copy(activity, report)
                clear(activity)
            }
            .setNegativeButton(R.string.crash_report_dismiss) { _, _ ->
                clear(activity)
            }
            .setCancelable(false)
            .show()
    }

    private fun share(context: Context, report: String) {
        val intent = Intent(Intent.ACTION_SEND).apply {
            type = "text/plain"
            putExtra(Intent.EXTRA_SUBJECT, context.getString(R.string.crash_report_share_subject))
            putExtra(Intent.EXTRA_TEXT, report)
        }
        context.startActivity(
            Intent.createChooser(intent, context.getString(R.string.crash_report_share)),
        )
    }

    private fun copy(context: Context, report: String) {
        val clipboard = context.getSystemService(Context.CLIPBOARD_SERVICE) as android.content.ClipboardManager
        clipboard.setPrimaryClip(android.content.ClipData.newPlainText("youView crash", report))
        android.widget.Toast.makeText(context, R.string.crash_report_copied, android.widget.Toast.LENGTH_SHORT).show()
    }

    private fun reportFile(context: Context): File = File(context.filesDir, FILE_NAME)

    private fun stackTraceOf(error: Throwable): String {
        val writer = StringWriter()
        error.printStackTrace(PrintWriter(writer))
        return writer.toString()
    }
}
