package xusu616.vormor.scantranslate.camera

import org.opencv.android.OpenCVLoader
import org.opencv.core.Core

/** Loaded once on the scan worker; no dependency on OpenCV Manager or network. */
internal object ScanVisionRuntime {
    @Volatile private var ready = false
    @Synchronized fun initialize() {
        if (ready) return
        check(OpenCVLoader.initLocal()) { "无法加载本机 OpenCV 图像库" }
        Core.setNumThreads(2)
        ready = true
    }
}
