package com.scell.moonlight.network

import java.io.File
import java.nio.file.Files
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlin.test.assertTrue

class SpotifyAndPodcastTest {

    @Test
    fun spotifyImportParsesUrlsAndEmbedNextData() {
        assertEquals("playlist" to "37i9dQZF1DXcBWIGoYBM5M", SpotifyImport.parseLink("https://open.spotify.com/playlist/37i9dQZF1DXcBWIGoYBM5M?si=123"))
        assertEquals("album" to "2noRn2Aes5aoNVsU6iWBYc", SpotifyImport.parseLink("spotify:album:2noRn2Aes5aoNVsU6iWBYc"))
        assertNull(SpotifyImport.parseLink("https://example.com/not-spotify"))

        val html = """
            <html><body>
            <script id="__NEXT_DATA__" type="application/json">
            {"props":{"pageProps":{"state":{"data":{"entity":{"name":"Night Drive","trackList":[
              {"title":"Midnight City","subtitle":"M83\u00A0"},
              {"title":"Resonance","subtitle":"HOME"}
            ]}}}}}}
            </script>
            </body></html>
        """.trimIndent()
        val parsed = SpotifyImport.parseEmbedHtml(html)
        assertNotNull(parsed)
        assertEquals("Night Drive", parsed.title)
        assertEquals(2, parsed.items.size)
        assertEquals("M83", parsed.items[0].artist)
        assertEquals("HOME", parsed.items[1].artist)
    }

    @Test
    fun podcastFeedParsesChannelIdsAvatarsAtomAndPruning() {
        val bare = "UCuAXFkgsw1L7xaCfnd5JJOw"
        assertEquals(bare, PodcastFeed.channelIdFromInput(bare))
        assertEquals(bare, PodcastFeed.channelIdFromInput("https://www.youtube.com/channel/$bare"))
        assertEquals("https://www.youtube.com/@Veritasium", PodcastFeed.pageUrlFor("@Veritasium"))
        assertEquals(
            "https://www.youtube.com/feeds/videos.xml?playlist_id=UULFuAXFkgsw1L7xaCfnd5JJOw",
            PodcastFeed.longVideosFeedUrl(bare),
        )

        val pageHtml = """
            <meta property="og:image" content="https://yt3.googleusercontent.com/abc=s88">
            <link rel="alternate" type="application/rss+xml" href="https://www.youtube.com/feeds/videos.xml?channel_id=$bare">
        """.trimIndent()
        assertEquals(bare, PodcastFeed.channelIdFromPage(pageHtml))
        assertEquals("https://yt3.googleusercontent.com/abc=s240", PodcastFeed.avatarFromPage(pageHtml))

        val feedXml = """
            <?xml version="1.0" encoding="UTF-8"?>
            <feed>
              <title>Moonlight Cast &amp; Co</title>
              <entry>
                <yt:videoId>ep000000001</yt:videoId>
                <title>First Episode</title>
                <published>2026-01-10T12:00:00+00:00</published>
              </entry>
              <entry>
                <yt:videoId>ep000000002</yt:videoId>
                <title>Second Episode</title>
                <published>2026-01-15T12:00:00+00:00</published>
              </entry>
            </feed>
        """.trimIndent()
        val parsed = PodcastFeed.parse(feedXml)
        assertEquals("Moonlight Cast & Co", parsed.channelTitle)
        assertEquals(2, parsed.entries.size)
        assertEquals("ep000000002", parsed.entries[1].videoId)
        assertTrue(parsed.entries[1].publishedMs > parsed.entries[0].publishedMs)

        // Latest keep=2 downloaded episodes kept (new_fin, mid_unfin); among older ones only finished are pruned
        val refs = listOf(
            PodcastFeed.EpisodeRef("new_fin", 400L, downloaded = true, finished = true),
            PodcastFeed.EpisodeRef("mid_unfin", 300L, downloaded = true, finished = false),
            PodcastFeed.EpisodeRef("old_fin", 200L, downloaded = true, finished = true),
            PodcastFeed.EpisodeRef("oldest_unfin", 100L, downloaded = true, finished = false),
        )
        val prune = PodcastFeed.toPrune(refs, keep = 2)
        assertEquals(listOf("old_fin"), prune)
    }

    @Test
    fun podcastStorePersistsProgressAndFinishedRetention() {
        val dir = Files.createTempDirectory("moonlight-pod").toFile()
        try {
            val stateFile = File(dir, "podcasts.json")
            val mp3 = File(dir, "Podcasts/ch1/ep1.mp3").apply {
                parentFile.mkdirs()
                writeBytes(byteArrayOf(1, 2, 3))
            }
            val seedJson = """
                {
                  "v": 1,
                  "channels": [{
                    "id": "UC123",
                    "name": "Test Show",
                    "speed": 1.5,
                    "keep": 0,
                    "eps": [{
                      "v": "ep1",
                      "t": "Episode One",
                      "p": 1000,
                      "s": "done",
                      "path": "${mp3.absolutePath.replace("\\", "\\\\")}",
                      "d": 600
                    }]
                  }]
                }
            """.trimIndent()
            stateFile.writeText(seedJson, Charsets.UTF_8)

            val store = PodcastStore(stateFile, File(dir, "Podcasts"))
            assertEquals(1, store.channels.value.size)
            assertEquals(1.5f, store.speedFor(mp3.absolutePath))

            store.saveProgress(mp3.absolutePath, positionSec = 240, durationSec = 600)
            assertEquals(240, store.channels.value[0].episodes[0].positionSec)

            val reloaded = PodcastStore(stateFile, File(dir, "Podcasts"))
            assertEquals(240, reloaded.channels.value[0].episodes[0].positionSec)

            reloaded.markFinished(mp3.absolutePath)
            val afterFinish = reloaded.channels.value[0]
            assertTrue(afterFinish.episodes[0].finished)
            assertEquals(0, afterFinish.episodes[0].positionSec)
            assertFalse("ep1" !in afterFinish.listened)
        } finally {
            dir.deleteRecursively()
        }
    }
}
