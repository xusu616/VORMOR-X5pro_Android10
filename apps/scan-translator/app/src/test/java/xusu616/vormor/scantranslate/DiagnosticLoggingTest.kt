package xusu616.vormor.scantranslate

import org.junit.After
import org.junit.Assert.*
import org.junit.Test
import xusu616.vormor.scantranslate.config.DiagnosticLogLevel

class DiagnosticLoggingTest {
    @After fun restoreSilent() { AppLog.configure(DiagnosticLogLevel.SILENT) }

    @Test fun silentNeverEvaluatesMessageBuilders() {
        AppLog.configure(DiagnosticLogLevel.SILENT)
        AppLog.v("test") { error("disabled verbose message evaluated") }
        AppLog.d("test") { error("disabled debug message evaluated") }
        AppLog.i("test") { error("disabled info message evaluated") }
        AppLog.w("test") { error("disabled warning message evaluated") }
        AppLog.e("test") { error("disabled error message evaluated") }
    }

    @Test fun eachLevelIncludesOnlyItselfAndMoreSevereMessages() {
        assertTrue(DiagnosticLogLevel.entries.none { DiagnosticLogLevel.SILENT.allows(it) })
        assertTrue(DiagnosticLogLevel.ERROR.allows(DiagnosticLogLevel.ERROR))
        assertFalse(DiagnosticLogLevel.ERROR.allows(DiagnosticLogLevel.WARNING))
        assertTrue(DiagnosticLogLevel.WARNING.allows(DiagnosticLogLevel.ERROR))
        assertFalse(DiagnosticLogLevel.WARNING.allows(DiagnosticLogLevel.INFO))
        assertTrue(DiagnosticLogLevel.INFO.allows(DiagnosticLogLevel.WARNING))
        assertFalse(DiagnosticLogLevel.INFO.allows(DiagnosticLogLevel.DEBUG))
        assertTrue(DiagnosticLogLevel.DEBUG.allows(DiagnosticLogLevel.DEBUG))
        assertFalse(DiagnosticLogLevel.DEBUG.allows(DiagnosticLogLevel.VERBOSE))
        assertTrue(DiagnosticLogLevel.entries.filter { it != DiagnosticLogLevel.SILENT }.all { DiagnosticLogLevel.VERBOSE.allows(it) })
    }

    @Test fun errorLevelSkipsLowerPriorityFormatting() {
        AppLog.configure(DiagnosticLogLevel.ERROR)
        AppLog.d("test") { error("debug formatting ran at error level") }
        AppLog.i("test") { error("info formatting ran at error level") }
        AppLog.w("test") { error("warning formatting ran at error level") }
    }
}
