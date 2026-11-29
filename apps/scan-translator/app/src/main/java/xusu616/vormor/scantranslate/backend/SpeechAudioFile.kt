package xusu616.vormor.scantranslate.backend

import java.io.File

internal object SpeechAudioFile {
    fun validate(file: File, wav: Boolean) {
        val header = ByteArray(12)
        val count = file.inputStream().use { it.read(header) }
        if (wav) {
            if (count < 12 || String(header, 0, 4, Charsets.US_ASCII) != "RIFF" ||
                String(header, 8, 4, Charsets.US_ASCII) != "WAVE") throw BackendException("语音接口没有返回 WAV 音频")
            val declared = (0..3).fold(0L) { value, offset -> value or ((header[4 + offset].toLong() and 255) shl (8 * offset)) }
            // Streaming WAV may use an unspecified RIFF length (0 or UINT32_MAX).
            if (declared !in listOf(0L, 0xffff_ffffL) && file.length() < declared + 8) throw BackendException("WAV 语音音频被截断")
        } else {
            val mp3 = count >= 3 && (String(header, 0, 3, Charsets.US_ASCII) == "ID3" ||
                ((header[0].toInt() and 255) == 255 && (header[1].toInt() and 224) == 224))
            if (!mp3) throw BackendException("语音接口没有返回 MP3 音频")
        }
    }
}
