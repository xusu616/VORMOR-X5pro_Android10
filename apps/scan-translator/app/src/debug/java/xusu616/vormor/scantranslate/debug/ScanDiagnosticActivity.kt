package xusu616.vormor.scantranslate.debug

import android.app.Activity
import android.content.Intent
import android.os.Bundle
import android.widget.Toast
import xusu616.vormor.scantranslate.MainActivity
import xusu616.vormor.scantranslate.ScanTestHooks

/** Arms a single local diagnostic scan; never reads provider configuration or keys. */
class ScanDiagnosticActivity : Activity() {
    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        ScanTestHooks.requestOnce()
        Toast.makeText(this, "下一次滑扫将仅在应用缓存保存前 32 帧供本机诊断", Toast.LENGTH_LONG).show()
        startActivity(Intent(this, MainActivity::class.java)
            .addFlags(Intent.FLAG_ACTIVITY_REORDER_TO_FRONT or Intent.FLAG_ACTIVITY_SINGLE_TOP))
        finish()
    }
}
