package xusu616.vormor.scantranslate.config

enum class OcrMode { LOCAL, VISION_AI, RAPID_HTTP }
enum class ListenerMode { ROOT, ACCESSIBILITY }
enum class ModelStorage { APPS2SD, INTERNAL }
enum class OcrLayout { SCAN_LINE, PAGE }
enum class ScanPane { SOURCE, TRANSLATION, BOTH }
enum class ScanCaptureRate(val intervalMs: Long) {
    AUTO(0),
    FPS_10(100),
    FPS_5(200),
    FPS_3(333),
    FPS_2(500)
}

data class ApiSettings(
    val baseUrl: String = DeepSeekDefaults.BASE_URL,
    val apiKey: String = "",
    val model: String = DeepSeekDefaults.MODEL,
    val visionModel: String = DeepSeekDefaults.MODEL
)

data class OcrSettings(val mode: OcrMode, val endpoint: String, val apiKey: String)

data class AppSettings(
    val api: ApiSettings,
    val ocr: OcrSettings,
    val targetLanguage: String = "中文",
    val standbyEnabled: Boolean = false,
    val scanKeyCodes: Set<Int> = emptySet(),
    val scanScanCodes: Set<Int> = setOf(231),
    val cameraId: Int = 1,
    val autoTranslate: Boolean = true,
    val rememberSecrets: Boolean = true,
    val listenerMode: ListenerMode = ListenerMode.ROOT,
    val modelStorage: ModelStorage = ModelStorage.APPS2SD,
    val reverseLandscape: Boolean = true,
    val ocrLayout: OcrLayout = OcrLayout.SCAN_LINE,
    val liveScanText: Boolean = true,
    val scanPane: ScanPane = ScanPane.SOURCE,
    val scanPreviewPercent: Int = 55,
    val scanSourceEndPercent: Int = 78,
    val cropScanPreview: Boolean = true,
    val ocrUseAiFallback: Boolean = true,
    val combineAiOcrAndTranslation: Boolean = true,
    val scanCaptureRate: ScanCaptureRate = ScanCaptureRate.AUTO,
    val showCaptureIndicator: Boolean = true
)
