package xusu616.vormor.scantranslate.backend

import org.junit.Assert.*
import org.junit.Test
import xusu616.vormor.scantranslate.config.TtsKind
import xusu616.vormor.scantranslate.config.TtsPreferences

class SpeechProtocolTest {
    @Test fun openAiUsesSpeechPayloadAndSeparateKey() {
        val request = SpeechProtocol.request(TtsPreferences(kind = TtsKind.OPENAI_COMPAT, apiKey = "tts-key"), "hello")
        assertEquals("https://api.openai.com/v1/audio/speech", request.url)
        assertEquals("Bearer tts-key", request.headers["Authorization"])
        assertEquals(mapOf("model" to "gpt-4o-mini-tts", "input" to "hello", "voice" to "alloy", "response_format" to "mp3"), request.body)
        assertFalse(request.body.containsKey("messages"))
    }

    @Test fun localCompatibleServerMayOmitAuthorization() {
        val request = SpeechProtocol.request(TtsPreferences(kind = TtsKind.OPENAI_COMPAT, baseUrl = "http://192.168.1.9:8000/v1"), "你好")
        assertEquals("http://192.168.1.9:8000/v1/audio/speech", request.url)
        assertTrue(request.headers.isEmpty())
    }

    @Test fun alreadyCompleteEndpointIsNotDuplicated() {
        assertEquals("https://example.com/v1/audio/speech", SpeechProtocol.endpoint("https://example.com/v1/audio/speech/", "openai"))
        assertEquals("https://api.deepseek.com/v1/tools/tts", SpeechProtocol.endpoint("https://api.deepseek.com/v1", "deepseek"))
    }

    @Test fun deepSeekUsesVerifiedNativeEndpoint() {
        val request = SpeechProtocol.request(TtsPreferences(kind = TtsKind.DEEPSEEK_NATIVE, apiKey = "voice-key"), "你好 hello")
        assertEquals("https://api.deepseek.com/v1/tools/tts", request.url)
        assertEquals(mapOf("text" to "你好 hello", "voice_id" to "stella", "format" to "wav"), request.body)
        assertTrue(request.wav)
    }

    @Test fun seedUsesItsOwnHeadersAndNestedBody() {
        val request = SpeechProtocol.request(TtsPreferences(kind = TtsKind.SEED_TTS, apiKey = "voice-key", voice = "speaker-id"), "你好")
        assertEquals("https://openspeech.bytedance.com/api/v3/tts/unidirectional", request.url)
        assertEquals("voice-key", request.headers["X-Api-Key"])
        assertEquals("seed-tts-2.0", request.headers["X-Api-Resource-Id"])
        assertNotNull(java.util.UUID.fromString(request.headers["X-Api-Request-Id"]))
        assertEquals(mapOf("req_params" to mapOf("text" to "你好", "speaker" to "speaker-id", "audio_params" to mapOf("format" to "mp3", "sample_rate" to 24000))), request.body)
        assertTrue(request.seedStream)
    }

    @Test fun blankTextNeverCreatesRequest() {
        expectFailure { SpeechProtocol.request(TtsPreferences(kind = TtsKind.OPENAI_COMPAT), " \n ") }
    }

    @Test fun unsafeAddressOrHeaderIsRejected() {
        expectFailure { SpeechProtocol.endpoint("https://host/v1?api_key=secret", "openai") }
        expectFailure { SpeechProtocol.endpoint("https://user:secret@host/v1", "openai") }
        expectFailure { SpeechProtocol.request(TtsPreferences(kind = TtsKind.OPENAI_COMPAT, apiKey = "a\r\nb"), "hello") }
    }

    @Test fun oldUnverifiedDeepSeekTtsPathIsRejected() {
        expectFailure { SpeechProtocol.endpoint("https://api.deepseek.com/tts", "deepseek") }
    }

    @Test fun seedStreamMustEndSuccessfully() {
        val state = SeedSpeechProgress()
        state.accept(0)
        expectFailure { state.requireFinished() }
        state.accept(20_000_000)
        state.requireFinished()
        assertTrue(state.finished)
        expectFailure { state.accept(0) }
    }

    @Test fun seedErrorIsNotPlayedAsAudio() {
        expectFailure { SeedSpeechProgress().accept(45_000_001) }
    }

    private fun expectFailure(action: () -> Unit) {
        try { action(); fail("Expected BackendException") } catch (_: BackendException) { }
    }
}
