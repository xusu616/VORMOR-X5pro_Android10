package xusu616.vormor.scantranslate.backend

import java.net.URL
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class AiRequestPolicyTest {
    @Test fun disablesThinkingForTheOfficialDeepSeekEndpoint() {
        assertTrue(AiRequestPolicy.isOfficialDeepSeek(URL("https://api.deepseek.com/chat/completions")))
        assertTrue(AiRequestPolicy.isOfficialDeepSeek(URL("https://API.DEEPSEEK.COM/v1/chat/completions")))
    }

    @Test fun doesNotSendProviderOptionsToOtherCompatibleServices() {
        assertFalse(AiRequestPolicy.isOfficialDeepSeek(URL("https://other.example/chat/completions")))
        assertFalse(AiRequestPolicy.isOfficialDeepSeek(URL("https://api.deepseek.com.other.example/chat/completions")))
        assertFalse(AiRequestPolicy.isOfficialDeepSeek(URL("http://127.0.0.1:8720/v1/chat/completions")))
    }
}
