package xusu616.vormor.scantranslate.backend

import org.junit.Assert.assertEquals
import org.junit.Test
import xusu616.vormor.scantranslate.config.OcrLayout

class ScanLineTextTest {
    @Test fun chineseScanBecomesOneLineWithoutChangingRepeatedCharacters() {
        assertEquals("使用微信扫一扫扫一扫", ScanLineText.format(
            "使用微信\r\n扫一扫\n扫一扫", OcrLayout.SCAN_LINE, 3))
    }

    @Test fun wordSpacesInsideFragmentsArePreserved() {
        assertEquals("hello   world scan  pen", ScanLineText.format(
            " hello   world \n scan  pen ", OcrLayout.SCAN_LINE, 2))
    }

    @Test fun emptyFragmentsDoNotAddLineSeparators() {
        assertEquals("使用微信扫一扫", ScanLineText.format(
            "\n使用微信\n\n扫一扫\n", OcrLayout.SCAN_LINE, 8))
        assertEquals("", ScanLineText.format("\n\n", OcrLayout.SCAN_LINE))
    }

    @Test fun uncertainEnglishBoundaryIsNotGuessedOrDeduplicated() {
        assertEquals("nv idia", ScanLineText.format("nv\nidia", OcrLayout.SCAN_LINE, 2))
        assertEquals("scan scan", ScanLineText.format("scan\nscan", OcrLayout.SCAN_LINE, 2))
    }

    @Test fun overlapIsNotInferredFromOcrTextAlone() {
        assertEquals("使用微信扫扫一扫", ScanLineText.format(
            "使用微信扫\n扫一扫", OcrLayout.SCAN_LINE, 2))
    }

    @Test fun chinesePunctuationAndMixedWordBoundariesRemainReadable() {
        assertEquals("你好，世界。 scan pen 扫一扫", ScanLineText.format(
            "你好，\n世界。\nscan pen\n扫一扫", OcrLayout.SCAN_LINE, 4))
    }

    @Test fun wholePageImportPreservesLineBreaks() {
        assertEquals("第一行\r\nsecond line\n第三行", ScanLineText.format(
            " 第一行\r\nsecond line\n第三行 ", OcrLayout.PAGE))
    }

    @Test fun segmentMetadataIdentifiesScanLineEvenIfSavedLayoutIsPage() {
        assertEquals("使用微信扫一扫", ScanLineText.format(
            "使用微信\n扫一扫", OcrLayout.PAGE, 2))
    }
}
