package com.scell.moonlight.desktop.downloader

import java.io.File
import java.nio.file.Files
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlin.test.assertTrue

class ChapterSourcesAndLinkTest {

    @Test
    fun chapterSourcesKeepAndPruneRespectsInUseSet() {
        val dir = Files.createTempDirectory("moonlight-chapsrc").toFile()
        try {
            val sources = ChapterSources(dir)
            val staged = File(dir, "staged.mp3").apply { writeBytes(byteArrayOf(1, 2, 3, 4)) }

            val url1 = "https://www.youtube.com/watch?v=abc123&moonlight_chapter=2"
            val url1Alt = "https://www.youtube.com/watch?v=abc123"
            val url2 = "https://www.youtube.com/watch?v=xyz999"

            // Plain URL stripping makes chapter markers produce the same source hash
            assertEquals(ChapterSources.nameFor(url1), ChapterSources.nameFor(url1Alt))

            val n1 = sources.keep(staged, url1)
            val n2 = sources.keep(staged, url2)
            assertNotNull(n1)
            assertNotNull(n2)
            assertTrue(sources.fileFor(n1).isFile)
            assertTrue(sources.fileFor(n2).isFile)

            sources.prune(setOf(n1))
            assertTrue(sources.fileFor(n1).isFile)
            assertFalse(sources.fileFor(n2).isFile)
        } finally {
            dir.deleteRecursively()
        }
    }

    @Test
    fun detectPlaylistLinkExtractsYoutubeAndMusicPlaylistUrls() {
        assertEquals(
            "https://music.youtube.com/playlist?list=PL123_abc-XYZ",
            DownloadEngine.detectPlaylistLink("Check this out: https://music.youtube.com/playlist?list=PL123_abc-XYZ today"),
        )
        assertNull(DownloadEngine.detectPlaylistLink("https://www.youtube.com/watch?v=dQw4w9WgXcQ"))
    }
}
