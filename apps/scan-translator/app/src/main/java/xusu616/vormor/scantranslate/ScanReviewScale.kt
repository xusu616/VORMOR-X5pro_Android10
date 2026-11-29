package xusu616.vormor.scantranslate

/** Fit the capture to the viewport width without shrinking a tall scan to its height. */
internal object ScanReviewScale {
    data class Size(val width: Int, val height: Int)

    fun layoutSize(imageWidth: Int, imageHeight: Int, viewportWidth: Int, zoom: Double): Size {
        require(imageWidth > 0 && imageHeight > 0 && viewportWidth > 0)
        require(zoom.isFinite() && zoom > 0)
        val scaledWidth = kotlin.math.round(viewportWidth * zoom).toLong()
        require(scaledWidth in 1..Int.MAX_VALUE.toLong()) {
            "The capture display width exceeds the view size range"
        }
        val scaledHeight = (imageHeight.toLong() * scaledWidth + imageWidth - 1) / imageWidth
        require(scaledHeight in 1..Int.MAX_VALUE.toLong()) {
            "The capture display height exceeds the view size range"
        }
        return Size(scaledWidth.toInt(), scaledHeight.toInt())
    }
}
