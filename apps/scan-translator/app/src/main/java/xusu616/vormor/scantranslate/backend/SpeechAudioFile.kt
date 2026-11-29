package xusu616.vormor.scantranslate.backend

import java.io.File
import java.io.RandomAccessFile

internal object SpeechAudioFile {
    /** HTTP has reached EOF before this is called; finish streaming WAV lengths for file playback. */
    fun prepareForPlayback(file: File, wav: Boolean) {
        if (!wav) { validate(file, false); return }
        val wave = inspectWave(file)
        if (wave.streamingRiff || wave.streamingData) {
            RandomAccessFile(file, "rw").use { output ->
                if (wave.streamingRiff) {
                    output.seek(4)
                    writeUnsignedInt(output, file.length() - 8)
                }
                if (wave.streamingData) {
                    output.seek(wave.dataLengthOffset)
                    writeUnsignedInt(output, wave.dataBytes)
                }
                output.fd.sync()
            }
        }
    }

    fun validate(file: File, wav: Boolean) {
        if (wav) { inspectWave(file); return }
        val header = ByteArray(12)
        val count = file.inputStream().use { it.read(header) }
        val mp3 = count >= 3 && (String(header, 0, 3, Charsets.US_ASCII) == "ID3" ||
            ((header[0].toInt() and 255) == 255 && (header[1].toInt() and 224) == 224))
        if (!mp3) throw BackendException("语音接口没有返回 MP3 音频")
    }

    private data class Wave(
        val streamingRiff: Boolean,
        val streamingData: Boolean,
        val dataLengthOffset: Long,
        val dataBytes: Long
    )

    private fun inspectWave(file: File): Wave = RandomAccessFile(file, "r").use { input ->
        val length = input.length()
        if (length < 12 || readTag(input) != "RIFF") throw BackendException("语音接口没有返回 WAV 音频")
        val riffBytes = readUnsignedInt(input)
        if (readTag(input) != "WAVE") throw BackendException("语音接口没有返回 WAV 音频")
        val streamingRiff = riffBytes == 0L || riffBytes == UNKNOWN_LENGTH
        val end = if (streamingRiff) length else riffBytes + 8
        if (end > length) throw BackendException("WAV 语音音频被截断")
        if (end != length) throw BackendException("WAV 文件长度与音频头不一致")
        var blockAlign: Int? = null
        var wave: Wave? = null
        var offset = 12L
        while (offset < end) {
            if (end - offset < 8) throw BackendException("WAV 分块头被截断")
            input.seek(offset)
            val tag = readTag(input)
            val bytes = readUnsignedInt(input)
            val content = offset + 8
            val streamingData = tag == "data" && bytes == UNKNOWN_LENGTH
            if (bytes == UNKNOWN_LENGTH && !streamingData) throw BackendException("WAV 非音频分块使用了未知长度")
            val actualBytes = if (streamingData) end - content else bytes
            if (actualBytes > end - content) throw BackendException("WAV 音频分块被截断")
            when (tag) {
                "fmt " -> {
                    if (blockAlign != null || wave != null || bytes < 16) throw BackendException("WAV 音频格式分块不正确")
                    val format = readUnsignedShort(input)
                    val channels = readUnsignedShort(input)
                    val sampleRate = readUnsignedInt(input)
                    val byteRate = readUnsignedInt(input)
                    val align = readUnsignedShort(input)
                    val bits = readUnsignedShort(input)
                    if (format != 1 || channels !in 1..2 || bits != 16) {
                        throw BackendException("WAV 须为单声道或双声道 PCM16 音频")
                    }
                    if (sampleRate == 0L || align != channels * 2 || byteRate != sampleRate * align) {
                        throw BackendException("WAV 采样率与帧长度不一致")
                    }
                    blockAlign = align
                }
                "data" -> {
                    if (wave != null) throw BackendException("WAV 返回了多个音频数据分块")
                    val align = blockAlign ?: throw BackendException("WAV 音频数据之前缺少格式信息")
                    if (actualBytes == 0L || actualBytes % align != 0L) throw BackendException("WAV 音频为空或最后一帧被截断")
                    wave = Wave(streamingRiff, streamingData, offset + 4, actualBytes)
                }
            }
            offset = content + actualBytes + actualBytes % 2
            if (offset > end) throw BackendException("WAV 分块填充被截断")
        }
        wave ?: throw BackendException("WAV 缺少音频数据分块")
    }

    private fun readTag(input: RandomAccessFile): String {
        val tag = ByteArray(4)
        input.readFully(tag)
        return String(tag, Charsets.US_ASCII)
    }

    private fun readUnsignedInt(input: RandomAccessFile): Long =
        Integer.reverseBytes(input.readInt()).toLong() and UNKNOWN_LENGTH

    private fun readUnsignedShort(input: RandomAccessFile): Int =
        java.lang.Short.reverseBytes(input.readShort()).toInt() and 0xffff

    private fun writeUnsignedInt(output: RandomAccessFile, value: Long) {
        require(value in 0..UNKNOWN_LENGTH)
        output.writeInt(Integer.reverseBytes(value.toInt()))
    }

    private const val UNKNOWN_LENGTH = 0xffff_ffffL
}
