package xusu616.vormor.scantranslate.service

import android.accessibilityservice.AccessibilityService
import android.accessibilityservice.AccessibilityServiceInfo
import android.content.Intent
import android.view.KeyEvent
import android.view.accessibility.AccessibilityEvent
import xusu616.vormor.scantranslate.MainActivity
import xusu616.vormor.scantranslate.ScanKeyMatcher
import xusu616.vormor.scantranslate.ScanSignal
import xusu616.vormor.scantranslate.config.SettingsStore
import xusu616.vormor.scantranslate.config.ListenerMode

class ScanAccessibilityService : AccessibilityService() {
    override fun onServiceConnected() {
        serviceInfo = serviceInfo.apply { flags = flags or AccessibilityServiceInfo.FLAG_REQUEST_FILTER_KEY_EVENTS }
    }

    override fun onKeyEvent(event: KeyEvent): Boolean {
        val store = SettingsStore(this)
        if (!store.isStandbyEnabled()) return false
        val settings = store.load(includeSecrets = false)
        if (settings.listenerMode != ListenerMode.ACCESSIBILITY) return false
        if (!ScanKeyMatcher.matches(event, settings)) return false
        if (event.action == KeyEvent.ACTION_DOWN && event.repeatCount == 0) {
            val changed = ScanSignal.update(true)
            if (changed && !ScanSignal.captureOpening && (!ScanSignal.appForeground || !ScanSignal.hasListener())) {
                startActivity(Intent(this, MainActivity::class.java).setAction(MainActivity.SCAN_ACTION)
                    .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_SINGLE_TOP or Intent.FLAG_ACTIVITY_REORDER_TO_FRONT))
            }
        } else if (event.action == KeyEvent.ACTION_UP) {
            ScanSignal.update(false)
        }
        return true
    }

    override fun onAccessibilityEvent(event: AccessibilityEvent?) = Unit
    override fun onInterrupt() = Unit
}
