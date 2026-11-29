package xusu616.vormor.scantranslate.backend

import java.io.ByteArrayOutputStream
import java.io.Closeable
import java.io.IOException
import java.net.ConnectException
import java.net.HttpURLConnection
import java.net.SocketTimeoutException
import java.net.URL
import java.net.UnknownHostException
import javax.net.ssl.SSLException

/** One synchronous request per instance; cancellation can be called from the UI thread. */
internal class HttpTransport : Closeable {
    @Volatile private var activeConnection: HttpURLConnection? = null
    @Volatile private var cancelled = false
    private val stateLock = Any()

    fun post(url: URL, apiKey: String, body: ByteArray, contentType: String): String {
        checkNotCancelled()
        val token = EndpointRules.bearerToken(apiKey)
        val connection = url.openConnection() as HttpURLConnection
        synchronized(stateLock) {
            check(activeConnection == null) { "HttpTransport cannot run concurrent requests" }
            checkNotCancelled()
            activeConnection = connection
        }
        try {
            connection.requestMethod = "POST"
            connection.connectTimeout = 15_000
            connection.readTimeout = 90_000
            connection.instanceFollowRedirects = false
            connection.doOutput = true
            connection.setRequestProperty("Content-Type", contentType)
            connection.setRequestProperty("Accept", "application/json")
            if (token.isNotEmpty()) connection.setRequestProperty("Authorization", "Bearer $token")
            connection.setFixedLengthStreamingMode(body.size)
            checkNotCancelled()
            connection.outputStream.use { it.write(body) }
            checkNotCancelled()
            val status = connection.responseCode
            if (status !in 200..299) throw BackendException(httpFailure(status))
            val result = ByteArrayOutputStream()
            connection.inputStream.use { input ->
                val buffer = ByteArray(8192)
                while (true) {
                    checkNotCancelled()
                    val count = input.read(buffer)
                    if (count < 0) break
                    if (result.size() + count > MAX_RESPONSE_BYTES) {
                        throw BackendException("服务响应超过 2 MiB，请缩短扫描文本或检查接口")
                    }
                    result.write(buffer, 0, count)
                }
            }
            checkNotCancelled()
            return result.toString(Charsets.UTF_8.name())
        } catch (failure: BackendException) {
            throw failure
        } catch (failure: IOException) {
            checkNotCancelled()
            // Do not attach provider bodies, headers, URLs, or credentials to UI/log exceptions.
            val message = when (failure) {
                is SocketTimeoutException -> "API 连接或响应超时，请检查网络和服务状态"
                is UnknownHostException -> "无法解析 API 主机，请检查地址和网络"
                is ConnectException -> "无法连接 API 服务，请检查地址、端口和网络"
                is SSLException -> "API 的 HTTPS 连接失败，请检查服务证书和系统时间"
                else -> "API 网络请求失败，请检查网络和接口配置"
            }
            throw BackendException(message)
        } finally {
            synchronized(stateLock) {
                if (activeConnection === connection) activeConnection = null
            }
            connection.disconnect()
        }
    }

    private fun checkNotCancelled() {
        if (cancelled || Thread.currentThread().isInterrupted) throw RequestCancelledException()
    }

    fun cancel() {
        cancelled = true
        activeConnection?.disconnect()
    }

    override fun close() = cancel()

    private fun httpFailure(status: Int): String = when (status) {
        401, 403 -> "API 鉴权失败（HTTP $status），请检查密钥和服务权限"
        429 -> "API 拒绝了本次请求（HTTP 429），请检查服务的频率或额度限制"
        in 300..399 -> "API 返回重定向（HTTP $status），请填写最终接口地址"
        in 500..599 -> "API 服务暂时不可用（HTTP $status）"
        else -> "API 请求失败（HTTP $status），请检查地址、模型和请求方式"
    }

    companion object {
        private const val MAX_RESPONSE_BYTES = 2 * 1024 * 1024
    }
}

