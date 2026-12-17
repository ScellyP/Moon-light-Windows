package com.scell.moonlight.sync

import io.ktor.http.ContentType
import io.ktor.http.HttpHeaders
import io.ktor.http.HttpStatusCode
import io.ktor.serialization.kotlinx.json.json
import io.ktor.server.application.ApplicationCall
import io.ktor.server.application.install
import io.ktor.server.engine.EmbeddedServer
import io.ktor.server.engine.applicationEnvironment
import io.ktor.server.engine.embeddedServer
import io.ktor.server.engine.sslConnector
import io.ktor.server.netty.Netty
import io.ktor.server.netty.NettyApplicationEngine
import io.ktor.server.plugins.contentnegotiation.ContentNegotiation
import io.ktor.server.request.receive
import io.ktor.server.request.receiveText
import io.ktor.server.response.respond
import io.ktor.server.response.respondText
import io.ktor.server.routing.get
import io.ktor.server.routing.post
import io.ktor.server.routing.routing
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import kotlinx.serialization.Serializable
import kotlinx.serialization.json.Json
import java.util.concurrent.atomic.AtomicInteger

/**
 * TLS-only (HTTPS) Ktor Netty LAN sync server for sharing playlist JSON files (`playlists/<id>.json`
 * and `.deleted` tombstones).
 * All sync endpoints enforce constant-time Bearer token auth and canonical ID validation.
 */
