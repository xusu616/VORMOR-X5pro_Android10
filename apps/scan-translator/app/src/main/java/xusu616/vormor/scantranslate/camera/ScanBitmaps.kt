package xusu616.vormor.scantranslate.camera

import android.graphics.Bitmap

internal object ScanBitmaps {
    fun fromGray(width: Int, height: Int, gray: ByteArray): Bitmap {
        require(gray.size == width * height)
        val pixels = IntArray(gray.size) { index ->
            val value = gray[index].toInt() and 255
            -0x1000000 or (value shl 16) or (value shl 8) or value
        }
        return Bitmap.createBitmap(pixels, width, height, Bitmap.Config.ARGB_8888)
    }

    /** Crop away the scan-head housing; rotate the Y plane without JPEG encode/decode. */
    fun scannerGray(nv21: ByteArray, width: Int, height: Int, rotation: Int): Triple<Int, Int, ByteArray> {
        require(nv21.size >= width * height)
        val rotatedWidth = if (rotation % 180 == 0) width else height
        val rotatedHeight = if (rotation % 180 == 0) height else width
        val left = rotatedWidth / 8
        val top = rotatedHeight / 5
        val croppedWidth = rotatedWidth - left * 2
        val croppedHeight = rotatedHeight - top * 2
        val gray = ByteArray(croppedWidth * croppedHeight)
        for (y in 0 until croppedHeight) for (x in 0 until croppedWidth) {
            val rx = x + left
            val ry = y + top
            val sourceIndex = when (rotation) {
                0 -> ry * width + rx
                90 -> (height - 1 - rx) * width + ry
                180 -> (height - 1 - ry) * width + width - 1 - rx
                270 -> rx * width + width - 1 - ry
                else -> error("Unsupported scan rotation")
            }
            gray[y * croppedWidth + x] = nv21[sourceIndex]
        }
        return Triple(croppedWidth, croppedHeight, gray)
    }
}
