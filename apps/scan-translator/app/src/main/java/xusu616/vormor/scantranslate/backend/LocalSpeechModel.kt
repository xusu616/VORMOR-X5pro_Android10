package xusu616.vormor.scantranslate.backend

import xusu616.vormor.scantranslate.AppLog
import android.content.Context
import android.net.Uri
import android.os.Environment
import android.provider.DocumentsContract
import com.k2fsa.sherpa.onnx.OfflineTts
import com.k2fsa.sherpa.onnx.OfflineTtsConfig
import com.k2fsa.sherpa.onnx.OfflineTtsModelConfig
import com.k2fsa.sherpa.onnx.OfflineTtsVitsModelConfig
import java.io.File
import java.nio.file.Files
import java.nio.file.Path
import java.nio.file.SimpleFileVisitor
import java.nio.file.FileVisitResult
import java.nio.file.attribute.BasicFileAttributes
import java.security.MessageDigest
import java.util.UUID
import xusu616.vormor.scantranslate.config.TtsPreferences

/** All SAF reads and native model ownership belong to SpeechPlayer's single worker. */
internal class LocalSpeechModel(private val context: Context,
    private val storageDirectoryName: String = "tts-models"
) : AutoCloseable {
    private var model: OfflineTts? = null
    private var loadedIdentity: String? = null
    private val importCaches = mutableMapOf<File, LocalSpeechImportCache>()
    private val nativeGate = LocalSpeechModelGate()

    fun synthesize(settings: TtsPreferences, text: String, output: File, checkCancelled: () -> Unit) {
        checkCancelled()
        nativeGate.acquire()
        try {
            checkCancelled()
            synthesizeOwned(settings, text, output, checkCancelled)
            checkCancelled()
        } catch (failure: RequestCancelledException) {
            // Construction may ignore interruption; unload it before another owner can proceed.
            release()
            throw failure
        } finally {
            if (model == null) nativeGate.release()
        }
    }

    private fun synthesizeOwned(settings: TtsPreferences, text: String, output: File, checkCancelled: () -> Unit) {
        val chunks = SpeechTextChunks.partition(text)
        if (settings.localModelTreeUri.isBlank()) throw BackendException("请先选择已解压的 VITS 语音模型目录")
        checkCancelled()
        val managedDirectory: File?
        val documents: List<Document>
        val sourceSignature: String
        if (LocalSpeechModelReference.isManagedDefault(settings.localModelTreeUri)) {
            managedDirectory = File(context.filesDir, "tts-models/default-vits")
            documents = emptyList()
            sourceSignature = managedDirectorySignature(managedDirectory, checkCancelled)
        } else {
            val tree = Uri.parse(settings.localModelTreeUri)
            if (!DocumentsContract.isTreeUri(tree)) throw BackendException("请选择整个语音模型目录")
            managedDirectory = null
            documents = enumerate(tree, checkCancelled)
            sourceSignature = documents.joinToString("\n") { "${it.path}:${it.size}:${it.modified}" }
        }
        val identity = digest(settings.localModelTreeUri + "\n" + settings.model + "\n" + sourceSignature)
        if (loadedIdentity != identity) {
            // A missing managed model fails above; it never switches to SAF or external storage.
            val directory = managedDirectory ?: importModel(documents, identity, checkCancelled)
            val onnx = if (settings.model.isBlank()) {
                val candidates = directory.listFiles().orEmpty().filter { it.isFile && it.extension == "onnx" }
                if (candidates.size != 1) throw BackendException("模型目录须有一个 ONNX 文件；有多个时请在模型栏填写文件名")
                candidates.single()
            } else {
                safeName(settings.model)
                File(directory, settings.model)
            }
            val tokens = File(directory, "tokens.txt")
            val lexicon = File(directory, "lexicon.txt")
            if (!onnx.isFile || onnx.length() == 0L || !tokens.isFile || !lexicon.isFile ||
                tokens.length() == 0L || lexicon.length() == 0L) {
                throw BackendException("此离线模式需要 VITS ONNX、tokens.txt 和 lexicon.txt；可使用官方 vits-melo-tts-zh_en")
            }
            releaseModel()
            checkCancelled()
            val rules = directory.listFiles().orEmpty().filter { it.isFile && it.extension == "fst" }
                .sortedBy { it.name }.joinToString(",") { it.absolutePath }
            model = try {
                OfflineTts(config = OfflineTtsConfig(
                    model = OfflineTtsModelConfig(
                        vits = OfflineTtsVitsModelConfig(model = onnx.absolutePath,
                            tokens = tokens.absolutePath, lexicon = lexicon.absolutePath),
                        numThreads = 2, provider = "cpu", debug = false),
                    ruleFsts = rules, maxNumSentences = 1
                ))
            } catch (_: IllegalArgumentException) {
                throw BackendException("VITS 模型无法加载，请使用完整、兼容 sherpa-onnx 的模型包")
            }
            loadedIdentity = identity
        }
        checkCancelled()
        val owned = checkNotNull(model)
        val speaker = settings.voice.ifBlank { "0" }.toIntOrNull()
            ?: throw BackendException("离线音色请填写模型的数字 speaker ID，默认 0")
        if (speaker !in 0 until owned.numSpeakers()) throw BackendException("此模型没有所选 speaker ID")
        val sampleRate = owned.sampleRate()
        if (sampleRate <= 0 || sampleRate > Int.MAX_VALUE / 2) throw BackendException("离线模型返回了无效采样率")
        SpeechWaveOutput(output, sampleRate).use { wave ->
            for (chunk in chunks) {
                checkCancelled()
                if (chunk.isBlank()) continue
                val callback = NativeSpeechCallback(MAX_CHUNK_SAMPLES, checkCancelled)
                // generateWithCallback still returns the complete audio array. Restrict
                // each invocation, then stream that bounded array into the same WAV.
                val audio = owned.generateWithCallback(chunk, sid = speaker, callback = callback)
                checkCancelled()
                if (callback.overBudget || audio.samples.size > MAX_CHUNK_SAMPLES) throw BackendException("离线模型单段音频超过内存预算，请缩短文字或更换适合此设备的模型")
                if (audio.samples.isEmpty()) throw BackendException("离线模型没有生成音频；请检查文字是否在模型词典中")
                check(audio.sampleRate == sampleRate) { "A single TTS model changed its output sample rate" }
                wave.append(audio.samples, checkCancelled)
            }
            checkCancelled()
            wave.finish()
        }
    }

    fun release() {
        try { releaseModel() } finally { nativeGate.release() }
    }

    private fun releaseModel() {
        model?.release()
        model = null
        loadedIdentity = null
    }

    /** The worker calls close after synthesis exits; release alone keeps reusable imported files. */
    override fun close() {
        try { release() } finally {
            for (cache in importCaches.values) {
                if (!cache.deleteOwnedDirectory()) {
                    AppLog.w("LocalSpeechModel") { "Unable to remove owned model import cache" }
                }
            }
            importCaches.clear()
        }
    }

    private data class Document(val uri: Uri, val path: String, val directory: Boolean,
        val size: Long, val modified: Long)

    /** Read-only model inventory. Apps2SD may own the parent filesDir mapping. */
    private fun managedDirectorySignature(directory: File, checkCancelled: () -> Unit): String {
        if (Files.isSymbolicLink(directory.toPath())) throw BackendException("应用内语音模型目录不能是链接")
        if (!directory.isDirectory) throw BackendException("应用内 default-vits 模型尚未部署，请先安装模型或手动选择 SAF 目录")
        val root = directory.toPath()
        val entries = mutableListOf<String>()
        var totalBytes = 0L
        Files.walkFileTree(root, object : SimpleFileVisitor<Path>() {
            override fun preVisitDirectory(dir: Path, attrs: BasicFileAttributes): FileVisitResult {
                checkCancelled()
                if (root.relativize(dir).nameCount > 16) throw BackendException("应用内语音模型目录层级过多")
                return FileVisitResult.CONTINUE
            }

            override fun visitFile(file: Path, attrs: BasicFileAttributes): FileVisitResult {
                checkCancelled()
                if (Files.isSymbolicLink(file) || !attrs.isRegularFile) throw BackendException("应用内语音模型包含链接或非普通文件")
                totalBytes += attrs.size()
                if (totalBytes > MAX_MODEL_BYTES) throw BackendException("应用内语音模型超过 512 MiB，请使用适合此 ARMv7 设备的 VITS 模型")
                entries += "${root.relativize(file)}:${attrs.size()}:${attrs.lastModifiedTime().toMillis()}"
                if (entries.size > 20_000) throw BackendException("应用内语音模型文件数过多")
                return FileVisitResult.CONTINUE
            }
        })
        if (entries.isEmpty()) throw BackendException("应用内 default-vits 模型目录为空")
        return entries.sorted().joinToString("\n")
    }

    private fun enumerate(tree: Uri, checkCancelled: () -> Unit): List<Document> {
        val result = mutableListOf<Document>()
        fun visit(parent: String, prefix: String, depth: Int) {
            checkCancelled()
            if (depth > 16 || result.size > 20_000) throw BackendException("模型目录层级或文件数过多，请选择单个已解压模型目录")
            val children = DocumentsContract.buildChildDocumentsUriUsingTree(tree, parent)
            val projection = arrayOf(DocumentsContract.Document.COLUMN_DOCUMENT_ID,
                DocumentsContract.Document.COLUMN_DISPLAY_NAME, DocumentsContract.Document.COLUMN_MIME_TYPE,
                DocumentsContract.Document.COLUMN_SIZE, DocumentsContract.Document.COLUMN_LAST_MODIFIED)
            val descendants = mutableListOf<Pair<String, String>>()
            val cursor = context.contentResolver.query(children, projection, null, null, null)
                ?: throw BackendException("无法读取模型目录，请重新授权目录访问")
            cursor.use {
                while (it.moveToNext()) {
                    checkCancelled()
                    val id = it.getString(0) ?: throw BackendException("模型目录返回了无效文件")
                    val name = it.getString(1) ?: throw BackendException("模型目录返回了无效文件名")
                    safeName(name)
                    val path = prefix + name
                    val directory = it.getString(2) == DocumentsContract.Document.MIME_TYPE_DIR
                    result += Document(DocumentsContract.buildDocumentUriUsingTree(tree, id), path,
                        directory, it.getLong(3), it.getLong(4))
                    if (result.size > 20_000) throw BackendException("模型目录文件数过多，请选择单个已解压模型目录")
                    if (directory) descendants += id to "$path/"
                }
            }
            descendants.forEach { (id, path) -> visit(id, path, depth + 1) }
        }
        visit(DocumentsContract.getTreeDocumentId(tree), "", 0)
        if (result.isEmpty()) throw BackendException("语音模型目录为空")
        if (result.filterNot { it.directory }.sumOf { it.size } > MAX_MODEL_BYTES) {
            throw BackendException("模型目录超过 512 MiB，请选择适合此 ARMv7 设备的单个 VITS 模型")
        }
        if (result.map { it.path }.distinct().size != result.size) throw BackendException("模型目录返回了重复文件名")
        return result.sortedBy { it.path }
    }

    private fun importModel(documents: List<Document>, identity: String, checkCancelled: () -> Unit): File {
        val external = context.getExternalFilesDirs(storageDirectoryName).filterNotNull()
            .filter { Environment.getExternalStorageState(it) == Environment.MEDIA_MOUNTED }
        val externalBase = external.firstOrNull { Environment.isExternalStorageRemovable(it) }
            ?: external.firstOrNull()
            ?: throw BackendException("应用私有外部存储未挂载，请接入内存卡后重试")
        if (Files.isSymbolicLink(externalBase.toPath())) throw BackendException("语音模型存储目录是链接，已停止导入")
        val root = externalBase.canonicalFile
        val base = importCaches.getOrPut(root) { LocalSpeechImportCache(root) }.directory
        if (Files.isSymbolicLink(base.toPath())) throw BackendException("语音模型存储目录是链接，已停止导入")
        if (!base.isDirectory && !base.mkdirs()) throw BackendException("无法创建语音模型目录")
        val current = File(base, "current-vits")
        if (Files.isSymbolicLink(current.toPath())) throw BackendException("语音模型存储目录是链接，已停止导入")
        if (current.exists()) rejectLinks(current)
        base.listFiles().orEmpty().filter { it.name.matches(Regex("\\.import-[0-9a-f-]{36}")) }
            .forEach { removeOwnedDirectory(it, base) }
        if (File(current, ".source-identity").takeIf { it.isFile }?.readText() == identity) return current
        val staging = File(base, ".import-${UUID.randomUUID()}")
        if (!staging.mkdir()) throw BackendException("无法创建模型导入缓存")
        var retained = false
        try {
            var total = 0L
            val buffer = ByteArray(64 * 1024)
            for (document in documents) {
                checkCancelled()
                val target = File(staging, document.path)
                if (document.directory) {
                    if (!target.isDirectory && !target.mkdirs()) throw BackendException("无法创建模型子目录")
                    continue
                }
                if (!target.parentFile!!.isDirectory && !target.parentFile!!.mkdirs()) throw BackendException("无法创建模型子目录")
                val input = context.contentResolver.openInputStream(document.uri)
                    ?: throw BackendException("无法读取语音模型文件")
                input.use { source ->
                    target.outputStream().use { sink ->
                        while (true) {
                            checkCancelled()
                            val count = source.read(buffer)
                            if (count < 0) break
                            total += count
                            if (total > MAX_MODEL_BYTES) throw BackendException("模型实际大小超过 512 MiB，已停止导入")
                            sink.write(buffer, 0, count)
                        }
                    }
                }
                if (document.size > 0 && target.length() != document.size) throw BackendException("模型文件读取不完整，请重新导入")
            }
            File(staging, ".source-identity").writeText(identity)
            checkCancelled()
            val old = File(base, ".replaced-${UUID.randomUUID()}")
            if (current.exists() && !current.renameTo(old)) throw BackendException("无法替换应用自己的语音模型缓存")
            if (!staging.renameTo(current)) {
                if (old.exists()) old.renameTo(current)
                throw BackendException("无法完成语音模型导入")
            }
            retained = true
            removeOwnedDirectory(old, base)
            return current
        } finally {
            if (!retained) removeOwnedDirectory(staging, base)
        }
    }

    private fun rejectLinks(directory: File) {
        Files.walkFileTree(directory.toPath(), object : SimpleFileVisitor<Path>() {
            override fun visitFile(file: Path, attrs: BasicFileAttributes): FileVisitResult {
                if (Files.isSymbolicLink(file)) throw BackendException("应用语音模型缓存含链接，请重新导入完整模型")
                return FileVisitResult.CONTINUE
            }
        })
    }

    /** Never follow a link when removing only our generated staging/replacement directories. */
    private fun removeOwnedDirectory(directory: File, base: File) {
        val path = directory.toPath().toAbsolutePath().normalize()
        check(path.parent == base.toPath().toAbsolutePath().normalize() &&
            (directory.name.startsWith(".import-") || directory.name.startsWith(".replaced-")))
        if (!Files.exists(path, java.nio.file.LinkOption.NOFOLLOW_LINKS)) return
        Files.walkFileTree(path, object : SimpleFileVisitor<Path>() {
            override fun visitFile(file: Path, attrs: BasicFileAttributes): FileVisitResult {
                Files.delete(file)
                return FileVisitResult.CONTINUE
            }
            override fun postVisitDirectory(dir: Path, failure: java.io.IOException?): FileVisitResult {
                if (failure != null) throw failure
                Files.delete(dir)
                return FileVisitResult.CONTINUE
            }
        })
    }

    private fun safeName(name: String) {
        if (name.isBlank() || name == "." || name == ".." || name == ".source-identity" ||
            name.any { it == '/' || it == '\\' || it == '\u0000' }) {
            throw BackendException("模型目录含无效文件名，已停止导入")
        }
    }

    private fun digest(value: String): String = MessageDigest.getInstance("SHA-256")
        .digest(value.toByteArray(Charsets.UTF_8)).joinToString("") { "%02x".format(it) }

    companion object {
        private const val MAX_MODEL_BYTES = 512L * 1024 * 1024
        private const val MAX_CHUNK_SAMPLES = 2 * 1024 * 1024 // 8 MiB Java float audio per native call.
    }
}
