package xusu616.vormor.scantranslate.debug

import android.app.Activity
import android.content.Intent
import android.os.Bundle
import android.provider.Settings
import java.io.File
import xusu616.vormor.scantranslate.MainActivity
import xusu616.vormor.scantranslate.ScanTestHooks

class RootBridgeProbeActivity : Activity() {
    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        if (intent.getBooleanExtra("stop_probe", false)) {
            ScanTestHooks.suppressCamera = false
            startActivity(Intent(this, MainActivity::class.java).addFlags(Intent.FLAG_ACTIVITY_REORDER_TO_FRONT or Intent.FLAG_ACTIVITY_SINGLE_TOP))
            finish()
        } else {
            File(cacheDir, "root-bridge-probe.json").delete()
            ScanTestHooks.suppressCamera = true
            startActivity(Intent(Settings.ACTION_SETTINGS))
            finish()
        }
    }
}
