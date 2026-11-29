package xusu616.vormor.scantranslate

import android.app.Activity
import android.content.Intent
import android.content.res.Configuration

/** A directly opened tool page returns to the workspace when it has no parent Activity. */
open class WorkspaceActivity : Activity() {
    override fun onResume() {
        super.onResume()
        Ui.applyTheme(this)
    }

    override fun onConfigurationChanged(newConfig: Configuration) {
        super.onConfigurationChanged(newConfig)
        Ui.applyTheme(this)
    }

    override fun finish() {
        if (isTaskRoot) {
            startActivity(Intent(this, MainActivity::class.java)
                .addFlags(Intent.FLAG_ACTIVITY_CLEAR_TOP or Intent.FLAG_ACTIVITY_SINGLE_TOP))
        }
        super.finish()
    }

    @Deprecated("Legacy Activity back callback")
    override fun onBackPressed() { finish() }
}
