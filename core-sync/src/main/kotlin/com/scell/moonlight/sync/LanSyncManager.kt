package com.scell.moonlight.sync

import com.scell.moonlight.network.PodcastStore
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import java.io.File

/**
 * Coordinates the PC-side LAN Sync lifecycle: TLS cert material, Ktor HTTPS server,
 * mDNS advertisement, pairing sessions, and paired device management.
 */
class LanSyncManager(
    private var libraryRoot: File,
    private val syncDir: File,
    private val podcastStore: PodcastStore? = null,
    private val port: Int = SyncProtocol.DEFAULT_PORT,
    private val onLibraryChanged: () -> Unit = {},
) {
    private val authStore = SyncAuthStore(syncDir)
    private val certManager = SyncCertificateManager(syncDir)
    private val stateStore = SyncStateStore(syncDir)
    private val mdns = MdnsAdvertiser()

    private var server: LanSyncServer? = null
    private var certMaterial: SyncCertificateManager.Material? = null

    private val _status = MutableStateFlow(buildInitialStatus())
    val status: StateFlow<SyncServerStatus> = _status.asStateFlow()

    @Synchronized
    fun start(): Result<SyncServerStatus> {
        if (server != null) return Result.success(_status.value)
        return try {
            val identity = authStore.getOrCreateIdentity()
            val hosts = SyncAuthStore.discoverLanIpv4Addresses()
            val material = certManager.getOrCreateMaterial(hosts)
            certMaterial = material

            val manifestBuilder = SyncManifestBuilder(libraryRoot, syncDir, podcastStore)
            val applier = SyncStorageApplier(libraryRoot, podcastStore).also { it.cleanupMaintenance() }
            val srv = LanSyncServer(
                authStore = authStore,
                certMaterial = material,
                manifestBuilder = manifestBuilder,
                storageApplier = applier,
                stateStore = stateStore,
                port = port,
                onLibraryChanged = onLibraryChanged,
                onSyncActivity = { msg -> refreshStatus(lastMessage = msg) },
            )
            val boundPort = srv.start()
            server = srv
            val mdnsOk = mdns.start(identity, boundPort, material.certSha256)
            refreshStatus(
                running = true,
                boundPort = boundPort,
                mdnsActive = mdnsOk,
                lastMessage = "Ready for your phone over Wi-Fi",
                error = null,
            )
            Result.success(_status.value)
        } catch (e: Exception) {
            stop()
            refreshStatus(
                running = false,
                mdnsActive = false,
                error = e.message ?: "Failed to start LAN Sync server",
            )
            Result.failure(e)
        }
    }

    @Synchronized
    fun stop() {
        mdns.stop()
        server?.stop()
        server = null
        authStore.cancelPairingSession()
        refreshStatus(running = false, mdnsActive = false, lastMessage = "Phone sync turned off", error = null)
    }

    @Synchronized
    fun updateLibraryRoot(newRoot: File) {
        if (newRoot == libraryRoot) return
        val wasRunning = server != null
        if (wasRunning) stop()
        libraryRoot = newRoot
        if (wasRunning) start()
    }

    @Synchronized
    fun startPairing(): Result<SyncPairingSession> {
        val started = if (server == null) start() else Result.success(_status.value)
        if (started.isFailure) return Result.failure(started.exceptionOrNull() ?: IllegalStateException("Server offline"))
        val mat = certMaterial ?: return Result.failure(IllegalStateException("TLS certificate not ready"))
        val host = SyncAuthStore.discoverLanIpv4Addresses().firstOrNull() ?: "127.0.0.1"
        val boundPort = server?.actualPort ?: port
        val session = authStore.startPairingSession(host = host, port = boundPort, certSha256 = mat.certSha256)
        refreshStatus(lastMessage = "Ready to connect (expires in 2 minutes)")
        return Result.success(session)
    }

    @Synchronized
    fun cancelPairing() {
        authStore.cancelPairingSession()
        refreshStatus()
    }

    @Synchronized
    fun unpairDevice(deviceId: String): Boolean {
        val removed = authStore.unpairDevice(deviceId)
        stateStore.removeBaseline(deviceId)
        refreshStatus(lastMessage = if (removed) "Disconnected phone" else _status.value.lastSyncMessage)
        return removed
    }

    @Synchronized
    fun updateDeviceName(name: String) {
        val updated = authStore.updateDeviceName(name)
        val srv = server
        val mat = certMaterial
        if (srv != null && mat != null) {
            val mdnsOk = mdns.start(updated, srv.actualPort, mat.certSha256)
            refreshStatus(mdnsActive = mdnsOk, lastMessage = "PC name updated to ${updated.deviceName}")
        } else {
            refreshStatus(lastMessage = "PC name updated to ${updated.deviceName}")
        }
    }

    @Synchronized
    fun refreshStatus(
        running: Boolean = server != null,
        boundPort: Int = server?.actualPort ?: port,
        mdnsActive: Boolean = _status.value.mdnsActive && running,
        lastMessage: String = _status.value.lastSyncMessage,
        error: String? = _status.value.lastError,
    ) {
        val identity = authStore.getOrCreateIdentity()
        _status.value = SyncServerStatus(
            running = running,
            deviceId = identity.deviceId,
            deviceName = identity.deviceName,
            port = boundPort,
            hostAddresses = SyncAuthStore.discoverLanIpv4Addresses(),
            certSha256 = certMaterial?.certSha256 ?: _status.value.certSha256,
            mdnsActive = mdnsActive,
            pairedDevices = authStore.listPairedDevices(),
            pairingSession = if (running) authStore.currentPairingSession() else null,
            activeConnections = server?.activeCount() ?: 0,
            lastSyncMessage = lastMessage,
            lastError = error,
        )
    }

    private fun buildInitialStatus(): SyncServerStatus {
        val identity = authStore.getOrCreateIdentity()
        return SyncServerStatus(
            running = false,
            deviceId = identity.deviceId,
            deviceName = identity.deviceName,
            port = port,
            hostAddresses = SyncAuthStore.discoverLanIpv4Addresses(),
            pairedDevices = authStore.listPairedDevices(),
        )
    }
}
