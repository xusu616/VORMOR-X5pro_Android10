package xusu616.vormor.scantranslate.backend.update

import java.net.URL
import org.json.JSONArray
import org.json.JSONException
import org.json.JSONObject
import xusu616.vormor.scantranslate.backend.BackendException

internal data class ReleaseAsset(val name: String, val url: String)
internal data class TranslatorRelease(val tag: String, val prerelease: Boolean, val assets: List<ReleaseAsset>, val page: String)
internal data class ReleasePage(val totalCount: Int, val releases: List<TranslatorRelease>)

internal object UpdateReleaseJson {
    fun releases(source: ReleaseSource, body: String): ReleasePage = jsonBoundary("Release 列表格式错误") {
        val array = JSONArray(body)
        val relevant = mutableListOf<TranslatorRelease>()
        for (index in 0 until array.length()) {
            val item = array.getJSONObject(index)
            val tag = item.getString("tag_name")
            if (!ReleaseUpdatePolicy.isTranslatorTag(tag)) continue
            if (source == ReleaseSource.GITHUB && item.getBoolean("draft")) continue
            if (source == ReleaseSource.GITLAB && item.optBoolean("upcoming_release", false)) continue
            val prerelease = ReleaseUpdatePolicy.isPrereleaseTag(tag) ||
                (source == ReleaseSource.GITHUB && item.getBoolean("prerelease"))
            val rawAssets = if (source == ReleaseSource.GITHUB) item.getJSONArray("assets") else
                item.getJSONObject("assets").getJSONArray("links")
            val assets = mutableListOf<ReleaseAsset>()
            for (assetIndex in 0 until rawAssets.length()) {
                val asset = rawAssets.getJSONObject(assetIndex)
                val name = asset.getString("name")
                val address = if (source == ReleaseSource.GITHUB) asset.getString("browser_download_url") else
                    asset.optString("direct_asset_url", "").ifBlank { asset.getString("url") }
                assets.add(ReleaseAsset(name, address))
            }
            val page = if (source == ReleaseSource.GITHUB) {
                "https://github.com/xusu616/VORMOR-X5pro_Android10/releases/tag/$tag"
            } else {
                "https://gitlab.com/xusu616/VORMOR-X5pro/-/releases/$tag"
            }
            relevant.add(TranslatorRelease(tag, prerelease, assets, page))
        }
        ReleasePage(array.length(), relevant)
    }

    fun manifest(body: String): ReleaseUpdateManifest = jsonBoundary("update-manifest.json 格式错误") {
        val json = JSONObject(body)
        val fields = mutableMapOf<String, Any?>()
        for (name in json.keys()) {
            val value = json.get(name)
            fields[name] = when (value) {
                JSONObject.NULL -> null
                is JSONArray -> (0 until value.length()).map { value.get(it) }
                else -> value
            }
        }
        ReleaseUpdateManifest.parse(fields)
    }

    fun checkedAssetUrl(source: ReleaseSource, address: String): String {
        val url = try { UpdateHttpClient.requireHttps(URL(address)) } catch (_: java.net.MalformedURLException) {
            throw BackendException("Release 附件地址无效")
        }
        val accepted = when (source) {
            ReleaseSource.GITHUB -> url.host == "github.com" &&
                url.path.startsWith("/xusu616/VORMOR-X5pro_Android10/releases/download/")
            ReleaseSource.GITLAB -> url.host == "gitlab.com"
        }
        if (!accepted) throw BackendException("Release 附件未指向固定发布来源")
        return url.toExternalForm()
    }

    private fun <T> jsonBoundary(message: String, parse: () -> T): T = try { parse() } catch (_: JSONException) {
        throw BackendException(message)
    }
}
