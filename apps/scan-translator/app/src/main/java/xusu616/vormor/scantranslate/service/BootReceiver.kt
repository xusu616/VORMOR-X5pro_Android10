package xusu616.vormor.scantranslate.service

import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import xusu616.vormor.scantranslate.config.SettingsStore

class BootReceiver : BroadcastReceiver() {
    override fun onReceive(context: Context, intent: Intent) {
        if (intent.action == Intent.ACTION_BOOT_COMPLETED && SettingsStore(context).isStandbyEnabled())
            context.startForegroundService(Intent(context, StandbyService::class.java))
    }
}
