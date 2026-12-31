package com.scell.moonlight.sync

import com.scell.moonlight.network.PodcastStore
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import java.io.File
import java.net.InetAddress
import java.util.concurrent.Executors
import java.util.concurrent.ScheduledExecutorService
import java.util.concurrent.ScheduledFuture
import java.util.concurrent.TimeUnit

/**
 * Coordinates the PC-side LAN Sync lifecycle: TLS cert material, Ktor HTTPS server,
 * mDNS advertisement, pairing sessions, paired device management, and GMT-aligned
 * 15-minute library/network checks (:00, :15, :30, :45 GMT).
 */
class LanSyncManager(
    private var libraryRoot: File,
    private val syncDir: File,
    private val podcastStore: PodcastStore? = null,
    private val port: Int = SyncProtocol.DEFAULT_PORT,
    private val onLibraryChanged: () -> Unit = {},
) {
    data class ScheduledCheckResult(
        val ran: Boolean,
        val libraryChanged: Boolean = false,
        val mdnsRebound: Boolean = false,
        val syncStamp: String = "",
    )

    private val authStore = SyncAuthStore(syncDir)
    private val certManager = SyncCertificateManager(syncDir)
    private val stateStore = SyncStateStore(syncDir)
    private val mdns = MdnsAdvertiser()
    private val mdnsLock = Any()
    @Volatile private var mdnsGeneration: Long = 0L

    @Volatile private var server: LanSyncServer? = null
    private var certMaterial: SyncCertificateManager.Material? = null
    private var activeManifestBuilder: SyncManifestBuilder? = null
    private var lastObservedSyncStamp: String? = null
    @Volatile private var lastAdvertisedHost: String? = null
    private var lastScheduledCheckAtMs: Long = 0L
    private var nextScheduledCheckAtMs: Long = 0L

    private var scheduler: ScheduledExecutorService? = null
    private var scheduledTask: ScheduledFuture<*>? = null

    private val _status = MutableStateFlow(buildInitialStatus())
    val status: StateFlow<SyncServerStatus> = _status.asStateFlow()

    @Synchronized
    fun start(): Result<SyncServerStatus> {
        if (server != null) return Result.success(_status.value)
        return try {
            val identity = authStore.getOrCreateIdentity()
            val hosts = SyncAuthStore.discoverLanIpv4Addresses(forceRefresh = true)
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
            activeManifestBuilder = manifestBuilder
            lastObservedSyncStamp = try {
                manifestBuilder.computeSyncStamp()
            } catch (_: Exception) {
                null
            }
            val primaryHost = hosts.firstOrNull()
            val bindAddr = resolveBindAddress(primaryHost)
            val mdnsOk = synchronized(mdnsLock) {
                mdnsGeneration++
                if (bindAddr != null) {
                    mdns.start(identity, boundPort, material.certSha256, bindAddress = bindAddr)
                } else {
                    mdns.stop()
                    false
                }
            }
            lastAdvertisedHost = if (mdnsOk) primaryHost else null
            startGmtSchedulerLocked()
            refreshStatus(
                running = true,
                boundPort = boundPort,
                mdnsActive = mdnsOk,
                lastMessage = "Ready for your phone over Wi-Fi or hotspot",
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
    fun stop(asyncMdns: Boolean = false) {
        stopGmtSchedulerLocked()
        server?.stop()
        server = null
        activeManifestBuilder = null
        lastObservedSyncStamp = null
        lastAdvertisedHost = null
        authStore.cancelPairingSession()
        if (asyncMdns) {
            mdnsGeneration++
            mdns.stop(async = true)
        } else {
            synchronized(mdnsLock) {
                mdnsGeneration++
                mdns.stop(async = false)
            }
        }
        refreshStatus(running = false, mdnsActive = false, lastMessage = "Phone sync turned off", error = null)
    }

    private fun startGmtSchedulerLocked() {
        stopGmtSchedulerLocked()
        val exec = Executors.newSingleThreadScheduledExecutor { runnable ->
            Thread(runnable, "moonlight-lan-sync-gmt").apply { isDaemon = true }
        }
        scheduler = exec
        scheduleNextGmtTickLocked(exec, System.currentTimeMillis())
    }

    private fun scheduleNextGmtTickLocked(exec: ScheduledExecutorService, nowMs: Long) {
        if (exec.isShutdown || server == null) return
        val nextAtMs = GmtSyncSchedule.nextBoundaryMs(nowMs)
        val delayMs = (nextAtMs - nowMs).coerceAtLeast(GmtSyncSchedule.MIN_DELAY_MS)
        nextScheduledCheckAtMs = nextAtMs
        scheduledTask = try {
            exec.schedule(
                {
                    try {
                        runScheduledCheck(System.currentTimeMillis())
                    } catch (_: Exception) {
                    } finally {
                        synchronized(this) {
                            if (scheduler === exec && !exec.isShutdown && server != null) {
                                scheduleNextGmtTickLocked(exec, System.currentTimeMillis())
                                refreshStatus()
                            }
                        }
                    }
                },
                delayMs,
                TimeUnit.MILLISECONDS,
            )
        } catch (_: Exception) {
            null
        }
    }

    private fun stopGmtSchedulerLocked() {
        scheduledTask?.cancel(false)
        scheduledTask = null
        scheduler?.shutdownNow()
        scheduler = null
        nextScheduledCheckAtMs = 0L
    }

    private fun resolveBindAddress(host: String?): InetAddress? {
        if (host.isNullOrBlank()) return null
        return try {
            InetAddress.getByName(host)
        } catch (_: Exception) {
            null
        }
    }

    /**
     * Checks for new/changed library content and LAN IP changes (e.g., switching between Wi-Fi
     * and Android mobile hotspot). If the primary LAN IPv4 changed, mDNS is rebound explicitly
     * to that address without regenerating the pinned TLS certificate or holding the manager lock.
     */
    fun runScheduledCheck(nowMs: Long = System.currentTimeMillis()): ScheduledCheckResult {
        val srv: LanSyncServer
        val builder: SyncManifestBuilder
        val mat: SyncCertificateManager.Material
        val identity: SyncDeviceInfo
        val prevMdnsActive: Boolean
        synchronized(this) {
            srv = server ?: return ScheduledCheckResult(ran = false)
            builder = activeManifestBuilder ?: return ScheduledCheckResult(ran = false)
            mat = certMaterial ?: return ScheduledCheckResult(ran = false)
            identity = authStore.getOrCreateIdentity()
            prevMdnsActive = _status.value.mdnsActive
        }

        val freshHosts = SyncAuthStore.discoverLanIpv4Addresses(forceRefresh = true)
        val newStamp = try {
            builder.computeSyncStamp()
        } catch (_: Exception) {
            ""
        }

        val newPrimaryHost = freshHosts.firstOrNull()
        var mdnsRebound = false
        var mdnsUpdated = false
        var mdnsOk = prevMdnsActive
        var updatedAdvertisedHost = lastAdvertisedHost
        var observedMdnsGen = mdnsGeneration

        synchronized(mdnsLock) {
            if (server !== srv) return ScheduledCheckResult(ran = false)
            if (newPrimaryHost == null) {
                if (prevMdnsActive || lastAdvertisedHost != null) {
                    mdns.stop()
                    observedMdnsGen = ++mdnsGeneration
                    mdnsUpdated = true
                }
                mdnsOk = false
                updatedAdvertisedHost = null
            } else if (newPrimaryHost != lastAdvertisedHost || !prevMdnsActive) {
                val bindAddr = resolveBindAddress(newPrimaryHost)
                val ok = if (bindAddr != null) {
                    mdns.start(identity, srv.actualPort, mat.certSha256, bindAddress = bindAddr)
                } else {
                    mdns.stop()
                    false
                }
                if (server !== srv) {
                    if (server == null) mdns.stop(async = true)
                    return ScheduledCheckResult(ran = false)
                }
                observedMdnsGen = ++mdnsGeneration
                mdnsUpdated = true
                mdnsOk = ok
                updatedAdvertisedHost = if (ok) newPrimaryHost else null
                mdnsRebound = ok
            }
        }

        var libraryChanged = false
        synchronized(this) {
            if (server !== srv) return ScheduledCheckResult(ran = false)
            val applyMdnsState = mdnsUpdated && mdnsGeneration == observedMdnsGen
            if (applyMdnsState) {
                lastAdvertisedHost = updatedAdvertisedHost
            }
            val effectiveMdnsActive = if (applyMdnsState) mdnsOk else _status.value.mdnsActive

            if (newStamp.isNotBlank()) {
                val prev = lastObservedSyncStamp
                libraryChanged = prev != null && newStamp != prev
                lastObservedSyncStamp = newStamp
            }
            lastScheduledCheckAtMs = nowMs
            val msg = if (libraryChanged) {
                "Library changes ready for phone (${GmtSyncSchedule.formatGmtTime(nowMs)})"
            } else {
                _status.value.lastSyncMessage
            }
            refreshStatus(mdnsActive = effectiveMdnsActive, lastMessage = msg)
        }

        if (libraryChanged) {
            onLibraryChanged()
        }
        return ScheduledCheckResult(
            ran = true,
            libraryChanged = libraryChanged,
            mdnsRebound = mdnsRebound,
            syncStamp = newStamp,
        )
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
        val host = SyncAuthStore.discoverLanIpv4Addresses(forceRefresh = true).firstOrNull() ?: "127.0.0.1"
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
            val freshHost = SyncAuthStore.discoverLanIpv4Addresses(forceRefresh = true).firstOrNull()
            val bindAddr = resolveBindAddress(freshHost)
            val mdnsOk = synchronized(mdnsLock) {
                mdnsGeneration++
                if (bindAddr != null) {
                    mdns.start(updated, srv.actualPort, mat.certSha256, bindAddress = bindAddr)
                } else {
                    mdns.stop()
                    false
                }
            }
            lastAdvertisedHost = if (mdnsOk) freshHost else null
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
            lastScheduledCheckAtMs = lastScheduledCheckAtMs,
            nextScheduledCheckAtMs = if (running) nextScheduledCheckAtMs else 0L,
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
