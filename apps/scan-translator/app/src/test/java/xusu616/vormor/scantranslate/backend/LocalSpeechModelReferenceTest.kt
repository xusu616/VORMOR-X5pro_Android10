package xusu616.vormor.scantranslate.backend

import org.junit.Assert.*
import org.junit.Test

class LocalSpeechModelReferenceTest {
    @Test fun fixedManagedIdentifierIsAccepted() {
        assertTrue(LocalSpeechModelReference.isManagedDefault("app-model://default-vits"))
    }

    @Test fun safReferencesKeepTheirExplicitRoute() {
        assertFalse(LocalSpeechModelReference.isManagedDefault("content://provider/tree/model"))
    }

    @Test fun managedPathsAndOtherIdsCannotEscapeTheFixedDirectory() {
        val invalid = listOf("app-model://another", "app-model://default-vits/../other",
            "app-model://default-vits?path=/sdcard", "app-model://default-vits#other",
            "app-model:/default-vits", "APP-MODEL://default-vits")
        for (value in invalid) {
            assertThrows(BackendException::class.java) { LocalSpeechModelReference.isManagedDefault(value) }
        }
    }
}
