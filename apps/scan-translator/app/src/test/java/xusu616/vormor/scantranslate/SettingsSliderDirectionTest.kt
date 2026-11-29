package xusu616.vormor.scantranslate

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class SettingsSliderDirectionTest {
    @Test fun forwardDraggingStaysForwardWhenHeaderAnimationReducesTheScrollRange() {
        val direction = SettingsSliderDirection(500)
        direction.start(500)
        val oldPosition = SettingsScrollPosition.toScroll(500, 3000)
        val newPosition = SettingsScrollPosition.toScroll(501, 2980)
        assertTrue(newPosition < oldPosition)

        val requestedDirection = direction.progressChanged(501, true)!!
        assertEquals(1, requestedDirection)
        val header = SettingsHeaderScrollState()
        header.onPositionMoved(oldPosition, 0)
        assertFalse(header.onPositionMoved(newPosition, newPosition - requestedDirection))
    }

    @Test fun reverseDraggingShowsTheHeaderEvenWhenTheScrollTargetMovesForward() {
        val direction = SettingsSliderDirection(501)
        val oldPosition = SettingsScrollPosition.toScroll(501, 2980)
        val newPosition = SettingsScrollPosition.toScroll(500, 3000)
        assertTrue(newPosition > oldPosition)

        val requestedDirection = direction.progressChanged(500, true)!!
        assertEquals(-1, requestedDirection)
        val header = SettingsHeaderScrollState()
        header.onPositionMoved(oldPosition, 0)
        assertTrue(header.onPositionMoved(newPosition, newPosition - requestedDirection))
    }

    @Test fun programmaticSyncDoesNotIssueDirectionAndUpdatesKeyboardInputBaseline() {
        val direction = SettingsSliderDirection(0)
        assertNull(direction.progressChanged(700, false))
        assertEquals(-1, direction.progressChanged(699, true))
        assertNull(direction.progressChanged(800, false))
        assertEquals(1, direction.progressChanged(801, true))
    }

    @Test fun startingANewDragUsesTheVisibleThumbPosition() {
        val direction = SettingsSliderDirection(200)
        direction.start(600)
        assertEquals(-1, direction.progressChanged(599, true))
        assertEquals(0, direction.progressChanged(599, true))
    }
}
