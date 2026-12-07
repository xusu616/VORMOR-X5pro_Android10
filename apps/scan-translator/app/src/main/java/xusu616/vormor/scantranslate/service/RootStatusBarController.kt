package xusu616.vormor.scantranslate.service

import xusu616.vormor.scantranslate.AppLog
import android.content.Context
import android.os.Handler
import android.os.Looper
import android.os.Process as AndroidProcess
import java.io.IOException

/** One foreground lease. Create after Root authorization; close on Activity pause. */
class RootStatusBarController(
    context: Context,
    private val onFailure: (String) -> Unit
) : AutoCloseable {
    private val apkPath = context.applicationInfo.sourceDir
    private val userId = AndroidProcess.myUid() / 100_000
    private val mainHandler = Handler(Looper.getMainLooper())
    private val lock = Any()
    private var started = false
    private var closed = false
    private var rootProcess: Process? = null
    private val launchTimeout = Runnable {
        if (!isClosed()) onFailure("Root 状态栏防误触启动超时；未改变持久系统设置")
        close()
    }

    /** UI-thread call. Root startup and Binder access run on a separate thread. */
    fun start() {
        synchronized(lock) {
            check(!started && !closed) { "A status bar lease can only be started once" }
            started = true
        }
        mainHandler.postDelayed(launchTimeout, 10_000)
        Thread(::runLease, "ScanStatusBarRoot").start()
    }

    private fun runLease() {
        var created: Process? = null
        var ready = false
        var diagnostic = ""
        try {
            val process = synchronized(lock) {
                if (closed) return
                ProcessBuilder("su", "-c", command(apkPath, userId))
                    .redirectErrorStream(true).start().also { rootProcess = it }
            }
            created = process
            process.inputStream.bufferedReader().use { reader ->
                while (true) {
                    val line = reader.readLine() ?: break
                    when (line) {
                        "STATUSBAR_CAPABLE" -> synchronized(lock) {
                            if (!closed) {
                                process.outputStream.write("hold\n".toByteArray(Charsets.UTF_8))
                                process.outputStream.flush()
                            }
                        }
                        "STATUSBAR_READY" -> {
                            ready = true
                            mainHandler.removeCallbacks(launchTimeout)
                        }
                        "STATUSBAR_RELEASED" -> AppLog.d(TAG) { "Foreground Binder restriction released" }
                        else -> if (line.isNotBlank()) diagnostic = line
                    }
                }
            }
            if (!isClosed()) {
                val reason = if (ready) "Root 状态栏防误触已结束" else "Root 状态栏接口不可用"
                reportFailure(if (diagnostic.isEmpty()) reason else "$reason：$diagnostic")
            }
        } catch (failure: IOException) {
            if (!isClosed()) reportFailure("Root 状态栏控制管道失败：${failure.message}")
        } catch (failure: SecurityException) {
            if (!isClosed()) reportFailure("系统拒绝启动 Root 状态栏控制：${failure.message}")
        } finally {
            mainHandler.removeCallbacks(launchTimeout)
            created?.destroy()
            synchronized(lock) { if (rootProcess === created) rootProcess = null }
        }
    }

    override fun close() {
        val owned = synchronized(lock) {
            if (closed) return
            closed = true
            rootProcess
        }
        mainHandler.removeCallbacks(launchTimeout)
        if (owned != null) {
            try {
                // EOF is the helper's release command and also occurs on app death.
                owned.outputStream.close()
            } catch (failure: IOException) {
                // The Root process may already have exited after denial or an
                // unsupported Binder interface. Its Binder death also releases.
                AppLog.d(TAG, failure) { "Root status bar control pipe was already closed" }
            }
        }
    }

    private fun isClosed(): Boolean = synchronized(lock) { closed }

    private fun reportFailure(message: String) {
        mainHandler.post { if (!isClosed()) onFailure(message) }
    }

    companion object {
        private const val TAG = "RootStatusBar"
        private fun shellQuote(value: String): String = "'" + value.replace("'", "'\\''") + "'"
        private fun command(apkPath: String, userId: Int): String =
            "CLASSPATH=${shellQuote(apkPath)} exec /system/bin/app_process /system/bin " +
                "xusu616.vormor.scantranslate.service.RootStatusBarMain hold $userId"
    }
}
