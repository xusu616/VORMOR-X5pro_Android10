package xusu616.vormor.scantranslate

import org.junit.Assert.assertEquals
import org.junit.Test

class SettingsScrollPositionTest {
    @Test fun sliderCanReachBothEndsOfTheSettingsPage() {
        assertEquals(0, SettingsScrollPosition.toScroll(0, 7253))
        assertEquals(7253, SettingsScrollPosition.toScroll(SettingsScrollPosition.STEPS, 7253))
        assertEquals(0, SettingsScrollPosition.toProgress(0, 7253))
        assertEquals(SettingsScrollPosition.STEPS, SettingsScrollPosition.toProgress(7253, 7253))
    }

    @Test fun aShortPageHasNoScrollAndAnOverscrollMapsToTheNearestEnd() {
        assertEquals(0, SettingsScrollPosition.toProgress(0, 0))
        assertEquals(0, SettingsScrollPosition.toScroll(1000, 0))
        assertEquals(0, SettingsScrollPosition.toProgress(-20, 500))
        assertEquals(1000, SettingsScrollPosition.toProgress(700, 500))
    }

    @Test fun positionsRemainStableWhenSyncedBackToTheSlider() {
        for (progress in 0..SettingsScrollPosition.STEPS) {
            val scroll = SettingsScrollPosition.toScroll(progress, 7253)
            assertEquals(progress, SettingsScrollPosition.toProgress(scroll, 7253))
        }
    }

    @Test fun largeContentHeightDoesNotOverflowIntegerMultiplication() {
        assertEquals(Int.MAX_VALUE, SettingsScrollPosition.toScroll(1000, Int.MAX_VALUE))
        assertEquals(500, SettingsScrollPosition.toProgress(Int.MAX_VALUE / 2, Int.MAX_VALUE))
        assertEquals(1_073_741_824, SettingsScrollPosition.toScroll(500, Int.MAX_VALUE))
    }
}
