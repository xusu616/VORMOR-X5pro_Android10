package xusu616.vormor.scantranslate

import android.view.InputDevice
import android.view.KeyEvent
import android.os.SystemClock
import xusu616.vormor.scantranslate.config.AppSettings

object ScanSignal {
    var pressed = false
        private set
    var appForeground = false
    var captureOpening = false
    private val listeners = linkedSetOf<(Boolean) -> Unit>()
    private val statusListeners = linkedSetOf<(String) -> Unit>()
    private val rootListeners = linkedSetOf<() -> Unit>()
    var rootAuthorized = false
        private set
    private var lastPress = -1L
    var standbyStatus = "后台已关闭"
        private set

    fun update(value: Boolean): Boolean {
        if (pressed == value) return false
        pressed = value
        if (value) lastPress = SystemClock.uptimeMillis()
        listeners.toList().forEach { it(value) }
        return true
    }
    fun addListener(listener: (Boolean) -> Unit) { listeners.add(listener) }
    fun removeListener(listener: (Boolean) -> Unit) { listeners.remove(listener) }
    fun resetInput() {
        val wasPressed = pressed
        pressed = false; lastPress = -1
        if (wasPressed) listeners.toList().forEach { it(false) }
    }
    fun hasListener(): Boolean = listeners.isNotEmpty()
    fun hasRecentPress(): Boolean = lastPress >= 0 && SystemClock.uptimeMillis() - lastPress < 5000
    fun setStatus(value: String) { standbyStatus = value; statusListeners.toList().forEach { it(value) } }
    fun addStatusListener(listener: (String) -> Unit) { statusListeners.add(listener) }
    fun removeStatusListener(listener: (String) -> Unit) { statusListeners.remove(listener) }
    fun reportRootGranted() {
        if (rootAuthorized) return
        rootAuthorized = true
        rootListeners.toList().forEach { it() }
    }
    fun addRootListener(listener: () -> Unit) { rootListeners.add(listener) }
}

object ScanKeyMatcher {
    fun matches(event: KeyEvent, settings: AppSettings): Boolean {
        val device = InputDevice.getDevice(event.deviceId)
        if (device?.name != "mtk-kpd") return false
        return event.scanCode in settings.scanScanCodes || event.keyCode in settings.scanKeyCodes
    }
}
