package xusu616.vormor.scantranslate.backend.update

import java.io.ByteArrayOutputStream
import java.io.Closeable
import java.io.File
import java.io.FileOutputStream
import java.io.IOException
import java.net.HttpURLConnection
import java.net.SocketTimeoutException
import java.net.URL
import java.net.UnknownHostException
import java.security.MessageDigest
import javax.net.ssl.SSLException
import xusu616.vormor.scantranslate.backend.BackendException
import xusu616.vormor.scantranslate.backend.RequestCancelledException

/** One request at a time per source; no account token is sent to release assets. */
internal class UpdateHttpClient : Closeable {
    @Volatile private var connection: HttpURLConnection? = null
    @Volatile private var cancelled = false
    private val lock = Any()

    fun read(url: URL, limit: Int): String = request(url) { active ->
        val output = ByteArrayOutputStream()
        active.inputStream.use { input ->
            val buffer = ByteArray(8192)
            while (true) {
                checkCancelled()
                val count = input.read(buffer)
                if (count < 0) break
                if (output.size().toLong() + count > limit) throw BackendException("更新元数据超出允许大小")
                output.write(buffer, 0, count)
            }
        }
        checkCancelled()
        output.toString(Charsets.UTF_8.name())
    }

    fun download(url: URL, manifest: ReleaseUpdateManifest, file: File, progress: (Long, Long) -> Unit) {
        request(url) { active ->
            val announced = active.contentLengthLong
            if (announced >= 0 && announced != manifest.bytes) throw BackendException("下载响应字节数与更新清单不一致")
            val digest = MessageDigest.getInstance("SHA-256")
            var bytes = 0L
            progress(0, manifest.bytes)
            FileOutputStream(file).use { output ->
                active.inputStream.use { input ->
                    val buffer = ByteArray(32 * 1024)
                    while (true) {
                        checkCancelled()
                        val count = input.read(buffer)
                        if (count < 0) break
                        bytes += count
                        if (bytes > manifest.bytes) throw BackendException("下载的 APK 超过清单大小，已停止")
                        digest.update(buffer, 0, count)
                        output.write(buffer, 0, count)
                        progress(bytes, manifest.bytes)
                    }
                }
                output.fd.sync()
            }
            checkCancelled()
            ReleaseUpdatePolicy.validateFile(manifest, bytes, shaHex(digest.digest()))
        }
    }

    private fun <T> request(initial: URL, body: (HttpURLConnection) -> T): T {
        var url = requireHttps(initial)
        for (redirect in 0..MAX_REDIRECTS) {
            checkCancelled()
            val active = url.openConnection() as HttpURLConnection
            synchronized(lock) {
                check(connection == null) { "UpdateHttpClient cannot execute concurrent requests" }
                checkCancelled()
                connection = active
            }
            try {
                active.requestMethod = "GET"
                active.connectTimeout = 10_000
                active.readTimeout = 30_000
                active.instanceFollowRedirects = false
                active.setRequestProperty("Accept", "application/json, application/octet-stream")
                active.setRequestProperty("User-Agent", "VORMOR-ScanTranslator/updates")
                if (url.host == "api.github.com") active.setRequestProperty("X-GitHub-Api-Version", "2022-11-28")
                val status = active.responseCode
                checkCancelled()
                if (status in listOf(301, 302, 303, 307, 308)) {
                    if (redirect == MAX_REDIRECTS) throw BackendException("Release 下载重定向过多")
                    val location = active.getHeaderField("Location") ?: throw BackendException("Release 重定向缺少目标地址")
                    url = requireHttps(URL(url, location))
                    continue
                }
                if (status != HttpURLConnection.HTTP_OK) {
                    val reason = if (status == 403 || status == 429) "（可能是访问限制或 API 限额）" else ""
                    throw BackendException("Release 请求失败：HTTP $status$reason")
                }
                return body(active)
            } catch (failure: IOException) {
                checkCancelled()
                if (failure is BackendException) throw failure
                throw BackendException(when (failure) {
                    is SocketTimeoutException -> "Release 连接或响应超时"
                    is UnknownHostException -> "无法解析 Release 主机，请检查网络"
                    is SSLException -> "Release HTTPS 校验失败，请检查系统时间和证书"
                    else -> "Release 网络或文件读写失败，请检查网络和可用空间"
                })
            } finally {
                synchronized(lock) { if (connection === active) connection = null }
                active.disconnect()
            }
        }
        error("Redirect loop must return or fail at the declared limit")
    }

    fun checkCancelled() {
        if (cancelled || Thread.currentThread().isInterrupted) throw RequestCancelledException()
    }

    override fun close() {
        cancelled = true
        synchronized(lock) { connection?.disconnect() }
    }

    companion object {
        private const val MAX_REDIRECTS = 5
        fun requireHttps(url: URL): URL {
            if (url.protocol != "https" || url.host.isBlank() || url.userInfo != null || url.ref != null ||
                (url.port != -1 && url.port != 443)) {
                throw BackendException("Release 附件地址必须是无凭据的 HTTPS 地址")
            }
            return url
        }

        fun shaHex(value: ByteArray): String = value.joinToString("") { "%02x".format(it.toInt() and 0xff) }
    }
}
