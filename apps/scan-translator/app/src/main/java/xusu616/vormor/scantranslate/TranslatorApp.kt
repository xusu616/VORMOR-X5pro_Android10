package xusu616.vormor.scantranslate

import android.app.Activity
import android.app.Application
import android.os.Bundle
import android.widget.Toast
import xusu616.vormor.scantranslate.service.RootStatusBarController

class TranslatorApp : Application(), Application.ActivityLifecycleCallbacks {
    private var resumed = 0
    private var foregroundActivity: Activity? = null
    private var statusBar: RootStatusBarController? = null
    override fun onCreate() {
        super.onCreate()
        AppLog.configure(xusu616.vormor.scantranslate.config.DiagnosticSettingsStore(this).load())
        registerActivityLifecycleCallbacks(this)
        ScanSignal.addRootListener(::holdStatusBar)
    }
    override fun onActivityResumed(activity: Activity) {
        resumed++; ScanSignal.appForeground = true
        foregroundActivity = activity
        if (usesImmersiveWorkspace(activity)) {
            Ui.immersive(activity)
            holdStatusBar()
        }
    }
    override fun onActivityPaused(activity: Activity) {
        resumed--; ScanSignal.appForeground = resumed > 0
        if (foregroundActivity === activity) {
            foregroundActivity = null
            statusBar?.close(); statusBar = null
        }
    }
    private fun holdStatusBar() {
        val activity = foregroundActivity
        if (!ScanSignal.rootAuthorized || statusBar != null ||
            !usesImmersiveWorkspace(activity)) return
        statusBar = RootStatusBarController(this) { message ->
            AppLog.w("RootStatusBar") { message }
            Toast.makeText(this, message, Toast.LENGTH_LONG).show()
        }.also { it.start() }
    }
    private fun usesImmersiveWorkspace(activity: Activity?): Boolean =
        activity is MainActivity || activity is MenuActivity || activity is SettingsActivity ||
            activity is ScanCaptureReviewActivity || activity is ImageTranslateActivity || activity is ImageCameraActivity ||
            activity is VocabularyActivity || activity is StudyActivity || activity is TtsSettingsActivity || activity is UpdateActivity ||
            activity is VocabularyImportActivity || activity is VocabularyLibrariesActivity || activity is QuizReviewActivity
    override fun onActivityCreated(activity: Activity, savedInstanceState: Bundle?) = Unit
    override fun onActivityStarted(activity: Activity) = Unit
    override fun onActivityStopped(activity: Activity) = Unit
    override fun onActivitySaveInstanceState(activity: Activity, outState: Bundle) = Unit
    override fun onActivityDestroyed(activity: Activity) = Unit
}
