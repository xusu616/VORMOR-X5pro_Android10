package xusu616.vormor.scantranslate

import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class SettingsHeaderScrollStateTest {
    @Test fun downwardMovementHidesTheHeaderAndReverseMovementShowsIt() {
        val state = SettingsHeaderScrollState()
        assertTrue(state.visible)
        assertFalse(state.onPositionMoved(300, 0))
        assertTrue(state.onPositionMoved(280, 300))
    }

    @Test fun unchangedPositionDoesNotReverseTheCurrentState() {
        val state = SettingsHeaderScrollState()
        state.onPositionMoved(300, 0)
        assertFalse(state.onPositionMoved(300, 300))
        state.onPositionMoved(200, 300)
        assertTrue(state.onPositionMoved(200, 200))
    }

    @Test fun sliderCanAlwaysRevealTheHeaderAtTheTop() {
        val state = SettingsHeaderScrollState()
        state.onPositionMoved(7000, 0)
        assertTrue(state.onPositionMoved(0, 7000))
        assertTrue(state.onPositionMoved(0, 0))
        assertTrue(state.onPositionMoved(-10, 0))
    }
}
