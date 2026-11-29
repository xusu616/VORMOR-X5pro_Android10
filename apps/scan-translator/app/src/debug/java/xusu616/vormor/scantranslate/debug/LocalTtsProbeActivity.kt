package xusu616.vormor.scantranslate.debug

import android.app.Activity
import android.content.Intent
import android.os.Bundle
import android.os.Debug
import android.os.Handler
import android.os.Looper
import android.os.SystemClock
import android.widget.TextView
import java.io.File
import java.io.IOException
import java.io.RandomAccessFile
import java.security.MessageDigest
import java.util.UUID
import java.util.concurrent.Executors
import java.util.concurrent.Future
import java.util.concurrent.atomic.AtomicLong
import org.json.JSONObject
import xusu616.vormor.scantranslate.backend.BackendException
import xusu616.vormor.scantranslate.backend.LocalSpeechModel
import xusu616.vormor.scantranslate.backend.RequestCancelledException
import xusu616.vormor.scantranslate.backend.SpeechAudioFile
import xusu616.vormor.scantranslate.config.TtsKind
import xusu616.vormor.scantranslate.config.TtsPreferences
import xusu616.vormor.scantranslate.config.TtsSettingsStore

/** Short native-only diagnostic in :ttsprobe; no production settings, OCR or network. */
class LocalTtsProbeActivity : Activity() {
    private val main = Handler(Looper.getMainLooper())
    private val generation = AtomicLong()
    private val worker = PROBE_WORKER
    private var work: Future<*>? = null
    private lateinit var local: LocalSpeechModel
    private lateinit var label: TextView

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        local = LocalSpeechModel(applicationContext, storageDirectoryName = MODEL_DIRECTORY)
        label = TextView(this).apply { textSize = 16f; setPadding(12, 12, 12, 12) }
        setContentView(label)
        beginProbe(intent)
    }

    override fun onNewIntent(intent: Intent) {
        super.onNewIntent(intent)
        setIntent(intent)
        beginProbe(intent)
    }

    private fun beginProbe(request: Intent) {
        val token = generation.incrementAndGet()
        work?.cancel(true)
        val treeUri = request.getStringExtra("model_tree_uri").orEmpty()
        val modelFile = request.getStringExtra("model_file").orEmpty()
        val speaker = request.getStringExtra("speaker") ?: "0"
        label.text = "正在独立进程验证本地中英语音模型，不自动播放…"
        work = worker.submit {
            val started = SystemClock.elapsedRealtime()
            val report = JSONObject().put("session_id", UUID.randomUUID().toString())
                .put("success", false).put("settings_namespace", SETTINGS_NAMESPACE)
                .put("model_cache_directory", MODEL_DIRECTORY).put("cloud_requests", 0)
                .put("automatically_played", false).put("stage", "prepare")
            val directory = File(cacheDir, "tts-probe")
            val partial = File(directory, "probe.part")
            val audio = File(directory, "probe.wav")
            val reportFile = File(directory, "result.json")
            var outOfMemory = false
            try {
                checkCancelled(token)
                if (!directory.isDirectory && !directory.mkdirs()) throw IOException("Cannot create diagnostic cache")
                for (file in listOf(partial, audio, reportFile)) {
                    if (file.exists() && !file.delete()) throw IOException("Cannot replace diagnostic output")
                }
                if (treeUri.isBlank()) throw BackendException("诊断必须显式传入已授权的 model_tree_uri")
                val store = TtsSettingsStore(applicationContext,
                    namespace = SETTINGS_NAMESPACE, keyAlias = KEY_ALIAS)
                store.save(TtsPreferences(kind = TtsKind.LOCAL_MODEL,
                    model = modelFile, voice = speaker, localModelTreeUri = treeUri), writeSecrets = false)
                val preferences = store.load(includeSecrets = false)
                check(preferences.kind == TtsKind.LOCAL_MODEL && preferences.localModelTreeUri == treeUri)
                checkCancelled(token)
                report.put("memory_before", memorySnapshot()).put("stage", "native_synthesis")
                local.synthesize(preferences, TEST_TEXT, partial) { checkCancelled(token) }
                checkCancelled(token)
                report.put("memory_after_synthesis", memorySnapshot()).put("stage", "validate_audio")
                SpeechAudioFile.validate(partial, wav = true)
                val sampleRate = readSampleRate(partial)
                val samples = (partial.length() - 44) / 2
                val hash = sha256(partial, token)
                checkCancelled(token)
                if (!partial.renameTo(audio)) throw IOException("Cannot publish diagnostic audio")
                report.put("success", true).put("stage", "complete")
                    .put("audio_file", audio.absolutePath).put("audio_bytes", audio.length())
                    .put("audio_sha256", hash).put("sample_rate", sampleRate)
                    .put("samples", samples).put("duration_ms", samples * 1000 / sampleRate)
                    .put("model_file", modelFile).put("speaker", speaker)
            } catch (_: RequestCancelledException) {
                report.put("cancelled", true)
            } catch (failure: BackendException) {
                report.put("failure", failure.message)
            } catch (_: IOException) {
                report.put("failure", "本地模型或诊断输出读取失败，请检查模型完整性和可用空间")
            } catch (_: SecurityException) {
                report.put("failure", "模型目录没有读取授权，请先授予 SAF 目录权限")
            } catch (_: LinkageError) {
                report.put("failure", "此 APK 的 sherpa-onnx 原生库无法在当前 ABI 上加载")
            } catch (_: OutOfMemoryError) {
                // Defer report allocations until finally has released the native model.
                outOfMemory = true
            } finally {
                local.release()
                partial.delete()
                if (outOfMemory) {
                    audio.delete()
                    report.put("success", false).put("out_of_memory", true)
                        .put("failure", "内存不足，本地语音诊断已停止；不会重试或改用云端服务")
                } else {
                    report.put("memory_after_release", memorySnapshot())
                }
                report.put("elapsed_ms", SystemClock.elapsedRealtime() - started)
                try {
                    if (directory.isDirectory) reportFile.writeText(report.toString(2))
                    main.post { if (token == generation.get() && !isDestroyed) label.text = report.toString(2) }
                } catch (_: IOException) {
                    main.post { if (token == generation.get() && !isDestroyed) label.text = "无法保存本地语音诊断报告" }
                }
            }
        }
    }

    override fun onDestroy() {
        generation.incrementAndGet()
        work?.cancel(true)
        // Native ownership stays with the worker until an in-flight call has returned.
        worker.execute { local.close() }
        main.removeCallbacksAndMessages(null)
        super.onDestroy()
    }

    private fun checkCancelled(token: Long) {
        if (token != generation.get() || Thread.currentThread().isInterrupted) throw RequestCancelledException()
    }

    private fun memorySnapshot(): JSONObject {
        val runtime = Runtime.getRuntime()
        val memory = Debug.MemoryInfo()
        Debug.getMemoryInfo(memory)
        return JSONObject().put("java_used_bytes", runtime.totalMemory() - runtime.freeMemory())
            .put("java_max_bytes", runtime.maxMemory())
            .put("native_heap_bytes", Debug.getNativeHeapAllocatedSize()).put("total_pss_kib", memory.totalPss)
    }

    private fun readSampleRate(file: File): Long = RandomAccessFile(file, "r").use {
        it.seek(24)
        var result = 0L
        repeat(4) { offset -> result = result or (it.readUnsignedByte().toLong() shl (offset * 8)) }
        check(result > 0)
        result
    }

    private fun sha256(file: File, token: Long): String {
        val digest = MessageDigest.getInstance("SHA-256")
        file.inputStream().use { input ->
            val buffer = ByteArray(32 * 1024)
            while (true) {
                checkCancelled(token)
                val count = input.read(buffer)
                if (count < 0) break
                digest.update(buffer, 0, count)
            }
        }
        return digest.digest().joinToString("") { "%02x".format(it) }
    }

    companion object {
        // Process ownership: a recreated Activity must wait for the old producer and
        // its release before touching the same fixed diagnostic output files.
        private val PROBE_WORKER = Executors.newSingleThreadExecutor { task -> Thread(task, "local-tts-probe") }
        private const val SETTINGS_NAMESPACE = "tts_probe_settings"
        private const val KEY_ALIAS = "xusu616.vormor.scantranslate.tts-probe-secrets.v1"
        private const val MODEL_DIRECTORY = "tts-probe-models"
        private const val TEST_TEXT = "你好，世界。Hello world."
    }
}
