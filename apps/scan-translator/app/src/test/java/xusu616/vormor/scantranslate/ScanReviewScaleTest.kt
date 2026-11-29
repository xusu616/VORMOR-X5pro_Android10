package xusu616.vormor.scantranslate

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class ScanReviewScaleTest {
    @Test fun tallCaptureFitsWidthAndKeepsItsScrollableHeight() {
        val size = ScanReviewScale.layoutSize(534, 2444, 760, 1.0)
        assertEquals(760, size.width)
        assertEquals(3479, size.height)
        assertTrue(size.height > 340)
    }

    @Test fun zoomChangesBothDimensionsWithoutChangingTheAspectRatio() {
        val fit = ScanReviewScale.layoutSize(633, 2482, 633, 1.0)
        val larger = ScanReviewScale.layoutSize(633, 2482, 633, 2.0)
        assertEquals(fit.width * 2, larger.width)
        assertEquals(fit.height * 2, larger.height)
    }

    @Test fun aWideCaptureAlsoStartsAtViewportWidth() {
        assertEquals(ScanReviewScale.Size(800, 50),
            ScanReviewScale.layoutSize(8192, 512, 800, 1.0))
    }

    @Test fun fractionalZoomStillKeepsEveryImageRowInsideTheView() {
        assertEquals(ScanReviewScale.Size(300, 457),
            ScanReviewScale.layoutSize(633, 963, 600, .5))
    }

    @Test(expected = IllegalArgumentException::class)
    fun anUnrepresentableDisplayWidthIsRejectedBeforeMultiplication() {
        ScanReviewScale.layoutSize(Int.MAX_VALUE, Int.MAX_VALUE, Int.MAX_VALUE, 3.0)
    }
}
