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
import io.ktor.server.netty.Netty
import io.ktor.server.netty.NettyApplicationEngine
import io.ktor.server.plugins.contentnegotiation.ContentNegotiation
import io.ktor.server.request.receive
import io.ktor.server.request.receiveChannel
import io.ktor.server.response.header
import io.ktor.server.response.respond
import io.ktor.server.response.respondFile
import io.ktor.server.response.respondOutputStream
import io.ktor.server.routing.get
import io.ktor.server.routing.post
import io.ktor.server.routing.routing
import io.ktor.server.engine.sslConnector
import io.ktor.utils.io.jvm.javaio.toInputStream
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import kotlinx.serialization.Serializable
import kotlinx.serialization.json.Json
import java.io.RandomAccessFile
import java.util.concurrent.atomic.AtomicInteger

/**
 * TLS-only (HTTPS) Ktor Netty LAN sync server.
 * All library/file endpoints enforce constant-time Bearer token auth and canonical path validation.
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
                        onSyncActivity("Manifest requested by ${peer.deviceName}")
                        call.respond(HttpStatusCode.OK, manifest)
                    } finally {
                        activeConnections.decrementAndGet()
                    }
                }

                get("/api/v1/file") {
                    requirePeer(call) ?: return@get
                    val ref = call.request.queryParameters["ref"]
                    val file = ref?.let(storageApplier::resolveSafeAudioFile)
                    if (file == null || !file.isFile) {
                        call.respond(HttpStatusCode.NotFound, ErrorResponse("File not found"))
                        return@get
                    }
                    activeConnections.incrementAndGet()
                    try {
                        val size = file.length()
                        val etag = "${size.toString(16)}-${file.lastModified().toString(16)}" // cheap validator; hashing the whole file per request stalled large downloads
                        call.response.header(HttpHeaders.AcceptRanges, "bytes")
                        call.response.header(HttpHeaders.ETag, "\"$etag\"")

                        val rangeHeader = call.request.headers[HttpHeaders.Range]
                        if (rangeHeader != null && rangeHeader.startsWith("bytes=")) {
                            val spec = rangeHeader.removePrefix("bytes=").substringBefore(',').trim()
                            val start = spec.substringBefore('-').toLongOrNull() ?: 0L
                            val endParsed = spec.substringAfter('-', "").toLongOrNull()
                            val end = (endParsed ?: (size - 1L)).coerceAtMost(size - 1L)
                            if (start < 0L || start >= size || end < start) {
                                call.response.header(HttpHeaders.ContentRange, "bytes */$size")
                                call.respond(HttpStatusCode.RequestedRangeNotSatisfiable)
                                return@get
                            }
                            val length = end - start + 1L
                            call.response.header(HttpHeaders.ContentRange, "bytes $start-$end/$size")
                            call.response.header(HttpHeaders.ContentLength, length.toString())
                            call.respondOutputStream(
                                contentType = ContentType.Application.OctetStream,
                                status = HttpStatusCode.PartialContent,
                            ) {
                                withContext(Dispatchers.IO) {
                                    RandomAccessFile(file, "r").use { raf ->
                                        raf.seek(start)
                                        val buf = ByteArray(64 * 1024)
                                        var remaining = length
                                        while (remaining > 0L) {
                                            val toRead = minOf(buf.size.toLong(), remaining).toInt()
                                            val n = raf.read(buf, 0, toRead)
                                            if (n <= 0) break
                                            write(buf, 0, n)
                                            remaining -= n
                                        }
                                    }
                                }
                            }
                        } else {
                            call.respondFile(file)
                        }
                    } finally {
                        activeConnections.decrementAndGet()
                    }
                }

                post("/api/v1/file") {
                    val peer = requirePeer(call) ?: return@post
                    val ref = call.request.queryParameters["ref"].orEmpty()
                    val expectedSha = call.request.queryParameters["sha256"]
                    val expectedSize = call.request.queryParameters["size"]?.toLongOrNull()
                    activeConnections.incrementAndGet()
                    try {
                        val channel = call.receiveChannel()
                        val res = withContext(Dispatchers.IO) {
                            channel.toInputStream().use { input ->
                                storageApplier.stageAndInstallAudio(ref, input, expectedSha, expectedSize)
                            }
                        }
                        res.fold(
                            onSuccess = { uploaded ->
                                onSyncActivity("Received ${ref.substringAfterLast('/')} from ${peer.deviceName}")
                                onLibraryChanged()
                                call.respond(HttpStatusCode.OK, uploaded)
                            },
                            onFailure = { err ->
                                call.respond(HttpStatusCode.BadRequest, ErrorResponse(err.message ?: "Upload failed"))
                            },
                        )
                    } finally {
                        activeConnections.decrementAndGet()
                    }
                }

                get("/api/v1/cover") {
                    requirePeer(call) ?: return@get
                    val name = call.request.queryParameters["fileName"]
                    val file = name?.let(storageApplier::resolveSafeCoverFile)
                    if (file == null || !file.isFile) {
                        call.respond(HttpStatusCode.NotFound, ErrorResponse("Cover not found"))
                        return@get
                    }
                    call.respondFile(file)
                }

                post("/api/v1/cover") {
                    requirePeer(call) ?: return@post
                    val name = call.request.queryParameters["fileName"].orEmpty()
                    val expectedSha = call.request.queryParameters["sha256"]
                    val declared = call.request.headers[HttpHeaders.ContentLength]?.toLongOrNull()
                    if (declared != null && declared > SyncProtocol.MAX_COVER_BYTES) {
                        call.respond(HttpStatusCode.PayloadTooLarge, ErrorResponse("Cover too large"))
                        return@post
                    }
                    val channel = call.receiveChannel()
                    val res = withContext(Dispatchers.IO) {
                        channel.toInputStream().use { input ->
                            storageApplier.stageAndInstallCover(name, input, expectedSha)
                        }
                    }
                    res.fold(
                        onSuccess = { uploaded ->
                            onLibraryChanged()
                            call.respond(HttpStatusCode.OK, uploaded)
                        },
                        onFailure = { err ->
                            call.respond(HttpStatusCode.BadRequest, ErrorResponse(err.message ?: "Cover upload failed"))
                        },
                    )
                }

                post("/api/v1/metadata") {
                    val peer = requirePeer(call) ?: return@post
                    val req = try {
                        call.receive<SyncMetadataApplyRequest>()
                    } catch (_: Exception) {
                        call.respond(HttpStatusCode.BadRequest, ErrorResponse("Invalid metadata payload"))
                        return@post
                    }
                    val response = withContext(Dispatchers.IO) {
                        storageApplier.applyMetadata(req)
                    }
                    authStore.markSynced(peer.deviceId)
                    onLibraryChanged()
                    onSyncActivity("Synced metadata with ${peer.deviceName}")
                    call.respond(HttpStatusCode.OK, response)
                }

                post("/api/v1/baseline") {
                    val peer = requirePeer(call) ?: return@post
                    val current = withContext(Dispatchers.IO) {
                        val manifest = manifestBuilder.build(authStore.getOrCreateIdentity())
                        stateStore.saveBaseline(manifest, peer.deviceId)
                        authStore.markSynced(peer.deviceId)
                        manifest
                    }
                    onSyncActivity("Completed sync with ${peer.deviceName}")
                    call.respond(HttpStatusCode.OK, mapOf("savedAtMs" to current.generatedAtMs))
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
