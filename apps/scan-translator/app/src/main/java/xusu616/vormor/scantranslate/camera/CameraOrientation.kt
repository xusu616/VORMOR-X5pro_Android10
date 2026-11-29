package xusu616.vormor.scantranslate.camera

/** Camera1 reports camera1 as a selfie camera, but M19_X6 uses it to read paper. */
internal data class CameraOrientation(
    val imageDegrees: Int,
    val previewDegrees: Int,
    val unmirrorPreview: Boolean
) {
    companion object {
        fun forM19X6(cameraId: Int, frontFacing: Boolean, sensorDegrees: Int, displayDegrees: Int): CameraOrientation {
            require(sensorDegrees in listOf(0, 90, 180, 270))
            require(displayDegrees in listOf(0, 90, 180, 270))
            val image = if (frontFacing) (sensorDegrees + displayDegrees) % 360
                else (sensorDegrees - displayDegrees + 360) % 360
            val preview = if (frontFacing) (360 - image) % 360 else image
            // Both the actual NV21 frame and preview were observed upside down on camera1.
            // This profile belongs to this device-specific app, not to arbitrary front cameras.
            val correction = if (cameraId == 1) 180 else 0
            return CameraOrientation((image + correction) % 360, (preview + correction) % 360, frontFacing)
        }
    }
}
