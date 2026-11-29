package xusu616.vormor.scantranslate.backend

import android.content.Context
import android.os.Process
import java.io.File
import java.io.IOException
import java.nio.file.Files
import java.util.concurrent.TimeUnit
import xusu616.vormor.scantranslate.config.ModelStorage

/** Prepares only this application's model directories, on the OCR worker thread. */
internal class ModelDirectories(private val context: Context) {
    private val processLock = Any()
    private var rootProcess: java.lang.Process? = null

    fun resolve(storage: ModelStorage, checkCancelled: () -> Unit): File {
        if (storage == ModelStorage.INTERNAL) return File(context.noBackupFilesDir, "ocr-models")
        checkCancelled()
        checkSdMount()
        val application = File(SD_APPLICATION)
        val root = File(application, "ocr-models")
        val tessdata = File(root, "tessdata")
        val directories = listOf(application, root, tessdata)
        rejectLinks(directories)
        if (directories.all { it.isDirectory && it.canRead() && it.canWrite() }) return root
        val uid = Process.myUid()
        val quotedDirectories = directories.joinToString(" ") { quote(it.absolutePath) }
        val privateSource = quote(context.noBackupFilesDir.absolutePath)
        val command = """
            set -e
            [ "$(id -u)" = 0 ] || exit 11
            [ "$(/system/bin/getprop sys.apps2sd.mount_state)" = ready ] || exit 12
            found=0
            while read -r source target type options rest; do
                if [ "${'$'}target" = /data/sdext2 ]; then
                    [ "${'$'}source" = /dev/block/mmcblk1p3 ] && [ "${'$'}type" = ext4 ] || exit 12
                    case ",${'$'}options," in *,rw,*) ;; *) exit 12;; esac
                    found=$((found+1))
                fi
            done < /proc/mounts
            [ "${'$'}found" = 1 ] || exit 12
            for directory in $quotedDirectories; do
                [ ! -L "${'$'}directory" ] || exit 13
                if [ -e "${'$'}directory" ] && [ ! -d "${'$'}directory" ]; then exit 13; fi
            done
            /system/bin/mkdir -p $quotedDirectories
            for directory in $quotedDirectories; do
                [ ! -L "${'$'}directory" ] && [ -d "${'$'}directory" ] || exit 13
                /sbin/magisk --clone-attr $privateSource "${'$'}directory"
                /system/bin/chown $uid:$uid "${'$'}directory"
                /system/bin/chmod 0700 "${'$'}directory"
            done
            echo SD_MODEL_READY
        """.trimIndent()
        var process: java.lang.Process? = null
        try {
            process = synchronized(processLock) {
                checkCancelled()
                check(rootProcess == null) { "A model-directory Root request is already running" }
                ProcessBuilder("su", "-c", command).redirectErrorStream(true).start()
                    .also { rootProcess = it }
            }
            if (!process.waitFor(30, TimeUnit.SECONDS)) {
                throw BackendException("准备 SD 模型目录的 Root 授权超时；请授权，或在设置中选择内部存储")
            }
            checkCancelled()
            val output = process.inputStream.bufferedReader().use { it.readText() }
            if (process.exitValue() != 0 || !output.lineSequence().any { it == "SD_MODEL_READY" }) {
                val message = when (process.exitValue()) {
                    12 -> "SD 应用分区没有可写挂载，请在设置中选择内部存储"
                    13 -> "SD 模型目录含链接或冲突文件，已停止；请选择内部存储"
                    else -> "无法获得 Root 或准备 SD 模型目录，请检查授权，或在设置中选择内部存储"
                }
                throw BackendException(message)
            }
            checkSdMount()
            rejectLinks(directories)
            if (!directories.all { it.isDirectory && it.canRead() && it.canWrite() }) {
                throw BackendException("SD 模型目录仍不可读写，请在设置中选择内部存储")
            }
            return root
        } catch (_: InterruptedException) {
            Thread.currentThread().interrupt()
            throw RequestCancelledException()
        } catch (failure: BackendException) {
            throw failure
        } catch (_: IOException) {
            checkCancelled()
            throw BackendException("无法启动或读取 Root 服务，请在设置中选择内部存储")
        } finally {
            synchronized(processLock) {
                if (rootProcess === process) rootProcess = null
            }
            process?.destroy()
        }
    }

    private fun checkSdMount() {
        val mounts = try { File("/proc/mounts").readLines() } catch (_: IOException) {
            throw BackendException("无法检查 SD 挂载，请在设置中选择内部存储")
        }
        val selected = mounts.map { it.split(Regex("\\s+")) }
            .filter { it.size >= 4 && it[1] == "/data/sdext2" }
        if (selected.size != 1 || selected[0][0] != "/dev/block/mmcblk1p3" ||
            selected[0][2] != "ext4" || "rw" !in selected[0][3].split(',')) {
            throw BackendException("SD 应用分区没有可写挂载，请在设置中选择内部存储")
        }
        val process = try {
            ProcessBuilder("/system/bin/getprop", "sys.apps2sd.mount_state").start()
        } catch (_: IOException) {
            throw BackendException("无法检查 SD 就绪状态，请在设置中选择内部存储")
        }
        try {
            if (!process.waitFor(2, TimeUnit.SECONDS) || process.exitValue() != 0 ||
                process.inputStream.bufferedReader().use { it.readText().trim() } != "ready") {
                throw BackendException("SD 应用分区未就绪，请在设置中选择内部存储")
            }
        } catch (_: InterruptedException) {
            Thread.currentThread().interrupt()
            throw RequestCancelledException()
        } finally {
            process.destroy()
        }
    }

    private fun rejectLinks(directories: List<File>) {
        if (directories.any { Files.isSymbolicLink(it.toPath()) || (it.exists() && !it.isDirectory) }) {
            throw BackendException("SD 模型目录含链接或冲突文件，已停止；请选择内部存储")
        }
    }

    fun cancel() {
        val owned = synchronized(processLock) { rootProcess }
        owned?.destroy()
    }

    private fun quote(value: String) = "'" + value.replace("'", "'\\''") + "'"

    companion object { private const val SD_APPLICATION = "/data/sdext2/scan-translator" }
}

