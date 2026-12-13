package com.scell.moonlight.network

import kotlin.test.Test
import kotlin.test.assertTrue

class NetworkContractTest {
    @Test
    fun endpointsUseHttps() {
        assertTrue(NetworkConfig.YOUTUBE_MUSIC_API.startsWith("https://"))
        assertTrue(NetworkConfig.YOUTUBE_PLAYER_API.startsWith("https://"))
        assertTrue(NetworkConfig.SPOTIFY_EMBED_BASE.startsWith("https://"))
        assertTrue(NetworkConfig.GITHUB_RELEASES_API.startsWith("https://"))
    }
}
