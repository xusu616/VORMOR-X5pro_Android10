package xusu616.vormor.scantranslate.speech

import xusu616.vormor.scantranslate.AppLog
import android.content.Context
import android.content.Intent
import android.media.AudioAttributes
import android.media.AudioFocusRequest
import android.media.AudioManager
import android.media.MediaPlayer
import android.os.Handler
import android.os.Looper
import android.speech.tts.TextToSpeech
import android.speech.tts.UtteranceProgressListener
import org.json.JSONException
import org.json.JSONObject
import java.io.File
import java.io.IOException
import java.io.InputStreamReader
import java.io.BufferedReader
import java.io.Reader
import java.net.HttpURLConnection
import java.net.URL
import java.security.MessageDigest
import java.util.Base64
import java.util.Locale
import java.util.concurrent.Executors
import java.util.concurrent.Future
import java.util.concurrent.atomic.AtomicLong
import xusu616.vormor.scantranslate.config.SecretStorageException
import xusu616.vormor.scantranslate.config.SettingsStore
import xusu616.vormor.scantranslate.config.TtsKind
import xusu616.vormor.scantranslate.config.TtsPreferences
import xusu616.vormor.scantranslate.config.TtsSettingsStore
import xusu616.vormor.scantranslate.backend.BackendException
import xusu616.vormor.scantranslate.backend.RequestCancelledException
import xusu616.vormor.scantranslate.backend.LocalSpeechModel
import xusu616.vormor.scantranslate.backend.SpeechProtocol
import xusu616.vormor.scantranslate.backend.SpeechRequest
import xusu616.vormor.scantranslate.backend.SeedSpeechProgress
import xusu616.vormor.scantranslate.backend.SpeechAudioFile
import xusu616.vormor.scantranslate.backend.SpeechKeyPolicy

enum class SpeechState { IDLE, PREPARING, PLAYING }

