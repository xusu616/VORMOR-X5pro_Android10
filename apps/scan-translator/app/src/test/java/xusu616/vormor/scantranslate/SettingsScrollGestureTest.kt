package xusu616.vormor.scantranslate

import org.junit.Assert.assertEquals
import org.junit.Test

class SettingsScrollGestureTest {
    @Test fun shrinkingHeaderCannotReverseASlowUpwardDrag() {
        val gesture = SettingsScrollGesture()
        gesture.start(rawY = 204f, localY = 104f)
        assertEquals(4f, gesture.movement(200f), 0f)
        // The viewport moved up 16px; actual event.y is now 112 instead of 96.
        assertEquals(96f, gesture.stableLocalY(196f), 0f)
        assertEquals(4f, gesture.movement(196f), 0f)
    }

    @Test fun expandingHeaderCannotReverseADownwardDrag() {
        val gesture = SettingsScrollGesture()
        gesture.start(rawY = 100f, localY = 80f)
        assertEquals(-4f, gesture.movement(104f), 0f)
        assertEquals(88f, gesture.stableLocalY(108f), 0f)
        assertEquals(-4f, gesture.movement(108f), 0f)
    }
}
