package xusu616.vormor.scantranslate.camera

import kotlin.math.abs
import kotlin.math.max
import kotlin.math.min
import kotlin.math.sqrt

data class GrayImage(val width: Int, val height: Int, val pixels: ByteArray, val segments: Int = 1)
data class Progress(val accepted: Boolean, val frames: Int, val width: Int, val message: String,
    val alignment: FrameAlignment = if (accepted) FrameAlignment.MATCHED else FrameAlignment.UNMATCHED)

/**
 * Single-worker horizontal strip stitcher. Input must already be upright and cropped
 * to the paper: it does not correct perspective, rotation, or curved scan paths.
 * A rejected frame never changes the reference or mosaic. Once established, the
 * scan direction is fixed; reverse motion is rejected until the user moves forward.
 */
class ScanStitcher(private val width: Int, private val height: Int, private val maxWidth: Int = 8192) {
    private var reference: Frame? = null
    private var referenceX = 0
    private var referenceY = 0
    private var left = 0
    private var right = width
    private var top = 0
    private var bottom = height
    private var capacity = width
    private var mosaic = ByteArray(checkedArea(width, height))
    private var frames = 0
    private var direction = 0
    private var finished = false

    init {
        require(maxWidth >= width) { "Maximum mosaic width must include the initial frame" }
        checkedArea(maxWidth, height)
    }

    fun offer(gray: ByteArray): Progress {
        require(gray.size == width * height) { "Expected exactly width × height grayscale pixels" }
        if (finished) return progress(false, "扫描已结束，请开始新的扫描")
        val previous = reference
        if (previous == null) {
            val initial = Frame(gray.copyOf(), width, height)
            if (!initial.hasTexture()) return progress(false, "尚未看到清晰文字，请将笔头贴纸并对准文字")
            reference = initial
            gray.copyInto(mosaic)
            frames = 1
            return progress(true, "已取得起始帧，请沿文字缓慢滑动")
        }
        val current = Frame(gray.copyOf(), width, height)
        val match = match(previous, current) ?: return progress(false, "画面纹理不足、重叠不足或匹配不明确，请放慢滑动")
        val minimumMove = max(2, width / 160)
        if (abs(match.dx) < minimumMove) return progress(false, "位置未明显变化，继续沿文字滑动")
        val movement = if (match.dx > 0) 1 else -1
        if (direction != 0 && movement != direction) return progress(false, "请沿原方向继续；需要反向时请松开后重新扫描")

        val nextX = referenceX + match.dx
        val nextY = referenceY + match.dy
        val nextLeft = min(left, nextX)
        val nextRight = max(right, nextX + width)
        val nextTop = max(top, nextY)
        val nextBottom = min(bottom, nextY + height)
        if (nextBottom - nextTop < max(8, height / 2)) {
            return progress(false, "上下偏移过大，请对齐文字后重新扫描")
        }
        if (nextRight - nextLeft > maxWidth) return progress(false, "已到扫描长度上限，请松开扫描键")
        if (nextLeft == left && nextRight == right) return progress(false, "没有新的文字区域，请沿原方向继续")

        // Choose a low-disagreement seam within the trusted overlap, not at its edge.
        val seam = findSeam(current.pixels, nextX, nextY, nextTop, nextBottom)
        val oldWidth = right - left
        val addedLeft = left - nextLeft
        ensureCapacity(nextRight - nextLeft, oldWidth)
        if (addedLeft > 0) {
            for (y in 0 until height) {
                System.arraycopy(mosaic, y * capacity, mosaic, y * capacity + addedLeft, oldWidth)
            }
        }
        val copyLeft = if (movement > 0) seam else nextX
        val copyRight = if (movement > 0) nextX + width else seam
        for (y in nextTop until nextBottom) {
            val source = (y - nextY) * width + copyLeft - nextX
            val target = y * capacity + copyLeft - nextLeft
            System.arraycopy(current.pixels, source, mosaic, target, copyRight - copyLeft)
        }
        reference = current
        referenceX = nextX
        referenceY = nextY
        left = nextLeft
        right = nextRight
        top = nextTop
        bottom = nextBottom
        direction = movement
        frames++
        return progress(true, "已拼接 $frames 帧 · ${right - left} 像素")
    }

