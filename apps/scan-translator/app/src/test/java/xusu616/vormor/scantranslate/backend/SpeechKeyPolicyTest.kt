package xusu616.vormor.scantranslate.backend

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertSame
import org.junit.Assert.assertTrue
import org.junit.Assert.fail
import org.junit.Test
import xusu616.vormor.scantranslate.config.ApiSettings
import xusu616.vormor.scantranslate.config.TtsKind
import xusu616.vormor.scantranslate.config.TtsPreferences

class SpeechKeyPolicyTest {
    private val deepSeek = TtsPreferences(kind = TtsKind.DEEPSEEK_NATIVE, apiKey = "saved-voice-key")
    private val translation = ApiSettings(apiKey = "translation-key")

    @Test fun officialDeepSeekDefaultsToReuseWithoutReadingASecret() {
        assertTrue(SpeechKeyPolicy.reuseByDefault(deepSeek, translation.copy(apiKey = "")))
        assertTrue(SpeechKeyPolicy.reuseByDefault(
            deepSeek.copy(baseUrl = "https://API.DEEPSEEK.COM:443/v1/tools/tts/"),
            translation.copy(baseUrl = "https://api.deepseek.com/v1/chat/completions/")
        ))
    }

    @Test fun otherServicesNeverDefaultToSharing() {
        assertFalse(SpeechKeyPolicy.reuseByDefault(deepSeek, translation.copy(baseUrl = "https://other.example/v1")))
        assertFalse(SpeechKeyPolicy.reuseByDefault(
            deepSeek.copy(baseUrl = "https://api.deepseek.com:444/v1"),
            translation.copy(baseUrl = "https://api.deepseek.com:444")
        ))
        assertFalse(SpeechKeyPolicy.reuseByDefault(
            TtsPreferences(kind = TtsKind.OPENAI_COMPAT), ApiSettings(baseUrl = "https://api.openai.com/v1")
        ))
        assertFalse(SpeechKeyPolicy.reuseByDefault(
            deepSeek.copy(baseUrl = "https://proxy.example/v1"), translation.copy(baseUrl = "https://proxy.example/v1")
        ))
    }

    @Test fun upgradingAnExistingConfigurationPreservesItsIndependentCredentialSource() {
        assertFalse(SpeechKeyPolicy.reuseByDefault(deepSeek, translation, hasExistingConfiguration = true))
        assertFalse(SpeechKeyPolicy.reuseByDefault(deepSeek.copy(apiKey = ""), translation, hasExistingConfiguration = true))
        assertSame(deepSeek, SpeechKeyPolicy.resolve(deepSeek, translation))
    }

    @Test fun aNewMatchingDeepSeekChoiceDefaultsToSharingWithoutCopyingEitherKey() {
        assertTrue(SpeechKeyPolicy.reuseByDefault(deepSeek, translation, hasExistingConfiguration = false))
        assertEquals("saved-voice-key", deepSeek.apiKey)
        assertEquals("translation-key", translation.apiKey)
    }

    @Test fun disabledSharingKeepsTheIndependentCredentialAndConfiguration() {
        assertSame(deepSeek, SpeechKeyPolicy.resolve(deepSeek, translation))
    }

    @Test fun selectedSharingUsesTheCurrentTranslationKeyWithoutMutatingEitherSettings() {
        val selected = deepSeek.copy(reuseTranslationApiKey = true)
        val first = SpeechKeyPolicy.resolve(selected, translation)
        val second = SpeechKeyPolicy.resolve(selected, translation.copy(apiKey = "updated-translation-key"))
        assertEquals("translation-key", first.apiKey)
        assertEquals("updated-translation-key", second.apiKey)
        assertEquals("saved-voice-key", selected.apiKey)
        assertEquals("translation-key", translation.apiKey)
        assertEquals(selected.copy(apiKey = ""), second.copy(apiKey = ""))
    }

    @Test fun missingSharedKeyDoesNotFallBackToTheSavedIndependentKey() {
        expectFailure("尚未填写翻译 API 密钥") {
            SpeechKeyPolicy.resolve(deepSeek.copy(reuseTranslationApiKey = true), translation.copy(apiKey = " "))
        }
    }

