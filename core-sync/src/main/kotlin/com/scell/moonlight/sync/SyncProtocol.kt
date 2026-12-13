package com.scell.moonlight.sync

/**
 * Stage 2 LAN sync protocol constants shared between Moonlight Android and Windows.
 */
object SyncProtocol {
    const val PROTOCOL_VERSION = 1
    const val MDNS_SERVICE_TYPE = "_moonlight._tcp.local."
    const val REQUIRE_TLS = true
}
