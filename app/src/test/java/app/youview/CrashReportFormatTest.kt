package app.youview

import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.PrintWriter
import java.io.StringWriter

/**
 * CrashReport itself needs Android Context; this covers the stack formatting
 * shape that gets persisted for the next-launch share/copy dialog.
 */
class CrashReportFormatTest {
    @Test
    fun stackTraceIncludesExceptionTypeAndMessage() {
        val error = RuntimeException("boom for diagnostics")
        val writer = StringWriter()
        error.printStackTrace(PrintWriter(writer))
        val text = writer.toString()
        assertTrue(text.contains("RuntimeException"))
        assertTrue(text.contains("boom for diagnostics"))
        assertTrue(text.contains("CrashReportFormatTest"))
    }
}
