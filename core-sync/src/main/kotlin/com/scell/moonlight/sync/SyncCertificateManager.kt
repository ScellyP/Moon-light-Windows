package com.scell.moonlight.sync

import io.ktor.network.tls.certificates.buildKeyStore
import io.ktor.network.tls.certificates.saveToFile
import java.io.File
import java.net.InetAddress
import java.security.KeyStore
import java.security.SecureRandom
import java.security.cert.X509Certificate
import java.util.Base64
import java.util.Date

/**
 * Persists a stable self-signed PKCS12 TLS certificate in %APPDATA%\Moonlight\sync\server.p12
 * so paired Android clients can pin its SHA-256 fingerprint across restarts.
 */
class SyncCertificateManager(
    private val syncDir: File,
) {
    companion object {
        const val KEY_ALIAS = "moonlight-sync"
        private const val THIRTY_DAYS_MS = 30L * 24L * 3600L * 1000L
    }

    data class Material(
        val keyStoreFile: File,
        val keyStore: KeyStore,
        val keyAlias: String,
        val storePassword: String,
        val keyPassword: String,
        val certSha256: String,
    )

    private val keyStoreFile = File(syncDir, "server.p12")
    private val secretFile = File(syncDir, "keystore.secret")

    @Synchronized
    fun getOrCreateMaterial(extraHosts: List<String> = emptyList()): Material {
        syncDir.mkdirs()
        val secret = loadOrCreateSecret()
        loadValidKeyStore(secret)?.let { (ks, cert) ->
            return Material(
                keyStoreFile = keyStoreFile,
                keyStore = ks,
                keyAlias = KEY_ALIAS,
                storePassword = secret,
                keyPassword = secret,
                certSha256 = SyncAuthStore.sha256Hex(cert.encoded),
            )
        }

        val domains = (listOf("localhost", "moonlight.local") + extraHosts)
            .map { it.trim() }
            .filter { it.isNotEmpty() }
            .distinct()
        val ips = (listOf("127.0.0.1") + SyncAuthStore.discoverLanIpv4Addresses())
            .distinct()
            .mapNotNull { ip ->
                try {
                    InetAddress.getByName(ip)
                } catch (_: Exception) {
                    null
                }
            }

        val generated = buildKeyStore {
            certificate(KEY_ALIAS) {
                password = secret
                daysValid = 3650
                keySizeInBits = 2048
                this.domains = domains
                this.ipAddresses = ips
            }
        }
        val tmp = File(keyStoreFile.path + ".tmp")
        generated.saveToFile(tmp, secret)
        if (keyStoreFile.exists()) keyStoreFile.delete()
        if (!tmp.renameTo(keyStoreFile)) {
            tmp.copyTo(keyStoreFile, overwrite = true)
            tmp.delete()
        }
        val cert = generated.getCertificate(KEY_ALIAS) as X509Certificate
        return Material(
            keyStoreFile = keyStoreFile,
            keyStore = generated,
            keyAlias = KEY_ALIAS,
            storePassword = secret,
            keyPassword = secret,
            certSha256 = SyncAuthStore.sha256Hex(cert.encoded),
        )
    }

    private fun loadValidKeyStore(secret: String): Pair<KeyStore, X509Certificate>? {
        if (!keyStoreFile.isFile || keyStoreFile.length() <= 0L) return null
        return try {
            val ks = KeyStore.getInstance("PKCS12")
            keyStoreFile.inputStream().use { ks.load(it, secret.toCharArray()) }
            val cert = ks.getCertificate(KEY_ALIAS) as? X509Certificate ?: return null
            val minValid = Date(System.currentTimeMillis() + THIRTY_DAYS_MS)
            if (cert.notAfter.before(minValid)) return null
            ks to cert
        } catch (_: Exception) {
            null
        }
    }

    private fun loadOrCreateSecret(): String {
        if (secretFile.isFile && secretFile.length() in 16..256) {
            val existing = secretFile.readText(Charsets.UTF_8).trim()
            if (existing.length >= 16) return existing
        }
        val bytes = ByteArray(24).also { SecureRandom().nextBytes(it) }
        val generated = Base64.getUrlEncoder().withoutPadding().encodeToString(bytes)
        val tmp = File(secretFile.path + ".tmp")
        tmp.writeText(generated, Charsets.UTF_8)
        if (secretFile.exists()) secretFile.delete()
        if (!tmp.renameTo(secretFile)) {
            secretFile.writeText(generated, Charsets.UTF_8)
            tmp.delete()
        }
        return generated
    }
}
