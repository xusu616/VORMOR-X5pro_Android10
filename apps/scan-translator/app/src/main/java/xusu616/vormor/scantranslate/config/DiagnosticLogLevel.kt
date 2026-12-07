package xusu616.vormor.scantranslate.config

enum class DiagnosticLogLevel(val label: String, private val threshold: Int) {
    SILENT("静默", Int.MAX_VALUE), ERROR("错误", 6), WARNING("警告", 5),
    INFO("信息", 4), DEBUG("调试", 3), VERBOSE("详细", 2);

    fun allows(level: DiagnosticLogLevel): Boolean = level != SILENT && level.threshold >= threshold
}
