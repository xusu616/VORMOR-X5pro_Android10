package xusu616.vormor.scantranslate.service

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class RootInputProtocolTest {
    private val codes = setOf(231)

    @Test fun selectsTheKeypadHandlerInsteadOfTouchOrHeadset() {
        val devices = """
            N: Name="ACCDET"
            H: Handlers=event0

            N: Name="mtk-tpd"
            H: Handlers=event2 mouse0

            N: Name="mtk-kpd"
            H: Handlers=gpufreq_ib event17
        """.trimIndent()
        assertEquals("/dev/input/event17", RootInputProtocol.scannerNode(devices))
    }

    @Test fun rejectsAnAmbiguousKeypadRatherThanReadingAnotherDevice() {
        val block = "N: Name=\"mtk-kpd\"\nH: Handlers=event1"
        try {
            RootInputProtocol.scannerNode(block + "\n\n" + block)
            throw AssertionError("Ambiguous device accepted")
        } catch (_: IllegalArgumentException) {}
    }

    @Test fun handlerMustBeOneEventNameWithOnlyNumericSuffix() {
        val invalid = listOf("event1;reboot", "event-1", "event1 event2", "mouse0")
        for (handler in invalid) {
            try {
                RootInputProtocol.scannerNode("N: Name=\"mtk-kpd\"\nH: Handlers=" + handler)
                throw AssertionError("Invalid handler accepted: " + handler)
            } catch (_: IllegalArgumentException) {}
        }
    }

    @Test fun decodesActualScanCode231DownAndUp() {
        assertTrue(RootInputProtocol.parseKey("0001 00e7 00000001", codes)!!)
        assertFalse(RootInputProtocol.parseKey("0001 00E7 00000000", codes)!!)
    }

    @Test fun ignoresRepeatSyncAndUnselectedKeys() {
        assertNull(RootInputProtocol.parseKey("0001 00e7 00000002", codes))
        assertNull(RootInputProtocol.parseKey("0000 0000 00000000", codes))
        assertNull(RootInputProtocol.parseKey("0001 012c 00000001", codes))
        assertNull(RootInputProtocol.parseKey("0001 0074 00000001", codes))
    }

    @Test fun ignoresRootMessagesAndDoesNotAcceptPartialHexRecords() {
        assertNull(RootInputProtocol.parseKey("ROOT_READY", codes))
        assertNull(RootInputProtocol.parseKey("Permission denied", codes))
        assertNull(RootInputProtocol.parseKey("0001 00e7 0001", codes))
        assertNull(RootInputProtocol.parseKey("0001 00e7 ffffffff", codes))
    }
}

