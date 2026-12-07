package xusu616.vormor.scantranslate

import android.app.Activity
import android.view.Gravity
import android.view.View
import android.view.ViewGroup
import android.widget.LinearLayout
import android.widget.PopupWindow

/** A dropdown whose top overlaps the icon tile, using the public PopupWindow API. */
internal object IconActionsPopup {
    fun show(activity: Activity, anchor: View, actions: List<Pair<String, () -> Unit>>) {
        val d = { value: Int -> Ui.dp(activity, value) }
        val content = LinearLayout(activity).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(d(6), d(6), d(6), d(6))
        }
        val popup = PopupWindow(content, d(160), ViewGroup.LayoutParams.WRAP_CONTENT, true).apply {
            setBackgroundDrawable(Ui.card())
            elevation = d(8).toFloat()
            overlapAnchor = true
            isOutsideTouchable = true
            inputMethodMode = PopupWindow.INPUT_METHOD_NOT_NEEDED
            setOnDismissListener { Ui.immersive(activity) }
        }
        for ((label, action) in actions) {
            val row = Ui.text(activity, label, 16f).apply {
                gravity = Gravity.CENTER_VERTICAL
                setPadding(d(12), 0, d(12), 0)
                isFocusable = true
                val background = android.util.TypedValue()
                activity.theme.resolveAttribute(android.R.attr.selectableItemBackground, background, true)
                setBackgroundResource(background.resourceId)
                setOnClickListener { popup.dismiss(); action() }
            }
            content.addView(row, LinearLayout.LayoutParams(-1, d(44)))
        }
        popup.showAsDropDown(anchor, 0, 0, Gravity.START)
    }
}
