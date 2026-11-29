package xusu616.vormor.scantranslate.service

/** Parses only the keypad device declaration and getevent's single-device format. */
internal object RootInputProtocol {
    private val eventHandler = Regex("event[0-9]+")
    private val keyLine = Regex("^([0-9a-fA-F]{4})\\s+([0-9a-fA-F]{4})\\s+([0-9a-fA-F]{8})$")

    fun scannerNode(deviceList: String): String {
        val keypadBlocks = deviceList.split(Regex("\\r?\\n\\s*\\r?\\n")).filter { block ->
            block.lineSequence().any { it.trim() == "N: Name=\"mtk-kpd\"" }
        }
        require(keypadBlocks.isNotEmpty()) { "没有找到 mtk-kpd 扫描输入设备" }
        require(keypadBlocks.size == 1) { "发现多个 mtk-kpd，无法确定扫描输入设备" }
        val handlers = keypadBlocks.single().lineSequence()
            .map(String::trim)
            .filter { it.startsWith("H: Handlers=") }
            .toList()
        require(handlers.size == 1) { "扫描输入设备没有唯一的 handler 声明" }
        val eventNodes = handlers.single().substringAfter('=').trim()
            .split(Regex("\\s+")).filter(eventHandler::matches)
        require(eventNodes.size == 1) { "扫描输入设备没有唯一的 event 节点" }
        return "/dev/input/" + eventNodes.single()
    }

    fun parseKey(line: String, scanCodes: Set<Int>): Boolean? {
        val match = keyLine.matchEntire(line.trim()) ?: return null
        if (match.groupValues[1].toInt(16) != 1) return null
        val code = match.groupValues[2].toInt(16)
        if (code !in scanCodes) return null
        return when (match.groupValues[3]) {
            "00000001" -> true
            "00000000" -> false
            else -> null // Linux value 2 is repeat, not a new press.
        }
    }

    fun isEventLine(line: String): Boolean = keyLine.matches(line.trim())
}

