package xusu616.vormor.scantranslate.camera

/** Geometry loss starts another observed strip; it never silently discards the scan tail. */
internal class SegmentedScanStitcher(
    private val width: Int,
    private val height: Int,
    // Same 8192 x 1024 grayscale budget as the original bounded native canvas.
    maximumPixels: Long = 8192L * 1024,
    private val createTracker: () -> FrameTracker = { SimilarityScanStitcher(width, height) }
) : AutoCloseable {
    private val segments = ScanSegments(maximumPixels)
    private var tracker: FrameTracker? = null
    private var previousInput: ByteArray? = null
    private var frames = 0
    private var closed = false
    private var capacityReached = false
    private var completedExtractCount = 0
    private var completedReuseCount = 0
    val segmentCount: Int get() = segments.count + if (tracker != null) 1 else 0
    val extractCount: Int get() = completedExtractCount + ((tracker as? RejectedFrameTracker)?.extractCount ?: 0)
    val reusedRejectedCount: Int get() = completedReuseCount + ((tracker as? RejectedFrameTracker)?.reusedRejectedCount ?: 0)

    init {
        require(width > 0 && height > 0)
        segments.checkCapacity(width, height)
    }

    fun offer(gray: ByteArray): Progress {
        check(!closed) { "Segmented scanner is closed" }
        if (capacityReached) throw ScanCapacityException()
        require(gray.size.toLong() == width.toLong() * height)
        if (previousInput?.contentEquals(gray) == true)
            return progress(false, "画面未变化，继续沿文字滑动", FrameAlignment.STATIONARY)
        try {
            val active = tracker
            val result = if (active == null) {
                startSegment(gray)
            } else {
                val matched = active.offer(gray)
                when (matched.alignment) {
                    FrameAlignment.MATCHED -> {
                        check(matched.accepted) { "A matched tracker result must accept its image" }
                        checkCanvas(active)
                        segments.checkCapacity(active.canvasWidth, active.canvasHeight)
                        frames++
                        progress(true, matched.message, matched.alignment)
                    }
                    FrameAlignment.STATIONARY -> {
                        check(!matched.accepted) { "A stationary result cannot add a new image" }
                        checkCanvas(active)
                        progress(false, matched.message, matched.alignment)
                    }
                    FrameAlignment.CAPACITY_LIMIT -> throw ScanCapacityException()
                    FrameAlignment.UNMATCHED -> {
                        check(!matched.accepted) { "An unmatched tracker result cannot accept its image" }
                        // The old reference no longer describes this view. Freeze that
                        // segment, then give the rejected image its own local geometry.
                        if (active is RejectedFrameTracker) {
                            restartSegment(active)
                        } else {
                            tracker = null
                            val saved = try {
                                checkNotNull(active.finish()) { "An active segment lost its observed image" }
                            } finally { closeTracker(active) }
                            segments.add(saved)
                            startSegment(gray)
                        }
                        progress(true, "对齐中断，已保留 $segmentCount 段，继续扫描尾部", FrameAlignment.UNMATCHED)
                    }
                }
            }
            previousInput = gray.copyOf()
            return result
        } catch (failure: ScanCapacityException) {
            // Capacity is a terminal hardware-input boundary, not an invitation to
            // retry or return the earlier prefix as a completed scan.
            capacityReached = true
            throw failure
        }
    }

    private fun startSegment(gray: ByteArray): Progress {
        check(tracker == null) { "A new segment cannot replace an owned tracker" }
        val created = createTracker()
        var retained = false
        try {
            val initial = created.offer(gray)
            when (initial.alignment) {
                FrameAlignment.MATCHED -> {
                    check(initial.accepted) { "A fresh matched tracker must accept its first image" }
                    check(created.canvasWidth == width && created.canvasHeight == height) {
                        "A fresh tracker must initialize its canvas from the first image"
                    }
                    segments.checkCapacity(created.canvasWidth, created.canvasHeight)
                    tracker = created
                    retained = true
                }
                FrameAlignment.UNMATCHED -> {
                    check(!initial.accepted && created.canvasWidth == 0 && created.canvasHeight == 0) {
                        "A fresh unmatched tracker must have no registered canvas"
                    }
                    // Too few features cannot prove that the image has no text.
                    // Preserve this view even though it cannot start a registration.
                    segments.add(GrayImage(width, height, gray.copyOf()))
                }
                FrameAlignment.CAPACITY_LIMIT -> throw ScanCapacityException()
                FrameAlignment.STATIONARY -> error("A fresh tracker cannot be stationary without a reference")
            }
            frames++
            return progress(true, "已保留 $segmentCount 段 · 沿文字继续滑动", initial.alignment)
        } finally {
            if (!retained) closeTracker(created)
        }
    }

    private fun restartSegment(active: RejectedFrameTracker) {
        tracker = null
        var retained = false
        try {
            val restart = active.restartRejectedFrame()
            segments.add(restart.previous)
            when (restart.initial.alignment) {
                FrameAlignment.MATCHED -> {
                    check(restart.initial.accepted && restart.unregistered == null) {
                        "A restarted matched tracker must own its first image"
                    }
                    check(active.canvasWidth == width && active.canvasHeight == height) {
                        "A restarted tracker must reset its canvas to the rejected image"
                    }
                    segments.checkCapacity(active.canvasWidth, active.canvasHeight)
                    tracker = active
                    retained = true
                }
                FrameAlignment.UNMATCHED -> {
                    check(!restart.initial.accepted && active.canvasWidth == 0 && active.canvasHeight == 0) {
                        "A restarted unmatched tracker must have no registered canvas"
                    }
                    val observed = checkNotNull(restart.unregistered) { "An unregistered observation cannot be discarded" }
                    check(observed.width == width && observed.height == height) {
                        "An unregistered observation must preserve the input dimensions"
                    }
                    segments.add(observed)
                }
                FrameAlignment.CAPACITY_LIMIT -> throw ScanCapacityException()
                FrameAlignment.STATIONARY -> error("A restarted tracker cannot be stationary without a reference")
            }
            frames++
        } finally {
            // A failed reset/global capacity check cannot leave an orphaned native tracker.
            if (!retained) closeTracker(active)
        }
    }

    fun snapshot(): GrayImage? {
        check(!closed) { "Segmented scanner is closed" }
        if (capacityReached) throw ScanCapacityException()
        val current = tracker?.let {
            checkNotNull(it.snapshot()) { "An active segment lost its observed image" }
        }
        return segments.render(current)
    }

    fun finish(): GrayImage? {
        check(!closed) { "Segmented scanner is closed" }
        val image = snapshot()
        close()
        return image
    }

    override fun close() {
        if (closed) return
        closed = true
        tracker?.let(::closeTracker); tracker = null
        previousInput = null
        segments.clear()
    }

    private fun progress(accepted: Boolean, message: String, alignment: FrameAlignment) =
        Progress(accepted, frames, segments.maximumWidth(tracker?.canvasWidth ?: 0), message, alignment)

    private fun checkCanvas(active: FrameTracker) {
        check(active.canvasWidth > 0 && active.canvasHeight > 0) { "An active tracker must keep its registered canvas" }
    }

    private fun closeTracker(active: FrameTracker) {
        if (active is RejectedFrameTracker) {
            completedExtractCount += active.extractCount
            completedReuseCount += active.reusedRejectedCount
        }
        active.close()
    }
}
