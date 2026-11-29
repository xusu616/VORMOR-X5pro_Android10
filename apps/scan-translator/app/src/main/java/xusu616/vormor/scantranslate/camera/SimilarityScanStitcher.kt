package xusu616.vormor.scantranslate.camera

import org.opencv.calib3d.Calib3d
import org.opencv.core.Core
import org.opencv.core.CvType
import org.opencv.core.DMatch
import org.opencv.core.Mat
import org.opencv.core.MatOfKeyPoint
import org.opencv.core.MatOfPoint2f
import org.opencv.core.Point
import org.opencv.core.Rect
import org.opencv.core.Scalar
import org.opencv.core.Size
import org.opencv.features2d.ORB
import org.opencv.imgproc.Imgproc
import kotlin.math.abs
import kotlin.math.atan2
import kotlin.math.ceil
import kotlin.math.floor
import kotlin.math.hypot
import kotlin.math.max
import kotlin.math.min

/** Native feature-based strip capture. Call only on one worker, after OpenCV initLocal(). */
class SimilarityScanStitcher(private val width: Int, private val height: Int, private val maxWidth: Int = 8192) : RejectedFrameTracker {
    private val detector = ORB.create(600, 1.2f, 8, 10, 0, 2, ORB.HARRIS_SCORE, 31, 12)
    private val matchDistances = Mat()
    private val matchTrainIndices = Mat()
    private val featureMask = Mat.zeros(height, width, CvType.CV_8UC1)
    private val sourceMask = Mat(height, width, CvType.CV_8UC1, Scalar(255.0))
    private var panorama = Mat()
    private var coverage = Mat()
    private var reference: Features? = null
    private var rejected: PreparedFrame? = null
    private var world = identity()
    private var originX = 0
    private var originY = 0
    private var frames = 0
    private var finished: GrayImage? = null
    private var closed = false
    private val maxHeight = max(1024, height * 3)
    override val canvasWidth: Int get() = if (panorama.empty()) 0 else panorama.cols()
    override val canvasHeight: Int get() = if (panorama.empty()) 0 else panorama.rows()
    override var extractCount: Int = 0
        private set
    override var reusedRejectedCount: Int = 0
        private set

    init {
        require(width > 0 && height > 0 && maxWidth >= width)
        val roi = featureMask.submat(Rect(width / 10, height / 20, width - width / 5, height - height / 10))
        try { roi.setTo(Scalar(255.0)) } finally { roi.release() }
    }

    private class Features(val keys: MatOfKeyPoint, val descriptors: Mat) : AutoCloseable {
        override fun close() { keys.release(); descriptors.release() }
    }

    /** Owns both native allocations until they are explicitly moved to a segment. */
    private class PreparedFrame(val image: Mat, val features: Features) : AutoCloseable {
        private var imageMoved = false
        private var featuresMoved = false
        private var closed = false

        fun takeImage(): Mat {
            check(!closed && !imageMoved) { "Prepared image ownership was already transferred" }
            imageMoved = true
            return image
        }

        fun takeFeatures(): Features {
            check(!closed && !featuresMoved) { "Prepared feature ownership was already transferred" }
            featuresMoved = true
            return features
        }

        override fun close() {
            if (closed) return
            closed = true
            if (!imageMoved) image.release()
            if (!featuresMoved) features.close()
        }
    }

    override fun offer(gray: ByteArray): Progress {
        check(!closed) { "Stitcher is closed" }
        // A legacy caller may continue without using the optional restart method.
        // Keep only the newest rejected observation, never a queue of native Mats.
        discardRejectedFrame()
        require(gray.size == width * height)
        if (finished != null) return progress(false, "扫描已结束，请开始新的扫描")
        val prepared = prepareFrame()
        var retained = false
        try {
            prepared.image.put(0, 0, gray)
            extractCount++
            detector.detectAndCompute(prepared.image, featureMask, prepared.features.keys, prepared.features.descriptors)
            val result = register(prepared)
            if (result.alignment == FrameAlignment.UNMATCHED && reference != null) {
                rejected = prepared
                retained = true
            }
            return result
        } finally {
            // Extraction/registration exceptions do not install a rejected seed.
            // MATCHED/STATIONARY have already moved only their owned resources.
            if (!retained) prepared.close()
        }
    }

