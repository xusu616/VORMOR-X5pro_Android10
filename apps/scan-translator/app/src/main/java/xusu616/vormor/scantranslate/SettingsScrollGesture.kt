package xusu616.vormor.scantranslate

/** A shrinking header moves the viewport, but must not move the user's gesture. */
internal class SettingsScrollGesture {
    private var originY = 0f
    private var previousRawY = 0f

    fun start(rawY: Float, localY: Float) {
        originY = rawY - localY
        previousRawY = rawY
    }

    fun stableLocalY(rawY: Float): Float = rawY - originY

    fun movement(rawY: Float): Float {
        val requestedScroll = previousRawY - rawY
        previousRawY = rawY
        return requestedScroll
    }
}
