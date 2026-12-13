package com.scell.moonlight.network

import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNotNull
import kotlin.test.assertTrue

class AppUpdaterTest {

    @Test
    fun semverComparisonAndReleaseJsonSelection() {
        assertTrue(AppUpdater.isNewer("v2.1.0", "2.0.0"))
        assertTrue(AppUpdater.isNewer("2.0.1", "v2.0.0"))
        assertFalse(AppUpdater.isNewer("v2.0.0", "2.0.0"))
        assertFalse(AppUpdater.isNewer("v1.9.9", "2.0.0"))

        val json = """
            {
              "tag_name": "v2.1.0",
              "name": "Moonlight 2.1.0",
              "body": "Faster library scanning and loudness normalization.",
              "html_url": "https://github.com/ScellyP/Moon-light-Windows/releases/tag/v2.1.0",
              "assets": [
                {
                  "name": "Moonlight-2.1.0-portable.zip",
                  "browser_download_url": "https://example.com/Moonlight.zip",
                  "size": 1000
                },
                {
                  "name": "Moonlight-2.1.0.msi",
                  "browser_download_url": "https://example.com/Moonlight.msi",
                  "size": 2048,
                  "digest": "sha256:ABCDEF0123456789"
                }
              ]
            }
        """.trimIndent()
        val info = AppUpdater.parseLatestReleaseJson(json)
        assertNotNull(info)
        assertEquals("v2.1.0", info.tag)
        assertNotNull(info.asset)
        assertEquals("Moonlight-2.1.0.msi", info.asset!!.name)
        assertEquals("abcdef0123456789", info.asset!!.sha256)
    }
}
