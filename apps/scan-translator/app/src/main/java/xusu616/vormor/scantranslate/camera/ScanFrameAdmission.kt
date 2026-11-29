package xusu616.vormor.scantranslate.camera

/** Camera-thread admission limit. Rejected callbacks do not postpone the next selection. */
internal class ScanFrameAdmission(val intervalMillis: Long) {
    private var lastSelectedAt: Long? = null

    init { require(intervalMillis >= 0) { "Capture interval must not be negative" } }

    fun select(uptimeMillis: Long): Boolean {
        require(uptimeMillis >= 0) { "Capture time must be a non-negative uptime" }
        val previous = lastSelectedAt
        if (previous != null && intervalMillis > 0 && uptimeMillis - previous < intervalMillis) return false
        lastSelectedAt = uptimeMillis
        return true
    }
}
