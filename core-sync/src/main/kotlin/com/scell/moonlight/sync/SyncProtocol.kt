package com.scell.moonlight.sync

/**
 * Shared LAN sync protocol constants between Moonlight Android and Windows.
 */
object SyncProtocol {
    const val PROTOCOL_VERSION = 1
    const val MDNS_SERVICE_TYPE = "_moonlight._tcp.local."
    const val REQUIRE_TLS = true
    const val DEFAULT_PORT = 28443

    const val MAX_PLAYLIST_JSON_BYTES = 2_000_000L
    const val MAX_COVER_BYTES = 10_000_000L
    const val MAX_METADATA_JSON_BYTES = 5_000_000L
    const val MAX_AUDIO_FILE_BYTES = 2_000_000_000L

    const val PAIRING_TTL_MS = 120_000L
    const val MAX_PIN_ATTEMPTS = 5
    const val TRASH_RETENTION_DAYS = 14
}
