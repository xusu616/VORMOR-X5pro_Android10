package xusu616.vormor.scantranslate

import android.app.Activity
import android.app.AlertDialog
import android.content.pm.ActivityInfo
import android.content.Context
import android.graphics.Color
import android.graphics.drawable.GradientDrawable
import android.view.View
import android.view.Window
import android.view.WindowManager
import android.widget.Button
import android.widget.TextView

object Ui {
    val background = Color.rgb(237, 242, 236)
    val green = Color.rgb(33, 108, 91)
    val ink = Color.rgb(28, 45, 40)
    val muted = Color.rgb(101, 118, 110)
    fun dp(context: Context, value: Int): Int = (value * context.resources.displayMetrics.density).toInt()
    fun card(color: Int = Color.WHITE): GradientDrawable = GradientDrawable().apply {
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
        activity.requestedOrientation = if (xusu616.vormor.scantranslate.config.SettingsStore(activity).load(false).reverseLandscape)
            ActivityInfo.SCREEN_ORIENTATION_REVERSE_LANDSCAPE else ActivityInfo.SCREEN_ORIENTATION_LANDSCAPE
    }
    fun text(context: Context, label: String, size: Float = 16f): TextView = TextView(context).apply {
        text = label; textSize = size; setTextColor(ink)
    }
    fun button(context: Context, label: String, primary: Boolean = false): Button = Button(context).apply {
        text = label; textSize = 15f; isAllCaps = false; setTextColor(if (primary) Color.WHITE else green)
        background = card(if (primary) green else Color.rgb(226, 237, 228))
        minWidth = 0; minimumWidth = 0; minHeight = 0; minimumHeight = 0
        setPadding(Ui.dp(context, 8), 0, Ui.dp(context, 8), 0)
        contentDescription = label
    }
}
