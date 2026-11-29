package xusu616.vormor.scantranslate.backend

import java.io.File
import java.nio.ByteBuffer
import java.nio.ByteOrder
import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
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

    @Test fun deepSeekStreamingWavIsFinalizedWithoutChangingSamples() {
        val pcm = byteArrayOf(0, 0, 100, 0, -100, -1)
        withAudio(wave(pcm, riffLength = -1, dataLength = -1)) { file ->
            SpeechAudioFile.prepareForPlayback(file, wav = true)
            val actual = file.readBytes()
            assertEquals(actual.size - 8, littleInt(actual, 4))
            assertEquals(pcm.size, littleInt(actual, 40))
            assertArrayEquals(pcm, actual.copyOfRange(44, actual.size))
            SpeechAudioFile.validate(file, wav = true)
        }
    }

    @Test fun normalPcmWavRemainsByteIdentical() {
        val original = wave(byteArrayOf(0, 0, 10, 0))
        withAudio(original) { file ->
            SpeechAudioFile.prepareForPlayback(file, wav = true)
            assertArrayEquals(original, file.readBytes())
        }
    }

    @Test fun knownRiffWithStreamingDataIsFinalized() {
        val pcm = byteArrayOf(0, 0, 10, 0)
        withAudio(wave(pcm, dataLength = -1)) { file ->
            SpeechAudioFile.prepareForPlayback(file, wav = true)
            assertEquals(pcm.size, littleInt(file.readBytes(), 40))
        }
    }

    @Test fun incompletePcmFrameIsRejectedBeforeChangingTheHeader() {
        val original = wave(byteArrayOf(0, 0, 10), riffLength = -1, dataLength = -1)
        withAudio(original) { file ->
            expectFailure { SpeechAudioFile.prepareForPlayback(file, wav = true) }
            assertArrayEquals(original, file.readBytes())
        }
    }

    @Test fun missingAudioOrUnsupportedEncodingIsRejected() {
        withAudio(wave(byteArrayOf())) { expectFailure { SpeechAudioFile.prepareForPlayback(it, wav = true) } }
        val encoded = wave(byteArrayOf(0, 0)).apply { this[20] = 3 }
        withAudio(encoded) { expectFailure { SpeechAudioFile.prepareForPlayback(it, wav = true) } }
    }

    @Test fun invalidDataLengthAndFrameMetadataAreRejected() {
        withAudio(wave(byteArrayOf(0, 0), dataLength = 4)) { expectFailure { SpeechAudioFile.prepareForPlayback(it, wav = true) } }
        val mismatch = wave(byteArrayOf(0, 0)).apply { this[32] = 4 }
        withAudio(mismatch) { expectFailure { SpeechAudioFile.prepareForPlayback(it, wav = true) } }
    }

    private fun wave(pcm: ByteArray, riffLength: Int = 36 + pcm.size, dataLength: Int = pcm.size): ByteArray =
        ByteBuffer.allocate(44 + pcm.size).order(ByteOrder.LITTLE_ENDIAN).apply {
            put("RIFF".toByteArray()); putInt(riffLength); put("WAVEfmt ".toByteArray()); putInt(16)
            putShort(1); putShort(1); putInt(24000); putInt(48000); putShort(2); putShort(16)
            put("data".toByteArray()); putInt(dataLength); put(pcm)
        }.array()

    private fun littleInt(bytes: ByteArray, offset: Int): Int =
        ByteBuffer.wrap(bytes, offset, 4).order(ByteOrder.LITTLE_ENDIAN).int

    private fun withAudio(bytes: ByteArray, action: (File) -> Unit) {
        val file = File.createTempFile("speech-test-", ".audio")
        try { file.writeBytes(bytes); action(file) } finally { file.delete() }
    }
    private fun expectFailure(action: () -> Unit) {
        try { action(); fail("Expected BackendException") } catch (_: BackendException) { }
    }
}
