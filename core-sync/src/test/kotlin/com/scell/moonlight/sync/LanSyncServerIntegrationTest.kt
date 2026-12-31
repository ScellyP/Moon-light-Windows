package com.scell.moonlight.sync

import kotlinx.serialization.encodeToString
import kotlinx.serialization.json.Json
import org.json.JSONArray
import org.json.JSONObject
import java.io.File
import java.net.URI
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
    fun endToEndTlsPairingPlaylistJsonAndReferencedSongTransfer() {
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
            bodyBytes: ByteArray? = null,
            contentType: String? = "application/json; charset=utf-8",
            extraHeaders: Map<String, String> = emptyMap(),
        ): HttpRes {
            val conn = (URI.create(url).toURL().openConnection() as HttpsURLConnection).apply {
                sslSocketFactory = ssl.socketFactory
                hostnameVerifier = verifier
                requestMethod = method
                connectTimeout = 10_000
                readTimeout = 10_000
                useCaches = false
                if (!token.isNullOrBlank()) setRequestProperty("Authorization", "Bearer $token")
                extraHeaders.forEach { (k, v) -> setRequestProperty(k, v) }
                if (bodyBytes != null) {
                    doOutput = true
                    if (contentType != null) setRequestProperty("Content-Type", contentType)
                }
            }
            return try {
                if (bodyBytes != null) {
                    conn.outputStream.use { it.write(bodyBytes) }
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

            // 1. Public info works over HTTPS and exposes syncStamp
            val infoRes = request("GET", "$base/api/v1/info")
            assertEquals(200, infoRes.status)
            val infoObj = json.decodeFromString<LanSyncServer.PublicInfoResponse>(infoRes.body)
            assertTrue(infoObj.syncStamp.isNotBlank())

            // 2. Protected endpoints reject missing/invalid bearer token
            assertEquals(401, request("GET", "$base/api/v1/manifest").status)
            assertEquals(401, request("GET", "$base/api/v1/playlists").status)

            // 3. Arm pairing and exchange PIN for bearer token
            val session = authStore.startPairingSession("127.0.0.1", port, certMat.certSha256)
            val pairHttp = request(
                method = "POST",
                url = "$base/api/v1/pair",
                bodyBytes = json.encodeToString(PairRequest("android-e2e", "Pixel", "android", session.pin)).toByteArray(),
            )
            assertEquals(200, pairHttp.status)
            val pairResp = json.decodeFromString<PairResponse>(pairHttp.body)
            val token = pairResp.token

            // 4. HEAD checks file existence, POST uploads song with SHA-256 verification, GET supports Range
            assertEquals(404, request("HEAD", "$base/api/v1/file?ref=Songs/Drive.mp3", token = token).status)
            val audioBytes = "0123456789abcdef".toByteArray()
            val audioSha = SyncAuthStore.sha256Hex(audioBytes)
            val uploadFile = request(
                method = "POST",
                url = "$base/api/v1/file?ref=Songs/Drive.mp3&sha256=$audioSha&size=${audioBytes.size}",
                token = token,
                bodyBytes = audioBytes,
                contentType = "application/octet-stream",
            )
            assertEquals(200, uploadFile.status)
            assertEquals(200, request("HEAD", "$base/api/v1/file?ref=Songs/Drive.mp3", token = token).status)

            val rangeRes = request(
                method = "GET",
                url = "$base/api/v1/file?ref=Songs/Drive.mp3",
                token = token,
                extraHeaders = mapOf("Range" to "bytes=2-5"),
            )
            assertEquals(206, rangeRes.status)
            assertEquals("2345", rangeRes.body)

            // 5. Upload a playlist referencing Songs/Drive.mp3 via POST /api/v1/playlist
            val playlistJson = JSONObject()
                .put("format", "moonlight-playlist")
                .put("version", 1)
                .put("id", "pl-roadtrip")
                .put("name", "Roadtrip")
                .put("updatedAt", "2026-12-17T18:00:00+0000")
                .put("songs", JSONArray().put(JSONObject().put("ref", "Songs/Drive.mp3").put("title", "Drive")))
                .toString(2)

            val uploadPl = request("POST", "$base/api/v1/playlist", token = token, bodyBytes = playlistJson.toByteArray())
            assertEquals(200, uploadPl.status)
            assertTrue(File(libRoot, "playlists/pl-roadtrip.json").isFile)

            // Unreferenced song should NOT appear in manifest.audioFiles
            File(libRoot, "Songs/Unreferenced.mp3").writeText("ignored")

            val manifestRes = request("GET", "$base/api/v1/manifest", token = token)
            assertEquals(200, manifestRes.status)
            val manifest = json.decodeFromString<SyncManifest>(manifestRes.body)
            assertEquals(listOf("pl-roadtrip"), manifest.playlists.map { it.id })
            assertEquals(listOf("Songs/Drive.mp3"), manifest.audioFiles.map { it.ref })

            // 6. Baseline can update peer's device name
            val baselineRes = request(
                method = "POST",
                url = "$base/api/v1/baseline",
                token = token,
                bodyBytes = """{"deviceName":"My Phone"}""".toByteArray(),
            )
            assertEquals(200, baselineRes.status)
            assertEquals("My Phone", authStore.listPairedDevices().first().deviceName)

            // 6b. POST /api/v1/deleted requires auth, records deleted song tombstones, and removes ref from playlists
            assertEquals(401, request("POST", "$base/api/v1/deleted", bodyBytes = "{}".toByteArray()).status)
            val deletedHttp = request(
                method = "POST",
                url = "$base/api/v1/deleted",
                token = token,
                bodyBytes = json.encodeToString(
                    SyncDeletedApplyRequest(
                        deletedSongs = listOf(SyncDeletedSong("Songs/Drive.mp3", 3000L)),
                    ),
                ).toByteArray(),
            )
            assertEquals(200, deletedHttp.status)
            val deletedResp = json.decodeFromString<SyncDeletedApplyResponse>(deletedHttp.body)
            assertEquals(1, deletedResp.recordedDeletedSongs)
            assertEquals(1, deletedResp.removedSongRefs)
            assertTrue(File(libRoot, "Songs/Drive.mp3").isFile)

            val manifestAfterDelRes = request("GET", "$base/api/v1/manifest", token = token)
            assertEquals(200, manifestAfterDelRes.status)
            val manifestAfterDel = json.decodeFromString<SyncManifest>(manifestAfterDelRes.body)
            assertEquals(listOf("Songs/Drive.mp3"), manifestAfterDel.deletedSongs.map { it.ref })
            assertTrue(manifestAfterDel.audioFiles.isEmpty())

            // 6c. clearedDeletedSongs clears the tombstone when the peer re-adds the song
            val clearHttp = request(
                method = "POST",
                url = "$base/api/v1/deleted",
                token = token,
                bodyBytes = json.encodeToString(
                    SyncDeletedApplyRequest(
                        clearedDeletedSongs = listOf("Songs/Drive.mp3", "../evil.mp3"),
                    ),
                ).toByteArray(),
            )
            assertEquals(200, clearHttp.status)
            val clearResp = json.decodeFromString<SyncDeletedApplyResponse>(clearHttp.body)
            assertEquals(1, clearResp.clearedDeletedSongs)
            val manifestAfterClearRes = request("GET", "$base/api/v1/manifest", token = token)
            assertEquals(200, manifestAfterClearRes.status)
            val manifestAfterClear = json.decodeFromString<SyncManifest>(manifestAfterClearRes.body)
            assertTrue(manifestAfterClear.deletedSongs.isEmpty())

            // 7. Delete playlist via /api/v1/metadata and verify tombstone appears without deleting audio
            val metaDel = request(
                method = "POST",
                url = "$base/api/v1/metadata",
                token = token,
                bodyBytes = json.encodeToString(
                    SyncMetadataApplyRequest(
                        deletedPlaylistIds = listOf(SyncDeletedPlaylist("pl-roadtrip", 2000L)),
                    ),
                ).toByteArray(),
            )
            assertEquals(200, metaDel.status)
            val delResp = json.decodeFromString<SyncMetadataApplyResponse>(metaDel.body)
            assertEquals(1, delResp.deletedPlaylists)
            assertFalse(File(libRoot, "playlists/pl-roadtrip.json").exists())
            assertTrue(File(libRoot, "Songs/Drive.mp3").isFile)
        } finally {
            server.stop()
            libRoot.deleteRecursively()
            syncDir.deleteRecursively()
        }
    }
}