    fun snapshot(): GrayImage? {
        if (reference == null) return null
        val resultWidth = right - left
        val resultHeight = bottom - top
        val pixels = ByteArray(resultWidth * resultHeight)
        for (y in top until bottom) {
            System.arraycopy(mosaic, y * capacity, pixels, (y - top) * resultWidth, resultWidth)
        }
        return GrayImage(resultWidth, resultHeight, pixels)
    }

    fun finish(): GrayImage? {
        finished = true
        return snapshot()
    }

    private fun progress(accepted: Boolean, message: String) = Progress(accepted, frames, if (frames == 0) 0 else right - left, message)

    private fun ensureCapacity(required: Int, oldWidth: Int) {
        if (required <= capacity) return
        val nextCapacity = min(maxWidth, max(required, capacity * 2))
        val expanded = ByteArray(nextCapacity * height)
        for (y in 0 until height) {
            System.arraycopy(mosaic, y * capacity, expanded, y * nextCapacity, oldWidth)
        }
        mosaic = expanded
        capacity = nextCapacity
    }

    private fun findSeam(incoming: ByteArray, x: Int, y: Int, commonTop: Int, commonBottom: Int): Int {
        val overlapLeft = max(left, x)
        val overlapRight = min(right, x + width)
        val overlapWidth = overlapRight - overlapLeft
        val from = overlapLeft + overlapWidth / 4
        val until = overlapRight - overlapWidth / 4
        val middle = (overlapLeft + overlapRight) / 2
        val rowStep = max(1, height / 32)
        var offset = 0L
        var samples = 0
        for (row in commonTop until commonBottom step rowStep) {
            for (column in from until until step max(1, width / 80)) {
                offset += pixel(mosaic, row * capacity + column - left) - pixel(incoming, (row - y) * width + column - x)
                samples++
            }
        }
        val brightnessDifference = offset.toDouble() / samples
        var best = middle
        var bestCost = Double.POSITIVE_INFINITY
        for (column in from until until step max(1, width / 120)) {
            var cost = 0.0
            for (row in commonTop until commonBottom step rowStep) {
                val difference = pixel(mosaic, row * capacity + column - left) -
                    pixel(incoming, (row - y) * width + column - x) - brightnessDifference
                cost += abs(difference)
            }
            // Equal seams prefer the middle, keeping ample overlap on both sides.
            cost += abs(column - middle) * 0.01
            if (cost < bestCost) { bestCost = cost; best = column }
        }
        return best
    }

    private data class Match(val dx: Int, val dy: Int, val score: Double)

    private fun match(previous: Frame, current: Frame): Match? {
        // Search the entire motion range only at a small pyramid level. Keep
        // several separate peaks until full resolution can disambiguate glyphs.
        var scale = 1
        while (width / (scale * 2) >= 56 && height / (scale * 2) >= 24) scale *= 2
        val scorer = GradientScore()
        var prior = previous.reduced(scale)
        var next = current.reduced(scale)
        val candidates = ArrayList<Match>()
        val horizontal = prior.width * 2 / 3
        val vertical = max(1, prior.height / 10)
        // Column gradient projections ignore small vertical hand drift. They rank
        // horizontal candidates cheaply; the full two-dimensional regional check
        // still decides whether any proposed match is accepted.
        val horizontalCandidates = (-horizontal..horizontal).map { dx ->
            Match(dx, 0, projectionScore(prior, next, dx))
        }.sortedByDescending { it.score }.take(16)
        for (candidate in horizontalCandidates) for (dy in -vertical..vertical) {
            val dx = candidate.dx
            val score = scorer.compare(prior, next, dx, dy, precise = false)
            if (score > 0.15) candidates.add(Match(dx, dy, score))
        }
        var peaks = separatePeaks(candidates, max(2, prior.width / 28))
        if (peaks.isEmpty()) return null
        while (scale > 1) {
            scale /= 2
            prior = previous.reduced(scale)
            next = current.reduced(scale)
            candidates.clear()
            val visited = HashSet<Long>()
            for (peak in peaks) {
                for (dy in peak.dy * 2 - 1..peak.dy * 2 + 1) {
                    for (dx in peak.dx * 2 - 1..peak.dx * 2 + 1) {
                        if (abs(dx) > prior.width * 2 / 3 || abs(dy) > max(1, prior.height / 10)) continue
                        val key = (dx.toLong() shl 32) xor (dy.toLong() and 0xffffffffL)
                        if (!visited.add(key)) continue
                        val score = scorer.compare(prior, next, dx, dy, precise = false)
                        if (score > 0.15) candidates.add(Match(dx, dy, score))
                    }
                }
            }
            peaks = separatePeaks(candidates, max(2, prior.width / 28))
            if (peaks.isEmpty()) return null
        }
        // Small inputs have no pyramid refinement; verify their coarse peak using
        // the same final confidence as full-sized frames.
        val verified = peaks.mapNotNull { peak ->
            val score = scorer.compare(prior, next, peak.dx, peak.dy, precise = true)
            if (score >= MIN_CORRELATION) Match(peak.dx, peak.dy, score) else null
        }.sortedByDescending { it.score }
        val best = verified.firstOrNull() ?: return null
        val separatePeak = max(3, width / 24)
        if (verified.any { abs(it.dx - best.dx) >= separatePeak && it.score > best.score - 0.07 }) return null
        return best
    }

