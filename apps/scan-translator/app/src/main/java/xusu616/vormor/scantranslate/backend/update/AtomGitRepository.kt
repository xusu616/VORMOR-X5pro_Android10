package xusu616.vormor.scantranslate.backend.update

import java.net.URL
import java.net.URLEncoder
import xusu616.vormor.scantranslate.backend.BackendException

/** Public repository coordinates only. No account token is stored or sent by the app. */
class AtomGitRepository private constructor(val owner: String, val name: String) {
    val path: String get() = "$owner/$name"
    private val api: String get() = "https://api.atomgit.com/api/v5/repos/${segment(owner)}/${segment(name)}"

    fun releases(page: Int, pageSize: Int): URL = URL("$api/releases?direction=desc&per_page=$pageSize&page=$page")

    fun attachment(tag: String, fileName: String): String =
        "$api/releases/${segment(tag)}/attach_files/${segment(fileName)}/download"

    fun releasePage(tag: String): String = "https://atomgit.com/$path/releases/${segment(tag)}"

    companion object {
        private val component = Regex("[A-Za-z0-9][A-Za-z0-9_.-]*")

        fun parse(value: String): AtomGitRepository {
            var path = value.trim().removeSuffix("/")
            if (path.startsWith("https://")) {
                val url = UpdateHttpClient.requireHttps(parseUrl(path))
                if (url.host != "atomgit.com" || url.query != null) {
                    throw BackendException("AtomGit 仓库须为 atomgit.com 上的公开仓库地址")
                }
                path = url.path.removePrefix("/").removeSuffix("/")
            }
            path = path.removeSuffix(".git")
            val parts = path.split('/')
            if (parts.size < 2 || parts.any { !component.matches(it) }) {
                throw BackendException("AtomGit 仓库格式应为“用户名/仓库”或完整 HTTPS 仓库地址")
            }
            return AtomGitRepository(parts.dropLast(1).joinToString("/"), parts.last())
        }

        private fun segment(value: String): String = URLEncoder.encode(value, "UTF-8").replace("+", "%20")

        private fun parseUrl(value: String): URL = try { URL(value) } catch (_: java.net.MalformedURLException) {
            throw BackendException("AtomGit 仓库地址无效")
        }
    }
}
