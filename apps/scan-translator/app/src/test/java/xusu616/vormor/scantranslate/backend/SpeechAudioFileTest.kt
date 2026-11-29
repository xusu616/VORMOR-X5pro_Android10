package xusu616.vormor.scantranslate.backend

import java.io.File
import org.junit.Assert.fail
import org.junit.Test

class SpeechAudioFileTest {
    @Test fun jsonErrorBodyIsNeverAudio() {
        withAudio("{\"error\":\"failed\"}".toByteArray()) { file ->
            expectFailure { SpeechAudioFile.validate(file, wav = false) }
            expectFailure { SpeechAudioFile.validate(file, wav = true) }
        }
    }

    @Test fun truncatedDeclaredWavIsRejected() {
        val header = "RIFF".toByteArray() + byteArrayOf(100, 0, 0, 0) + "WAVE".toByteArray()
        withAudio(header) { expectFailure { SpeechAudioFile.validate(it, wav = true) } }
    }

    @Test fun mp3FrameSignatureIsAccepted() {
        withAudio(byteArrayOf(0xff.toByte(), 0xfb.toByte(), 0x90.toByte(), 0, 0, 0)) { SpeechAudioFile.validate(it, wav = false) }
    }

    private fun withAudio(bytes: ByteArray, action: (File) -> Unit) {
        val file = File.createTempFile("speech-test-", ".audio")
        try { file.writeBytes(bytes); action(file) } finally { file.delete() }
    }
    private fun expectFailure(action: () -> Unit) {
        try { action(); fail("Expected BackendException") } catch (_: BackendException) { }
    }
}
