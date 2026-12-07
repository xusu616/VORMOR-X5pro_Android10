package xusu616.vormor.scantranslate.service

import xusu616.vormor.scantranslate.AppLog
import android.os.Handler
import android.os.Looper
import java.io.File
import java.io.IOException
import java.util.concurrent.TimeUnit

/**
 * Owns one Root keypad reader. The shell's control pipe stops its child without
 * relying on another key event to close getevent's stdout.
 */
class RootScanMonitor(
    private val onKey: (pressed: Boolean) -> Unit,
    private val onFailure: (message: String) -> Unit,
    private val onReady: () -> Unit = {}
) : AutoCloseable {
    private val mainHandler = Handler(Looper.getMainLooper())
    private val processLock = Any()
    @Volatile private var closed = false
    private var started = false
    private var monitorProcess: Process? = null
    private var launchProcess: Process? = null

    fun start(scanCodes: Set<Int>) {
        val selectedCodes = scanCodes.toSet()
        synchronized(processLock) {
            check(!started) { "RootScanMonitor.start() may be called only once" }
            check(!closed) { "RootScanMonitor is already closed" }
            started = true
        }
        if (selectedCodes.isEmpty() || selectedCodes.any { it !in 1..0xffff }) {
            reportFailure("扫描按键配置为空或超出 Linux event 编码范围")
            return
        }
        Thread({ readKeys(selectedCodes) }, "ScanKeyRootReader").start()
    }

    private fun readKeys(scanCodes: Set<Int>) {
        var process: Process? = null
        try {
            if (closed) return
            val deviceList = File("/proc/bus/input/devices").readText()
            val node = RootInputProtocol.scannerNode(deviceList)
            process = synchronized(processLock) {
                if (closed) return
                ProcessBuilder("su", "-c", monitorCommand(node))
                    .redirectErrorStream(true).start().also { monitorProcess = it }
            }
            var diagnostic = ""
            var ready = false
            process.inputStream.bufferedReader(Charsets.UTF_8).use { reader ->
                while (!closed) {
                    val line = reader.readLine() ?: break
                    if (closed) break
                    if (line == ROOT_READY) {
                        ready = true
                        mainHandler.post { if (!closed) onReady() }
                        continue
                    }
                    if (line.startsWith(ROOT_EXIT)) {
                        diagnostic = "扫描输入监听已退出，状态 " + line.removePrefix(ROOT_EXIT)
                        break
                    }
                    val pressed = RootInputProtocol.parseKey(line, scanCodes)
                    if (pressed != null) {
                        mainHandler.post { if (!closed) onKey(pressed) }
                    } else if (!RootInputProtocol.isEventLine(line) && line.isNotBlank()) {
                        diagnostic = line
                    }
                }
            }
            if (!closed) {
                val reason = if (ready) "Root 扫描监听已结束" else "Root 未授权或扫描输入不可用"
                reportFailure(if (diagnostic.isEmpty()) reason else reason + "：" + diagnostic)
            }
        } catch (failure: IOException) {
            if (!closed) reportFailure("读取扫描设备或启动 Root 监听失败：" + failure.message)
        } catch (failure: SecurityException) {
            if (!closed) reportFailure("系统拒绝访问扫描输入：" + failure.message)
        } catch (failure: IllegalArgumentException) {
            if (!closed) reportFailure(failure.message ?: "无法确定扫描输入设备")
        } finally {
            process?.let(::stopOwnedProcess)
            synchronized(processLock) {
                if (monitorProcess === process) monitorProcess = null
            }
        }
    }

    /** Call on the service's worker thread, not on the UI thread. */
    fun launchTranslator(): Boolean {
        var process: Process? = null
        try {
            process = synchronized(processLock) {
                if (closed) return false
                check(launchProcess == null) { "A Root launch is already running" }
                ProcessBuilder("su", "-c", LAUNCH_COMMAND)
                    .redirectErrorStream(true).start().also { launchProcess = it }
            }
            if (!process.waitFor(5, TimeUnit.SECONDS)) {
                reportFailure("Root 唤起翻译界面超时")
                return false
            }
            val output = process.inputStream.bufferedReader(Charsets.UTF_8).use { it.readText() }
            if (process.exitValue() != 0 || output.lineSequence().any { it.startsWith("Error:") }) {
                reportFailure("Root 无法打开翻译界面：" + output.trim())
                return false
            }
            return !closed
        } catch (failure: IOException) {
            if (!closed) reportFailure("Root 唤起失败：" + failure.message)
            return false
        } catch (failure: SecurityException) {
            if (!closed) reportFailure("系统拒绝 Root 唤起：" + failure.message)
            return false
        } catch (failure: InterruptedException) {
            Thread.currentThread().interrupt()
            if (!closed) reportFailure("Root 唤起任务被中断")
            return false
        } finally {
            process?.let(::stopOwnedProcess)
            synchronized(processLock) {
                if (launchProcess === process) launchProcess = null
            }
        }
    }

    private fun reportFailure(message: String) {
        mainHandler.post { if (!closed) onFailure(message) }
    }

    override fun close() {
        val owned = synchronized(processLock) {
            if (closed) return
            closed = true
            listOfNotNull(monitorProcess, launchProcess)
        }
        owned.forEach(::stopOwnedProcess)
    }

    private fun stopOwnedProcess(process: Process) {
        // Closing this pipe wakes only our shell's blocking control reader.
        // It can already be closed after Root denial or a child exit.
        try {
            process.outputStream.close()
        } catch (failure: IOException) {
            AppLog.d(TAG, failure) { "Owned Root control pipe was already closed" }
        }
        process.destroy()
    }

    private fun monitorCommand(node: String): String = "node=" + node + "\n" + """
        if [ "${'$'}(id -u)" != 0 ]; then
            echo "ROOT_ERROR:没有获得 Root 授权"
            exit 1
        fi
        if [ ! -r "${'$'}node" ]; then
            echo "ROOT_ERROR:扫描输入节点不可读"
            exit 1
        fi
        exec 3<&0
        echo ROOT_READY
        /system/bin/getevent -q "${'$'}node" &
        event_pid=${'$'}!
        event_state=${'$'}(/system/bin/cut -d ' ' -f4,22 "/proc/${'$'}event_pid/stat" 2>/dev/null)
        if [ -z "${'$'}event_state" ]; then
            wait "${'$'}event_pid"
            status=${'$'}?
            echo "ROOT_EXIT:${'$'}status"
            exit "${'$'}status"
        fi
        (
            IFS= read -r stop <&3 || :
            current=${'$'}(/system/bin/cut -d ' ' -f4,22 "/proc/${'$'}event_pid/stat" 2>/dev/null)
            if [ "${'$'}current" = "${'$'}event_state" ]; then
                /system/bin/kill -TERM "${'$'}event_pid" 2>/dev/null
            fi
        ) >/dev/null 2>&1 &
        control_pid=${'$'}!
        trap '/system/bin/kill -TERM "${'$'}control_pid" 2>/dev/null; wait "${'$'}control_pid" 2>/dev/null' EXIT
        trap '
            current=${'$'}(/system/bin/cut -d " " -f4,22 "/proc/${'$'}event_pid/stat" 2>/dev/null)
            if [ "${'$'}current" = "${'$'}event_state" ]; then
                /system/bin/kill -TERM "${'$'}event_pid" 2>/dev/null
            fi
            wait "${'$'}event_pid" 2>/dev/null
            exit 0
        ' HUP INT TERM
        wait "${'$'}event_pid"
        status=${'$'}?
        # wait has reaped getevent: never signal its PID from this path.
        trap - HUP INT TERM
        /system/bin/kill -TERM "${'$'}control_pid" 2>/dev/null
        wait "${'$'}control_pid" 2>/dev/null
        trap - EXIT
        echo "ROOT_EXIT:${'$'}status"
        exit "${'$'}status"
    """.trimIndent()

    companion object {
        private const val TAG = "RootScanMonitor"
        private const val ROOT_READY = "ROOT_READY"
        private const val ROOT_EXIT = "ROOT_EXIT:"
        // The native timeout also bounds am if the Java-owned su client is closed.
        private const val LAUNCH_COMMAND = "exec /system/bin/timeout 5 /system/bin/am start -n " +
            "xusu616.vormor.scantranslate/.MainActivity -a xusu616.vormor.scantranslate.SCAN --activity-reorder-to-front --activity-single-top"
    }
}
