package com.scell.moonlight.sync

import io.ktor.client.HttpClient
import io.ktor.client.engine.cio.CIO
import io.ktor.client.request.get
import io.ktor.client.request.header
import io.ktor.client.request.post
import io.ktor.client.request.setBody
import io.ktor.client.statement.bodyAsBytes
import io.ktor.client.statement.bodyAsText
import io.ktor.http.ContentType
import io.ktor.http.HttpHeaders
import io.ktor.http.HttpStatusCode
import io.ktor.http.contentType
import kotlinx.coroutines.runBlocking
import kotlinx.serialization.encodeToString
import kotlinx.serialization.json.Json
import java.io.File
import java.nio.file.Files
import java.security.cert.X509Certificate
import javax.net.ssl.X509TrustManager
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue

class LanSyncServerIntegrationTest {

    private val json = Json { ignoreUnknownKeys = true; encodeDefaults = true }

    @Test
    fun endToEndTlsPairingRangeTransferAndAuthEnforcement() = runBlocking {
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

        // Client pins the exact server cert SHA-256 fingerprint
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
            val unauth = client.get("$base/api/v1/manifest")
            assertEquals(HttpStatusCode.Unauthorized, unauth.status)

            // 3. Arm pairing and exchange PIN for bearer token
            val session = authStore.startPairingSession("127.0.0.1", port, certMat.certSha256)
            val pairHttp = client.post("$base/api/v1/pair") {
                contentType(ContentType.Application.Json)
                setBody(json.encodeToString(PairRequest("android-e2e", "Pixel", "android", session.pin)))
            }
            assertEquals(HttpStatusCode.OK, pairHttp.status)
            val pairResp = json.decodeFromString<PairResponse>(pairHttp.bodyAsText())
            val token = pairResp.token

            // 4. Upload audio with SHA-256 verification
            val audioBytes = "0123456789abcdef".toByteArray()
            val sha = SyncAuthStore.sha256Hex(audioBytes)
            val uploadRes = client.post("$base/api/v1/file?ref=Songs/RangeTest.mp3&sha256=$sha&size=${audioBytes.size}") {
                header(HttpHeaders.Authorization, "Bearer $token")
                setBody(audioBytes)
            }
            assertEquals(HttpStatusCode.OK, uploadRes.status)
            assertTrue(File(libRoot, "Songs/RangeTest.mp3").isFile)

            // 5. Partial Range download (bytes 2..5 => "2345")
            val rangeRes = client.get("$base/api/v1/file?ref=Songs/RangeTest.mp3") {
                header(HttpHeaders.Authorization, "Bearer $token")
                header(HttpHeaders.Range, "bytes=2-5")
            }
            assertEquals(HttpStatusCode.PartialContent, rangeRes.status)
            assertEquals("2345", rangeRes.bodyAsBytes().decodeToString())

            // 6. Manifest includes uploaded file
            val manifestRes = client.get("$base/api/v1/manifest") {
                header(HttpHeaders.Authorization, "Bearer $token")
            }
            assertEquals(HttpStatusCode.OK, manifestRes.status)
            val manifest = json.decodeFromString<SyncManifest>(manifestRes.bodyAsText())
            assertEquals(1, manifest.audioFiles.size)
            assertEquals("Songs/RangeTest.mp3", manifest.audioFiles.first().ref)
            assertEquals(sha, manifest.audioFiles.first().sha256)
        } finally {
            client.close()
            server.stop()
            libRoot.deleteRecursively()
            syncDir.deleteRecursively()
        }
    }
}
