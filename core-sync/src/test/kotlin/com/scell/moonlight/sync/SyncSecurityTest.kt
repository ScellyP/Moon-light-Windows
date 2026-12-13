package com.scell.moonlight.sync

import java.io.File
import java.nio.file.Files
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlin.test.assertTrue

class SyncSecurityTest {
    @Test
    fun pairingFlowIssuesAndAuthenticatesHashedToken() {
        val dir = Files.createTempDirectory("moonlight-sync-auth-").toFile()
        try {
            val store = SyncAuthStore(dir)
            val id = store.getOrCreateIdentity("Test-PC")
            assertEquals("Test-PC", id.deviceName)

            val session = store.startPairingSession("192.168.1.50", 28443, "abcd1234", nowMs = 1000L)
            assertEquals(6, session.pin.length)
            assertTrue(session.qrSize > 0)
            assertEquals(session.qrSize * session.qrSize, session.qrBits.size)

            // Reject invalid PIN
            val bad = store.completePairing(
                PairRequest("android-1", "Pixel", "android", "000000".let { if (it == session.pin) "111111" else it }),
                certSha256 = "abcd1234",
                nowMs = 2000L,
            )
            assertTrue(bad is SyncAuthStore.PairResult.Failure)
            assertEquals(401, bad.httpStatus)

            // Accept valid PIN
            val ok = store.completePairing(
                PairRequest("android-1", "Pixel 9", "android", session.pin),
                certSha256 = "abcd1234",
                nowMs = 3000L,
            )
            assertTrue(ok is SyncAuthStore.PairResult.Success)
            val token = ok.response.token
            assertTrue(token.length >= 32)

            // Session is single-use and cleared
            assertNull(store.currentPairingSession(nowMs = 3500L))

            // Token authenticates properly, and raw token is not stored in paired-devices.json
            val authed = store.authenticateBearer(token)
            assertNotNull(authed)
            assertEquals("android-1", authed.deviceId)
            assertFalse(File(dir, "paired-devices.json").readText().contains(token))
            assertNull(store.authenticateBearer("wrong-token-value-123456"))

            // Unpair revokes immediately
            assertTrue(store.unpairDevice("android-1"))
            assertNull(store.authenticateBearer(token))
        } finally {
            dir.deleteRecursively()
        }
    }

    @Test
    fun pairingLocksOutAfterMaxPinFailures() {
        val dir = Files.createTempDirectory("moonlight-sync-lock-").toFile()
        try {
            val store = SyncAuthStore(dir)
            val session = store.startPairingSession("192.168.1.50", 28443, "cert", nowMs = 1000L)
            val wrongPin = if (session.pin == "000000") "999999" else "000000"
            repeat(SyncProtocol.MAX_PIN_ATTEMPTS - 1) {
                val res = store.completePairing(PairRequest("android-2", "Phone", "android", wrongPin), "cert", nowMs = 2000L)
                assertTrue(res is SyncAuthStore.PairResult.Failure)
                assertEquals(401, res.httpStatus)
            }
            val locked = store.completePairing(PairRequest("android-2", "Phone", "android", wrongPin), "cert", nowMs = 2000L)
            assertTrue(locked is SyncAuthStore.PairResult.Failure)
            assertEquals(429, locked.httpStatus)
            assertNull(store.currentPairingSession(nowMs = 2500L))
        } finally {
            dir.deleteRecursively()
        }
    }

    @Test
    fun certificateManagerPersistsStableFingerprint() {
        val dir = Files.createTempDirectory("moonlight-sync-cert-").toFile()
        try {
            val mgr = SyncCertificateManager(dir)
            val m1 = mgr.getOrCreateMaterial()
            val m2 = mgr.getOrCreateMaterial()
            assertTrue(m1.keyStoreFile.isFile)
            assertEquals(64, m1.certSha256.length)
            assertEquals(m1.certSha256, m2.certSha256)
        } finally {
            dir.deleteRecursively()
        }
    }
}
