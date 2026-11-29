package xusu616.vormor.scantranslate.config

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class DeepSeekDefaultsTest {
    @Test fun initializesAnEmptyOldInstallationWithNoKey() {
        assertTrue(DeepSeekDefaults.shouldInitialize(false, "", "", "", false))
        assertEquals("https://api.deepseek.com", ApiSettings().baseUrl)
        assertEquals("deepseek-flash", ApiSettings().model)
        assertEquals("deepseek-flash", ApiSettings().visionModel)
        assertEquals("", ApiSettings().apiKey)
    }

    @Test fun preservesEachPartOfAnExistingProviderConfiguration() {
        assertFalse(DeepSeekDefaults.shouldInitialize(false, "https://other.example/v1", "", "", false))
        assertFalse(DeepSeekDefaults.shouldInitialize(false, "", "my-model", "", false))
        assertFalse(DeepSeekDefaults.shouldInitialize(false, "", "", "my-vision", false))
        assertFalse(DeepSeekDefaults.shouldInitialize(false, "", "", "", true))
    }

    @Test fun doesNotRefillFieldsDeliberatelyClearedAfterInitialization() {
        assertFalse(DeepSeekDefaults.shouldInitialize(true, "", "", "", false))
    }
}
