package com.scell.moonlight.sync

import kotlinx.serialization.encodeToString
import kotlinx.serialization.json.Json
import org.json.JSONArray
import org.json.JSONObject
import java.io.File
import java.net.URL
import java.nio.file.Files
import java.security.SecureRandom
import java.security.cert.CertificateException
import java.security.cert.X509Certificate
import javax.net.ssl.HostnameVerifier
import javax.net.ssl.HttpsURLConnection
import javax.net.ssl.SSLContext
import javax.net.ssl.TrustManager
import javax.net.ssl.X509TrustManager
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertTrue

class LanSyncServerIntegrationTest {

    private val json = Json { ignoreUnknownKeys = true; encodeDefaults = true }

    private data class HttpRes(val status: Int, val body: String)

    @Test
    fun endToEndTlsPairingPlaylistJsonSharingAndAuthEnforcement() {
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

        val trustMgr = object : X509TrustManager {
            override fun checkClientTrusted(chain: Array<out X509Certificate>?, authType: String?) {}
            override fun checkServerTrusted(chain: Array<out X509Certificate>?, authType: String?) {
                val leaf = chain?.firstOrNull() ?: throw CertificateException("No server cert")
                val fp = SyncAuthStore.sha256Hex(leaf.encoded)
                if (!SyncAuthStore.constantTimeEqualsHex(fp, certMat.certSha256)) {
                    throw CertificateException("Pinned certificate mismatch")
                }
            }
            override fun getAcceptedIssuers(): Array<X509Certificate> = emptyArray()
        }
        val ssl = SSLContext.getInstance("TLS").apply {
            init(null, arrayOf<TrustManager>(trustMgr), SecureRandom())
        }
        val verifier = HostnameVerifier { _, session ->
            val leaf = session.peerCertificates?.firstOrNull() as? X509Certificate ?: return@HostnameVerifier false
            SyncAuthStore.constantTimeEqualsHex(SyncAuthStore.sha256Hex(leaf.encoded), certMat.certSha256)
        }

        fun request(
            method: String,
            url: String,
            token: String? = null,
            body: String? = null,
        ): HttpRes {
            val conn = (URL(url).openConnection() as HttpsURLConnection).apply {
                sslSocketFactory = ssl.socketFactory
                hostnameVerifier = verifier
                requestMethod = method
                connectTimeout = 10_000
                readTimeout = 10_000
                useCaches = false
                if (!token.isNullOrBlank()) setRequestProperty("Authorization", "Bearer $token")
                if (body != null) {
                    doOutput = true
                    setRequestProperty("Content-Type", "application/json; charset=utf-8")
                }
            }
            return try {
                if (body != null) {
                    conn.outputStream.use { it.write(body.toByteArray(Charsets.UTF_8)) }
                }
                val code = conn.responseCode
                val stream = if (code in 200..299) conn.inputStream else conn.errorStream
                val text = stream?.bufferedReader(Charsets.UTF_8)?.use { it.readText() }.orEmpty()
                HttpRes(code, text)
            } finally {
                conn.disconnect()
            }
        }

        try {
            val base = "https://127.0.0.1:$port"

            // 1. Public info works over HTTPS
            val infoRes = request("GET", "$base/api/v1/info")
            assertEquals(200, infoRes.status)

            // 2. Protected endpoints reject missing/invalid bearer token
            assertEquals(401, request("GET", "$base/api/v1/manifest").status)
            assertEquals(401, request("GET", "$base/api/v1/playlists").status)

            // 3. Arm pairing and exchange PIN for bearer token
            val session = authStore.startPairingSession("127.0.0.1", port, certMat.certSha256)
            val pairHttp = request(
                method = "POST",
                url = "$base/api/v1/pair",
                body = json.encodeToString(PairRequest("android-e2e", "Pixel", "android", session.pin)),
            )
            assertEquals(200, pairHttp.status)
            val pairResp = json.decodeFromString<PairResponse>(pairHttp.body)
            val token = pairResp.token

            // 4. Audio/cover endpoints are disabled in playlist-JSON-only sync
            val fileRes = request("GET", "$base/api/v1/file?ref=Songs/Test.mp3", token = token)
            assertEquals(404, fileRes.status)

            // 5. Upload a playlist JSON via POST /api/v1/playlist and read it back
            val playlistJson = JSONObject()
                .put("format", "moonlight-playlist")
                .put("version", 1)
                .put("id", "pl-roadtrip")
                .put("name", "Roadtrip")
                .put("updatedAt", "2026-12-17T18:00:00+0000")
                .put("songs", JSONArray().put(JSONObject().put("ref", "Songs/Drive.mp3").put("title", "Drive")))
                .toString(2)

            val uploadPl = request("POST", "$base/api/v1/playlist", token = token, body = playlistJson)
            assertEquals(200, uploadPl.status)
            assertTrue(File(libRoot, "playlists/pl-roadtrip.json").isFile)

            val getPl = request("GET", "$base/api/v1/playlist?id=pl-roadtrip", token = token)
            assertEquals(200, getPl.status)
            val fetchedObj = JSONObject(getPl.body)
            assertEquals("Roadtrip", fetchedObj.getString("name"))
            assertEquals("2026-12-17T18:00:00+0000", fetchedObj.getString("updatedAt"))

            // 6. Manifest and /api/v1/playlists reflect the playlist and omit audio files
            val manifestRes = request("GET", "$base/api/v1/manifest", token = token)
            assertEquals(200, manifestRes.status)
            val manifest = json.decodeFromString<SyncManifest>(manifestRes.body)
            assertTrue(manifest.audioFiles.isEmpty())
            assertEquals(1, manifest.playlists.size)
            assertEquals("pl-roadtrip", manifest.playlists.first().id)

            // 7. Delete playlist via /api/v1/metadata and verify tombstone appears
            val metaDel = request(
                method = "POST",
                url = "$base/api/v1/metadata",
                token = token,
                body = json.encodeToString(
                    SyncMetadataApplyRequest(
                        deletedPlaylistIds = listOf(SyncDeletedPlaylist("pl-roadtrip", 2000L)),
                    ),
                ),
            )
            assertEquals(200, metaDel.status)
            val delResp = json.decodeFromString<SyncMetadataApplyResponse>(metaDel.body)
            assertEquals(1, delResp.deletedPlaylists)
            assertFalse(File(libRoot, "playlists/pl-roadtrip.json").exists())

            val playlistsAfterDel = request("GET", "$base/api/v1/playlists", token = token)
            assertEquals(200, playlistsAfterDel.status)
            val plBody = json.decodeFromString<LanSyncServer.PlaylistsResponse>(playlistsAfterDel.body)
            assertTrue(plBody.playlists.isEmpty())
            assertEquals(listOf("pl-roadtrip"), plBody.deletedPlaylists.map { it.id })
        } finally {
            server.stop()
            libRoot.deleteRecursively()
            syncDir.deleteRecursively()
        }
    }
}