class LanSyncServer(
    private val authStore: SyncAuthStore,
    private val certMaterial: SyncCertificateManager.Material,
    private val manifestBuilder: SyncManifestBuilder,
    private val storageApplier: SyncStorageApplier,
    private val stateStore: SyncStateStore,
    private val port: Int = SyncProtocol.DEFAULT_PORT,
    private val bindHost: String = "0.0.0.0",
    private val onLibraryChanged: () -> Unit = {},
    private val onSyncActivity: (String) -> Unit = {},
) {
    @Serializable
    data class PublicInfoResponse(
        val device: SyncDeviceInfo,
        val pairingActive: Boolean,
        val certSha256: String,
    )

    @Serializable
    data class PlaylistsResponse(
        val playlists: List<SyncPlaylistEntry> = emptyList(),
        val deletedPlaylists: List<SyncDeletedPlaylist> = emptyList(),
    )

    @Serializable
    data class ErrorResponse(
        val error: String,
    )

    private var server: EmbeddedServer<NettyApplicationEngine, NettyApplicationEngine.Configuration>? = null
    private val activeConnections = AtomicInteger(0)

    val actualPort: Int get() = boundPort
    private var boundPort: Int = port

    @Synchronized
    fun start(): Int {
        if (server != null) return boundPort
        val instance = embeddedServer(
            factory = Netty,
            environment = applicationEnvironment {},
            configure = {
                sslConnector(
                    keyStore = certMaterial.keyStore,
                    keyAlias = certMaterial.keyAlias,
                    keyStorePassword = { certMaterial.storePassword.toCharArray() },
                    privateKeyPassword = { certMaterial.keyPassword.toCharArray() },
                ) {
                    this.host = bindHost
                    this.port = this@LanSyncServer.port
                    this.keyStorePath = certMaterial.keyStoreFile
                    this.enabledProtocols = listOf("TLSv1.3", "TLSv1.2")
                }
            },
        ) {
            install(ContentNegotiation) {
                json(
                    Json {
                        ignoreUnknownKeys = true
                        encodeDefaults = true
                    },
                )
            }

            routing {
                get("/api/v1/info") {
                    val info = authStore.getOrCreateIdentity()
                    val pairing = authStore.currentPairingSession() != null
                    call.respond(PublicInfoResponse(device = info, pairingActive = pairing, certSha256 = certMaterial.certSha256))
                }

                post("/api/v1/pair") {
                    val req = try {
                        call.receive<PairRequest>()
                    } catch (_: Exception) {
                        call.respond(HttpStatusCode.BadRequest, ErrorResponse("Invalid pairing request"))
                        return@post
                    }
                    when (val res = authStore.completePairing(req, certMaterial.certSha256)) {
                        is SyncAuthStore.PairResult.Success -> {
                            onSyncActivity("Paired with ${res.device.deviceName}")
                            call.respond(HttpStatusCode.OK, res.response)
                        }
                        is SyncAuthStore.PairResult.Failure -> {
                            call.respond(HttpStatusCode.fromValue(res.httpStatus), ErrorResponse(res.reason))
                        }
                    }
                }

                get("/api/v1/manifest") {
                    val peer = requirePeer(call) ?: return@get
                    activeConnections.incrementAndGet()
                    try {
                        val manifest = withContext(Dispatchers.IO) {
                            manifestBuilder.build(authStore.getOrCreateIdentity())
                        }
                        onSyncActivity("Shared ${manifest.playlists.size} playlist(s) with ${peer.deviceName}")
                        call.respond(HttpStatusCode.OK, manifest)
                    } finally {
                        activeConnections.decrementAndGet()
                    }
                }

                get("/api/v1/playlists") {
                    val peer = requirePeer(call) ?: return@get
                    activeConnections.incrementAndGet()
                    try {
                        val manifest = withContext(Dispatchers.IO) {
                            manifestBuilder.build(authStore.getOrCreateIdentity())
                        }
                        onSyncActivity("Shared ${manifest.playlists.size} playlist(s) with ${peer.deviceName}")
                        call.respond(
                            HttpStatusCode.OK,
                            PlaylistsResponse(
                                playlists = manifest.playlists,
                                deletedPlaylists = manifest.deletedPlaylists,
                            ),
                        )
                    } finally {
                        activeConnections.decrementAndGet()
                    }
                }

                get("/api/v1/playlist") {
                    val peer = requirePeer(call) ?: return@get
                    val id = call.request.queryParameters["id"].orEmpty()
                    activeConnections.incrementAndGet()
                    try {
                        val raw = withContext(Dispatchers.IO) {
                            storageApplier.readPlaylistJson(id)
                        }
                        if (raw == null) {
                            call.respond(HttpStatusCode.NotFound, ErrorResponse("Playlist not found"))
                        } else {
                            onSyncActivity("Sent playlist $id.json to ${peer.deviceName}")
                            call.respondText(raw, ContentType.Application.Json, HttpStatusCode.OK)
                        }
                    } finally {
                        activeConnections.decrementAndGet()
                    }
                }

                post("/api/v1/playlist") {
                    val peer = requirePeer(call) ?: return@post
                    val declared = call.request.headers[HttpHeaders.ContentLength]?.toLongOrNull()
                    if (declared != null && declared > SyncProtocol.MAX_PLAYLIST_JSON_BYTES) {
                        call.respond(HttpStatusCode.PayloadTooLarge, ErrorResponse("Playlist JSON too large"))
                        return@post
                    }
                    activeConnections.incrementAndGet()
                    try {
                        val body = call.receiveText()
                        val res = withContext(Dispatchers.IO) {
                            storageApplier.saveSinglePlaylistJson(body)
                        }
                        res.fold(
                            onSuccess = { entry ->
                                authStore.markSynced(peer.deviceId)
                                onLibraryChanged()
                                onSyncActivity("Received playlist ${entry.id}.json from ${peer.deviceName}")
                                call.respond(HttpStatusCode.OK, entry)
                            },
                            onFailure = { err ->
                                call.respond(HttpStatusCode.BadRequest, ErrorResponse(err.message ?: "Invalid playlist JSON"))
                            },
                        )
                    } finally {
                        activeConnections.decrementAndGet()
                    }
                }

                get("/api/v1/file") {
                    requirePeer(call) ?: return@get
                    call.respond(HttpStatusCode.NotFound, ErrorResponse("Playlist JSON sync only; file transfers are disabled"))
                }

                post("/api/v1/file") {
                    requirePeer(call) ?: return@post
                    call.respond(HttpStatusCode.NotFound, ErrorResponse("Playlist JSON sync only; file transfers are disabled"))
                }

                get("/api/v1/cover") {
                    requirePeer(call) ?: return@get
                    call.respond(HttpStatusCode.NotFound, ErrorResponse("Playlist JSON sync only; cover transfers are disabled"))
                }

                post("/api/v1/cover") {
                    requirePeer(call) ?: return@post
                    call.respond(HttpStatusCode.NotFound, ErrorResponse("Playlist JSON sync only; cover transfers are disabled"))
                }

                post("/api/v1/metadata") {
                    val peer = requirePeer(call) ?: return@post
                    val req = try {
                        call.receive<SyncMetadataApplyRequest>()
                    } catch (_: Exception) {
                        call.respond(HttpStatusCode.BadRequest, ErrorResponse("Invalid playlist sync payload"))
                        return@post
                    }
                    activeConnections.incrementAndGet()
                    try {
                        val response = withContext(Dispatchers.IO) {
                            storageApplier.applyMetadata(req)
                        }
                        authStore.markSynced(peer.deviceId)
                        if (response.appliedPlaylists > 0 || response.deletedPlaylists > 0) {
                            onLibraryChanged()
                        }
                        onSyncActivity(
                            "Synced playlists with ${peer.deviceName} " +
                                "(${response.appliedPlaylists} updated, ${response.deletedPlaylists} deleted)",
                        )
                        call.respond(HttpStatusCode.OK, response)
                    } finally {
                        activeConnections.decrementAndGet()
                    }
                }

                post("/api/v1/baseline") {
                    val peer = requirePeer(call) ?: return@post
                    activeConnections.incrementAndGet()
                    try {
                        val current = withContext(Dispatchers.IO) {
                            val manifest = manifestBuilder.build(authStore.getOrCreateIdentity())
                            stateStore.saveBaseline(manifest, peer.deviceId)
                            authStore.markSynced(peer.deviceId)
                            manifest
                        }
                        onSyncActivity("Completed playlist sync with ${peer.deviceName}")
                        call.respond(HttpStatusCode.OK, mapOf("savedAtMs" to current.generatedAtMs))
                    } finally {
                        activeConnections.decrementAndGet()
                    }
                }
            }
        }

        instance.start(wait = false)
        server = instance
        val resolved = kotlinx.coroutines.runBlocking {
            instance.engine.resolvedConnectors()
        }.firstOrNull()?.port ?: port
        boundPort = resolved
        return resolved
    }

    @Synchronized
    fun stop() {
        try {
            server?.stop(gracePeriodMillis = 400L, timeoutMillis = 1500L)
        } catch (_: Exception) {
        }
        server = null
    }

    fun activeCount(): Int = activeConnections.get()

    private suspend fun requirePeer(call: ApplicationCall): PairedDeviceRecord? {
        val header = call.request.headers[HttpHeaders.Authorization]
        val token = if (header != null && header.startsWith("Bearer ", ignoreCase = true)) {
            header.substring(7).trim()
        } else {
            null
        }
        val peer = authStore.authenticateBearer(token)
        if (peer == null) {
            call.respond(HttpStatusCode.Unauthorized, ErrorResponse("Unauthorized"))
            return null
        }
        return peer
    }
}
