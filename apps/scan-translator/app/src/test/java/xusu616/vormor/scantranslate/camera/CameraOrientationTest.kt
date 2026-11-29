package xusu616.vormor.scantranslate.camera

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class CameraOrientationTest {
    @Test fun scannerCorrectsBothImageAndPreviewAndRemovesSelfieMirror() {
        val result = CameraOrientation.forM19X6(1, true, 270, 270)
        assertEquals(0, result.imageDegrees)
        assertEquals(0, result.previewDegrees)
        assertTrue(result.unmirrorPreview)
    }

    @Test fun otherLandscapeDirectionRotatesImageAndPreviewTogether() {
        val result = CameraOrientation.forM19X6(1, true, 270, 90)
        assertEquals(180, result.imageDegrees)
        assertEquals(180, result.previewDegrees)
        assertTrue(result.unmirrorPreview)
    }

    @Test fun cameraZeroKeepsItsReportedOrientation() {
        val result = CameraOrientation.forM19X6(0, false, 270, 270)
        assertEquals(0, result.imageDegrees)
        assertEquals(0, result.previewDegrees)
        assertFalse(result.unmirrorPreview)
    }
}
