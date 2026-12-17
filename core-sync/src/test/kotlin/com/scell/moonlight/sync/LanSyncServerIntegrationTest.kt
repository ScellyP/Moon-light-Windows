package com.scell.moonlight.sync

import io.ktor.client.HttpClient
import io.ktor.client.engine.cio.CIO
import io.ktor.client.request.get
import io.ktor.client.request.header
import io.ktor.client.request.post
import io.ktor.client.request.setBody
import io.ktor.client.statement.bodyAsText
import io.ktor.http.ContentType
import io.ktor.http.HttpHeaders
import io.ktor.http.HttpStatusCode
import io.ktor.http.contentType
import kotlinx.coroutines.runBlocking
import kotlinx.serialization.encodeToString
import kotlinx.serialization.json.Json
import org.json.JSONArray
import org.json.JSONObject
import java.io.File
import java.nio.file.Files
import java.security.cert.X509Certificate
import javax.net.ssl.X509TrustManager
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertTrue

class LanSyncServerIntegrationTest {

    private val json = Json { ignoreUnknownKeys = true; encodeDefaults = true }

    @Test
    fun endToEndTlsPairingPlaylistJsonSharingAndAuthEnforcement() = runBlocking {
        val libRoot = Files.createTempDirectory("moonlight-e2e-lib-").toFile()
        val syncDir = Files.createTempDirectory("moonlight-e2e-sync-").toFile()
        val authStore = SyncAuthStore(syncDir)
        val certMgr = SyncCertificateManager(syncDir)
        val certMat = certMgr.getOrCreateMaterial()
        val manifestBuilder = SyncManifestBuilder(libRoot, syncDir)
        val applier = SyncStorageApplier(libRoot)
        val stateStore = SyncStateStore(syncDir)

        val server = LanSyncServer(
            authStore = authStore,
            certMaterial = certMat,
            manifestBuilder = manifestBuilder,
            storageApplier = applier,
            stateStore = stateStore,
            port = 0,
            bindHost = "127.0.0.1",
        )
        val port = server.start()

        val client = HttpClient(CIO) {
            engine {
                https {
                    serverName = "moonlight.local"
                    trustManager = object : X509TrustManager {
                        override fun checkClientTrusted(chain: Array<out X509Certificate>?, authType: String?) {}
                        override fun checkServerTrusted(chain: Array<out X509Certificate>?, authType: String?) {
                            val leaf = chain?.firstOrNull() ?: error("No server cert")
                            val fp = SyncAuthStore.sha256Hex(leaf.encoded)
                            if (!SyncAuthStore.constantTimeEqualsHex(fp, certMat.certSha256)) {
                                error("Pinned certificate mismatch")
                            }
                        }
                        override fun getAcceptedIssuers(): Array<X509Certificate> = emptyArray()
                    }
                }
            }
        }

        try {
            val base = "https://127.0.0.1:$port"

            // 1. Public info works over HTTPS
            val infoRes = client.get("$base/api/v1/info")
            assertEquals(HttpStatusCode.OK, infoRes.status)

            // 2. Protected endpoints reject missing/invalid bearer token
            assertEquals(HttpStatusCode.Unauthorized, client.get("$base/api/v1/manifest").status)
            assertEquals(HttpStatusCode.Unauthorized, client.get("$base/api/v1/playlists").status)

            // 3. Arm pairing and exchange PIN for bearer token
            val session = authStore.startPairingSession("127.0.0.1", port, certMat.certSha256)
            val pairHttp = client.post("$base/api/v1/pair") {
                contentType(ContentType.Application.Json)
                setBody(json.encodeToString(PairRequest("android-e2e", "Pixel", "android", session.pin)))
            }
            assertEquals(HttpStatusCode.OK, pairHttp.status)
            val pairResp = json.decodeFromString<PairResponse>(pairHttp.bodyAsText())
            val token = pairResp.token

            // 4. Audio/cover endpoints are disabled in playlist-JSON-only sync
            val fileRes = client.get("$base/api/v1/file?ref=Songs/Test.mp3") {
                header(HttpHeaders.Authorization, "Bearer $token")
            }
            assertEquals(HttpStatusCode.NotFound, fileRes.status)

            // 5. Upload a playlist JSON via POST /api/v1/playlist and read it back
            val playlistJson = JSONObject()
                .put("format", "moonlight-playlist")
                .put("version", 1)
                .put("id", "pl-roadtrip")
                .put("name", "Roadtrip")
                .put("updatedAt", "2026-12-17T18:00:00+0000")
                .put("songs", JSONArray().put(JSONObject().put("ref", "Songs/Drive.mp3").put("title", "Drive")))
                .toString(2)

            val uploadPl = client.post("$base/api/v1/playlist") {
                header(HttpHeaders.Authorization, "Bearer $token")
                contentType(ContentType.Application.Json)
                setBody(playlistJson)
            }
            assertEquals(HttpStatusCode.OK, uploadPl.status)
            assertTrue(File(libRoot, "playlists/pl-roadtrip.json").isFile)

            val getPl = client.get("$base/api/v1/playlist?id=pl-roadtrip") {
                header(HttpHeaders.Authorization, "Bearer $token")
            }
            assertEquals(HttpStatusCode.OK, getPl.status)
            val fetchedObj = JSONObject(getPl.bodyAsText())
            assertEquals("Roadtrip", fetchedObj.getString("name"))
            assertEquals("2026-12-17T18:00:00+0000", fetchedObj.getString("updatedAt"))

            // 6. Manifest and /api/v1/playlists reflect the playlist and omit audio files
            val manifestRes = client.get("$base/api/v1/manifest") {
                header(HttpHeaders.Authorization, "Bearer $token")
            }
            assertEquals(HttpStatusCode.OK, manifestRes.status)
            val manifest = json.decodeFromString<SyncManifest>(manifestRes.bodyAsText())
            assertTrue(manifest.audioFiles.isEmpty())
            assertEquals(1, manifest.playlists.size)
            assertEquals("pl-roadtrip", manifest.playlists.first().id)

            // 7. Delete playlist via /api/v1/metadata and verify tombstone appears
            val metaDel = client.post("$base/api/v1/metadata") {
                header(HttpHeaders.Authorization, "Bearer $token")
                contentType(ContentType.Application.Json)
                setBody(
                    json.encodeToString(
                        SyncMetadataApplyRequest(
                            deletedPlaylistIds = listOf(SyncDeletedPlaylist("pl-roadtrip", 2000L)),
                        ),
                    ),
                )
            }
            assertEquals(HttpStatusCode.OK, metaDel.status)
            val delResp = json.decodeFromString<SyncMetadataApplyResponse>(metaDel.bodyAsText())
            assertEquals(1, delResp.deletedPlaylists)
            assertFalse(File(libRoot, "playlists/pl-roadtrip.json").exists())

            val playlistsAfterDel = client.get("$base/api/v1/playlists") {
                header(HttpHeaders.Authorization, "Bearer $token")
            }
            assertEquals(HttpStatusCode.OK, playlistsAfterDel.status)
            val plBody = json.decodeFromString<LanSyncServer.PlaylistsResponse>(playlistsAfterDel.bodyAsText())
            assertTrue(plBody.playlists.isEmpty())
            assertEquals(listOf("pl-roadtrip"), plBody.deletedPlaylists.map { it.id })
        } finally {
            client.close()
            server.stop()
            libRoot.deleteRecursively()
            syncDir.deleteRecursively()
        }
    }
}
