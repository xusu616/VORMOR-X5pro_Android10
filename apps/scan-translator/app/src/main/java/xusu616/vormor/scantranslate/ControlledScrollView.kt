package xusu616.vormor.scantranslate

import android.content.Context
import androidx.core.widget.NestedScrollView

/** Manual controls finish the old scroller before taking ownership of the view position. */
internal class ControlledScrollView(context: Context) : NestedScrollView(context) {
    fun stopMotion() {
        // Core 1.13.1 either aborts its current animation or replaces it with this
        // zero-duration, zero-displacement scroll. Consume it synchronously so
        // an already queued computeScroll cannot restore the previous position.
        smoothScrollBy(0, 0, 0)
        super.computeScroll()
    }

    fun scrollToPosition(y: Int) {
        stopMotion()
        super.scrollTo(0, y)
    }
}
