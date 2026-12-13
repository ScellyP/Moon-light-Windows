package com.scell.moonlight.model

import org.junit.jupiter.api.io.TempDir
import java.io.File
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNotNull

class MoonlightFileTest {
    @TempDir
    lateinit var tempDir: File

    @Test
    fun parsesAndBuildsMoonlightPlaylistFiles() {
        val text = """
            # Moonlight playlist links
            # name: Road Trip
            # description: Night songs
            # Starlight - Artist A
            https://www.youtube.com/watch?v=dQw4w9WgXcQ
            # Moon - Artist B
            https://youtu.be/oHg5SJYRHA0
        """.trimIndent()

        val parsed = MoonlightFile.parse(text)
        assertNotNull(parsed)
        assertEquals("Road Trip", parsed.name)
        assertEquals("Night songs", parsed.description)
        assertEquals(2, parsed.items.size)
        assertEquals("dQw4w9WgXcQ", parsed.items[0].videoId)
        assertEquals("Artist A", parsed.items[0].artist)

        val f1 = File(tempDir, "a.mp3").apply { writeBytes(ByteArray(0)) }
        val f2 = File(tempDir, "b.mp3").apply { writeBytes(ByteArray(0)) }
        val tracks = listOf(
            Track(id = f1.absolutePath, uri = "", ref = "Songs/a.mp3", title = "Ch1", artist = "A"),
            Track(id = f2.absolutePath, uri = "", ref = "Songs/b.mp3", title = "Ch2", artist = "A"),
        )
        val (built, count) = MoonlightFile.build("Mix", "", tracks) { file ->
            if (file.name == "a.mp3") "https://www.youtube.com/watch?v=dQw4w9WgXcQ&moonlight_chapter=1"
            else "https://www.youtube.com/watch?v=dQw4w9WgXcQ&moonlight_chapter=2"
        }
        // Chapters of one video share the plain URL and are emitted once.
        assertEquals(1, count)
        assertEquals(1, MoonlightFile.parse(built)!!.items.size)
    }
}
