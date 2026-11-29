package xusu616.vormor.scantranslate.camera

enum class FrameAlignment { MATCHED, STATIONARY, UNMATCHED, CAPACITY_LIMIT }

/** One geometrically connected scan segment. All calls use the scan worker. */
interface FrameTracker : AutoCloseable {
    val canvasWidth: Int
    val canvasHeight: Int
    fun offer(gray: ByteArray): Progress
    fun snapshot(): GrayImage?
    fun finish(): GrayImage?
}