    private fun prepareFrame(): PreparedFrame {
        val image = Mat(height, width, CvType.CV_8UC1)
        var keys: MatOfKeyPoint? = null
        var descriptors: Mat? = null
        var retained = false
        try {
            val allocatedKeys = MatOfKeyPoint().also { keys = it }
            val allocatedDescriptors = Mat().also { descriptors = it }
            val prepared = PreparedFrame(image, Features(allocatedKeys, allocatedDescriptors))
            retained = true
            return prepared
        } finally {
            if (!retained) { image.release(); keys?.release(); descriptors?.release() }
        }
    }

    private fun register(prepared: PreparedFrame): Progress {
        val image = prepared.image
        val keys = prepared.features.keys
        val descriptors = prepared.features.descriptors
        if (descriptors.rows() < MIN_INLIERS) return progress(false, "未看到足够清晰文字，请贴纸并对准文字")
        val previous = reference
        if (previous == null) return initializeFrame(prepared)
        val selected = selectMatches(descriptors, previous.descriptors)
        if (selected.size < MIN_INLIERS) return progress(false, "重叠文字不足，请放慢滑动并保持贴纸")
        val currentPoints = keys.toArray()
        val previousPoints = previous.keys.toArray()
        val from = MatOfPoint2f(*selected.map { currentPoints[it.queryIdx].pt }.toTypedArray())
        val to = MatOfPoint2f(*selected.map { previousPoints[it.trainIdx].pt }.toTypedArray())
        val inliers = Mat()
        var affine: Mat? = null
        try {
            val estimated = try {
                Calib3d.estimateAffinePartial2D(from, to, inliers, Calib3d.RANSAC, 3.0, 1200L, .995, 10L)
            } finally { from.release(); to.release() }
            affine = estimated
            if (estimated.empty()) return progress(false, "文字几何匹配不稳定，请保持扫描距离")
            val transform = DoubleArray(6).also { estimated.get(0, 0, it) }
            val flags = ByteArray(inliers.rows() * inliers.cols()).also { inliers.get(0, 0, it) }
            val trusted = selected.indices.filter { it < flags.size && flags[it].toInt() != 0 }
            if (trusted.size < MIN_INLIERS || trusted.size.toDouble() / selected.size < .30)
                return progress(false, "匹配点不一致，请对准同一行缓慢扫描")
            val errors = ArrayList<Double>(trusted.size)
            var minX = Double.POSITIVE_INFINITY; var maxX = Double.NEGATIVE_INFINITY
            var minY = Double.POSITIVE_INFINITY; var maxY = Double.NEGATIVE_INFINITY
            for (index in trusted) {
                val a = currentPoints[selected[index].queryIdx].pt
                val b = previousPoints[selected[index].trainIdx].pt
                minX = min(minX, a.x); maxX = max(maxX, a.x); minY = min(minY, a.y); maxY = max(maxY, a.y)
                val mapped = point(transform, a.x, a.y)
                errors.add(hypot(mapped.x - b.x, mapped.y - b.y))
            }
            errors.sort()
            if (maxX - minX < width * .20 || maxY - minY < height * .10 || errors[errors.size / 2] > 2.0)
                return progress(false, "有效文字区域太小或变形过大，请保持笔头贴纸")
            val scale = hypot(transform[0], transform[3])
            val angle = Math.toDegrees(atan2(transform[3], transform[0]))
            val nextWorld = compose(world, transform)
            val cumulativeScale = hypot(nextWorld[0], nextWorld[3])
            if (scale !in .75..1.34 || abs(angle) > 8 || cumulativeScale !in .5..2.0)
                return progress(false, "扫描距离或角度变化过大，请松开后重新对齐")
            val currentCenter = point(nextWorld, width / 2.0, height / 2.0)
            val oldCenter = point(world, width / 2.0, height / 2.0)
            if (hypot(currentCenter.x - oldCenter.x, currentCenter.y - oldCenter.y) < 1.0 &&
                abs(scale - 1) < .003 && abs(angle) < .15) {
                // Track stationary camera noise without inventing panorama extension.
                previous.close(); reference = prepared.takeFeatures()
                world = nextWorld
                return progress(false, "位置未明显变化，继续沿文字滑动", FrameAlignment.STATIONARY)
            }
            val message = append(image, nextWorld, currentCenter.x >= oldCenter.x)
            if (message != null) return progress(false, message, FrameAlignment.CAPACITY_LIMIT)
            previous.close(); reference = prepared.takeFeatures()
            world = nextWorld; frames++
            return progress(true, "已拼接 $frames 帧 · ${panorama.cols()} 像素 · 特征内点 ${trusted.size}")
        } finally { affine?.release(); inliers.release() }
    }

