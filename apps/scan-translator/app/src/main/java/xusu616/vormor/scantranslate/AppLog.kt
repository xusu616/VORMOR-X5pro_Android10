package xusu616.vormor.scantranslate

import android.util.Log
import xusu616.vormor.scantranslate.config.DiagnosticLogLevel

/** Inline message builders are never evaluated or allocated when a level is disabled. */
object AppLog {
    @Volatile private var configured = DiagnosticLogLevel.SILENT

    fun configure(level: DiagnosticLogLevel) { configured = level }
    fun isEnabled(level: DiagnosticLogLevel): Boolean = configured.allows(level)

    inline fun v(tag: String, message: () -> String) {
        if (isEnabled(DiagnosticLogLevel.VERBOSE)) Log.v(tag, message())
    }
    inline fun d(tag: String, failure: Throwable? = null, message: () -> String) {
        if (isEnabled(DiagnosticLogLevel.DEBUG)) Log.d(tag, message(), failure)
    }
    inline fun i(tag: String, message: () -> String) {
        if (isEnabled(DiagnosticLogLevel.INFO)) Log.i(tag, message())
    }
    inline fun w(tag: String, failure: Throwable? = null, message: () -> String) {
        if (isEnabled(DiagnosticLogLevel.WARNING)) Log.w(tag, message(), failure)
    }
    inline fun e(tag: String, failure: Throwable? = null, message: () -> String) {
        if (isEnabled(DiagnosticLogLevel.ERROR)) Log.e(tag, message(), failure)
    }
}
