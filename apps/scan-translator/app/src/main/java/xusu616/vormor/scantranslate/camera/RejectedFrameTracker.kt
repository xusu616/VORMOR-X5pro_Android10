package xusu616.vormor.scantranslate.camera

/** Optional reuse capability; ordinary FrameTracker implementations need no changes. */
interface RejectedFrameTracker : FrameTracker {
    /** Counts actual feature extractions across all segments owned by this tracker. */
    val extractCount: Int
    val reusedRejectedCount: Int

    /**
     * Consume the last unmatched frame, freeze the old segment and reset local geometry.
     * Must follow UNMATCHED on the same worker, before another offer, finish or close.
     */
    fun restartRejectedFrame(): FrameRestart
}

/** No position between previous and the new frame is inferred by a segment restart. */
data class FrameRestart(
    val previous: GrayImage,
    val initial: Progress,
    /** Present only when the observed frame has too few features to register. */
    val unregistered: GrayImage? = null
)
