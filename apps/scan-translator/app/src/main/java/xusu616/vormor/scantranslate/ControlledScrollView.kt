package xusu616.vormor.scantranslate

import android.content.Context
import android.view.MotionEvent
import androidx.core.widget.NestedScrollView

/** Manual controls finish the old scroller before taking ownership of the view position. */
internal class ControlledScrollView(context: Context) : NestedScrollView(context) {
    /** Only input and scroller movement report direction; layout clamping does not. */
    var onPositionMoved: (Int, Int) -> Unit = { _, _ -> }
    private val gesture = SettingsScrollGesture()
    private var flingDirection = 0

    fun stopMotion() {
        flingDirection = 0
        // Core 1.13.1 either aborts its current animation or replaces it with this
        // zero-duration, zero-displacement scroll. Consume it synchronously so
        // an already queued computeScroll cannot restore the previous position.
        smoothScrollBy(0, 0, 0)
        super.computeScroll()
    }

    fun scrollToPosition(y: Int, requestedDirection: Int? = null) {
        stopMotion()
        val previous = scrollY
        super.scrollTo(0, y)
        if (requestedDirection == null) onPositionMoved(scrollY, previous)
        else reportDirection(requestedDirection)
    }

    override fun onInterceptTouchEvent(event: MotionEvent): Boolean {
        if (event.actionMasked == MotionEvent.ACTION_DOWN) {
            gesture.start(event.rawY, event.y)
            flingDirection = 0
        }
        return withStableCoordinates(event) { super.onInterceptTouchEvent(it) }
    }

    override fun onTouchEvent(event: MotionEvent): Boolean {
        if (event.actionMasked == MotionEvent.ACTION_DOWN) gesture.start(event.rawY, event.y)
        val previous = scrollY
        val requested = if (event.actionMasked == MotionEvent.ACTION_MOVE) gesture.movement(event.rawY) else 0f
        val handled = withStableCoordinates(event) { super.onTouchEvent(it) }
        if (scrollY != previous && requested != 0f) reportDirection(if (requested > 0) 1 else -1)
        if (event.actionMasked == MotionEvent.ACTION_CANCEL) flingDirection = 0
        return handled
    }

    override fun fling(velocityY: Int) {
        flingDirection = velocityY.compareTo(0)
        super.fling(velocityY)
    }

    override fun onSizeChanged(width: Int, height: Int, oldWidth: Int, oldHeight: Int) {
        // The superclass may scroll a focused EditText after resizing. Its
        // scroller no longer represents a user gesture; it must not steer the header.
        flingDirection = 0
        super.onSizeChanged(width, height, oldWidth, oldHeight)
    }

    override fun computeScroll() {
        val previous = scrollY
        super.computeScroll()
        if (scrollY != previous && flingDirection != 0) reportDirection(flingDirection)
    }

    private fun reportDirection(direction: Int) {
        onPositionMoved(scrollY, scrollY - direction)
    }

    private inline fun <T> withStableCoordinates(event: MotionEvent, action: (MotionEvent) -> T): T {
        val stableEvent = MotionEvent.obtain(event)
        stableEvent.offsetLocation(0f, gesture.stableLocalY(event.rawY) - event.y)
        try { return action(stableEvent) } finally { stableEvent.recycle() }
    }
}
