package com.scell.moonlight.model

import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertTrue

class SongNamesTest {
    @Test
    fun cleanFolderMatchesAndroidAllowlist() {
        assertEquals("Lo-fi Focus (2026)", SongNames.cleanFolder("..Lo-fi: Focus* (2026)!.."))
        assertEquals(60, SongNames.cleanFolder("a".repeat(80)).length)
    }

    @Test
    fun cleanSongNameDropsBadCharsAndRespectsCodePoints() {
        assertEquals("Hello World", SongNames.cleanSongName("  Hello/\\:*?\"<>|\u0007World..  "))
        val emoji = "\uD83C\uDF19" // 1 code point, 2 UTF-16 chars
        val input = emoji.repeat(125)
        val cleaned = SongNames.cleanSongName(input)
        assertEquals(120, cleaned.codePointCount(0, cleaned.length))
    }

    @Test
    fun extractsYtDlpFailureReason() {
        assertTrue(SongNames.isWebLink("https://youtu.be/abc123def45"))
        assertFalse(SongNames.isWebLink("not a link"))
        val stderr = "WARNING: something\nERROR: Video unavailable\n"
        assertEquals("Video unavailable", SongNames.failureReason(stderr))
    }
}
