package xusu616.vormor.scantranslate

/** Maps the native ScrollView position to a horizontal slider without Int overflow. */
internal object SettingsScrollPosition {
    const val STEPS = 1000

    fun toProgress(scrollY: Int, maximumScroll: Int): Int {
        require(maximumScroll >= 0)
        if (maximumScroll == 0) return 0
        // Native overscroll or a shrinking layout may temporarily exceed the new bounds.
        val bounded = scrollY.coerceIn(0, maximumScroll)
        return ((bounded.toLong() * STEPS + maximumScroll / 2) / maximumScroll).toInt()
    }

    fun toScroll(progress: Int, maximumScroll: Int): Int {
        require(progress in 0..STEPS)
        require(maximumScroll >= 0)
        return ((progress.toLong() * maximumScroll + STEPS / 2) / STEPS).toInt()
    }
}
