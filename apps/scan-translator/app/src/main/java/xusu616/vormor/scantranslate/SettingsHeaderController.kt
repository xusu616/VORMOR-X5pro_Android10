package xusu616.vormor.scantranslate

import android.animation.ValueAnimator
import android.view.View
import android.view.ViewGroup
import android.view.animation.DecelerateInterpolator

/** Shrinks only the small header, leaving settings fields and bottom slider mounted. */
internal class SettingsHeaderController(
    private val container: ViewGroup,
    private val header: ViewGroup,
    private val expandedHeight: Int
) {
    private val scrollState = SettingsHeaderScrollState()
    private var targetVisible = true
    private var animation: ValueAnimator? = null

    init {
        require(expandedHeight > 0)
        container.addOnAttachStateChangeListener(object : View.OnAttachStateChangeListener {
            override fun onViewAttachedToWindow(view: View) = Unit
            override fun onViewDetachedFromWindow(view: View) {
                animation?.cancel()
                animation = null
            }
        })
    }

    fun onPositionMoved(position: Int, previous: Int) {
        val visible = scrollState.onPositionMoved(position, previous)
        if (visible == targetVisible) return
        targetVisible = visible
        animation?.cancel()
        val targetHeight = if (visible) expandedHeight else 0
        animation = ValueAnimator.ofInt(container.layoutParams.height, targetHeight).apply {
            duration = 180L
            interpolator = DecelerateInterpolator()
            addUpdateListener { animator ->
                val height = animator.animatedValue as Int
                val parameters = container.layoutParams
                parameters.height = height
                container.layoutParams = parameters
                header.translationY = (height - expandedHeight).toFloat()
                header.alpha = height.toFloat() / expandedHeight
            }
            start()
        }
    }
}
