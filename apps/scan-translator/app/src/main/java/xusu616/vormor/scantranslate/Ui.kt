package xusu616.vormor.scantranslate

import android.app.Activity
import android.app.AlertDialog
import android.content.pm.ActivityInfo
import android.content.Context
import android.content.res.ColorStateList
import android.content.res.Configuration
import android.graphics.Color
import android.graphics.drawable.ColorDrawable
import android.graphics.drawable.GradientDrawable
import android.view.View
import android.view.ViewGroup
import android.view.Window
import android.view.WindowManager
import android.widget.Button
import android.widget.CompoundButton
import android.widget.EditText
import android.widget.ProgressBar
import android.widget.TextView
import xusu616.vormor.scantranslate.config.UiThemeModeStore

object Ui {
    private var palette = UiPalette.light
    val background: Int get() = palette.background
    val surface: Int get() = palette.surface
    val secondary: Int get() = palette.secondary
    val primary: Int get() = palette.primary
    val green: Int get() = palette.accent
    val ink: Int get() = palette.ink
    val muted: Int get() = palette.muted
    val divider: Int get() = palette.divider
    val errorSurface: Int get() = palette.errorSurface
    val cropBackground: Int get() = palette.cropBackground
    fun dp(context: Context, value: Int): Int = (value * context.resources.displayMetrics.density).toInt()
    fun card(color: Int = surface): GradientDrawable = GradientDrawable().apply {
        setColor(color); cornerRadius = 16f
    }
    fun immersive(activity: Activity) {
        activity.window.setSoftInputMode(WindowManager.LayoutParams.SOFT_INPUT_ADJUST_RESIZE)
        immersive(activity.window)
    }
    private fun immersive(window: Window) {
        window.addFlags(WindowManager.LayoutParams.FLAG_FULLSCREEN)
        window.decorView.systemUiVisibility = View.SYSTEM_UI_FLAG_FULLSCREEN or
            View.SYSTEM_UI_FLAG_HIDE_NAVIGATION or View.SYSTEM_UI_FLAG_IMMERSIVE_STICKY or
            View.SYSTEM_UI_FLAG_LAYOUT_FULLSCREEN or View.SYSTEM_UI_FLAG_LAYOUT_HIDE_NAVIGATION or
            View.SYSTEM_UI_FLAG_LAYOUT_STABLE
    }
    fun showDialog(builder: AlertDialog.Builder): AlertDialog {
        val dialog = builder.create()
        // AlertDialog owns a Window before show(); configure it before it can take focus.
        val window = requireNotNull(dialog.window) { "AlertDialog must own a window" }
        immersive(window)
        dialog.show()
        return dialog
    }
    fun applyOrientation(activity: Activity) {
        applyTheme(activity)
        activity.requestedOrientation = if (xusu616.vormor.scantranslate.config.SettingsStore(activity).load(false).reverseLandscape)
            ActivityInfo.SCREEN_ORIENTATION_REVERSE_LANDSCAPE else ActivityInfo.SCREEN_ORIENTATION_LANDSCAPE
    }
    /** Refreshes colors in place. No Activity recreation, camera restart, or text replacement. */
    fun applyTheme(activity: Activity) {
        val systemDark = activity.resources.configuration.uiMode and Configuration.UI_MODE_NIGHT_MASK == Configuration.UI_MODE_NIGHT_YES
        val dark = UiThemeModeStore(activity).loadMode().usesDarkPalette(systemDark)
        val next = if (dark) UiPalette.dark else UiPalette.light
        val decor = activity.window.decorView
        val previous = decor.getTag(R.id.ui_palette) as UiPalette?
        palette = next
        activity.setTheme(if (dark) R.style.DarkAppTheme else R.style.AppTheme)
        if (previous != null && previous != next) recolor(decor, previous, next)
        decor.setTag(R.id.ui_palette, next)
        activity.window.statusBarColor = next.background
        activity.window.navigationBarColor = next.background
    }

    private fun recolor(view: View, previous: UiPalette, next: UiPalette) {
        when (val background = view.background) {
            is GradientDrawable -> background.color?.let { color ->
                val mapped = previous.mapColor(color.defaultColor, next)
                if (mapped != color.defaultColor) background.setColor(mapped)
            }
            is ColorDrawable -> {
                val mapped = previous.mapColor(background.color, next)
                if (mapped != background.color) background.color = mapped
            }
        }
        if (view is TextView) {
            val color = view.currentTextColor
            val mapped = previous.mapTextColor(color, next)
            if (mapped != color) view.setTextColor(mapped)
        }
        if (view is EditText) {
            view.setTextColor(next.ink)
            view.setHintTextColor(next.muted)
            view.backgroundTintList = ColorStateList.valueOf(next.accent)
        }
        if (view is CompoundButton) {
            view.setTextColor(next.ink)
            view.buttonTintList = ColorStateList.valueOf(next.accent)
        }
        if (view is android.widget.Spinner) view.backgroundTintList = ColorStateList.valueOf(next.accent)
        if (view is ProgressBar) {
            view.progressTintList = ColorStateList.valueOf(next.accent)
            view.progressBackgroundTintList = ColorStateList.valueOf(next.divider)
            if (view is android.widget.SeekBar) view.thumbTintList = ColorStateList.valueOf(next.accent)
        }
        if (view is ViewGroup) for (index in 0 until view.childCount) recolor(view.getChildAt(index), previous, next)
        view.invalidate()
    }
    fun text(context: Context, label: String, size: Float = 16f): TextView = TextView(context).apply {
        text = label; textSize = size; setTextColor(ink)
    }
    fun button(context: Context, label: String, primary: Boolean = false): Button = Button(context).apply {
        text = label; textSize = 15f; isAllCaps = false; setTextColor(if (primary) Color.WHITE else green)
        background = card(if (primary) Ui.primary else secondary)
        minWidth = 0; minimumWidth = 0; minHeight = 0; minimumHeight = 0
        setPadding(Ui.dp(context, 8), 0, Ui.dp(context, 8), 0)
        contentDescription = label
    }
}