    private fun initializeFrame(prepared: PreparedFrame): Progress {
        check(reference == null && panorama.empty()) { "A first frame needs empty local geometry" }
        val nextCoverage = sourceMask.clone()
        panorama.release(); coverage.release()
        panorama = prepared.takeImage()
        coverage = nextCoverage
        reference = prepared.takeFeatures()
        frames = 1
        return progress(true, "已取得起始帧，沿文字滑动")
    }

    override fun restartRejectedFrame(): FrameRestart {
        check(!closed) { "Stitcher is closed" }
        val prepared = checkNotNull(rejected) { "No unmatched frame is available for a segment restart" }
        rejected = null
        try {
            check(reference != null) { "A rejected-frame restart needs an existing segment" }
            val previous = checkNotNull(snapshot()) { "The previous segment lost its observed image" }
            val unregistered = if (prepared.features.descriptors.rows() < MIN_INLIERS) {
                val pixels = ByteArray(width * height).also { prepared.image.get(0, 0, it) }
                GrayImage(width, height, pixels)
            } else null
            reference?.close(); reference = null
            panorama.release(); coverage.release()
            world = identity(); originX = 0; originY = 0; frames = 0; finished = null
            val initial = if (unregistered == null) initializeFrame(prepared)
                else progress(false, "未看到足够清晰文字，已保留本帧")
            reusedRejectedCount++
            return FrameRestart(previous, initial, unregistered)
        } finally {
            // A successful registration moved image/features; low-feature and
            // exceptional paths still release every untransferred allocation.
            prepared.close()
        }
    }

    private fun discardRejectedFrame() {
        rejected?.close()
        rejected = null
    }

    /** Use the same Hamming KNN kernel as BFMatcher, reading both neighbors in two JNI calls. */
    private fun selectMatches(query: Mat, train: Mat): List<DMatch> {
        // Both descriptor sets already passed MIN_INLIERS, so every row has two neighbors.
        Core.batchDistance(query, train, matchDistances, CvType.CV_32S, matchTrainIndices,
            Core.NORM_HAMMING, 2)
        val queryCount = query.rows()
        val distances = IntArray(queryCount * 2)
        val indices = IntArray(queryCount * 2)
        matchDistances.get(0, 0, distances)
        matchTrainIndices.get(0, 0, indices)
        val ratios = ArrayList<DMatch>()
        for (queryIndex in 0 until queryCount) {
            val offset = queryIndex * 2
            val bestDistance = distances[offset].toFloat()
            if (bestDistance < distances[offset + 1] * .72f) {
                ratios.add(DMatch(queryIndex, indices[offset], 0, bestDistance))
            }
        }
        ratios.sortBy { it.distance }
        val trainIndices = HashSet<Int>()
        return ratios.filter { trainIndices.add(it.trainIdx) }
    }

    /** Return null for success, otherwise an explicit geometric boundary message. */
    private fun append(image: Mat, transform: DoubleArray, rightward: Boolean): String? {
        val corners = listOf(point(transform, 0.0, 0.0), point(transform, width.toDouble(), 0.0),
            point(transform, 0.0, height.toDouble()), point(transform, width.toDouble(), height.toDouble()))
        val left = min(originX, floor(corners.minOf { it.x }).toInt())
        val top = min(originY, floor(corners.minOf { it.y }).toInt())
        val right = max(originX + panorama.cols(), ceil(corners.maxOf { it.x }).toInt())
        val bottom = max(originY + panorama.rows(), ceil(corners.maxOf { it.y }).toInt())
        val columns = right - left; val rows = bottom - top
        if (columns > maxWidth || rows > maxHeight) return "已到扫描画布边界，请松开并分行扫描"
        val next = Mat.zeros(rows, columns, CvType.CV_8UC1)
        val mask = Mat.zeros(rows, columns, CvType.CV_8UC1)
        val warped = Mat(); val incoming = Mat(); val missing = Mat(); val fill = Mat(); val overlap = Mat()
        val matrix = Mat(2, 3, CvType.CV_64FC1)
        var retained = false
        try {
            val region = Rect(originX - left, originY - top, panorama.cols(), panorama.rows())
            val imageTarget = next.submat(region); val maskTarget = mask.submat(region)
            try { panorama.copyTo(imageTarget); coverage.copyTo(maskTarget) } finally { imageTarget.release(); maskTarget.release() }
            val local = transform.copyOf().apply { this[2] -= left; this[5] -= top }
            matrix.put(0, 0, *local)
            Imgproc.warpAffine(image, warped, matrix, Size(columns.toDouble(), rows.toDouble()), Imgproc.INTER_LINEAR, Core.BORDER_CONSTANT, Scalar(0.0))
            Imgproc.warpAffine(sourceMask, incoming, matrix, Size(columns.toDouble(), rows.toDouble()), Imgproc.INTER_NEAREST, Core.BORDER_CONSTANT, Scalar(0.0))
            Core.bitwise_not(mask, missing); Core.bitwise_and(incoming, missing, fill)
            Core.bitwise_and(incoming, mask, overlap)
            val newPixels = Core.countNonZero(fill)
            // A single seam avoids progressively blurring or repeatedly overwriting all overlap.
            if (newPixels > height) addSeam(next, warped, incoming, overlap, fill, rightward)
            warped.copyTo(next, fill); Core.bitwise_or(mask, incoming, mask)
            panorama.release(); coverage.release()
            panorama = next; coverage = mask; originX = left; originY = top; retained = true
            return null
        } finally {
            if (!retained) { next.release(); mask.release() }
            warped.release(); incoming.release(); missing.release(); fill.release(); overlap.release(); matrix.release()
        }
    }

