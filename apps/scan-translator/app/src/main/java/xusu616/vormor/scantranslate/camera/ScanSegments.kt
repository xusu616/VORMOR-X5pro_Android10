package xusu616.vormor.scantranslate.camera

/** A hardware scan can exceed the bounded image memory budget; it must stop visibly. */
internal class ScanCapacityException : RuntimeException("本次扫描图像过大，请缩短扫描行后重试")

/** Disconnected views stay in capture order, without inventing their horizontal positions. */
internal class ScanSegments(private val maximumPixels: Long) {
    private val images = mutableListOf<GrayImage>()
    private var imageHeights = 0L
    private var widestImage = 0
    val count: Int get() = images.size

    init { require(maximumPixels > 0) }

    fun add(image: GrayImage) {
        validateImage(image)
        checkCapacity(image.width, image.height)
        images.add(image)
        imageHeights += image.height.toLong()
        widestImage = maxOf(widestImage, image.width)
    }

    fun checkCapacity(extraWidth: Int = 0, extraHeight: Int = 0) {
        dimensions(extraWidth, extraHeight)
    }

    fun maximumWidth(extra: Int) = maxOf(extra, widestImage)

    fun render(extra: GrayImage? = null): GrayImage? {
        extra?.let(::validateImage)
        val (width, height) = dimensions(extra?.width ?: 0, extra?.height ?: 0)
        val parts = if (extra == null) images.toList() else images + extra
        if (parts.isEmpty()) return null
        val pixels = ByteArray(width * height) { 255.toByte() }
        var top = 0
        for (image in parts) {
            for (row in 0 until image.height) {
                image.pixels.copyInto(pixels, (top + row) * width, row * image.width, (row + 1) * image.width)
            }
            top += image.height
            if (top < height) top += GAP
        }
        return GrayImage(width, height, pixels, parts.size)
    }

    fun clear() {
        images.clear()
        imageHeights = 0
        widestImage = 0
    }

    private fun dimensions(extraWidth: Int, extraHeight: Int): Pair<Int, Int> {
        require(extraWidth >= 0 && extraHeight >= 0)
        require((extraWidth == 0) == (extraHeight == 0)) { "A segment needs both image dimensions" }
        val width = maximumWidth(extraWidth)
        val count = images.size.toLong() + if (extraWidth > 0) 1L else 0L
        if (count == 0L) return 0 to 0
        val height = imageHeights + extraHeight.toLong() + (count - 1) * GAP.toLong()
        // Compare by division before multiplying: even a caller's very large
        // dimensions must not wrap Long or produce an overflowing ByteArray size.
        if (height > Int.MAX_VALUE || height > maximumPixels / width ||
            height > Int.MAX_VALUE.toLong() / width) throw ScanCapacityException()
        return width to height.toInt()
    }

    private fun validateImage(image: GrayImage) {
        require(image.width > 0 && image.height > 0)
        require(image.pixels.size.toLong() == image.width.toLong() * image.height)
        require(image.segments == 1) { "Each stored image must be one connected segment" }
    }

    companion object { private const val GAP = 16 }
}
