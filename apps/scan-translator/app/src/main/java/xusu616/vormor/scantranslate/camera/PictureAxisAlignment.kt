package xusu616.vormor.scantranslate.camera

/** Initial landscape workspace alignment; never called by resize or crop dragging. */
internal object PictureAxisAlignment {
    fun initialDegrees(width: Int, height: Int): Int {
        require(width > 0 && height > 0)
        return if (height > width) 90 else 0
    }
}