    private fun addSeam(prior: Mat, incoming: Mat, incomingMask: Mat, overlap: Mat, fill: Mat, rightward: Boolean) {
        val columns = overlap.cols(); val rows = overlap.rows()
        val valid = ByteArray(columns * rows).also { overlap.get(0, 0, it) }
        val first = (0 until columns).firstOrNull { column -> (0 until rows step 4).any { valid[it * columns + column].toInt() != 0 } } ?: return
        val last = (columns - 1 downTo 0).firstOrNull { column -> (0 until rows step 4).any { valid[it * columns + column].toInt() != 0 } } ?: return
        if (last - first < 40) return
        val a = ByteArray(columns * rows).also { prior.get(0, 0, it) }
        val b = ByteArray(columns * rows).also { incoming.get(0, 0, it) }
        val from = first + (last - first) / 5; val until = last - (last - first) / 5
        var seam = (first + last) / 2; var best = Double.POSITIVE_INFINITY
        for (column in from until until step 3) {
            var difference = 0L; var count = 0
            for (row in 0 until rows step 3) {
                val index = row * columns + column
                if (valid[index].toInt() != 0) { difference += abs((a[index].toInt() and 255) - (b[index].toInt() and 255)); count++ }
            }
            if (count < height / 12) continue
            val cost = difference.toDouble() / count
            if (cost < best) { best = cost; seam = column }
        }
        val region = if (rightward) Rect(seam, 0, columns - seam, rows) else Rect(0, 0, seam, rows)
        val source = incomingMask.submat(region); val target = fill.submat(region)
        try { Core.bitwise_or(target, source, target) } finally { source.release(); target.release() }
    }

    override fun snapshot(): GrayImage? {
        finished?.let { return it }
        if (closed || coverage.empty()) return null
        var completed = false
        try {
            val columns = coverage.cols(); val rows = coverage.rows()
            val pixels = ByteArray(columns * rows).also { panorama.get(0, 0, it) }
            val mask = ByteArray(pixels.size).also { coverage.get(0, 0, it) }
            val image = ScanCanvas.render(columns, rows, pixels, mask)
            completed = true
            return image
        } finally { if (!completed) discardRejectedFrame() }
    }

    override fun finish(): GrayImage? {
        try { finished = snapshot(); return finished } finally { close() }
    }
    override fun close() {
        if (closed) return
        closed = true
        discardRejectedFrame()
        reference?.close(); reference = null
        panorama.release(); coverage.release(); featureMask.release(); sourceMask.release()
        detector.clear(); matchDistances.release(); matchTrainIndices.release()
    }
    private fun progress(accepted: Boolean, message: String,
        alignment: FrameAlignment = if (accepted) FrameAlignment.MATCHED else FrameAlignment.UNMATCHED) =
        Progress(accepted, frames, if (panorama.empty()) 0 else panorama.cols(), message, alignment)

    companion object {
        private const val MIN_INLIERS = 12
        private fun identity() = doubleArrayOf(1.0, 0.0, 0.0, 0.0, 1.0, 0.0)
        private fun point(m: DoubleArray, x: Double, y: Double) = Point(m[0] * x + m[1] * y + m[2], m[3] * x + m[4] * y + m[5])
        private fun compose(a: DoubleArray, b: DoubleArray) = doubleArrayOf(
            a[0] * b[0] + a[1] * b[3], a[0] * b[1] + a[1] * b[4], a[0] * b[2] + a[1] * b[5] + a[2],
            a[3] * b[0] + a[4] * b[3], a[3] * b[1] + a[4] * b[4], a[3] * b[2] + a[4] * b[5] + a[5])
    }
}
