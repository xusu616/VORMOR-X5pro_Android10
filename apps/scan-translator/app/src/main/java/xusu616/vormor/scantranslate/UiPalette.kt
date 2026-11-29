package xusu616.vormor.scantranslate

/** Stable semantic colors used when recoloring existing views without recreating their owners. */
internal data class UiPalette(
    val background: Int,
    val surface: Int,
    val secondary: Int,
    val primary: Int,
    val accent: Int,
    val ink: Int,
    val muted: Int,
    val divider: Int,
    val errorSurface: Int,
    val cropBackground: Int
) {
    fun mapTextColor(color: Int, target: UiPalette): Int = when (color) {
        accent -> target.accent
        ink -> target.ink
        muted -> target.muted
        else -> color
    }

    fun mapColor(color: Int, target: UiPalette): Int = when (color) {
        background -> target.background
        surface -> target.surface
        secondary -> target.secondary
        primary -> target.primary
        accent -> target.accent
        ink -> target.ink
        muted -> target.muted
        divider -> target.divider
        errorSurface -> target.errorSurface
        cropBackground -> target.cropBackground
        else -> color
    }

    companion object {
        val light = UiPalette(
            0xffedf2ec.toInt(), 0xffffffff.toInt(), 0xffe2ede4.toInt(), 0xff216c5b.toInt(),
            0xff216c5b.toInt(), 0xff1c2d28.toInt(), 0xff65766e.toInt(), 0xffd2e0d5.toInt(),
            0xfffde5e5.toInt(), 0xffe6ebe7.toInt()
        )
        val dark = UiPalette(
            0xff101916.toInt(), 0xff1b2822.toInt(), 0xff293d33.toInt(), 0xff216c5b.toInt(),
            0xff99dec2.toInt(), 0xffe7f1eb.toInt(), 0xffafc3b6.toInt(), 0xff415a4a.toInt(),
            0xff572d32.toInt(), 0xff15201b.toInt()
        )
    }
}
