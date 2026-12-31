package com.scell.moonlight.sync

import kotlinx.serialization.encodeToString
import kotlinx.serialization.json.Json
import java.io.File
import java.net.Inet4Address
import java.net.NetworkInterface
import java.security.MessageDigest
import java.security.SecureRandom
import java.util.Base64
import java.util.UUID

/**
 * Atomic storage for local sync identity, paired peer token hashes, and constant-time bearer auth + PIN pairing.
 */
class SyncAuthStore(
    private val syncDir: File,
) {
    companion object {
        private val json = Json {
            ignoreUnknownKeys = true
            prettyPrint = true
            encodeDefaults = true
        }
        private val DEVICE_ID_RE = Regex("^[a-zA-Z0-9._-]{6,80}$")

        fun sha256Hex(bytes: ByteArray): String {
            val digest = MessageDigest.getInstance("SHA-256").digest(bytes)
            return digest.joinToString("") { "%02x".format(it) }
        }

        fun sha256Hex(text: String): String = sha256Hex(text.toByteArray(Charsets.UTF_8))

        fun constantTimeEqualsHex(a: String, b: String): Boolean {
            val ab = a.lowercase().toByteArray(Charsets.US_ASCII)
            val bb = b.lowercase().toByteArray(Charsets.US_ASCII)
            return ab.size == bb.size && MessageDigest.isEqual(ab, bb)
        }

        private val VIRTUAL_IFACE_HINTS = listOf(
            "vethernet", "vmware", "virtualbox", "hyper-v", "wsl", "docker", "vpn", "tap-", "tun", "loopback", "bluetooth",
        )
        @Volatile private var cachedAddrs: List<String> = emptyList()
        @Volatile private var cachedAtMs = 0L

        /** Address the OS would use for outbound LAN traffic (no packet is actually sent). */
        private fun defaultRouteIpv4(): String? = try {
            java.net.DatagramSocket().use { s ->
                s.connect(java.net.InetAddress.getByName("192.0.2.1"), 9)
                (s.localAddress as? Inet4Address)?.hostAddress?.takeIf { it != "0.0.0.0" }
            }
        } catch (_: Exception) {
            null
        }

        /** Cached for 5s unless [forceRefresh] is true: NetworkInterface enumeration is slow on Windows with many virtual adapters. */
        fun discoverLanIpv4Addresses(forceRefresh: Boolean = false): List<String> {
            val now = System.currentTimeMillis()
            if (!forceRefresh && cachedAddrs.isNotEmpty() && now - cachedAtMs < 5_000L) return cachedAddrs
            val fresh = discoverUncached()
            cachedAddrs = fresh
            cachedAtMs = now
            return fresh
        }

        private fun discoverUncached(): List<String> = try {
            val result = ArrayList<String>()
            val interfaces = NetworkInterface.getNetworkInterfaces() ?: return emptyList()
            while (interfaces.hasMoreElements()) {
                val iface = interfaces.nextElement()
                try {
                    if (!iface.isUp || iface.isLoopback || iface.isVirtual) continue
                    val label = (iface.displayName.orEmpty() + " " + iface.name.orEmpty()).lowercase()
                    if (VIRTUAL_IFACE_HINTS.any { label.contains(it) }) continue
                    val addrs = iface.inetAddresses
                    while (addrs.hasMoreElements()) {
                        val addr = addrs.nextElement()
                        if (addr is Inet4Address && !addr.isLoopbackAddress && addr.isSiteLocalAddress) {
                            addr.hostAddress?.let(result::add)
                        }
                    }
                } catch (_: Exception) {
                    // Skip broken/restricted adapters instead of aborting the whole scan.
                }
            }
            val preferred = defaultRouteIpv4()
            result.distinct().sortedByDescending { it == preferred }
        } catch (_: Exception) {
            emptyList()
        }
    }

    private val random = SecureRandom()
    private val identityFile = File(syncDir, "identity.json")
    private val devicesFile = File(syncDir, "paired-devices.json")

    private var activePinHash: String? = null
    private var activePairingSession: SyncPairingSession? = null

    @Synchronized
    fun getOrCreateIdentity(defaultDeviceName: String = defaultHostName()): SyncDeviceInfo {
        readJsonFile<SyncDeviceInfo>(identityFile)?.let { existing ->
            if (DEVICE_ID_RE.matches(existing.deviceId)) return existing
        }
        val created = SyncDeviceInfo(
            deviceId = "pc-" + UUID.randomUUID().toString().replace("-", "").take(16),
            deviceName = defaultDeviceName.trim().ifBlank { "Moonlight PC" }.take(60),
            platform = "windows",
            protocolVersion = SyncProtocol.PROTOCOL_VERSION,
        )
        writeJsonAtomic(identityFile, created)
        return created
    }

    @Synchronized
    fun updateDeviceName(name: String): SyncDeviceInfo {
        val current = getOrCreateIdentity()
        val updated = current.copy(deviceName = name.trim().ifBlank { current.deviceName }.take(60))
        writeJsonAtomic(identityFile, updated)
        return updated
    }

    @Synchronized
    fun listPairedDevices(): List<PairedDeviceRecord> =
        readJsonFile<List<PairedDeviceRecord>>(devicesFile) ?: emptyList()

    @Synchronized
    fun authenticateBearer(rawToken: String?): PairedDeviceRecord? {
        if (rawToken.isNullOrBlank() || rawToken.length < 16) return null
        val presentedHash = sha256Hex(rawToken.trim())
        return listPairedDevices().firstOrNull { constantTimeEqualsHex(it.tokenSha256, presentedHash) }
    }

    @Synchronized
    fun unpairDevice(deviceId: String): Boolean {
        val current = listPairedDevices()
        val next = current.filterNot { it.deviceId == deviceId }
        if (next.size == current.size) return false
        writeJsonAtomic(devicesFile, next)
        return true
    }

    @Synchronized
    fun markSynced(deviceId: String, timestampMs: Long = System.currentTimeMillis()) {
        val current = listPairedDevices()
        val next = current.map { if (it.deviceId == deviceId) it.copy(lastSyncAtMs = timestampMs) else it }
        writeJsonAtomic(devicesFile, next)
    }

    @Synchronized
    fun updatePeerName(deviceId: String, deviceName: String) {
        val clean = deviceName.trim().take(60)
        if (clean.isEmpty()) return
        val current = listPairedDevices()
        var changed = false
        val next = current.map {
            if (it.deviceId == deviceId && it.deviceName != clean) {
                changed = true
                it.copy(deviceName = clean)
            } else {
                it
            }
        }
        if (changed) writeJsonAtomic(devicesFile, next)
    }

    @Synchronized
    fun startPairingSession(
        host: String,
        port: Int,
        certSha256: String,
        nowMs: Long = System.currentTimeMillis(),
    ): SyncPairingSession {
        val identity = getOrCreateIdentity()
        val pinInt = random.nextInt(1_000_000)
        val pin = pinInt.toString().padStart(6, '0')
        val expiresAt = nowMs + SyncProtocol.PAIRING_TTL_MS
        val payload = PairingPayload(
            v = SyncProtocol.PROTOCOL_VERSION,
            deviceId = identity.deviceId,
            deviceName = identity.deviceName,
            host = host,
            port = port,
            certSha256 = certSha256,
            pin = pin,
            expiresAtMs = expiresAt,
        )
        val payloadJson = json.encodeToString(payload)
        val qr = QrCodeEncoder.encode(payloadJson)
        val session = SyncPairingSession(
            pin = pin,
            expiresAtMs = expiresAt,
            qrPayloadJson = payloadJson,
            qrSize = qr.size,
            qrBits = qr.bits,
            failedAttempts = 0,
            locked = false,
        )
        activePinHash = sha256Hex(pin)
        activePairingSession = session
        return session
    }

    @Synchronized
    fun cancelPairingSession() {
        activePinHash = null
        activePairingSession = null
    }

    @Synchronized
    fun currentPairingSession(nowMs: Long = System.currentTimeMillis()): SyncPairingSession? {
        val cur = activePairingSession ?: return null
        if (nowMs >= cur.expiresAtMs || cur.locked) {
            activePinHash = null
            activePairingSession = null
            return null
        }
        return cur
    }

    sealed class PairResult {
        data class Success(val response: PairResponse, val device: PairedDeviceRecord) : PairResult()
        data class Failure(val reason: String, val httpStatus: Int) : PairResult()
    }

    @Synchronized
    fun completePairing(
        request: PairRequest,
        certSha256: String,
        nowMs: Long = System.currentTimeMillis(),
    ): PairResult {
        val session = activePairingSession
            ?: return PairResult.Failure("Pairing is not active on this PC.", 403)
        val expectedHash = activePinHash
            ?: return PairResult.Failure("Pairing is not active on this PC.", 403)

        if (session.locked) {
            return PairResult.Failure("Pairing locked due to too many invalid PIN attempts.", 429)
        }
        if (nowMs >= session.expiresAtMs) {
            cancelPairingSession()
            return PairResult.Failure("Pairing PIN expired. Start a new pairing session on PC.", 410)
        }
        if (!DEVICE_ID_RE.matches(request.deviceId)) {
            return PairResult.Failure("Invalid peer device ID.", 400)
        }

        val presentedPinHash = sha256Hex(request.pin.trim())
        if (!constantTimeEqualsHex(expectedHash, presentedPinHash)) {
            val attempts = session.failedAttempts + 1
            val locked = attempts >= SyncProtocol.MAX_PIN_ATTEMPTS
            activePairingSession = session.copy(failedAttempts = attempts, locked = locked)
            if (locked) activePinHash = null
            return PairResult.Failure(
                if (locked) "Too many failed PIN attempts. Pairing locked." else "Invalid pairing PIN.",
                if (locked) 429 else 401,
            )
        }

        val tokenBytes = ByteArray(32).also(random::nextBytes)
        val rawToken = Base64.getUrlEncoder().withoutPadding().encodeToString(tokenBytes)
        val record = PairedDeviceRecord(
            deviceId = request.deviceId,
            deviceName = request.deviceName.trim().ifBlank { "Android Device" }.take(60),
            platform = request.platform.trim().ifBlank { "android" }.take(24),
            tokenSha256 = sha256Hex(rawToken),
            pairedAtMs = nowMs,
            lastSyncAtMs = 0L,
        )
        val updated = listPairedDevices().filterNot { it.deviceId == record.deviceId } + record
        writeJsonAtomic(devicesFile, updated)
        cancelPairingSession()

        val identity = getOrCreateIdentity()
        return PairResult.Success(
            response = PairResponse(
                deviceId = identity.deviceId,
                deviceName = identity.deviceName,
                token = rawToken,
                certSha256 = certSha256,
                protocolVersion = SyncProtocol.PROTOCOL_VERSION,
            ),
            device = record,
        )
    }

    private fun defaultHostName(): String = try {
        java.net.InetAddress.getLocalHost().hostName
            ?.takeIf { it.isNotBlank() && it != "localhost" }
            ?: System.getenv("COMPUTERNAME")
            ?: "Moonlight PC"
    } catch (_: Exception) {
        System.getenv("COMPUTERNAME") ?: "Moonlight PC"
    }

    private inline fun <reified T> readJsonFile(file: File): T? {
        for (candidate in listOf(file, File(file.path + ".bak"))) {
            if (!candidate.isFile || candidate.length() <= 0L) continue
            try {
                return json.decodeFromString<T>(candidate.readText(Charsets.UTF_8))
            } catch (_: Exception) {
            }
        }
        return null
    }

    private inline fun <reified T> writeJsonAtomic(file: File, value: T) {
        syncDir.mkdirs()
        if (file.isFile && file.length() > 0L) {
            try {
                file.copyTo(File(file.path + ".bak"), overwrite = true)
            } catch (_: Exception) {
            }
        }
        val tmp = File(file.path + ".tmp")
        tmp.writeText(json.encodeToString(value), Charsets.UTF_8)
        if (file.exists()) file.delete()
        if (!tmp.renameTo(file)) {
            file.writeText(tmp.readText(Charsets.UTF_8), Charsets.UTF_8)
            tmp.delete()
        }
    }
}
