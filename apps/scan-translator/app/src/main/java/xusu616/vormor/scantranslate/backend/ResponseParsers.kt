package xusu616.vormor.scantranslate.backend

import org.json.JSONArray
import org.json.JSONException
import org.json.JSONObject

internal object ResponseParsers {
    fun aiOcrTranslation(raw: String): RecognitionResult {
        val fields = try {
            val root = JSONObject(raw)
            val text = root.opt("text")
            val translation = root.opt("translation")
            if (text !is String || translation !is String) {
                throw BackendException("AI 合并识别返回格式不兼容：text 和 translation 必须为文字")
            }
            text to translation
        } catch (_: JSONException) {
            throw BackendException("AI 合并识别返回格式不兼容：需要包含 text 和 translation 的 JSON 结果")
        }
        return RecognitionResult.translated(fields.first, fields.second)
    }

    fun aiOcrText(raw: String): String {
        val text = try {
            val value = JSONObject(raw).opt("text")
            if (value !is String) throw BackendException("AI OCR 返回格式不兼容：text 必须为文字")
            value
        } catch (_: JSONException) {
            throw BackendException("AI OCR 返回格式不兼容：需要包含 text 的 JSON 结果")
        }
        return OcrTextContent.requireReadable(text)
    }

    fun chatText(raw: String): String {
        val content = try {
            val root = JSONObject(raw)
            val choices = root.getJSONArray("choices")
            if (choices.length() == 0) throw BackendException("AI 服务没有返回结果")
            val message = choices.getJSONObject(0).getJSONObject("message")
            when (val value = message.opt("content")) {
                is String -> value
                is JSONArray -> {
                    val pieces = ArrayList<String>()
                    for (index in 0 until value.length()) {
                        val part = value.getJSONObject(index)
                        if (part.optString("type") != "text" || part.opt("text") !is String) {
                            throw BackendException("AI 服务返回了不支持的内容类型")
                        }
                        pieces += part.getString("text")
                    }
                    pieces.joinToString("")
                }
                else -> throw BackendException("AI 服务没有返回可显示的文字")
            }
        } catch (_: JSONException) {
            throw BackendException("AI 响应格式不兼容，请检查 OpenAI 兼容地址和模型")
        }
        if (content.isBlank()) throw BackendException("AI 服务返回了空白结果")
        return content.trim()
    }

    fun ocrText(raw: String): String {
        val text = try {
            val root = JSONObject(raw)
            if (root.has("text")) {
                val value = root.opt("text")
                if (value !is String) throw BackendException("OCR 接口的 text 字段必须是文字")
                value
            } else {
                val keys = root.keys().asSequence().toList()
                val indexed = keys.map { key ->
                    val index = key.toLongOrNull()
                    if (index == null || index < 0) {
                        throw BackendException("OCR 响应格式不兼容：请使用 RapidOCRAPI 或 text 字段")
                    }
                    index to key
                }.sortedBy { it.first }
                indexed.map { (_, key) ->
                    val value = root.getJSONObject(key).opt("rec_txt")
                    if (value !is String) throw BackendException("RapidOCRAPI 响应缺少 rec_txt 文字")
                    value.trim()
                }.filter { it.isNotEmpty() }.joinToString("\n")
            }
        } catch (_: JSONException) {
            throw BackendException("OCR 响应格式不兼容：请使用 RapidOCRAPI 或 text 字段")
        }
        if (text.isBlank()) throw BackendException("未识别到文字，请调整距离或光线后再扫描")
        return text.trim()
    }
}

