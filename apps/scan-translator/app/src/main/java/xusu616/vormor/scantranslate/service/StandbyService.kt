package xusu616.vormor.scantranslate.service

import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.app.Service
import android.content.Intent
import android.os.IBinder
import xusu616.vormor.scantranslate.MainActivity
import xusu616.vormor.scantranslate.config.SettingsStore
import xusu616.vormor.scantranslate.config.ListenerMode
import xusu616.vormor.scantranslate.ScanSignal
import android.content.ComponentName
import android.provider.Settings
import java.util.concurrent.Executors

class StandbyService : Service() {
    private var monitor: RootScanMonitor? = null
    private var revision = 0
    private var launchPending = false
    private val launchWorker = Executors.newSingleThreadExecutor()
    private lateinit var notification: Notification.Builder
    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        val store = SettingsStore(this)
        if (intent?.action == STOP) store.setStandby(false)
        if (!store.isStandbyEnabled()) { stopSelf(); return START_NOT_STICKY }
        val manager = getSystemService(NotificationManager::class.java)
        manager.createNotificationChannel(NotificationChannel(CHANNEL, "扫描头待命", NotificationManager.IMPORTANCE_LOW))
        val open = PendingIntent.getActivity(this, 1, Intent(this, MainActivity::class.java).addFlags(Intent.FLAG_ACTIVITY_REORDER_TO_FRONT or Intent.FLAG_ACTIVITY_SINGLE_TOP), PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE)
        val stop = PendingIntent.getService(this, 2, Intent(this, StandbyService::class.java).setAction(STOP), PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE)
        notification = Notification.Builder(this, CHANNEL).setSmallIcon(android.R.drawable.ic_menu_search)
            .setContentTitle("译笔正在待命").setContentText("启用扫描键监听后，按扫描头打开翻译")
            .setContentIntent(open).setOngoing(true).addAction(Notification.Action.Builder(null, "停止", stop).build())
        startForeground(1, notification.build())
        running = true
        val currentRevision = ++revision
        launchPending = false
        monitor?.close(); monitor = null
        ScanSignal.resetInput()
        val settings = store.load(false)
        if (settings.listenerMode == ListenerMode.ROOT) {
            updateStatus("Root 连接中，请允许授权")
            lateinit var created: RootScanMonitor
            created = RootScanMonitor(
                onKey = { pressed ->
                    if (currentRevision == revision && store.isStandbyEnabled()) {
                        val changed = ScanSignal.update(pressed)
                        if (pressed && changed && !ScanSignal.captureOpening && !launchPending && (!ScanSignal.appForeground || !ScanSignal.hasListener())) {
                            launchPending = true
                            launchWorker.execute {
                                val launched = created.launchTranslator()
                                android.os.Handler(mainLooper).post {
                                    if (currentRevision == revision) {
                                        launchPending = false
                                        if (!launched) updateStatus("Root 唤起失败，请检查 Magisk 授权")
                                    }
                                }
                            }
                        }
                    }
                },
                onFailure = { message -> if (currentRevision == revision) { ScanSignal.resetInput(); updateStatus(message) } },
                onReady = { if (currentRevision == revision) {
                    ScanSignal.reportRootGranted()
                    updateStatus("扫描头已连接，按下开始")
                } }
            )
            monitor = created
            created.start(settings.scanScanCodes)
        } else {
            val component = ComponentName(this, ScanAccessibilityService::class.java)
            val enabled = Settings.Secure.getString(contentResolver, Settings.Secure.ENABLED_ACCESSIBILITY_SERVICES)
                .orEmpty().split(':').any { ComponentName.unflattenFromString(it) == component }
            updateStatus(if (enabled) "无障碍待命中，按扫描头开始" else "请在设置中启用无障碍扫描键监听")
        }
        return START_STICKY
    }
    private fun updateStatus(value: String) {
        ScanSignal.setStatus(value)
        getSystemService(NotificationManager::class.java).notify(1, notification.setContentText(value).build())
    }
    override fun onDestroy() {
        running = false
        revision++; monitor?.close(); monitor = null
        launchWorker.shutdownNow(); ScanSignal.resetInput(); ScanSignal.setStatus("后台已关闭")
        stopForeground(true); super.onDestroy()
    }
    override fun onBind(intent: Intent?): IBinder? = null
    companion object {
        const val STOP = "xusu616.vormor.scantranslate.STOP"
        private const val CHANNEL = "scan_standby"
        @Volatile var running = false
            private set
    }
}
