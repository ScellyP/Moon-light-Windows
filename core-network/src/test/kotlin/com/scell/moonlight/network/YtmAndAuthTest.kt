package com.scell.moonlight.network

import org.json.JSONArray
import org.json.JSONObject
import java.io.File
import java.nio.file.Files
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlin.test.assertTrue

class YtmAndAuthTest {

    @Test
    fun netscapeCookieParsingAndSapisidHash() {
        val dir = Files.createTempDirectory("moonlight-auth").toFile()
        try {
            val netscape = File(dir, "cookies.txt")
            netscape.writeText(
                """
                # Netscape HTTP Cookie File
                .youtube.com	TRUE	/	TRUE	1893456000	SAPISID	test_sapisid_value
                .youtube.com	TRUE	/	TRUE	1893456000	SID	test_sid_value
                # comment line
                .youtube.com	TRUE	/	TRUE	1893456000	__Secure-3PSID	sec_psid
                """.trimIndent(),
                Charsets.UTF_8,
            )

            assertTrue(YtMusicAuth.importCookies(dir, netscape))
            assertTrue(YtMusicAuth.hasCookies(dir))

            val hash1 = YtMusicAuth.computeSapisidHash("abc123", timestampSec = 1700000000L)
            val hash2 = YtMusicAuth.computeSapisidHash("abc123", timestampSec = 1700000000L)
            assertEquals(hash1, hash2)
            assertTrue(hash1.startsWith("SAPISIDHASH 1700000000_"))
            assertEquals("SAPISIDHASH 1700000000_".length + 40, hash1.length)

            val res = YtMusicAuth.buildHeaders(dir)
            assertTrue(res is YtMusicAuth.Result.Success)
            val headers = (res as YtMusicAuth.Result.Success).headers
            assertTrue(headers["Authorization"].orEmpty().startsWith("SAPISIDHASH "))
            assertTrue(headers["Cookie"].orEmpty().contains("SAPISID=test_sapisid_value"))

            assertTrue(YtMusicAuth.clearCookies(dir))
            assertFalse(YtMusicAuth.hasCookies(dir))
            assertEquals(YtMusicAuth.Result.Failure.MissingCookies, YtMusicAuth.buildHeaders(dir))
        } finally {
            dir.deleteRecursively()
        }
    }

    @Test
    fun ytStreamPicksHighestBitrateAudioMp4AndCaches() {
        val sampleJson = JSONObject()
            .put("playabilityStatus", JSONObject().put("status", "OK"))
            .put(
                "streamingData",
                JSONObject().put(
                    "adaptiveFormats",
                    JSONArray()
                        .put(JSONObject().put("mimeType", "video/mp4; codecs=\"avc1\"").put("bitrate", 800_000).put("url", "https://example.com/v"))
                        .put(JSONObject().put("mimeType", "audio/mp4; codecs=\"mp4a.40.2\"").put("bitrate", 128_000).put("url", "https://example.com/a128"))
                        .put(JSONObject().put("mimeType", "audio/webm").put("bitrate", 256_000).put("url", "https://example.com/webm"))
                        .put(JSONObject().put("mimeType", "audio/mp4; codecs=\"mp4a.40.2\"").put("bitrate", 192_000).put("url", "https://example.com/a192")),
                ),
            )
        assertEquals("https://example.com/a192", YtStream.pickBestAudioUrl(sampleJson))

        val badJson = JSONObject().put("playabilityStatus", JSONObject().put("status", "UNPLAYABLE"))
        assertNull(YtStream.pickBestAudioUrl(badJson))

        val track = YtStream.toTrack(
            YtMusicBrowse.YtmTrack(
                title = "Moon Song",
                artist = "Luna",
                album = "Eclipse",
                duration = "3:45",
                videoId = "dQw4w9WgXcQ",
                coverUrl = "https://img/cover.jpg",
            ),
        )
        assertTrue(YtStream.isOnline(track.id))
        assertEquals("dQw4w9WgXcQ", YtStream.videoIdOf(track.id))
        assertEquals(225.0, track.durationSec)
    }

