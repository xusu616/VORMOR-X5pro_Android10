package xusu616.vormor.scantranslate

/** The header follows explicit scroll direction, independent of changing viewport height. */
internal class SettingsHeaderScrollState {
    var visible = true
        private set

    fun onPositionMoved(position: Int, previous: Int): Boolean {
        visible = when {
            position <= 0 -> true
            position < previous -> true
            position > previous -> false
            else -> visible
        }
        return visible
    }
}
