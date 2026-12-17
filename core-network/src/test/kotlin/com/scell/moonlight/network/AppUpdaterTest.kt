package com.scell.moonlight.network

import com.sun.net.httpserver.HttpServer
import java.net.InetSocketAddress
import java.nio.file.Files
import java.security.MessageDigest
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNotNull
import kotlin.test.assertTrue

class AppUpdaterTest {

    @Test
    fun semverComparisonAndReleaseJsonSelection() {
        assertTrue(AppUpdater.isNewer("v2.1.0", "2.0.0"))
        assertTrue(AppUpdater.isNewer("2.0.1", "v2.0.0"))
        assertFalse(AppUpdater.isNewer("v2.0.0", "2.0.0"))
        assertFalse(AppUpdater.isNewer("v1.9.9", "2.0.0"))

        val json = """
            {
              "tag_name": "v2.1.0",
              "name": "Moonlight 2.1.0",
              "body": "Faster library scanning and loudness normalization.",
              "html_url": "https://github.com/ScellyP/Moon-light-Windows/releases/tag/v2.1.0",
              "assets": [
                {
                  "name": "Moonlight-2.1.0-portable.zip",
                  "browser_download_url": "https://example.com/Moonlight.zip",
                  "size": 1000
                },
                {
                  "name": "Moonlight-2.1.0.msi",
                  "browser_download_url": "https://example.com/Moonlight.msi",
                  "size": 2048,
                  "digest": "sha256:ABCDEF0123456789"
                }
              ]
            }
        """.trimIndent()
        val info = AppUpdater.parseLatestReleaseJson(json)
        assertNotNull(info)
        assertEquals("v2.1.0", info.tag)
        assertNotNull(info.asset)
        assertEquals("Moonlight-2.1.0.msi", info.asset!!.name)
        assertEquals("abcdef0123456789", info.asset!!.sha256)
    }

    @Test
    fun downloadAndVerifyFollowsRedirectsAndVerifiesSha256() {
        val payload = "moonlight-installer-payload-12345".toByteArray()
        val sha = MessageDigest.getInstance("SHA-256").digest(payload).joinToString("") { "%02x".format(it) }
        val server = HttpServer.create(InetSocketAddress("127.0.0.1", 0), 0)
        val port = server.address.port
        server.createContext("/redirect") { ex ->
            ex.responseHeaders.add("Location", "http://127.0.0.1:$port/asset.msi?token=abc%3D123")
            ex.sendResponseHeaders(302, -1)
            ex.close()
        }
        server.createContext("/asset.msi") { ex ->
            assertEquals("token=abc%3D123", ex.requestURI.rawQuery)
            ex.sendResponseHeaders(200, payload.size.toLong())
            ex.responseBody.use { it.write(payload) }
        }
        server.start()
        val dir = Files.createTempDirectory("moonlight-updater-test-").toFile()
        try {
            val asset = AppUpdater.ReleaseAsset(
                name = "Moonlight-2.1.1.msi",
                downloadUrl = "http://127.0.0.1:$port/redirect",
                size = payload.size.toLong(),
                sha256 = sha,
            )
            val res = AppUpdater.downloadAndVerify(asset, dir)
            assertTrue(res.isSuccess, res.exceptionOrNull()?.message ?: "failed")
            val downloaded = res.getOrThrow()
            assertTrue(downloaded.isFile)
            assertEquals(payload.toList(), downloaded.readBytes().toList())
        } finally {
            server.stop(0)
            dir.deleteRecursively()
        }
    }

    @Test
    fun externalUpdaterScriptExtractionAndResultRoundTrip() {
        val dir = Files.createTempDirectory("moonlight-ext-updater-test-").toFile()
        try {
            val script = AppUpdater.writeExternalUpdaterScript(dir)
            assertTrue(script.isFile)
            val content = script.readText(Charsets.UTF_8)
            assertTrue(content.contains("Moonlight Updater"))
            assertTrue(content.contains("REINSTALLMODE=vomus"))

            val resultFile = java.io.File(dir, "last-update-result.json")
            resultFile.writeText("""{"status":"ok","targetVersion":"v2.1.5","exitCode":0,"message":"Updated cleanly."}""")
            val parsed = AppUpdater.readAndConsumeUpdateResult(dir)
            assertNotNull(parsed)
            assertEquals("ok", parsed.status)
            assertEquals("v2.1.5", parsed.targetVersion)
            assertEquals(0, parsed.exitCode)
            assertFalse(resultFile.exists())

            val payload = "verified-msi-content".toByteArray()
            val sha = MessageDigest.getInstance("SHA-256").digest(payload).joinToString("") { "%02x".format(it) }
            val msiFile = java.io.File(dir, "Moonlight-2.1.5.msi").apply { writeBytes(payload) }
            val asset = AppUpdater.ReleaseAsset("Moonlight-2.1.5.msi", "https://example.com/m.msi", payload.size.toLong(), sha)
            assertNotNull(AppUpdater.findVerifiedExistingAsset(asset, dir))

            val badShaAsset = asset.copy(sha256 = "0000000000000000000000000000000000000000000000000000000000000000")
            assertFalse(AppUpdater.findVerifiedExistingAsset(badShaAsset, dir) != null)
            assertTrue(msiFile.isFile)
        } finally {
            dir.deleteRecursively()
        }
    }
}
