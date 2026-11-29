package xusu616.vormor.scantranslate.backend

import java.net.URI
import java.net.URISyntaxException
import java.net.URL

internal object EndpointRules {
    fun chatEndpoint(baseUrl: String): URL {
        val raw = baseUrl.trim().trimEnd('/')
        if (raw.isEmpty()) throw BackendException("请先在设置中填写 AI API 地址")
        val endpoint = httpEndpoint(raw, "AI API")
        val suffix = if (endpoint.path.endsWith("/chat/completions")) "" else "/chat/completions"
        return httpEndpoint(raw + suffix, "AI API")
    }

    fun httpEndpoint(value: String, label: String): URL {
        val uri = try {
            URI(value.trim())
        } catch (_: URISyntaxException) {
            throw BackendException("$label 地址格式不正确")
        }
        if (!uri.scheme.equals("http", true) && !uri.scheme.equals("https", true)) {
            throw BackendException("$label 地址必须以 http:// 或 https:// 开头")
        }
        if (uri.host.isNullOrBlank() || uri.port == 0 || uri.port > 65535) {
            throw BackendException("$label 地址缺少有效的主机或端口")
        }
        if (uri.userInfo != null || uri.rawQuery != null || uri.rawFragment != null) {
            throw BackendException("$label 地址不要包含账号、查询参数或片段；密钥填写在单独的密钥栏")
        }
        return uri.toURL()
    }

    fun bearerToken(value: String): String {
        val token = value.trim()
        if (token.any { it.code < 33 || it.code > 126 }) {
            throw BackendException("密钥含有空白或非英文字符，请重新复制")
        }
        return token
    }
}