    @Test
    fun parsesGeneralSearchArtistSectionsTracksRadioAndHomeShelves() {
        val searchRoot = JSONObject(
            """
            {
              "contents": {
                "tabbedSearchResultsRenderer": {
                  "tabs": [{
                    "tabRenderer": {
                      "content": {
                        "sectionListRenderer": {
                          "contents": [
                            {
                              "itemSectionRenderer": {
                                "contents": [{
                                  "showingResultsForRenderer": {
                                    "correctedQuery": { "runs": [{ "text": "daft punk" }] }
                                  }
                                }]
                              }
                            },
                            {
                              "musicCardShelfRenderer": {
                                "title": {
                                  "runs": [{
                                    "text": "Daft Punk",
                                    "navigationEndpoint": {
                                      "browseEndpoint": {
                                        "browseId": "UC_artist_dp",
                                        "browseEndpointContextSupportedConfigs": {
                                          "browseEndpointContextMusicConfig": { "pageType": "MUSIC_PAGE_TYPE_ARTIST" }
                                        }
                                      }
                                    }
                                  }]
                                },
                                "subtitle": { "runs": [{ "text": "Artist" }] },
                                "thumbnail": { "thumbnails": [{ "url": "https://img/dp.jpg" }] }
                              }
                            },
                            {
                              "musicShelfRenderer": {
                                "title": { "runs": [{ "text": "Songs" }] },
                                "contents": [{
                                  "musicResponsiveListItemRenderer": {
                                    "overlay": {
                                      "musicItemThumbnailOverlayRenderer": {
                                        "content": {
                                          "musicPlayButtonRenderer": {
                                            "playNavigationEndpoint": {
                                              "watchEndpoint": { "videoId": "vid12345" }
                                            }
                                          }
                                        }
                                      }
                                    },
                                    "thumbnail": {
                                      "musicThumbnailRenderer": {
                                        "thumbnail": { "thumbnails": [{ "url": "https://img/song1.jpg" }] }
                                      }
                                    },
                                    "flexColumns": [
                                      { "musicResponsiveListItemFlexColumnRenderer": { "text": { "runs": [{ "text": "Around the World" }] } } },
                                      { "musicResponsiveListItemFlexColumnRenderer": { "text": { "runs": [{ "text": "Daft Punk" }, { "text": " • " }, { "text": "Homework" }, { "text": " • " }, { "text": "7:09" }] } } }
                                    ]
                                  }
                                }]
                              }
                            }
                          ]
                        }
                      }
                    }
                  }]
                }
              }
            }
            """.trimIndent(),
        )
        val search = YtMusicBrowse.parseGeneralSearch(searchRoot)
        assertEquals("daft punk", search.didYouMean)
        assertEquals(1, search.artists.size)
        assertEquals("UC_artist_dp", search.artists[0].id)
        assertEquals(1, search.tracks.size)
        assertEquals("vid12345", search.tracks[0].videoId)
        assertEquals("Around the World", search.tracks[0].title)
        assertEquals("Daft Punk", search.tracks[0].artist)

        val radioRoot = JSONObject(
            """
            {
              "contents": {
                "singleColumnMusicWatchNextResultsRenderer": {
                  "tabbedRenderer": {
                    "watchNextTabbedResultsRenderer": {
                      "tabs": [{
                        "tabRenderer": {
                          "content": {
                            "musicQueueRenderer": {
                              "content": {
                                "playlistPanelRenderer": {
                                  "contents": [{
                                    "playlistPanelVideoRenderer": {
                                      "videoId": "rad999",
                                      "title": { "runs": [{ "text": "Digital Love" }] },
                                      "longBylineText": { "runs": [{ "text": "Daft Punk" }, { "text": "Discovery" }] },
                                      "lengthText": { "runs": [{ "text": "4:58" }] },
                                      "thumbnail": { "thumbnails": [{ "url": "https://img/rad.jpg" }] }
                                    }
                                  }]
                                }
                              }
                            }
                          }
                        }
                      }]
                    }
                  }
                }
              }
            }
            """.trimIndent(),
        )
        val radio = YtMusicBrowse.parseRadio(radioRoot)
        assertEquals(1, radio.size)
        assertEquals("rad999", radio[0].videoId)
        assertEquals("Digital Love", radio[0].title)

        val homeRoot = JSONObject(
            """
            {
              "contents": {
                "singleColumnBrowseResultsRenderer": {
                  "tabs": [{
                    "tabRenderer": {
                      "content": {
                        "sectionListRenderer": {
                          "contents": [{
                            "musicCarouselShelfRenderer": {
                              "header": {
                                "musicCarouselShelfBasicHeaderRenderer": {
                                  "title": { "runs": [{ "text": "Quick picks" }] }
                                }
                              },
                              "contents": [{
                                "musicTwoRowItemRenderer": {
                                  "title": { "runs": [{ "text": "Veridis Quo" }] },
                                  "subtitle": { "runs": [{ "text": "Daft Punk" }] },
                                  "navigationEndpoint": { "watchEndpoint": { "videoId": "vq111" } },
                                  "thumbnailRenderer": {
                                    "musicThumbnailRenderer": { "thumbnail": { "thumbnails": [{ "url": "https://img/vq.jpg" }] } }
                                  }
                                }
                              }]
                            }
                          }]
                        }
                      }
                    }
                  }]
                }
              }
            }
            """.trimIndent(),
        )
        val shelves = YtMusicBrowse.parseHomeShelves(homeRoot)
        assertEquals(1, shelves.size)
        assertEquals("Quick picks", shelves[0].title)
        assertEquals("vq111", shelves[0].tracks[0].videoId)

        val sectionsRoot = JSONObject(
            """
            {
              "contents": {
                "singleColumnBrowseResultsRenderer": {
                  "tabs": [{
                    "tabRenderer": {
                      "endpoint": { "browseEndpoint": { "browseId": "UC_artist_dp" } },
                      "content": {
                        "sectionListRenderer": {
                          "contents": [{
                            "musicShelfRenderer": {
                              "title": { "runs": [{ "text": "Top songs" }] },
                              "bottomEndpoint": { "browseEndpoint": { "browseId": "VLPL123" } },
                              "contents": [{}]
                            }
                          }]
                        }
                      }
                    }
                  }]
                }
              }
            }
            """.trimIndent(),
        )
        val sections = YtMusicBrowse.parseSections(sectionsRoot)
        assertEquals(1, sections.size)
        assertEquals("VLPL123", sections[0].id)
        assertEquals("songs", sections[0].type)
        assertNotNull(searchRoot)
    }
}
