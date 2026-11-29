package xusu616.vormor.scantranslate.backend

import java.io.File
import org.junit.Assert.*
import org.junit.Test

class SpeechWaveOutputTest {
    @Test fun chunksBecomeOneWavWithExactLengthsAndPcmSamples() {
        withFile { file ->
            SpeechWaveOutput(file, 24000).use {
                it.append(floatArrayOf(0f, -1f)) { }
                it.append(floatArrayOf(1f)) { }
                it.finish()
            }
            val bytes = file.readBytes()
            assertEquals(50, bytes.size)
            assertEquals(42L, littleEndian(bytes, 4))
            assertEquals(6L, littleEndian(bytes, 40))
            assertEquals(24000L, littleEndian(bytes, 24))
            assertArrayEquals(byteArrayOf(0, 0, 0, 0x80.toByte(), 0xff.toByte(), 0x7f), bytes.copyOfRange(44, 50))
            SpeechAudioFile.validate(file, wav = true)
        }
    }

    @Test fun outputBudgetIsCheckedBeforeWritingTheExtraChunk() {
        withFile { file ->
            SpeechWaveOutput(file, 16000, maximumBytes = 48).use {
                it.append(floatArrayOf(0f, 0f)) { }
                assertThrows(BackendException::class.java) { it.append(floatArrayOf(0f)) { } }
                it.finish()
            }
            assertEquals(48L, file.length())
        }
    }

    @Test fun cancellationCannotFinalizeOrPublishPartialAudio() {
        withFile { file ->
            SpeechWaveOutput(file, 16000).use {
                assertThrows(RequestCancelledException::class.java) {
                    it.append(floatArrayOf(0.5f)) { throw RequestCancelledException() }
                }
                assertThrows(BackendException::class.java) { it.finish() }
            }
            assertEquals(44L, file.length())
            assertEquals(0L, littleEndian(file.readBytes(), 40))
        }
    }

    @Test fun invalidModelSamplesAreRejected() {
        withFile { file ->
            SpeechWaveOutput(file, 16000).use {
                assertThrows(BackendException::class.java) { it.append(floatArrayOf(Float.NaN)) { } }
            }
        }
    }

    private fun withFile(action: (File) -> Unit) {
        val file = File.createTempFile("speech-wave-", ".wav")
        try { action(file) } finally { file.delete() }
    }
    private fun littleEndian(bytes: ByteArray, start: Int) = (0..3).fold(0L) { value, offset ->
        value or ((bytes[start + offset].toLong() and 255) shl (offset * 8))
    }
}
