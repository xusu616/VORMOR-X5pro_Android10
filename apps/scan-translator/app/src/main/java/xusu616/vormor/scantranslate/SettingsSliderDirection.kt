package xusu616.vormor.scantranslate

/** Slider intent is independent of the scroll range changing with the header's height. */
internal class SettingsSliderDirection(initialProgress: Int) {
    private var previousProgress = initialProgress

    fun start(progress: Int) {
        previousProgress = progress
    }

    fun progressChanged(progress: Int, fromUser: Boolean): Int? {
        val direction = progress.compareTo(previousProgress)
        previousProgress = progress
        // Keep keyboard/accessibility input based on the latest programmatic position, too.
        return if (fromUser) direction else null
    }
}
