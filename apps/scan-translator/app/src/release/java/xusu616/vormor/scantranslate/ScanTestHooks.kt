package xusu616.vormor.scantranslate

import android.content.Context

object ScanTestHooks {
    fun requestOnce() = Unit
    fun recordProcessedFrame(cacheDirectory: java.io.File, owner: Any, index: Int,
                             rawWidth: Int, rawHeight: Int, nv21: ByteArray, rotationDegrees: Int,
                             width: Int, height: Int, pixels: ByteArray) = Unit
    fun interceptCapture(context: Context): Boolean = false
}
