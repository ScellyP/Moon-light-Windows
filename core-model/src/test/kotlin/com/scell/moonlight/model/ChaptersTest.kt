package com.scell.moonlight.model

import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNotNull
import kotlin.test.assertNull

class ChaptersTest {
    @Test
    fun parsesChaptersAndComputesSignature() {
        val json = """
            {
              "title": "Mixtape",
              "duration": 180.0,
              "chapters": [
                {"title": "Intro", "start_time": 0.0, "end_time": 60.0},
                {"title": "Main", "start_time": 60.0}
              ]
            }
        """.trimIndent()
        val info = Chapters.parse(json)
        assertNotNull(info)
        assertEquals("Mixtape", info.videoTitle)
        assertEquals(2, info.chapters.size)
        assertEquals(180_000L, info.chapters[1].endMs)
        assertEquals(16, info.signature.length)
    }

    @Test
    fun managesChapterMarkersInSourceUrls() {
        val tagged = Chapters.sourceFor("https://www.youtube.com/watch?v=abcdefghijk#t=10", 3)
        assertEquals("https://www.youtube.com/watch?v=abcdefghijk&moonlight_chapter=3", tagged)
        assertEquals(3, Chapters.chapterNumber(tagged))
        assertEquals("https://www.youtube.com/watch?v=abcdefghijk", Chapters.plainUrl(tagged))
        assertNull(Chapters.chapterNumber("https://www.youtube.com/watch?v=abcdefghijk"))
    }

    @Test
    fun deduplicatesChapterSongNames() {
        val names = Chapters.songNames(
            titles = listOf("Track", "Track", "Other"),
            clean = { SongNames.cleanSongName(it) },
            taken = { it.equals("Other", ignoreCase = true) },
        )
        assertEquals(listOf("Track", "Track (2)", "Other (2)"), names)
    }
}
