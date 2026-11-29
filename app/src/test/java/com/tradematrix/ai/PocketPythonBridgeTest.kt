package com.tradematrix.ai

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertTrue
import org.junit.Test

class PocketPythonBridgeTest {
    @Test
    fun fullPacketIsCanonicalizedAndPreservesFields() {
        val raw = """42["auth",{"currentUrl":"cabinet/demo-quick-high-low","isChart":1,"lang":"ru","sessionToken":"masked-token","uid":"123456","custom":{"ok":true}}]"""
        val normalized = PocketPythonBridge.normalizeAuthPacket(raw)

        assertNotNull(normalized)
        assertTrue(normalized!!.startsWith("42["))
        assertTrue(normalized.contains("\"sessionToken\":\"masked-token\""))
        assertTrue(normalized.contains("\"uid\":\"123456\""))
        assertTrue(normalized.contains("\"lang\":\"ru\""))
        assertTrue(normalized.contains("\"isChart\":1"))
        assertTrue(normalized.contains("\"custom\":{\"ok\":true"))
    }

    @Test
    fun malformedPacketIsRejected() {
        assertEquals(null, PocketPythonBridge.normalizeAuthPacket("not an auth packet"))
        assertEquals(null, PocketPythonBridge.normalizeAuthPacket("""42["auth",{"uid":123}]"""))
    }
}
