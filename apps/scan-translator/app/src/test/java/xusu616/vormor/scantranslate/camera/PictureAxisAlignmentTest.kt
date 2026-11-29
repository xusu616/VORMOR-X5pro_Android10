package xusu616.vormor.scantranslate.camera

import org.junit.Assert.assertEquals
import org.junit.Test

class PictureAxisAlignmentTest {
    @Test fun portraitImageAlignsLongAxisWithoutCropping() {
        assertEquals(90, PictureAxisAlignment.initialDegrees(340, 800))
    }

    @Test fun landscapeAndSquareDoNotRotate() {
        assertEquals(0, PictureAxisAlignment.initialDegrees(800, 340))
        assertEquals(0, PictureAxisAlignment.initialDegrees(800, 800))
    }

    @Test fun alreadyAlignedImageDoesNotRotateAgain() {
        assertEquals(90, PictureAxisAlignment.initialDegrees(534, 2444))
        assertEquals(0, PictureAxisAlignment.initialDegrees(2444, 534))
    }

    @Test(expected = IllegalArgumentException::class)
    fun invalidImageBoundsAreRejected() {
        PictureAxisAlignment.initialDegrees(0, 340)
    }
}
