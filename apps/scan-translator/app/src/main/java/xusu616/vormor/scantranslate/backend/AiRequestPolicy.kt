package xusu616.vormor.scantranslate.backend

import java.net.URL

internal object AiRequestPolicy {
    fun isOfficialDeepSeek(endpoint: URL): Boolean =
        endpoint.protocol.equals("https", ignoreCase = true) &&
            endpoint.host.equals("api.deepseek.com", ignoreCase = true)
}
