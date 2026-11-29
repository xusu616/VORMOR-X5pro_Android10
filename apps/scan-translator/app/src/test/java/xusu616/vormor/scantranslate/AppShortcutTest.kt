package xusu616.vormor.scantranslate

import org.junit.Assert.assertEquals
import org.junit.Test

class AppShortcutTest {
    @Test fun relativeActivityIsResolvedAgainstItsPackage() {
        assertEquals("example.app.Home", shortcut(".Home").resolvedActivityName())
    }
    @Test fun simpleActivityNameIsResolvedAgainstItsPackage() {
        assertEquals("example.app.Home", shortcut("Home").resolvedActivityName())
    }
    @Test fun FullyQualifiedActivityKeepsItsOriginalNamespace() {
        assertEquals("example.feature.Home", shortcut("example.feature.Home").resolvedActivityName())
    }
    private fun shortcut(activity: String) = AppShortcut("test", "Home", "example.app", activity)
}