    @Test fun aDifferentServiceCannotReceiveTheTranslationKey() {
        listOf(
            "https://other.example/v1",
            "https://api.deepseek.com.other.example/v1",
            "http://api.deepseek.com/v1",
            "https://api.deepseek.com:444/v1"
        ).forEach { address ->
            expectFailure("不是同一服务") {
                SpeechKeyPolicy.resolve(deepSeek.copy(baseUrl = address, reuseTranslationApiKey = true), translation)
            }
        }
    }

    @Test fun explicitReuseSupportsTheSameOpenAiCompatibleServer() {
        val speech = TtsPreferences(kind = TtsKind.OPENAI_COMPAT, baseUrl = "http://192.168.1.9:8000/v1",
            reuseTranslationApiKey = true)
        val api = translation.copy(baseUrl = "http://192.168.1.9:8000/v1/chat/completions")
        val resolved = SpeechKeyPolicy.resolve(speech, api)
        val request = SpeechProtocol.request(resolved, "hello")
        assertEquals("Bearer translation-key", request.headers["Authorization"])
        assertEquals("http://192.168.1.9:8000/v1/audio/speech", request.url)
        assertFalse(SpeechKeyPolicy.reuseByDefault(speech, api))
    }

    @Test fun sameHostWithDifferentPortsIsNotTheSameService() {
        assertFalse(SpeechKeyPolicy.canReuse(
            deepSeek.copy(baseUrl = "https://api.deepseek.com:444/v1"), translation
        ))
    }

    @Test fun invalidPublicConfigurationDoesNotEnableSharing() {
        listOf("", "not-an-address", "https://user:secret@api.deepseek.com", "https://api.deepseek.com?key=secret")
            .forEach { address -> assertFalse(SpeechKeyPolicy.canReuse(deepSeek, translation.copy(baseUrl = address))) }
        assertFalse(SpeechKeyPolicy.reuseByDefault(deepSeek.copy(baseUrl = "https://api.deepseek.com/tts"), translation))
    }

    @Test fun systemAndLocalSpeechDoNotUseCloudCredentials() {
        listOf(TtsKind.SYSTEM, TtsKind.LOCAL_MODEL).forEach { kind ->
            val settings = TtsPreferences(kind = kind, reuseTranslationApiKey = true)
            assertFalse(SpeechKeyPolicy.canReuse(settings, translation))
            assertFalse(SpeechKeyPolicy.supportsTranslationKeyReuse(kind))
            expectFailure("不使用 API 密钥") { SpeechKeyPolicy.resolve(settings, translation) }
        }
    }

    @Test fun seedAlwaysUsesIndependentAccountCredentialsEvenAtTheSameOrigin() {
        val seed = TtsPreferences(kind = TtsKind.SEED_TTS, apiKey = "seed-account-key", reuseTranslationApiKey = true)
        val api = translation.copy(baseUrl = "https://openspeech.bytedance.com")
        assertFalse(SpeechKeyPolicy.supportsTranslationKeyReuse(seed.kind))
        assertFalse(SpeechKeyPolicy.canReuse(seed, api))
        assertFalse(SpeechKeyPolicy.reuseByDefault(seed, api))
        expectFailure("独立语音凭据") { SpeechKeyPolicy.resolve(seed, api) }
    }

    @Test fun sharedCredentialUsesTheSameNormalizationAsTranslation() {
        val resolved = SpeechKeyPolicy.resolve(deepSeek.copy(reuseTranslationApiKey = true),
            translation.copy(apiKey = " translation-key "))
        assertEquals("translation-key", resolved.apiKey)
        expectFailure("含有空白") {
            SpeechKeyPolicy.resolve(deepSeek.copy(reuseTranslationApiKey = true), translation.copy(apiKey = "key\r\ninjected"))
        }
    }

    private fun expectFailure(message: String, action: () -> Unit) {
        try {
            action()
            fail("Expected BackendException")
        } catch (failure: BackendException) {
            assertTrue("Expected message: $message; got ${failure.message}", failure.message.orEmpty().contains(message))
        }
    }
}
