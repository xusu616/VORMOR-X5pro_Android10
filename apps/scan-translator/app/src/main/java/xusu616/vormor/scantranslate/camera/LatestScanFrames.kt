package xusu616.vormor.scantranslate.camera

/** One worker buffer, one replaceable latest buffer, and one final callback at release. */
internal class LatestScanFrames {
    private var processing: ByteArray? = null
    private var latest: ByteArray? = null
    private var finalFrame: ByteArray? = null
    private var stopped = false
    private var finalizing = false
    val isProcessing: Boolean get() = processing != null
    val readyToFinish: Boolean get() = stopped && processing == null && latest == null &&
        finalFrame == null && !finalizing

    /** Return the superseded buffer to the camera, never the worker's buffer. */
    fun offer(bytes: ByteArray): ByteArray? {
        check(!stopped) { "Frame producer already stopped" }
        check(bytes !== processing && bytes !== latest) { "Camera reused an owned frame buffer" }
        val previous = latest
        latest = bytes
        return previous
    }

    /** Preserve the selected tail before the last callback; never replace it with a lifted-head view. */
    fun stopWithFinalFrame(bytes: ByteArray) {
        check(!stopped) { "Frame producer already stopped" }
        check(bytes !== processing && bytes !== latest) { "Camera reused an owned frame buffer" }
        check(finalFrame == null) { "Only one final callback may be retained" }
        finalFrame = bytes
        stopped = true
    }

    fun takeNext(): ByteArray? {
        check(processing == null) { "Only one scan worker may own a frame" }
        val next = if (latest != null) {
            val selected = latest
            latest = null
            selected
        } else {
            val selected = finalFrame
            finalFrame = null
            selected
        }
        processing = next
        return next
    }

    fun complete(bytes: ByteArray) {
        check(processing === bytes) { "Completed frame has a different owner" }
        processing = null
    }

    fun stop() { stopped = true }
    fun discardPending() { latest = null; finalFrame = null }

    fun beginFinalization() {
        check(readyToFinish) { "Finalization requires a stopped and fully drained producer" }
        finalizing = true
    }
}
