package xusu616.vormor.scantranslate.backend

import java.io.File
import java.io.RandomAccessFile
import java.io.Closeable
import java.io.IOException

/** Mono PCM16 WAV streamed to one file; never retain an utterance-sized audio array. */
internal class SpeechWaveOutput(file: File, private val sampleRate: Int,
    private val maximumBytes: Long = 64L * 1024 * 1024
) : Closeable {
    private val output: RandomAccessFile
    private var samplesWritten = 0L
    private var finished = false

    init {
        require(sampleRate > 0 && sampleRate <= Int.MAX_VALUE / 2)
        require(maximumBytes in 46..Int.MAX_VALUE.toLong())
        output = RandomAccessFile(file, "rw")
        try {
            output.setLength(0)
            output.writeBytes("RIFF"); int32(0); output.writeBytes("WAVE")
            output.writeBytes("fmt "); int32(16); int16(1); int16(1)
            int32(sampleRate); int32(sampleRate * 2); int16(2); int16(16)
            output.writeBytes("data"); int32(0)
        } catch (failure: IOException) {
            try { output.close() } catch (closeFailure: IOException) { failure.addSuppressed(closeFailure) }
            throw failure
        }
    }

    fun append(samples: FloatArray, checkCancelled: () -> Unit) {
        check(!finished) { "A finalized WAV cannot receive more samples" }
        if (samplesWritten + samples.size > (maximumBytes - HEADER_BYTES) / 2) {
            throw BackendException("离线语音音频超过 64 MiB，请分段朗读")
        }
        val bytes = ByteArray(minOf(samples.size, 4096) * 2)
        var offset = 0
        while (offset < samples.size) {
            checkCancelled()
            val count = minOf(4096, samples.size - offset)
            for (index in 0 until count) {
                val sample = samples[offset + index]
                if (!sample.isFinite()) throw BackendException("离线模型返回了无效音频样本")
                // Saturation is the PCM16 representation boundary, not a text/audio fallback.
                val value = (sample * if (sample < 0) 32768f else 32767f).toInt().coerceIn(-32768, 32767)
                bytes[index * 2] = value.toByte()
                bytes[index * 2 + 1] = (value shr 8).toByte()
            }
            output.write(bytes, 0, count * 2)
            samplesWritten += count
            offset += count
        }
    }

    fun finish() {
        check(!finished) { "A WAV may be finalized only once" }
        if (samplesWritten == 0L) throw BackendException("离线模型没有生成音频")
        val dataBytes = (samplesWritten * 2).toInt()
        output.seek(4); int32(dataBytes + 36)
        output.seek(40); int32(dataBytes)
        output.fd.sync()
        finished = true
    }

    override fun close() = output.close()

    private fun int16(value: Int) { output.write(value and 255); output.write((value shr 8) and 255) }
    private fun int32(value: Int) { repeat(4) { output.write((value shr (it * 8)) and 255) } }
    companion object { private const val HEADER_BYTES = 44L }
}
