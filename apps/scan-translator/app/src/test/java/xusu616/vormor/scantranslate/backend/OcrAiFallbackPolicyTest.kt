package xusu616.vormor.scantranslate.backend

import java.net.URL
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import xusu616.vormor.scantranslate.config.ApiSettings
import xusu616.vormor.scantranslate.config.OcrMode
import xusu616.vormor.scantranslate.config.OcrSettings

class OcrAiFallbackPolicyTest {
    @Test fun localRemainsOfflineEvenWhenEveryRemoteFieldIsEmpty() {
        assertFalse(OcrAiFallbackPolicy.usesAi(OcrSettings(OcrMode.LOCAL, "", ""), true))
    }

    @Test fun remoteOcrReusesAiWhenEitherItsEndpointOrKeyIsMissing() {
        assertTrue(OcrAiFallbackPolicy.usesAi(OcrSettings(OcrMode.RAPID_HTTP, "", "key"), true))
        assertTrue(OcrAiFallbackPolicy.usesAi(OcrSettings(OcrMode.RAPID_HTTP, "https://ocr.example/ocr", ""), true))
        assertFalse(OcrAiFallbackPolicy.usesAi(OcrSettings(OcrMode.RAPID_HTTP, "https://ocr.example/ocr", "key"), true))
        assertFalse(OcrAiFallbackPolicy.usesAi(OcrSettings(OcrMode.RAPID_HTTP, "", ""), false))
    }

    @Test fun explicitVisionModeUsesAiRegardlessOfTheReuseSwitch() {
        assertTrue(OcrAiFallbackPolicy.usesAi(OcrSettings(OcrMode.VISION_AI, "", ""), false))
    }

    @Test fun fingerprintChangesForProviderModelsOrCredentialsAndContainsNoSecret() {
        val api = ApiSettings("https://api.example/v1", "private-key", "translate", "vision")
        val endpoint = URL("https://api.example/v1/chat/completions")
        val fingerprint = OcrAiFallbackPolicy.fingerprint(api, endpoint)
        assertTrue(fingerprint.matches(Regex("[0-9a-f]{64}")))
        assertFalse(fingerprint.contains("private-key"))
        assertNotEquals(fingerprint, OcrAiFallbackPolicy.fingerprint(api.copy(model = "other"), endpoint))
        assertNotEquals(fingerprint, OcrAiFallbackPolicy.fingerprint(api.copy(visionModel = "other"), endpoint))
        assertNotEquals(fingerprint, OcrAiFallbackPolicy.fingerprint(api.copy(apiKey = "other-key"), endpoint))
        assertNotEquals(fingerprint, OcrAiFallbackPolicy.fingerprint(api, URL("https://other.example/chat/completions")))
    }

    @Test fun fifthFailurePausesAndSuccessBreaksTheConsecutiveSequence() {
        var state = AiOcrGuardState().withConfiguration("provider")
        val attempt = AiOcrAttempt(state.fingerprint, state.epoch)
        repeat(4) { state = state.record(attempt, AiOcrOutcome.FAILURE) }
        assertEquals(4, state.failures)
        assertFalse(state.paused)
        state = state.record(attempt, AiOcrOutcome.SUCCESS)
        assertEquals(0, state.failures)
        repeat(5) { state = state.record(attempt, AiOcrOutcome.FAILURE) }
        assertEquals(5, state.failures)
        assertTrue(state.paused)
        assertEquals(5, state.record(attempt, AiOcrOutcome.FAILURE).failures)
    }

    @Test fun cancellationDoesNotCountOrResetAnExistingFailureSequence() {
        val state = AiOcrGuardState("provider", 3, 2)
        assertEquals(state, state.record(AiOcrAttempt("provider", 2), AiOcrOutcome.CANCELLED))
    }

    @Test fun configChangesAndManualResetIgnoreStaleInFlightResults() {
        val old = AiOcrGuardState("provider", 4, 2)
        val attempt = AiOcrAttempt(old.fingerprint, old.epoch)
        val changed = old.withConfiguration("new-provider")
        assertEquals(0, changed.failures)
        assertEquals(changed, changed.record(attempt, AiOcrOutcome.FAILURE))
        val reset = old.reset()
        assertEquals(0, reset.failures)
        assertEquals(reset, reset.record(attempt, AiOcrOutcome.SUCCESS))
        assertEquals(reset, reset.record(attempt, AiOcrOutcome.FAILURE))
    }

    @Test fun preflightRejectsMissingDeepSeekKeyAndInvalidModelsBeforeAnyAttempt() {
        val invalid = listOf(ApiSettings(apiKey = ""), ApiSettings("https://other.example", "key", "", ""),
            ApiSettings("file:///tmp/ocr", "key", "model", "vision"))
        for (config in invalid) {
            try {
                OcrAiFallbackPolicy.validate(config)
                throw AssertionError("Invalid configuration accepted")
            } catch (_: BackendException) { }
        }
        assertEquals("other.example", OcrAiFallbackPolicy.validate(ApiSettings("https://other.example", "", "model", "")).host)
    }
}
