package xusu616.vormor.scantranslate.debug

import android.app.Activity
import android.app.Application
import android.content.Intent
import android.os.Bundle
import android.os.Handler
import android.os.Looper
import android.view.View
import android.view.ViewGroup
import android.widget.TextView
import org.json.JSONException
import org.json.JSONObject
import java.io.File
import java.io.IOException
import java.util.concurrent.Executors
import xusu616.vormor.scantranslate.MainActivity

/** Explicit debug restore of a prepared cache backup; never sends requests or changes preferences. */
class UiStateRestoreActivity : Activity() {
    private val mainHandler = Handler(Looper.getMainLooper())
    private val storage = Executors.newSingleThreadExecutor()
    private var active = true
    private var listening = false
    private var restoring = false
    private var reported = false
    private var backupSource = ""
    private var backupResult = ""

    private val callbacks = object : Application.ActivityLifecycleCallbacks {
        override fun onActivityResumed(activity: Activity) {
            if (activity !is MainActivity || restoring || reported) return
            restoring = true
            // Run after Main's resume and view setup, then update source before its result watcher.
            mainHandler.post {
                if (active && !reported) {
                    if (activity.isDestroyed) report("main_destroyed") else restore(activity)
                }
            }
        }
        override fun onActivityCreated(activity: Activity, state: Bundle?) = Unit
        override fun onActivityStarted(activity: Activity) = Unit
        override fun onActivityPaused(activity: Activity) = Unit
        override fun onActivityStopped(activity: Activity) = Unit
        override fun onActivitySaveInstanceState(activity: Activity, state: Bundle) = Unit
        override fun onActivityDestroyed(activity: Activity) = Unit
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        // A recreated helper must not repeat a restore already submitted by this launch.
        if (savedInstanceState != null) { finish(); return }
        setContentView(TextView(this).apply { text = "恢复覆盖更新前备份的原文和译文…" })
        storage.execute {
            try {
                val backup = JSONObject(File(cacheDir, BACKUP_FILE).readText())
                val source = backup.get("source")
                val result = backup.get("result")
                if (source !is String || result !is String || source.isBlank()) {
                    mainHandler.post { if (active) report("invalid_backup") }
                } else {
                    mainHandler.post { if (active) {
                        backupSource = source; backupResult = result
                        application.registerActivityLifecycleCallbacks(callbacks); listening = true
                        startActivity(Intent(this, MainActivity::class.java).addFlags(Intent.FLAG_ACTIVITY_REORDER_TO_FRONT))
                    } }
                }
            } catch (_: IOException) {
                mainHandler.post { if (active) report("backup_unreadable") }
            } catch (_: JSONException) {
                mainHandler.post { if (active) report("invalid_backup") }
            }
        }
    }

    private fun restore(activity: MainActivity) {
        val source = findText(activity.window.decorView, "扫描原文")
        val result = findText(activity.window.decorView, "翻译结果")
        if (source == null || result == null) { report("views_missing"); return }
        val existingSource = source.text.toString()
        val existingResult = result.text.toString()
        val resultPresent = existingResult.isNotBlank() && existingResult != RESULT_PLACEHOLDER
        if (existingSource.isNotBlank()) {
            // Never combine the backup translation with a different, already present source.
            report(if (resultPresent) "already_present" else "source_present", resultPreserved = resultPresent)
            return
        }
        source.text = backupSource
        // Setting source clears the result in Main's existing watcher. Preserve a real current result.
        result.text = if (resultPresent) existingResult else backupResult
        report("restored", resultPreserved = resultPresent)
    }

    private fun findText(view: View, description: String): TextView? {
        if (view is TextView && view.contentDescription?.toString() == description) return view
        if (view is ViewGroup) {
            for (index in 0 until view.childCount) {
                findText(view.getChildAt(index), description)?.let { return it }
            }
        }
        return null
    }

    private fun report(status: String, resultPreserved: Boolean = false) {
        if (reported) return
        reported = true
        stopListening()
        val json = JSONObject().put("status", status).put("restored", status == "restored")
            .put("already_present", status == "already_present").put("result_preserved", resultPreserved)
        storage.execute {
            try {
                File(cacheDir, RESULT_FILE).writeText(json.toString())
            } catch (_: IOException) {
                // Storage failure cannot be reported into the same unwritable cache.
                android.util.Log.e("UiStateRestore", "Unable to write restore result")
            } finally {
                mainHandler.post { if (active) finish() }
            }
        }
    }

    private fun stopListening() {
        if (listening) {
            application.unregisterActivityLifecycleCallbacks(callbacks)
            listening = false
        }
    }

    override fun onDestroy() {
        active = false
        stopListening()
        mainHandler.removeCallbacksAndMessages(null)
        storage.shutdown()
        super.onDestroy()
    }

    companion object {
        private const val BACKUP_FILE = "ui-update-backup.json"
        private const val RESULT_FILE = "ui-update-restore-result.json"
        private const val RESULT_PLACEHOLDER = "译文会显示在这里"
    }
}