    private fun separatePeaks(candidates: List<Match>, distance: Int): List<Match> {
        val selected = ArrayList<Match>(8)
        for (candidate in candidates.sortedByDescending { it.score }) {
            if (selected.none { abs(candidate.dx - it.dx) < distance && abs(candidate.dy - it.dy) < distance }) {
                selected.add(candidate)
                if (selected.size == 8) break
            }
        }
        return selected
    }

    private fun projectionScore(prior: Gradients, next: Gradients, dx: Int): Double {
        val margin = max(2, prior.width / 12)
        val from = max(margin, margin - dx)
        val until = min(next.width - margin, prior.width - margin - dx)
        if (until - from < prior.width / 4) return -1.0
        val count = until - from
        var priorSum = 0.0; var nextSum = 0.0
        var priorSquare = 0.0; var nextSquare = 0.0; var product = 0.0
        val priorColumns = prior.columnEnergy
        val nextColumns = next.columnEnergy
        for (column in from until until) {
            val a = priorColumns[column + dx].toDouble()
            val b = nextColumns[column].toDouble()
            priorSum += a; nextSum += b
            priorSquare += a * a; nextSquare += b * b; product += a * b
        }
        val variance = (priorSquare - priorSum * priorSum / count) * (nextSquare - nextSum * nextSum / count)
        if (variance <= 0.0) return -1.0
        return (product - priorSum * nextSum / count) / sqrt(variance)
    }

    private class Frame(val pixels: ByteArray, val width: Int, val height: Int) {
        private val pyramid = HashMap<Int, Gradients>()
        private val grayPyramid = hashMapOf(1 to pixels)
        fun reduced(scale: Int): Gradients = pyramid.getOrPut(scale) {
            Gradients(grayAt(scale), width / scale, height / scale)
        }
        fun hasTexture(): Boolean {
            // This checks a real camera boundary: a uniformly dark startup frame
            // or blank paper must not permanently own the scan's reference.
            val gradient = reduced(1)
            var energy = 0L
            var textured = 0
            for (index in gradient.x.indices) {
                val x = gradient.x[index].toInt(); val y = gradient.y[index].toInt()
                val sampleEnergy = x * x + y * y
                energy += sampleEnergy
                if (sampleEnergy >= MIN_GRADIENT_ENERGY) textured++
            }
            return energy >= pixels.size * MIN_GRADIENT_ENERGY && textured >= max(8, pixels.size / 1000)
        }
        private fun grayAt(scale: Int): ByteArray = grayPyramid.getOrPut(scale) {
            val prior = grayAt(scale / 2)
            val priorWidth = width / (scale / 2)
            val columns = width / scale
            val rows = height / scale
            ByteArray(columns * rows).also { reduced ->
                for (row in 0 until rows) for (column in 0 until columns) {
                    val index = row * 2 * priorWidth + column * 2
                    reduced[row * columns + column] = ((pixel(prior, index) + pixel(prior, index + 1) +
                        pixel(prior, index + priorWidth) + pixel(prior, index + priorWidth + 1)) / 4).toByte()
                }
            }
        }
    }