/** One utterance, one HTTP request, one cached audio file. UI callbacks run on main. */
class SpeechPlayer(context: Context,
    private val onState: (String) -> Unit,
    private val onError: (String) -> Unit
) : AutoCloseable {
    private val application = context.applicationContext
    private val main = Handler(Looper.getMainLooper())
    private val settingsStore = TtsSettingsStore(application)
    private val translationSettings = SettingsStore(application)
    private val worker = Executors.newSingleThreadExecutor { task -> Thread({
        android.os.Process.setThreadPriority(android.os.Process.THREAD_PRIORITY_BACKGROUND)
        task.run()
    }, "speech-player") }
    private val generation = AtomicLong()
    private val connectionLock = Any()
    private var connection: HttpURLConnection? = null
    private var work: Future<*>? = null
    private val local = LocalSpeechModel(application)
    private val cacheFiles = SpeechCacheFiles(File(application.cacheDir, "tts-audio"))
    private val cacheDirectory = cacheFiles.directory
    private val cacheFile = cacheFiles.audio
    private val partialFile = cacheFiles.partial
    // Only the worker reads or writes cachedIdentity and the audio cache.
    private var cachedIdentity: String? = null
    private var media: MediaPlayer? = null
    private var tts: TextToSpeech? = null
    private var ttsEngine = ""
    private var ttsReady = false
    private var ttsInitialization = 0L
    private var pendingSystem: PendingSystem? = null
    private var activeText: String? = null
    private var activePreferences: TtsPreferences? = null
    private var activeTranslationVersion: Int? = null
    private var closed = false
    private val audioManager = application.getSystemService(Context.AUDIO_SERVICE) as AudioManager
    private val audioAttributes = AudioAttributes.Builder()
        .setUsage(AudioAttributes.USAGE_MEDIA).setContentType(AudioAttributes.CONTENT_TYPE_SPEECH).build()
    private val audioFocus = AudioFocusRequest.Builder(AudioManager.AUDIOFOCUS_GAIN_TRANSIENT_MAY_DUCK)
        .setAudioAttributes(audioAttributes).setOnAudioFocusChangeListener({ change ->
            if (change == AudioManager.AUDIOFOCUS_LOSS || change == AudioManager.AUDIOFOCUS_LOSS_TRANSIENT) stop()
        }, main).build()
    private var hasFocus = false

    @Volatile var state: SpeechState = SpeechState.IDLE
        private set

    fun speak(text: String) = onMain { speakMain(text.trim()) }

    fun stop() = onMain { if (!closed) stopMain() }

    override fun close() = onMain {
        if (!closed) {
            closed = true
            stopMain(emitState = false)
            shutdownSystem()
            // Native resources are freed by their owner after any running generation exits.
            worker.execute {
                try { local.close() } finally {
                    if (!cacheFiles.deleteOwnedFiles()) {
                        AppLog.w("SpeechPlayer") { "Unable to remove owned speech cache" }
                    }
                }
            }
            worker.shutdown()
            main.removeCallbacksAndMessages(null)
        }
    }

    private fun speakMain(text: String) {
        if (closed) return
        if (text.isBlank()) { onError("没有可朗读的文字"); return }
        // Main reads only public fields for routing and repeated-click suppression.
        // Keystore decryption belongs to the same worker as its HTTP request.
        val preferences = settingsStore.load(includeSecrets = false)
        val reuseTranslationKey = preferences.reuseTranslationApiKey && SpeechKeyPolicy.supportsTranslationKeyReuse(preferences.kind)
        val translationVersion = if (reuseTranslationKey) translationSettings.configurationVersion() else null
        if (state != SpeechState.IDLE && activeText == text && activePreferences == preferences &&
            activeTranslationVersion == translationVersion) return
        stopMain(emitState = false)
        val token = generation.get()
        activeText = text
        activePreferences = preferences
        activeTranslationVersion = translationVersion
        changeState(SpeechState.PREPARING)
        if (preferences.kind == TtsKind.SYSTEM) {
            beginSystem(preferences, text, token)
            return
        }
        shutdownSystem()
        work = worker.submit {
            try {
                checkCancelled(token)
                val runtimePreferences = if (preferences.kind == TtsKind.LOCAL_MODEL) preferences else {
                    val decrypted = if (reuseTranslationKey) {
                        val api = translationSettings.loadApi()
                        checkCancelled(token)
                        if (translationSettings.configurationVersion() != translationVersion) {
                            throw BackendException("翻译配置已变化，请重新点击朗读")
                        }
                        SpeechKeyPolicy.resolve(preferences, api)
                    } else settingsStore.load()
                    checkCancelled(token)
                    if (settingsStore.load(includeSecrets = false) != preferences ||
                        decrypted.copy(apiKey = "") != preferences) throw BackendException("发音配置已变化，请重新点击朗读")
                    decrypted
                }
                if (!cacheDirectory.isDirectory && !cacheDirectory.mkdirs()) throw BackendException("无法创建语音缓存，请检查存储空间")
                val identity = identity(runtimePreferences, text)
                if (cachedIdentity != identity || !cacheFile.isFile) {
                    cachedIdentity = null
                    if (partialFile.exists() && !partialFile.delete()) throw BackendException("无法更新语音缓存")
                    val wav = runtimePreferences.kind in listOf(TtsKind.LOCAL_MODEL, TtsKind.DEEPSEEK_NATIVE)
                    if (runtimePreferences.kind == TtsKind.LOCAL_MODEL) {
                        local.synthesize(runtimePreferences, text, partialFile) { checkCancelled(token) }
                    } else {
                        download(SpeechProtocol.request(runtimePreferences, text), partialFile, token)
                    }
                    checkCancelled(token)
                    SpeechAudioFile.prepareForPlayback(partialFile, wav)
                    if (cacheFile.exists() && !cacheFile.delete()) throw BackendException("无法替换语音缓存")
                    if (!partialFile.renameTo(cacheFile)) throw BackendException("无法保存语音缓存")
                    cachedIdentity = identity
                }
                checkCancelled(token)
                main.post { if (isCurrent(token)) play(cacheFile, token) }
            } catch (_: RequestCancelledException) {
                // stop() already owns the UI transition; a cancelled request emits no error.
            } catch (failure: SecretStorageException) {
                report(token, failure.message ?: "无法读取语音密钥，请在发音设置中重新填写")
            } catch (failure: BackendException) {
                report(token, failure.message ?: "语音合成失败")
            } catch (_: IOException) {
                report(token, "无法读取语音或连接语音接口，请检查网络和存储后重试")
            } catch (_: SecurityException) {
                report(token, "语音模型目录授权失效，请重新选择目录")
            } catch (_: LinkageError) {
                report(token, "此 APK 的离线语音原生库无法运行，请安装包含 ARMv7 支持的版本")
            } catch (_: OutOfMemoryError) {
                cachedIdentity = null
                // This worker still owns native resources after the failed call unwinds.
                // Report only after releasing them; no retry or provider switch occurs.
                try { local.release() } finally {
                    report(token, "内存不足，语音合成已停止；请关闭占用内存的应用或使用更小的本地模型")
                }
            } finally {
                partialFile.delete()
            }
        }
    }

    private fun beginSystem(preferences: TtsPreferences, text: String, token: Long) {
        if (text.length > TextToSpeech.getMaxSpeechInputLength()) {
            finish(token, "文字超过系统 TTS 的单次上限，请缩短文字")
            return
        }
        val engines = application.packageManager.queryIntentServices(Intent(TextToSpeech.Engine.INTENT_ACTION_TTS_SERVICE), 0)
        if (engines.isEmpty()) { finish(token, "系统尚未安装 TTS 引擎，请先安装语音引擎及其语言数据"); return }
        if (preferences.enginePackage.isNotBlank() && engines.none { it.serviceInfo.packageName == preferences.enginePackage }) {
            finish(token, "所选系统 TTS 引擎未安装，请在发音设置中重新选择")
            return
        }
        pendingSystem = PendingSystem(text, token)
        if (tts != null && ttsEngine == preferences.enginePackage) {
            if (ttsReady) speakSystem()
            return
        }
        shutdownSystem()
        pendingSystem = PendingSystem(text, token)
        ttsEngine = preferences.enginePackage
        val initialization = ++ttsInitialization
        val listener = TextToSpeech.OnInitListener { status -> main.post {
            if (!closed && initialization == ttsInitialization) {
                if (status != TextToSpeech.SUCCESS) {
                    pendingSystem?.let { finish(it.token, "系统 TTS 引擎初始化失败，请检查已安装的语言数据") }
                    shutdownSystem()
                } else {
                    ttsReady = true
                    tts!!.setAudioAttributes(audioAttributes)
                    tts!!.setOnUtteranceProgressListener(object : UtteranceProgressListener() {
                        override fun onStart(utteranceId: String) = utterance(utteranceId) { changeState(SpeechState.PLAYING) }
                        override fun onDone(utteranceId: String) = utterance(utteranceId) { finish(utteranceId.toLong()) }
                        @Deprecated("Android callback")
                        override fun onError(utteranceId: String) = utterance(utteranceId) { finish(utteranceId.toLong(), "系统 TTS 无法朗读这段文字") }
                        override fun onError(utteranceId: String, errorCode: Int) = utterance(utteranceId) { finish(utteranceId.toLong(), "系统 TTS 朗读失败（$errorCode）") }
                        override fun onStop(utteranceId: String, interrupted: Boolean) = utterance(utteranceId) { finish(utteranceId.toLong()) }
                    })
                    speakSystem()
                }
            }
        } }
        tts = if (ttsEngine.isBlank()) TextToSpeech(application, listener)
            else TextToSpeech(application, listener, ttsEngine)
        main.postDelayed({
            if (!closed && initialization == ttsInitialization && !ttsReady) {
                pendingSystem?.let { finish(it.token, "系统语音引擎初始化超时，请检查引擎及语言数据") }
                shutdownSystem()
            }
        }, 30_000)
    }

    private fun speakSystem() {
        val pending = pendingSystem ?: return
        if (!isCurrent(pending.token)) return
        val owned = checkNotNull(tts)
        val locale = if (pending.text.codePoints().anyMatch { Character.UnicodeScript.of(it) == Character.UnicodeScript.HAN })
            Locale.SIMPLIFIED_CHINESE else Locale.US
        if (owned.setLanguage(locale) < 0) {
            finish(pending.token, "系统引擎缺少${if (locale == Locale.US) "英语" else "中文"}语音数据，请先安装对应语言")
            return
        }
        if (!requestFocus(pending.token)) return
        if (owned.speak(pending.text, TextToSpeech.QUEUE_FLUSH, null, pending.token.toString()) != TextToSpeech.SUCCESS) {
            finish(pending.token, "系统 TTS 拒绝了朗读请求")
        }
    }

    private fun utterance(id: String, action: () -> Unit) {
        val token = id.toLongOrNull() ?: return
        main.post { if (isCurrent(token)) action() }
    }

    private fun shutdownSystem() {
        ++ttsInitialization
        pendingSystem = null
        tts?.shutdown()
        tts = null
        ttsReady = false
    }

    private fun play(file: File, token: Long) {
        val owned = MediaPlayer()
        media = owned
        owned.setAudioAttributes(audioAttributes)
        owned.setOnPreparedListener {
            if (isCurrent(token) && media === owned && requestFocus(token)) {
                owned.start()
                changeState(SpeechState.PLAYING)
            }
        }
        owned.setOnCompletionListener { if (isCurrent(token)) finish(token) }
        owned.setOnErrorListener { _, _, _ ->
            if (isCurrent(token)) {
                worker.execute { cachedIdentity = null }
                finish(token, "语音音频无法播放，请检查接口返回的音频格式")
            }
            true
        }
        try {
            owned.setDataSource(file.absolutePath)
            owned.prepareAsync()
        } catch (_: IOException) {
            worker.execute { cachedIdentity = null }
            finish(token, "无法读取语音缓存")
        } catch (_: IllegalArgumentException) {
            worker.execute { cachedIdentity = null }
            finish(token, "语音接口返回了无法播放的音频")
        }
    }

    private fun requestFocus(token: Long): Boolean {
        if (hasFocus) return true
        hasFocus = audioManager.requestAudioFocus(audioFocus) == AudioManager.AUDIOFOCUS_REQUEST_GRANTED
        if (!hasFocus) finish(token, "暂时无法获得音频播放权限，请稍后重试")
        return hasFocus
    }

    private fun download(request: SpeechRequest, file: File, token: Long) {
        checkCancelled(token)
        val owned = URL(request.url).openConnection() as HttpURLConnection
        synchronized(connectionLock) {
            checkCancelled(token)
            connection = owned
        }
        try {
            owned.requestMethod = "POST"
            owned.instanceFollowRedirects = false
            owned.connectTimeout = 20_000
            owned.readTimeout = 60_000
            owned.doOutput = true
            owned.setRequestProperty("Content-Type", "application/json")
            request.headers.forEach { (key, value) -> owned.setRequestProperty(key, value) }
            val body = JSONObject(request.body).toString().toByteArray(Charsets.UTF_8)
            if (request.wav && body.size > 64 * 1024) throw BackendException("DeepSeek 语音请求超过 64 KiB，请缩短文字")
            owned.setFixedLengthStreamingMode(body.size)
            owned.outputStream.use { it.write(body) }
            checkCancelled(token)
            if (owned.responseCode !in 200..299) {
                // Error bodies may echo credentials or input; never forward them to UI/logs.
                throw BackendException("语音接口返回 HTTP ${owned.responseCode}，请检查发音配置或账户状态")
            }
            if (owned.contentLengthLong > MAX_AUDIO_BYTES) throw BackendException("语音音频过大，请缩短文字")
            owned.inputStream.use { input ->
                file.outputStream().use { output ->
                    if (request.seedStream) {
                        val progress = SeedSpeechProgress()
                        val reader = BufferedReader(InputStreamReader(input, Charsets.UTF_8), 32 * 1024)
                        var total = 0L
                        while (true) {
                            val line = readJsonLine(reader, token) ?: break
                            if (line.isBlank()) continue
                            val packet = try { JSONObject(line) } catch (_: JSONException) { throw BackendException("火山语音返回了无效 JSON 数据") }
                            val code = try { packet.getInt("code") } catch (_: JSONException) { throw BackendException("火山语音响应缺少状态码") }
                            progress.accept(code)
                            val data = packet.opt("data")
                            if (data != null && data != JSONObject.NULL) {
                                if (data !is String) throw BackendException("火山语音音频字段格式不正确")
                                val bytes = try { Base64.getDecoder().decode(data) } catch (_: IllegalArgumentException) { throw BackendException("火山语音音频编码不正确") }
                                total += bytes.size
                                if (total > MAX_AUDIO_BYTES) throw BackendException("语音音频过大，请缩短文字")
                                output.write(bytes)
                            }
                            if (progress.finished) break
                        }
                        progress.requireFinished()
                    } else {
                        val buffer = ByteArray(32 * 1024)
                        var total = 0L
                        while (true) {
                            checkCancelled(token)
                            val count = input.read(buffer)
                            if (count < 0) break
                            total += count
                            if (total > MAX_AUDIO_BYTES) throw BackendException("语音音频过大，请缩短文字")
                            output.write(buffer, 0, count)
                        }
                        if (owned.contentLengthLong >= 0 && total != owned.contentLengthLong) throw BackendException("语音音频读取不完整，请重新播放")
                    }
                }
            }
        } finally {
            synchronized(connectionLock) { if (connection === owned) connection = null }
            owned.disconnect()
        }
    }

    private fun readJsonLine(reader: Reader, token: Long): String? {
        val line = StringBuilder()
        while (true) {
            if ((line.length and 1023) == 0) checkCancelled(token)
            val value = reader.read()
            if (value < 0) return if (line.isEmpty()) null else line.toString()
            if (value == '\n'.code) return line.toString()
            if (line.length >= 4 * 1024 * 1024) throw BackendException("火山语音响应单条数据过大")
            line.append(value.toChar())
        }
    }

    private fun stopMain(emitState: Boolean = true) {
        generation.incrementAndGet()
        work?.cancel(true)
        work = null
        synchronized(connectionLock) { connection?.disconnect() }
        pendingSystem = null
        tts?.stop()
        releaseAudio()
        activeText = null
        activePreferences = null
        activeTranslationVersion = null
        if (emitState) changeState(SpeechState.IDLE) else state = SpeechState.IDLE
    }

    private fun releaseAudio() {
        media?.release()
        media = null
        if (hasFocus) audioManager.abandonAudioFocusRequest(audioFocus)
        hasFocus = false
    }

    private fun finish(token: Long, error: String? = null) {
        if (!isCurrent(token)) return
        releaseAudio()
        pendingSystem = null
        activeText = null
        activePreferences = null
        activeTranslationVersion = null
        changeState(SpeechState.IDLE)
        if (error != null) onError(error)
    }

    private fun report(token: Long, message: String) = main.post { if (isCurrent(token)) finish(token, message) }
    private fun isCurrent(token: Long) = !closed && activeText != null && token == generation.get()
    private fun checkCancelled(token: Long) {
        if (token != generation.get() || Thread.currentThread().isInterrupted) throw RequestCancelledException()
    }
    private fun changeState(next: SpeechState) {
        if (state != next) {
            state = next
            if (!closed) onState(when (next) {
                SpeechState.IDLE -> "发音待命"
                SpeechState.PREPARING -> "正在准备语音…"
                SpeechState.PLAYING -> "正在朗读…"
            })
        }
    }
    private fun onMain(action: () -> Unit) {
        if (Looper.myLooper() == Looper.getMainLooper()) action() else main.post(action)
    }
    private fun identity(preferences: TtsPreferences, text: String): String {
        val fields = listOf(text, preferences.kind.name, preferences.baseUrl, preferences.apiKey,
            preferences.model, preferences.voice, preferences.localModelTreeUri)
        val digest = MessageDigest.getInstance("SHA-256")
        fields.forEach { digest.update(it.toByteArray(Charsets.UTF_8)); digest.update(0.toByte()) }
        return digest.digest().joinToString("") { "%02x".format(it) }
    }
    private data class PendingSystem(val text: String, val token: Long)
    companion object { private const val MAX_AUDIO_BYTES = 64L * 1024 * 1024 }
}
