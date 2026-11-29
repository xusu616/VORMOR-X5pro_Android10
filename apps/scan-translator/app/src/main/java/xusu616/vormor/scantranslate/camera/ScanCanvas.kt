package xusu616.vormor.scantranslate.camera

/** Keeps the complete observed strip. Unobserved warp borders are blank background. */
internal object ScanCanvas {
    fun render(width: Int, height: Int, pixels: ByteArray, coverage: ByteArray): GrayImage {
        require(width > 0 && height > 0)
        require(pixels.size.toLong() == width.toLong() * height && coverage.size == pixels.size)
        val output = ByteArray(pixels.size) { index ->
            if (coverage[index].toInt() == 0) 255.toByte() else pixels[index]
        }
        return GrayImage(width, height, output)
    }
}