    private class Gradients(pixels: ByteArray, val width: Int, val height: Int) {
        val x = ShortArray(pixels.size)
        val y = ShortArray(pixels.size)
        val columnEnergy = IntArray(width)
        init {
            for (row in 1 until height - 1) for (column in 1 until width - 1) {
                val index = row * width + column
                x[index] = (pixel(pixels, index + 1) - pixel(pixels, index - 1)).toShort()
                y[index] = (pixel(pixels, index + width) - pixel(pixels, index - width)).toShort()
                columnEnergy[column] += abs(x[index].toInt()) + abs(y[index].toInt())
            }
        }
    }

    /** Equal-weight regional gradients; integer accumulators stay bounded by the sample grid. */
    private class GradientScore {
        private val sampleColumns = IntArray(7)
        private val priorRows = IntArray(32)
        private val nextRows = IntArray(32)
        fun compare(prior: Gradients, next: Gradients, dx: Int, dy: Int, precise: Boolean): Double {
            val marginX = max(2, prior.width / 12)
            val marginY = max(2, prior.height / 10)
            val x0 = max(marginX, marginX - dx)
            val x1 = min(next.width - marginX, prior.width - marginX - dx)
            val y0 = max(marginY, marginY - dy)
            val y1 = min(next.height - marginY, prior.height - marginY - dy)
            if (x1 - x0 < prior.width / 4 || y1 - y0 < prior.height / 2) return -1.0
            var textured = 0
            var reliable = 0
            var columns = 0
            var total = 0.0
            val samples = if (precise) 7 else 4
            val priorX = prior.x
            val priorY = prior.y
            val nextX = next.x
            val nextY = next.y
            for (band in 0 until 2) for (column in 0 until 3) {
                val left = x0 + (x1 - x0) * column / 3
                val right = x0 + (x1 - x0) * (column + 1) / 3
                val top = y0 + (y1 - y0) * band / 2
                val bottom = y0 + (y1 - y0) * (band + 1) / 2
                val countX = min(samples, right - left)
                // Thin printed lines can occupy only a few rows. Cover all coarse
                // rows and a dense vertical grid during verification instead of
                // sampling four blank rows above/below the actual glyphs.
                val countY = min(if (precise) 32 else 16, bottom - top)
                for (sx in 0 until countX) {
                    sampleColumns[sx] = left + (2 * sx + 1) * (right - left) / (2 * countX)
                }
                for (sy in 0 until countY) {
                    val row = top + (2 * sy + 1) * (bottom - top) / (2 * countY)
                    priorRows[sy] = (row + dy) * prior.width + dx
                    nextRows[sy] = row * next.width
                }
                var dot = 0
                var priorEnergy = 0
                var nextEnergy = 0
                for (sy in 0 until countY) {
                    val priorRow = priorRows[sy]
                    val nextRow = nextRows[sy]
                    for (sx in 0 until countX) {
                        val x = sampleColumns[sx]
                        val ai = priorRow + x
                        val bi = nextRow + x
                        val ax = priorX[ai].toInt(); val ay = priorY[ai].toInt()
                        val bx = nextX[bi].toInt(); val by = nextY[bi].toInt()
                        dot += ax * bx + ay * by
                        priorEnergy += ax * ax + ay * ay
                        nextEnergy += bx * bx + by * by
                    }
                }
                val count = countX * countY
                if (count < 4 || priorEnergy < count * MIN_GRADIENT_ENERGY || nextEnergy < count * MIN_GRADIENT_ENERGY) continue
                val correlation = dot / sqrt(priorEnergy.toDouble() * nextEnergy)
                total += correlation
                textured++
                if (correlation >= 0.55) { reliable++; columns = columns or (1 shl column) }
            }
            if (textured < 2) return -1.0
            if (precise && (reliable < 2 || Integer.bitCount(columns) < 2)) return -1.0
            return total / textured
        }
    }

    companion object {
        private const val MIN_CORRELATION = 0.70
        private const val MIN_GRADIENT_ENERGY = 36.0
        private fun pixel(data: ByteArray, index: Int): Int = data[index].toInt() and 255
        private fun checkedArea(width: Int, height: Int): Int {
            require(width > 0 && height > 0 && width.toLong() * height <= Int.MAX_VALUE) { "Invalid grayscale dimensions" }
            return width * height
        }
    }
}
