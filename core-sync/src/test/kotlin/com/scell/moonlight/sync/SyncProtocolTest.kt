package com.scell.moonlight.sync

import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue

class SyncProtocolTest {
    @Test
    fun protocolRequiresTlsAndVersionOne() {
        assertEquals(1, SyncProtocol.PROTOCOL_VERSION)
        assertTrue(SyncProtocol.REQUIRE_TLS)
        assertEquals("_moonlight._tcp.local.", SyncProtocol.MDNS_SERVICE_TYPE)
    }
}
