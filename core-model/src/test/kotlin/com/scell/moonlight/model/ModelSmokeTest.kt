package com.scell.moonlight.model

import kotlin.test.Test
import kotlin.test.assertEquals

class ModelSmokeTest {
    @Test
    fun playlistDefaultsMatchAndroidSchema() {
        val playlist = Playlist(id = "user-favorites", name = "Night Drive")
        assertEquals("moonlight-playlist", MoonlightInfo.PLAYLIST_FORMAT)
        assertEquals(1, MoonlightInfo.PLAYLIST_SCHEMA_VERSION)
        assertEquals("private", playlist.privacy)
        assertEquals(PlaylistSource.USER, playlist.source)
    }
}
