package dev.squeeze.app

import android.content.Context
import android.net.Uri
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.delay
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import org.json.JSONArray
import org.json.JSONObject
import java.io.BufferedInputStream
import java.io.ByteArrayOutputStream
import java.io.File
import java.io.FileInputStream
import java.io.InputStream
import java.io.OutputStream
import java.net.InetAddress
import java.net.ServerSocket
import java.net.Socket
import java.net.URLDecoder
import java.net.URLEncoder
import java.nio.charset.StandardCharsets
import java.security.MessageDigest
import java.security.SecureRandom
import java.util.Locale
import java.util.UUID
import java.util.concurrent.ConcurrentHashMap
import java.util.concurrent.Semaphore
import java.util.concurrent.atomic.AtomicInteger
import javax.net.ssl.SSLServerSocket

data class LanQueueEntry(
    val name: String,
    val sizeLabel: String,
    val kind: String,
)

data class LanDropSnapshot(
    val queue: List<LanQueueEntry>,
    val outputs: List<SqueezeResultItem>,
    val isProcessing: Boolean,
    val progressFraction: Float,
    val progressText: String,
    val canTriggerSqueeze: Boolean,
    val receivedTransfers: List<ReceivedTransferEntry> = emptyList(),
)

class PinRateLimiter(
    private val maxFailures: Int = 5,
    private val lockoutDurationMs: Long = 60_000L,
) {
    private data class FailureRecord(
        val count: Int,
        val lockedUntilMs: Long,
    )

    private val records = ConcurrentHashMap<String, FailureRecord>()

    fun remainingLockoutMs(clientKey: String, nowMs: Long = System.currentTimeMillis()): Long {
        val state = records[clientKey] ?: return 0L
        return if (state.lockedUntilMs > nowMs) {
            state.lockedUntilMs - nowMs
        } else {
            if (state.lockedUntilMs > 0L) records.remove(clientKey, state)
            0L
        }
    }

    fun recordFailure(clientKey: String, nowMs: Long = System.currentTimeMillis()): Long {
        if (records.size > 256) {
            records.entries.removeIf { (_, v) -> v.lockedUntilMs in 1..nowMs }
        }
        val prev = records[clientKey]
        if (prev != null && prev.lockedUntilMs > nowMs) {
            // Preserve active lockout window; never reset failure count while locked
            return prev.lockedUntilMs - nowMs
        }
        val baseCount = if (prev != null && prev.lockedUntilMs == 0L) prev.count else 0
        val nextCount = baseCount + 1
        return if (nextCount >= maxFailures) {
            val lockedUntil = nowMs + lockoutDurationMs
            records[clientKey] = FailureRecord(nextCount, lockedUntil)
            lockoutDurationMs
        } else {
            records[clientKey] = FailureRecord(nextCount, 0L)
            0L
        }
    }

    fun recordSuccess(clientKey: String) {
        records.remove(clientKey)
    }

    fun clear() {
        records.clear()
    }
}

/**
 * Local-network HTTP/HTTPS server for superfast PC <-> Phone transfers:
 * - Pinned self-signed TLS 1.2/1.3 + 256-bit one-time pairing key (for `squeeze send` / `squeeze pull` CLI & QR)
 * - Optional HTTP browser fallback with 8-digit PIN, HttpOnly cookie, and brute-force lockout
 * - Chunked parallel resumable upload sessions (`/api/v1/sessions`) with SHA-256 integrity checks
 * - Range-resumable download endpoints (`/api/v1/files`)
 * - Direct zero-copy storage streaming into Downloads/Squeeze, user SAF folder, or Squeeze queue
 */
class LanDropServer(
    private val context: Context,
    private val snapshotProvider: () -> LanDropSnapshot,
    private val onFileReceived: (tempFile: File, displayName: String, mimeType: String) -> Boolean,
    private val onTriggerSqueeze: () -> Boolean,
    private val onAutoStopped: (() -> Unit)? = null,
    private val bindAddress: InetAddress? = null,
    private val idleTimeoutMs: Long = DEFAULT_IDLE_TIMEOUT_MS,
    var useTls: Boolean = true,
    private val onTransferCompleted: ((ReceivedTransferEntry) -> Unit)? = null,
    private val pullableFilesProvider: (() -> List<PullableFileEntry>)? = null,
) {
    private val serverSockets = mutableListOf<ServerSocket>()
    private var primaryHostAddress: String? = null
    private var primaryPort: Int = 0
    private var tlsMaterial: TlsServerMaterial? = null
    private var scope: CoroutineScope? = null
    private val acceptJobs = mutableListOf<Job>()
    private var idleJob: Job? = null

    private val connectionSlots = Semaphore(MAX_CONCURRENT_CONNECTIONS)
    private val activeConnections = AtomicInteger(0)
    internal val rateLimiter = PinRateLimiter()
    private val chunkManager = ChunkedTransferManager(context)
    private val recentReceived = ConcurrentHashMap<String, ReceivedTransferEntry>()

    @Volatile
    private var lastActivityMs: Long = System.currentTimeMillis()

    @Volatile
    var pinEnabled: Boolean = true

    @Volatile
    var transferDestination: TransferDestination = TransferDestination.DOWNLOADS

    @Volatile
    var customFolderUri: Uri? = null

    val sessionPin: String = generateSessionPin()
    val pairingKey: String = generatePairingKey()

    @Volatile
    var detectedEndpoints: List<NetworkEndpointInfo> = emptyList()
        private set

    val certFingerprintSha256: String
        get() = tlsMaterial?.fingerprintSha256Hex.orEmpty()

    val certShortFingerprint: String
        get() = tlsMaterial?.shortFingerprint.orEmpty()

    val listenPort: Int
        get() = primaryPort

    val baseUrl: String?
        get() {
            if (primaryPort <= 0) return null
            val ip = primaryHostAddress ?: return null
            val scheme = if (useTls) "https" else "http"
            return "$scheme://$ip:$primaryPort"
        }

    val alternativeUrls: List<String>
        get() {
            if (primaryPort <= 0) return emptyList()
            val scheme = if (useTls) "https" else "http"
            return serverSockets.drop(1).mapNotNull { sock ->
                val ip = sock.inetAddress?.hostAddress ?: return@mapNotNull null
                "$scheme://$ip:${sock.localPort}"
            }
        }

    val qrUrl: String?
        get() {
            val base = baseUrl ?: return null
            return if (useTls) {
                val fp = certFingerprintSha256
                "$base/?key=$pairingKey&fp=$fp"
            } else if (pinEnabled) {
                "$base/?pin=$sessionPin"
            } else {
                base
            }
        }

    fun start(): String {
        stop()
        rateLimiter.clear()
        chunkManager.pruneExpired()
        lastActivityMs = System.currentTimeMillis()

        val targetBindList: List<NetworkEndpointInfo> = if (bindAddress != null) {
            listOf(
                NetworkEndpointInfo(
                    ip = bindAddress.hostAddress ?: "127.0.0.1",
                    interfaceName = "explicit",
                    kind = NetworkLinkKind.LAN,
                ),
            )
        } else {
            val endpoints = TransferStorage.findAllNetworkEndpoints()
            if (endpoints.isEmpty()) {
                error("Connect to Wi-Fi, Hotspot, or USB tethering to start LAN Transfer")
            }
            endpoints.take(3)
        }
        detectedEndpoints = targetBindList

        val tls = if (useTls) {
            LanTlsCertManager.createSelfSignedMaterial(
                sanIpAddresses = targetBindList.map { it.ip },
                sanDnsNames = listOf("squeeze.local", "${safeDeviceHostLabel()}.local"),
            )
        } else {
            null
        }
        tlsMaterial = tls

        val primaryAddr = bindAddress ?: InetAddress.getByName(targetBindList.first().ip)
        val primarySocket = openListeningSocket(primaryAddr, preferredPort = DEFAULT_START_PORT, tls = tls)
        serverSockets.add(primarySocket)
        primaryHostAddress = primaryAddr.hostAddress ?: targetBindList.first().ip
        primaryPort = primarySocket.localPort

        // Bind secondary active non-cellular endpoints (e.g. simultaneous USB Tether + Wi-Fi)
        if (bindAddress == null) {
            targetBindList.drop(1).forEach { ep ->
                runCatching {
                    val addr = InetAddress.getByName(ep.ip)
                    val secSocket = openListeningSocket(addr, preferredPort = primaryPort, tls = tls)
                    serverSockets.add(secSocket)
                }
            }
        }

        val serverScope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
        scope = serverScope

        serverSockets.forEach { socket ->
            val job = serverScope.launch {
                while (isActive && !socket.isClosed) {
                    val client = runCatching { socket.accept() }.getOrNull() ?: break
                    if (!connectionSlots.tryAcquire()) {
                        runCatching {
                            writeTextError(client.getOutputStream(), 503, "Too many active connections", closeConn = true)
                        }
                        runCatching { client.close() }
                        continue
                    }
                    activeConnections.incrementAndGet()
                    launch {
                        try {
                            runCatching { handleClientConnection(client) }
                        } finally {
                            runCatching { client.close() }
                            activeConnections.decrementAndGet()
                            connectionSlots.release()
                        }
                    }
                }
            }
            acceptJobs.add(job)
        }

        if (idleTimeoutMs > 0L) {
            idleJob = serverScope.launch {
                while (isActive && serverSockets.any { !it.isClosed }) {
                    delay(IDLE_POLL_INTERVAL_MS)
                    val snap = runCatching { snapshotProvider() }.getOrNull()
                    if (snap?.isProcessing == true || activeConnections.get() > 0) {
                        lastActivityMs = System.currentTimeMillis()
                        continue
                    }
                    if (System.currentTimeMillis() - lastActivityMs >= idleTimeoutMs) {
                        stop()
                        onAutoStopped?.invoke()
                        break
                    }
                }
            }
        }

        return baseUrl ?: "${if (useTls) "https" else "http"}://${primaryHostAddress ?: "127.0.0.1"}:$primaryPort"
    }

    fun stop() {
        runCatching { idleJob?.cancel() }
        idleJob = null
        acceptJobs.forEach { runCatching { it.cancel() } }
        acceptJobs.clear()
        serverSockets.forEach { runCatching { it.close() } }
        serverSockets.clear()
        primaryHostAddress = null
        primaryPort = 0
        tlsMaterial = null
        chunkManager.closeAllHandles()
        runCatching { scope?.cancel() }
        scope = null
    }

    private fun openListeningSocket(
        addr: InetAddress,
        preferredPort: Int,
        tls: TlsServerMaterial?,
    ): ServerSocket {
        val ports = ((preferredPort..(preferredPort + 10)).toList() + 0).distinct()
        for (port in ports) {
            val attempt = runCatching {
                val sock = if (tls != null) {
                    (tls.sslContext.serverSocketFactory.createServerSocket(port, SOCKET_BACKLOG, addr) as SSLServerSocket).apply {
                        enabledProtocols = enabledProtocols.filter {
                            it.equals("TLSv1.3", ignoreCase = true) || it.equals("TLSv1.2", ignoreCase = true)
                        }.toTypedArray().ifEmpty { enabledProtocols }
                    }
                } else {
                    ServerSocket(port, SOCKET_BACKLOG, addr)
                }
                sock.receiveBufferSize = 512 * 1024
                sock
            }.getOrNull()
            if (attempt != null) return attempt
        }
        return if (tls != null) {
            tls.sslContext.serverSocketFactory.createServerSocket(0, SOCKET_BACKLOG, addr)
        } else {
            ServerSocket(0, SOCKET_BACKLOG, addr)
        }
    }

    private fun handleClientConnection(socket: Socket) {
        socket.soTimeout = 60_000
        runCatching { socket.tcpNoDelay = true }
        runCatching { socket.receiveBufferSize = 512 * 1024 }
        runCatching { socket.sendBufferSize = 512 * 1024 }

        val clientKey = socket.inetAddress?.hostAddress ?: "unknown"
        val input = BufferedInputStream(socket.getInputStream(), TransferStorage.IO_BUFFER_BYTES)
        val out = socket.getOutputStream()

        while (!socket.isClosed) {
            val rawHeaders = readHeaderBlock(input) ?: return
            val lines = rawHeaders.split("\r\n")
            if (lines.isEmpty()) return

            val requestParts = lines[0].split(' ')
            if (requestParts.size < 2) return
            val method = requestParts[0].uppercase(Locale.US)
            val fullTarget = requestParts[1]
            val httpVersion = requestParts.getOrNull(2).orEmpty()
            val path = fullTarget.substringBefore('?')
            val queryString = fullTarget.substringAfter('?', "").takeIf { '?' in fullTarget }

            val headers = HashMap<String, String>()
            for (i in 1 until lines.size) {
                val colon = lines[i].indexOf(':')
                if (colon > 0) {
                    val key = lines[i].substring(0, colon).trim().lowercase(Locale.US)
                    val value = lines[i].substring(colon + 1).trim()
                    headers[key] = value
                }
            }

            val connHeader = headers["connection"]?.lowercase(Locale.US).orEmpty()
            val keepAlive = when {
                connHeader.contains("close") -> false
                httpVersion.endsWith("1.1") -> true
                connHeader.contains("keep-alive") -> true
                else -> false
            }

            val keepLoop = dispatchRequest(
                method = method,
                path = path,
                queryString = queryString,
                headers = headers,
                input = input,
                out = out,
                clientKey = clientKey,
                keepAlive = keepAlive,
            )
            if (!keepLoop) {
                // Flush the error response and briefly drain incoming request bytes before closing
                // so clients (e.g. CLI) read HTTP 507/415/409 cleanly instead of hitting TCP RST / Broken pipe
                runCatching { out.flush() }
                runCatching {
                    if (socket !is javax.net.ssl.SSLSocket) {
                        socket.shutdownOutput()
                    }
                    socket.soTimeout = 150
                    val drainBuf = ByteArray(8192)
                    var drainedTotal = 0
                    while (drainedTotal < 512 * 1024) {
                        val n = input.read(drainBuf)
                        if (n <= 0) break
                        drainedTotal += n
                    }
                }
                break
            }
            if (!keepAlive) break
        }
    }

    private fun dispatchRequest(
        method: String,
        path: String,
        queryString: String?,
        headers: Map<String, String>,
        input: InputStream,
        out: OutputStream,
        clientKey: String,
        keepAlive: Boolean,
    ): Boolean {
        val headerPin = headers["x-squeeze-pin"]
        val headerKey = headers["x-squeeze-key"]
        val bearerKey = headers["authorization"]
            ?.takeIf { it.startsWith("Bearer ", ignoreCase = true) }
            ?.substring(7)
            ?.trim()
        val queryPin = extractQueryParam(queryString, "pin")
        val queryKey = extractQueryParam(queryString, "key")
        val cookiePin = extractCookie(headers["cookie"], "squeeze_pin")
        val cookieKey = extractCookie(headers["cookie"], "squeeze_key")
        val explicitCredential = !headerPin.isNullOrBlank() ||
            !headerKey.isNullOrBlank() ||
            !bearerKey.isNullOrBlank() ||
            !queryPin.isNullOrBlank() ||
            !queryKey.isNullOrBlank()
        val attemptedCredential = explicitCredential ||
            !cookiePin.isNullOrBlank() ||
            !cookieKey.isNullOrBlank() ||
            (method == "POST" && path == "/auth")

        val lockoutRemainingMs = rateLimiter.remainingLockoutMs(clientKey)
        if (requiresAuth() && lockoutRemainingMs > 0L && (path != "/" || attemptedCredential)) {
            val cl = headers["content-length"]?.toLongOrNull() ?: 0L
            drainSmallBodyOrFalse(input, cl)
            writeTooManyRequests(out, lockoutRemainingMs, closeConn = true)
            return false
        }

        val authorized = isAuthorizedRequest(
            pinEnabled = requiresAuth(),
            expectedPin = sessionPin,
            queryString = queryString,
            headerPin = headerPin,
            cookieHeader = headers["cookie"],
            expectedKey = pairingKey,
            headerKey = headerKey ?: bearerKey,
        )

        if (requiresAuth() && attemptedCredential && !(method == "POST" && path == "/auth")) {
            if (authorized) {
                rateLimiter.recordSuccess(clientKey)
            } else {
                val locked = rateLimiter.recordFailure(clientKey)
                val cl = headers["content-length"]?.toLongOrNull() ?: 0L
                val drained = drainSmallBodyOrFalse(input, cl)
                if (locked > 0L) {
                    writeTooManyRequests(out, locked, closeConn = true)
                    return false
                }
                if (explicitCredential || path != "/" || !drained) {
                    writeTextError(out, 401, "Authorization required", closeConn = !drained || explicitCredential)
                    return keepAlive && drained && !explicitCredential
                }
            }
        }

        val connClose = !keepAlive

        when {
            method == "GET" && path == "/" -> {
                lastActivityMs = System.currentTimeMillis()
                val cookieHeaders = mutableListOf<String>()
                if (requiresAuth()) {
                    if (constantTimeEquals(queryKey, pairingKey)) {
                        cookieHeaders.add("Set-Cookie: ${buildKeyCookieHeader(pairingKey, useTls)}")
                    } else if (constantTimeEquals(queryPin, sessionPin)) {
                        cookieHeaders.add("Set-Cookie: ${buildSessionCookieHeader(sessionPin, useTls)}")
                    }
                }
                val html = buildWebUiHtml().toByteArray(StandardCharsets.UTF_8)
                writeResponseHeaders(
                    out = out,
                    code = 200,
                    reason = "OK",
                    contentType = "text/html; charset=utf-8",
                    contentLength = html.size.toLong(),
                    extraHeaders = cookieHeaders,
                    closeConn = connClose,
                )
                out.write(html)
                out.flush()
                return keepAlive
            }

            method == "POST" && path == "/auth" -> {
                val len = headers["content-length"]?.toLongOrNull() ?: 0L
                val bodyStr = if (len in 1..512) String(readExactByteArray(input, len.toInt()), StandardCharsets.UTF_8) else ""
                if (requiresAuth() && rateLimiter.remainingLockoutMs(clientKey) > 0L) {
                    writeTooManyRequests(out, rateLimiter.remainingLockoutMs(clientKey), closeConn = true)
                    return false
                }
                val bodyJson = runCatching { if (bodyStr.startsWith("{")) JSONObject(bodyStr) else null }.getOrNull()
                val candidatePin = headerPin ?: queryPin ?: bodyJson?.optString("pin", "").orEmpty()
                val candidateKey = headerKey ?: bearerKey ?: queryKey ?: bodyJson?.optString("key", "").orEmpty()
                val validPin = constantTimeEquals(candidatePin, sessionPin)
                val validKey = constantTimeEquals(candidateKey, pairingKey)
                if (!requiresAuth() || validPin || validKey) {
                    rateLimiter.recordSuccess(clientKey)
                    lastActivityMs = System.currentTimeMillis()
                    val cookies = mutableListOf<String>()
                    if (validKey) {
                        cookies.add("Set-Cookie: ${buildKeyCookieHeader(pairingKey, useTls)}")
                    } else if (requiresAuth()) {
                        cookies.add("Set-Cookie: ${buildSessionCookieHeader(sessionPin, useTls)}")
                    }
                    val ok = JSONObject().put("ok", true).toString().toByteArray(StandardCharsets.UTF_8)
                    writeResponseHeaders(out, 200, "OK", "application/json; charset=utf-8", ok.size.toLong(), cookies, connClose)
                    out.write(ok)
                    out.flush()
                    return keepAlive
                } else {
                    val lockedMs = rateLimiter.recordFailure(clientKey)
                    if (lockedMs > 0L) {
                        writeTooManyRequests(out, lockedMs, closeConn = true)
                        return false
                    }
                    writeTextError(out, 401, "Invalid session PIN or pairing key", closeConn = connClose)
                    return keepAlive
                }
            }

            method == "GET" && path == "/api/v1/info" -> {
                if (!authorized) {
                    writeTextError(out, 401, "Authorization required", closeConn = connClose)
                    return keepAlive
                }
                lastActivityMs = System.currentTimeMillis()
                val info = JSONObject()
                    .put("protocolVersion", 2)
                    .put("tls", useTls)
                    .put("fingerprintSha256", certFingerprintSha256)
                    .put("destination", transferDestination.name)
                    .put("destinationLabel", transferDestination.label)
                    .put("defaultChunkSize", ChunkedTransferManager.DEFAULT_CHUNK_SIZE)
                    .put("maxParallel", 4)
                    .put("deviceName", safeDeviceHostLabel())
                    .put(
                        "endpoints",
                        JSONArray().apply {
                            detectedEndpoints.forEach { ep ->
                                put(
                                    JSONObject()
                                        .put("ip", ep.ip)
                                        .put("iface", ep.interfaceName)
                                        .put("kind", ep.kind.label),
                                )
                            }
                        },
                    )
                    .toString()
                    .toByteArray(StandardCharsets.UTF_8)
                writeResponseHeaders(out, 200, "OK", "application/json; charset=utf-8", info.size.toLong(), closeConn = connClose)
                out.write(info)
                out.flush()
                return keepAlive
            }

            method == "GET" && path == "/status" -> {
                if (!authorized) {
                    val lockedJson = JSONObject()
                        .put("locked", true)
                        .put("requiresPin", true)
                        .toString()
                        .toByteArray(StandardCharsets.UTF_8)
                    writeResponseHeaders(out, 401, "Unauthorized", "application/json; charset=utf-8", lockedJson.size.toLong(), closeConn = connClose)
                    out.write(lockedJson)
                    out.flush()
                    return keepAlive
                }
                val snap = snapshotProvider()
                val json = buildStatusJson(snap, requiresAuth()).toByteArray(StandardCharsets.UTF_8)
                writeResponseHeaders(out, 200, "OK", "application/json; charset=utf-8", json.size.toLong(), closeConn = connClose)
                out.write(json)
                out.flush()
                return keepAlive
            }

            method == "GET" && path == "/outputs" -> {
                if (!authorized) {
                    writeTextError(out, 401, "Authorization required", closeConn = connClose)
                    return keepAlive
                }
                lastActivityMs = System.currentTimeMillis()
                val items = snapshotProvider().outputs
                val json = buildOutputsJsonArray(items).toString().toByteArray(StandardCharsets.UTF_8)
                writeResponseHeaders(out, 200, "OK", "application/json; charset=utf-8", json.size.toLong(), closeConn = connClose)
                out.write(json)
                out.flush()
                return keepAlive
            }

            method == "POST" && path == "/squeeze" -> {
                val len = headers["content-length"]?.toLongOrNull() ?: 0L
                if (len in 1..1024) copyBoundedBytes(input, len)
                if (!authorized) {
                    writeTextError(out, 401, "Authorization required", closeConn = connClose)
                    return keepAlive
                }
                lastActivityMs = System.currentTimeMillis()
                val started = onTriggerSqueeze()
                if (started) {
                    val ok = JSONObject().put("started", true).toString().toByteArray(StandardCharsets.UTF_8)
                    writeResponseHeaders(out, 202, "Accepted", "application/json; charset=utf-8", ok.size.toLong(), closeConn = connClose)
                    out.write(ok)
                    out.flush()
                } else {
                    writeTextError(out, 409, "Queue empty, busy, or locked PDF needs unlock on phone", closeConn = connClose)
                }
                return keepAlive
            }

            method == "POST" && path == "/api/v1/sessions" -> {
                val len = headers["content-length"]?.toLongOrNull() ?: -1L
                if (len <= 0L || len > 16_384L) {
                    if (len > 0L) return false
                    writeTextError(out, 400, "Session request JSON body required", closeConn = connClose)
                    return keepAlive
                }
                val body = readExactByteArray(input, len.toInt())
                if (!authorized) {
                    writeTextError(out, 401, "Authorization required", closeConn = connClose)
                    return keepAlive
                }
                lastActivityMs = System.currentTimeMillis()
                val req = runCatching { JSONObject(String(body, StandardCharsets.UTF_8)) }.getOrNull()
                if (req == null) {
                    writeTextError(out, 400, "Invalid JSON", closeConn = connClose)
                    return keepAlive
                }
                val rawName = req.optString("fileName", "").ifBlank {
                    writeTextError(out, 400, "fileName is required", closeConn = connClose)
                    return keepAlive
                }
                val totalSize = req.optLong("totalSize", -1L)
                val reqChunkSize = if (req.has("chunkSize") && !req.isNull("chunkSize")) req.optInt("chunkSize") else null
                val rawRel = req.optString("relativePath", "")
                val rawMime = req.optString("mimeType", "")
                val expectedSha = req.optString("sha256", "")
                val clientFileTag = req.optString("clientFileTag", "")

                val (code, payload) = chunkManager.initOrResumeSession(
                    rawFileName = rawName,
                    rawRelativePath = rawRel,
                    rawMimeType = rawMime,
                    totalSize = totalSize,
                    requestedChunkSize = reqChunkSize,
                    expectedSha256 = expectedSha,
                    clientFingerprint = clientFileTag,
                    destination = transferDestination,
                    customTreeUri = customFolderUri,
                )
                if (payload is String) {
                    writeTextError(out, code, payload, closeConn = connClose)
                    return keepAlive
                }
                val res = payload as ChunkSessionInitResult
                val jsonBytes = JSONObject()
                    .put("sessionId", res.sessionId)
                    .put("chunkSize", res.chunkSize)
                    .put("totalChunks", res.totalChunks)
                    .put("resumed", res.resumed)
                    .put("fileName", res.fileName)
                    .put("relativePath", res.relativePath)
                    .put("destination", res.destination.name)
                    .put("completedChunks", JSONArray(res.completedChunks))
                    .toString()
                    .toByteArray(StandardCharsets.UTF_8)
                val reason = if (code == 201) "Created" else "OK"
                writeResponseHeaders(out, code, reason, "application/json; charset=utf-8", jsonBytes.size.toLong(), closeConn = connClose)
                out.write(jsonBytes)
                out.flush()
                return keepAlive
            }

            method == "PUT" && path.startsWith("/api/v1/sessions/") && path.contains("/chunks/") -> {
                val contentLength = headers["content-length"]?.toLongOrNull() ?: -1L
                val remainder = path.removePrefix("/api/v1/sessions/")
                val parts = remainder.split('/')
                if (parts.size != 3 || parts[1] != "chunks") {
                    val drained = drainSmallBodyOrFalse(input, contentLength)
                    writeTextError(out, 404, "Invalid chunk endpoint", closeConn = connClose || !drained)
                    return keepAlive && drained
                }
                val sessionId = parts[0]
                val chunkIndex = parts[2].toIntOrNull()
                if (!authorized) {
                    val drained = drainSmallBodyOrFalse(input, contentLength)
                    writeTextError(out, 401, "Authorization required", closeConn = connClose || !drained)
                    return keepAlive && drained
                }
                if (chunkIndex == null || contentLength < 0L) {
                    val drained = drainSmallBodyOrFalse(input, contentLength)
                    writeTextError(out, 400, "Invalid chunk index or Content-Length", closeConn = true)
                    return false
                }
                val sessionStatus = chunkManager.getSessionStatus(sessionId)
                if (!sessionStatus.found || sessionStatus.state == CommitState.COMMITTED) {
                    val drained = drainSmallBodyOrFalse(input, contentLength)
                    val code = if (!sessionStatus.found) 404 else 409
                    val msg = if (!sessionStatus.found) "Upload session not found" else "Upload session already committed"
                    writeTextError(out, code, msg, closeConn = connClose || !drained)
                    return keepAlive && drained
                }
                lastActivityMs = System.currentTimeMillis()
                val writeRes = chunkManager.writeChunk(
                    sessionId = sessionId,
                    chunkIndex = chunkIndex,
                    declaredLength = contentLength,
                    expectedChunkSha256 = headers["x-chunk-sha256"],
                    input = input,
                )
                if (!writeRes.ok) {
                    val mustClose = writeRes.statusCode == 400 || writeRes.statusCode == 500
                    writeTextError(out, writeRes.statusCode, writeRes.message, closeConn = mustClose || connClose)
                    return keepAlive && !mustClose
                }
                lastActivityMs = System.currentTimeMillis()
                val jsonBytes = JSONObject()
                    .put("ok", true)
                    .put("chunkIndex", chunkIndex)
                    .put("completedCount", writeRes.completedCount)
                    .put("totalChunks", writeRes.totalChunks)
                    .toString()
                    .toByteArray(StandardCharsets.UTF_8)
                writeResponseHeaders(out, 200, "OK", "application/json; charset=utf-8", jsonBytes.size.toLong(), closeConn = connClose)
                out.write(jsonBytes)
                out.flush()
                return keepAlive
            }

            method == "GET" && path.startsWith("/api/v1/sessions/") -> {
                if (!authorized) {
                    writeTextError(out, 401, "Authorization required", closeConn = connClose)
                    return keepAlive
                }
                val sessionId = path.removePrefix("/api/v1/sessions/").trim('/')
                val st = chunkManager.getSessionStatus(sessionId)
                if (!st.found) {
                    writeTextError(out, 404, "Upload session not found", closeConn = connClose)
                    return keepAlive
                }
                val root = JSONObject()
                    .put("sessionId", sessionId)
                    .put("state", st.state.name.lowercase(Locale.US))
                    .put("totalChunks", st.totalChunks)
                    .put("completedChunks", JSONArray(st.completedChunks))
                st.commitResult?.let { cr ->
                    cr.receivedEntry?.let { entry ->
                        if (recentReceived.putIfAbsent(entry.id, entry) == null) {
                            onTransferCompleted?.invoke(entry)
                        }
                    }
                    root.put("ok", cr.ok)
                    root.put("name", cr.receivedEntry?.name.orEmpty())
                    root.put("relativePath", cr.receivedEntry?.relativePath.orEmpty())
                    root.put("sizeBytes", cr.receivedEntry?.sizeBytes ?: 0L)
                    root.put("sha256", cr.sha256Hex)
                    root.put("destination", cr.receivedEntry?.destinationLabel.orEmpty())
                    if (!cr.ok) root.put("error", cr.message)
                }
                val jsonBytes = root.toString().toByteArray(StandardCharsets.UTF_8)
                val httpCode = if (st.state == CommitState.COMMITTING) 202 else 200
                val reason = if (httpCode == 202) "Accepted" else "OK"
                writeResponseHeaders(out, httpCode, reason, "application/json; charset=utf-8", jsonBytes.size.toLong(), closeConn = connClose)
                out.write(jsonBytes)
                out.flush()
                return keepAlive
            }

            method == "POST" && path.startsWith("/api/v1/sessions/") && path.endsWith("/commit") -> {
                val len = headers["content-length"]?.toLongOrNull() ?: 0L
                if (len in 1..4096) copyBoundedBytes(input, len)
                if (!authorized) {
                    writeTextError(out, 401, "Authorization required", closeConn = connClose)
                    return keepAlive
                }
                val sessionId = path.removePrefix("/api/v1/sessions/").removeSuffix("/commit").trim('/')
                lastActivityMs = System.currentTimeMillis()
                val commitRes = chunkManager.commitSession(sessionId, onFileReceived)
                if (!commitRes.ok) {
                    val errJson = JSONObject()
                        .put("ok", false)
                        .put("state", commitRes.state.name.lowercase(Locale.US))
                        .put("error", commitRes.message)
                        .put("missingChunks", JSONArray(commitRes.missingChunks))
                        .toString()
                        .toByteArray(StandardCharsets.UTF_8)
                    val reason = when (commitRes.statusCode) {
                        202 -> "Accepted"
                        404 -> "Not Found"
                        409 -> "Conflict"
                        415 -> "Unsupported Media Type"
                        422 -> "Unprocessable Entity"
                        else -> "Error"
                    }
                    writeResponseHeaders(out, commitRes.statusCode, reason, "application/json; charset=utf-8", errJson.size.toLong(), closeConn = connClose)
                    out.write(errJson)
                    out.flush()
                    return keepAlive
                }
                commitRes.receivedEntry?.let { entry ->
                    if (recentReceived.putIfAbsent(entry.id, entry) == null) {
                        onTransferCompleted?.invoke(entry)
                    }
                }
                lastActivityMs = System.currentTimeMillis()
                val okBytes = JSONObject()
                    .put("ok", true)
                    .put("state", "committed")
                    .put("name", commitRes.receivedEntry?.name.orEmpty())
                    .put("relativePath", commitRes.receivedEntry?.relativePath.orEmpty())
                    .put("sizeBytes", commitRes.receivedEntry?.sizeBytes ?: 0L)
                    .put("sha256", commitRes.sha256Hex)
                    .put("destination", commitRes.receivedEntry?.destinationLabel.orEmpty())
                    .toString()
                    .toByteArray(StandardCharsets.UTF_8)
                writeResponseHeaders(out, 200, "OK", "application/json; charset=utf-8", okBytes.size.toLong(), closeConn = connClose)
                out.write(okBytes)
                out.flush()
                return keepAlive
            }

            method == "DELETE" && path.startsWith("/api/v1/sessions/") -> {
                if (!authorized) {
                    writeTextError(out, 401, "Authorization required", closeConn = connClose)
                    return keepAlive
                }
                val sessionId = path.removePrefix("/api/v1/sessions/").trim('/')
                chunkManager.abandonSession(sessionId)
                val ok = JSONObject().put("deleted", true).toString().toByteArray(StandardCharsets.UTF_8)
                writeResponseHeaders(out, 200, "OK", "application/json; charset=utf-8", ok.size.toLong(), closeConn = connClose)
                out.write(ok)
                out.flush()
                return keepAlive
            }

            method == "GET" && path == "/api/v1/files" -> {
                if (!authorized) {
                    writeTextError(out, 401, "Authorization required", closeConn = connClose)
                    return keepAlive
                }
                lastActivityMs = System.currentTimeMillis()
                val files = collectPullableFiles()
                val arr = JSONArray()
                files.forEach { entry ->
                    arr.put(
                        JSONObject()
                            .put("id", entry.id)
                            .put("name", entry.name)
                            .put("relativePath", entry.relativePath)
                            .put("sizeBytes", entry.sizeBytes)
                            .put("mimeType", entry.mimeType)
                            .put("source", entry.source)
                            .put("sha256", entry.sha256.orEmpty()),
                    )
                }
                val bytes = JSONObject().put("files", arr).toString().toByteArray(StandardCharsets.UTF_8)
                writeResponseHeaders(out, 200, "OK", "application/json; charset=utf-8", bytes.size.toLong(), closeConn = connClose)
                out.write(bytes)
                out.flush()
                return keepAlive
            }

            method == "GET" && path.startsWith("/api/v1/files/") -> {
                if (!authorized) {
                    writeTextError(out, 401, "Authorization required", closeConn = connClose)
                    return keepAlive
                }
                lastActivityMs = System.currentTimeMillis()
                val fileId = runCatching {
                    URLDecoder.decode(path.removePrefix("/api/v1/files/"), StandardCharsets.UTF_8.name())
                }.getOrDefault(path.removePrefix("/api/v1/files/"))
                val target = collectPullableFiles().firstOrNull { it.id == fileId }
                if (target == null) {
                    writeTextError(out, 404, "File not found", closeConn = connClose)
                    return keepAlive
                }
                writePullableFileResponse(
                    out = out,
                    entry = target,
                    rangeHeader = headers["range"],
                    closeConn = connClose,
                )
                lastActivityMs = System.currentTimeMillis()
                return keepAlive
            }

            method == "GET" && (path == "/download-all.zip" || path == "/api/v1/files.zip") -> {
                if (!authorized) {
                    writeTextError(out, 401, "Authorization required", closeConn = connClose)
                    return keepAlive
                }
                lastActivityMs = System.currentTimeMillis()
                val items = snapshotProvider().outputs
                if (items.isEmpty()) {
                    writeTextError(out, 404, "No squeezed outputs ready", closeConn = connClose)
                    return keepAlive
                }
                val zipFile = File(context.cacheDir, "tmp/lan_${UUID.randomUUID()}.zip").apply {
                    parentFile?.mkdirs()
                }
                try {
                    ZipExporter.bundleOutputs(items, zipFile)
                    writeFileResponse(out, zipFile, "squeezed_bundle.zip", "application/zip", closeConn = connClose)
                } finally {
                    runCatching { zipFile.delete() }
                }
                return keepAlive
            }

            method == "GET" && path.startsWith("/download/") -> {
                if (!authorized) {
                    writeTextError(out, 401, "Authorization required", closeConn = connClose)
                    return keepAlive
                }
                lastActivityMs = System.currentTimeMillis()
                val idx = path.removePrefix("/download/").toIntOrNull()
                val items = snapshotProvider().outputs
                val target = idx?.let { items.getOrNull(it) }
                if (target == null || !target.outputFile.exists()) {
                    writeTextError(out, 404, "Output not found", closeConn = connClose)
                    return keepAlive
                }
                writeFileResponse(out, target.outputFile, target.displayName, target.mimeType, closeConn = connClose)
                return keepAlive
            }

            method == "POST" && path == "/upload" -> {
                val contentLength = headers["content-length"]?.toLongOrNull() ?: -1L
                if (!authorized) {
                    drainSmallBodyOrFalse(input, contentLength)
                    writeTextError(out, 401, "Authorization required", closeConn = true)
                    return false
                }
                lastActivityMs = System.currentTimeMillis()
                if (contentLength <= 0L) {
                    writeTextError(out, 400, "Invalid or empty file upload", closeConn = true)
                    return false
                }
                if (!TransferStorage.hasSufficientStorage(context, transferDestination, contentLength)) {
                    drainSmallBodyOrFalse(input, contentLength)
                    writeTextError(out, 507, "Not enough free storage space", closeConn = true)
                    return false
                }
                val encodedName = headers["x-file-name"] ?: "lan_upload_${System.currentTimeMillis()}"
                val decodedName = runCatching {
                    URLDecoder.decode(encodedName, StandardCharsets.UTF_8.name())
                }.getOrDefault(encodedName)
                val cleanName = sanitizeUploadName(decodedName)
                val encodedRel = headers["x-relative-path"].orEmpty()
                val decodedRel = runCatching {
                    URLDecoder.decode(encodedRel, StandardCharsets.UTF_8.name())
                }.getOrDefault(encodedRel)
                val mime = headers["content-type"].orEmpty()
                val expectedSha = headers["x-sha256"]

                val outcome = TransferStorage.streamUploadDirectly(
                    context = context,
                    destination = transferDestination,
                    customTreeUri = customFolderUri,
                    displayName = cleanName,
                    relativePath = decodedRel,
                    mimeTypeHint = mime,
                    expectedBytes = contentLength,
                    input = input,
                    expectedSha256 = expectedSha,
                    onQueueFileReady = onFileReceived,
                )
                if (!outcome.success) {
                    val code = when {
                        outcome.errorMessage?.contains("SHA-256") == true -> 422
                        outcome.errorMessage?.contains("Unsupported") == true -> 415
                        else -> 400
                    }
                    writeTextError(out, code, outcome.errorMessage ?: "Upload failed", closeConn = true)
                    return false
                }
                outcome.receivedEntry?.let { entry ->
                    recentReceived[entry.id] = entry
                    onTransferCompleted?.invoke(entry)
                }
                lastActivityMs = System.currentTimeMillis()
                val okJson = JSONObject()
                    .put("status", "ok")
                    .put("sha256", outcome.sha256Hex)
                    .put("bytes", outcome.bytesWritten)
                    .put("destination", outcome.receivedEntry?.destinationLabel.orEmpty())
                    .toString()
                    .toByteArray(StandardCharsets.UTF_8)
                writeResponseHeaders(out, 200, "OK", "application/json; charset=utf-8", okJson.size.toLong(), closeConn = connClose)
                out.write(okJson)
                out.flush()
                return keepAlive
            }

            else -> {
                writeTextError(out, 404, "Not found", closeConn = connClose)
                return keepAlive
            }
        }
    }

    private fun requiresAuth(): Boolean = useTls || pinEnabled

    private fun collectPullableFiles(): List<PullableFileEntry> {
        val customList = pullableFilesProvider?.invoke().orEmpty()
        if (customList.isNotEmpty()) return customList

        val list = mutableListOf<PullableFileEntry>()
        val outputs = snapshotProvider().outputs
        outputs.forEachIndexed { idx, item ->
            if (item.outputFile.exists()) {
                val f = item.outputFile
                list.add(
                    PullableFileEntry(
                        id = "out_$idx",
                        name = item.displayName,
                        relativePath = "",
                        sizeBytes = f.length(),
                        mimeType = item.mimeType,
                        source = "output",
                        sha256 = null,
                        openStream = { FileInputStream(f) },
                    ),
                )
            }
        }
        snapshotProvider().receivedTransfers.forEach { rec ->
            val streamFn: () -> InputStream? = when {
                rec.localFile?.exists() == true -> {
                    val lf = rec.localFile
                    ({ FileInputStream(lf) })
                }
                !rec.destinationUri.isNullOrBlank() -> {
                    val uri = Uri.parse(rec.destinationUri)
                    ({ runCatching { context.contentResolver.openInputStream(uri) }.getOrNull() })
                }
                else -> ({ null })
            }
            if (rec.localFile?.exists() == true || !rec.destinationUri.isNullOrBlank()) {
                list.add(
                    PullableFileEntry(
                        id = rec.id,
                        name = rec.name,
                        relativePath = rec.relativePath,
                        sizeBytes = rec.sizeBytes,
                        mimeType = rec.mimeType,
                        source = "received",
                        sha256 = rec.sha256,
                        openStream = streamFn,
                    ),
                )
            }
        }
        return list
    }

    private fun writePullableFileResponse(
        out: OutputStream,
        entry: PullableFileEntry,
        rangeHeader: String?,
        closeConn: Boolean,
    ) {
        val total = entry.sizeBytes
        val safeName = sanitizeUploadName(entry.name)
        val parsedRange = parseByteRange(rangeHeader, total)
        if (rangeHeader != null && parsedRange == null) {
            writeResponseHeaders(
                out = out,
                code = 416,
                reason = "Range Not Satisfiable",
                contentType = "text/plain; charset=utf-8",
                contentLength = 0L,
                extraHeaders = listOf("Content-Range: bytes */$total"),
                closeConn = closeConn,
            )
            out.flush()
            return
        }

        val start = parsedRange?.first ?: 0L
        val end = parsedRange?.second ?: (total - 1L).coerceAtLeast(0L)
        val contentLen = if (total == 0L) 0L else (end - start + 1L)
        val isPartial = parsedRange != null && total > 0L

        val ins = entry.openStream()
        if (ins == null) {
            writeTextError(out, 404, "File stream unavailable", closeConn = closeConn)
            return
        }

        try {
            if (start > 0L) {
                skipExactBytes(ins, start)
            }
            val extra = mutableListOf(
                "Accept-Ranges: bytes",
                buildContentDispositionHeader(safeName),
            )
            if (!entry.sha256.isNullOrBlank()) {
                extra.add("X-File-Sha256: ${entry.sha256}")
            }
            if (isPartial) {
                extra.add("Content-Range: bytes $start-$end/$total")
            }
            writeResponseHeaders(
                out = out,
                code = if (isPartial) 206 else 200,
                reason = if (isPartial) "Partial Content" else "OK",
                contentType = entry.mimeType,
                contentLength = contentLen,
                extraHeaders = extra,
                closeConn = closeConn,
            )
            val buf = ByteArray(TransferStorage.IO_BUFFER_BYTES)
            var rem = contentLen
            while (rem > 0L) {
                val n = ins.read(buf, 0, minOf(buf.size.toLong(), rem).toInt())
                if (n <= 0) break
                out.write(buf, 0, n)
                rem -= n
            }
            out.flush()
        } finally {
            runCatching { ins.close() }
        }
    }

    private fun parseByteRange(header: String?, totalLength: Long): Pair<Long, Long>? {
        if (header.isNullOrBlank() || !header.startsWith("bytes=", ignoreCase = true) || totalLength <= 0L) {
            return null
        }
        val spec = header.substring(6).trim().substringBefore(',')
        val dash = spec.indexOf('-')
        if (dash < 0) return null
        val startStr = spec.substring(0, dash).trim()
        val endStr = spec.substring(dash + 1).trim()
        val start: Long
        val end: Long
        if (startStr.isEmpty()) {
            val suffix = endStr.toLongOrNull() ?: return null
            if (suffix <= 0L) return null
            start = (totalLength - suffix).coerceAtLeast(0L)
            end = totalLength - 1L
        } else {
            start = startStr.toLongOrNull() ?: return null
            if (start >= totalLength || start < 0L) return null
            end = if (endStr.isEmpty()) totalLength - 1L else (endStr.toLongOrNull()?.coerceAtMost(totalLength - 1L) ?: return null)
            if (end < start) return null
        }
        return start to end
    }

    private fun skipExactBytes(ins: InputStream, bytesToSkip: Long) {
        if (ins is FileInputStream) {
            runCatching {
                ins.channel.position(bytesToSkip)
                return
            }
        }
        var remaining = bytesToSkip
        val skipBuf = ByteArray(minOf(65_536L, remaining).toInt().coerceAtLeast(1))
        while (remaining > 0L) {
            val skipped = ins.skip(remaining)
            if (skipped > 0L) {
                remaining -= skipped
            } else {
                val read = ins.read(skipBuf, 0, minOf(skipBuf.size.toLong(), remaining).toInt())
                if (read <= 0) break
                remaining -= read
            }
        }
    }

    private fun writeTooManyRequests(out: OutputStream, remainingMs: Long, closeConn: Boolean) {
        val secs = ((remainingMs + 999L) / 1000L).coerceAtLeast(1L)
        val body = "Too many invalid attempts. Retry after ${secs}s."
        val bytes = body.toByteArray(StandardCharsets.UTF_8)
        writeResponseHeaders(
            out = out,
            code = 429,
            reason = "Too Many Requests",
            contentType = "text/plain; charset=utf-8",
            contentLength = bytes.size.toLong(),
            extraHeaders = listOf("Retry-After: $secs"),
            closeConn = closeConn,
        )
        out.write(bytes)
        out.flush()
    }

    private fun readHeaderBlock(input: InputStream): String? {
        val buf = ByteArrayOutputStream(512)
        var state = 0
        while (buf.size() < 16_384) {
            val b = input.read()
            if (b == -1) return null
            buf.write(b)
            state = when {
                (state == 0 || state == 2) && b == '\r'.code -> state + 1
                state == 1 && b == '\n'.code -> 2
                state == 3 && b == '\n'.code -> 4
                b == '\r'.code -> 1
                else -> 0
            }
            if (state == 4) {
                val bytes = buf.toByteArray()
                return String(bytes, 0, bytes.size - 4, StandardCharsets.UTF_8)
            }
        }
        return null
    }

    private fun readExactByteArray(input: InputStream, length: Int): ByteArray {
        val out = ByteArray(length)
        var off = 0
        while (off < length) {
            val n = input.read(out, off, length - off)
            if (n <= 0) break
            off += n
        }
        return if (off == length) out else out.copyOf(off)
    }

    private fun drainSmallBodyOrFalse(input: InputStream, contentLength: Long, maxDrain: Long = 262_144L): Boolean {
        if (contentLength <= 0L) return true
        if (contentLength > maxDrain) return false
        copyBoundedBytes(input, contentLength)
        return true
    }

    private fun copyBoundedBytes(input: InputStream, length: Long) {
        val buf = ByteArray(8192)
        var rem = length
        while (rem > 0) {
            val n = input.read(buf, 0, minOf(buf.size.toLong(), rem).toInt())
            if (n <= 0) break
            rem -= n
        }
    }

    private fun buildContentDispositionHeader(safeName: String): String {
        val asciiFallback = safeName.replace(Regex("[^A-Za-z0-9._ -]"), "_").ifBlank { "download" }
        val encodedUtf8 = URLEncoder.encode(safeName, StandardCharsets.UTF_8.name()).replace("+", "%20")
        return "Content-Disposition: attachment; filename=\"$asciiFallback\"; filename*=UTF-8''$encodedUtf8"
    }

    private fun writeFileResponse(
        out: OutputStream,
        file: File,
        downloadName: String,
        mimeType: String,
        closeConn: Boolean,
    ) {
        val safeName = sanitizeUploadName(downloadName)
        writeResponseHeaders(
            out = out,
            code = 200,
            reason = "OK",
            contentType = mimeType,
            contentLength = file.length(),
            extraHeaders = listOf(
                "Accept-Ranges: bytes",
                buildContentDispositionHeader(safeName),
            ),
            closeConn = closeConn,
        )
        file.inputStream().use { ins ->
            val buf = ByteArray(TransferStorage.IO_BUFFER_BYTES)
            while (true) {
                val n = ins.read(buf)
                if (n <= 0) break
                out.write(buf, 0, n)
            }
        }
        out.flush()
    }

    private fun writeResponseHeaders(
        out: OutputStream,
        code: Int,
        reason: String,
        contentType: String,
        contentLength: Long,
        extraHeaders: List<String> = emptyList(),
        closeConn: Boolean = false,
    ) {
        val headers = buildString {
            append("HTTP/1.1 $code $reason\r\n")
            append("Content-Type: $contentType\r\n")
            append("Content-Length: $contentLength\r\n")
            append("Cache-Control: no-store\r\n")
            extraHeaders.forEach { append(it).append("\r\n") }
            append(if (closeConn) "Connection: close\r\n\r\n" else "Connection: keep-alive\r\n\r\n")
        }.toByteArray(StandardCharsets.US_ASCII)
        out.write(headers)
    }

    private fun writeTextError(
        out: OutputStream,
        code: Int,
        message: String,
        closeConn: Boolean = false,
    ) {
        val reason = when (code) {
            400 -> "Bad Request"
            401 -> "Unauthorized"
            404 -> "Not Found"
            409 -> "Conflict"
            415 -> "Unsupported Media Type"
            416 -> "Range Not Satisfiable"
            422 -> "Unprocessable Entity"
            429 -> "Too Many Requests"
            503 -> "Service Unavailable"
            507 -> "Insufficient Storage"
            else -> "Error"
        }
        val bytes = message.toByteArray(StandardCharsets.UTF_8)
        writeResponseHeaders(out, code, reason, "text/plain; charset=utf-8", bytes.size.toLong(), closeConn = closeConn)
        out.write(bytes)
        out.flush()
    }

    private fun buildStatusJson(snap: LanDropSnapshot, requiresPin: Boolean): String {
        val root = JSONObject()
        root.put("locked", false)
        root.put("requiresPin", requiresPin)
        root.put("tls", useTls)
        root.put("destination", transferDestination.name)
        root.put("destinationLabel", transferDestination.label)
        root.put("canSqueeze", snap.canTriggerSqueeze)

        val processing = JSONObject()
            .put("active", snap.isProcessing)
            .put("fraction", snap.progressFraction.toDouble())
            .put("text", snap.progressText)
        root.put("processing", processing)

        val queueArray = JSONArray()
        snap.queue.forEach { q ->
            queueArray.put(
                JSONObject()
                    .put("name", q.name)
                    .put("size", q.sizeLabel)
                    .put("kind", q.kind),
            )
        }
        root.put("queue", queueArray)
        root.put("outputs", buildOutputsJsonArray(snap.outputs))

        val xferArray = JSONArray()
        (snap.receivedTransfers.ifEmpty { recentReceived.values.sortedByDescending { it.receivedAtMs } })
            .take(25)
            .forEach { xfer ->
                xferArray.put(
                    JSONObject()
                        .put("name", xfer.name)
                        .put("relativePath", xfer.relativePath)
                        .put("size", SizeUtils.formatSize(xfer.sizeBytes))
                        .put("destination", xfer.destinationLabel),
                )
            }
        root.put("transfers", xferArray)
        return root.toString()
    }

    private fun buildOutputsJsonArray(items: List<SqueezeResultItem>): JSONArray {
        val array = JSONArray()
        items.forEachIndexed { idx, item ->
            val pct = if (item.inputBytes > 0L && item.outputBytes < item.inputBytes) {
                (((item.inputBytes - item.outputBytes).toDouble() / item.inputBytes) * 100.0).toInt()
            } else {
                0
            }
            array.put(
                JSONObject()
                    .put("index", idx)
                    .put("name", item.displayName)
                    .put("size", SizeUtils.formatSize(item.outputBytes))
                    .put("savedPct", pct)
                    .put("note", item.note),
            )
        }
        return array
    }

    private fun safeDeviceHostLabel(): String {
        val model = android.os.Build.MODEL.orEmpty().ifBlank { "squeeze" }
        return model.lowercase(Locale.US)
            .replace(Regex("[^a-z0-9-]"), "-")
            .replace(Regex("-{2,}"), "-")
            .trim('-')
            .take(32)
            .ifBlank { "squeeze-phone" }
    }

    companion object {
        private const val MAX_CONCURRENT_CONNECTIONS = 16
        private const val SOCKET_BACKLOG = 32
        private const val DEFAULT_START_PORT = 8765
        private const val DEFAULT_IDLE_TIMEOUT_MS = 5 * 60 * 1000L
        private const val IDLE_POLL_INTERVAL_MS = 15_000L

        private val random = SecureRandom()

        fun generateSessionPin(): String =
            String.format(Locale.US, "%08d", 10_000_000 + random.nextInt(90_000_000))

        fun generatePairingKey(): String {
            val raw = ByteArray(32)
            random.nextBytes(raw)
            return java.util.Base64.getUrlEncoder().withoutPadding().encodeToString(raw)
        }

        fun buildSessionCookieHeader(pin: String, secure: Boolean = false): String = buildString {
            append("squeeze_pin=").append(pin).append("; Path=/; HttpOnly; SameSite=Strict")
            if (secure) append("; Secure")
        }

        fun buildKeyCookieHeader(key: String, secure: Boolean = false): String = buildString {
            append("squeeze_key=").append(key).append("; Path=/; HttpOnly; SameSite=Strict")
            if (secure) append("; Secure")
        }

        fun sanitizeUploadName(rawName: String): String =
            InputStaging.sanitizeFileName(rawName, "file")

        fun extractQueryParam(queryString: String?, key: String): String? {
            if (queryString.isNullOrBlank()) return null
            for (pair in queryString.split('&')) {
                val idx = pair.indexOf('=')
                if (idx > 0 && pair.substring(0, idx) == key) {
                    return runCatching {
                        URLDecoder.decode(pair.substring(idx + 1), StandardCharsets.UTF_8.name())
                    }.getOrDefault(pair.substring(idx + 1))
                }
            }
            return null
        }

        fun extractCookie(cookieHeader: String?, key: String): String? {
            if (cookieHeader.isNullOrBlank()) return null
            for (part in cookieHeader.split(';')) {
                val trimmed = part.trim()
                val idx = trimmed.indexOf('=')
                if (idx > 0 && trimmed.substring(0, idx).trim() == key) {
                    return trimmed.substring(idx + 1).trim()
                }
            }
            return null
        }

        fun isAuthorizedRequest(
            pinEnabled: Boolean,
            expectedPin: String,
            queryString: String?,
            headerPin: String?,
            cookieHeader: String?,
            expectedKey: String = "",
            headerKey: String? = null,
        ): Boolean {
            if (!pinEnabled) return true
            if (expectedKey.isNotBlank()) {
                if (constantTimeEquals(headerKey, expectedKey)) return true
                if (constantTimeEquals(extractQueryParam(queryString, "key"), expectedKey)) return true
                if (constantTimeEquals(extractCookie(cookieHeader, "squeeze_key"), expectedKey)) return true
            }
            if (expectedPin.isNotBlank()) {
                if (constantTimeEquals(headerPin, expectedPin)) return true
                if (constantTimeEquals(extractQueryParam(queryString, "pin"), expectedPin)) return true
                if (constantTimeEquals(extractCookie(cookieHeader, "squeeze_pin"), expectedPin)) return true
            }
            return false
        }

        private fun constantTimeEquals(a: String?, b: String?): Boolean {
            if (a == null || b == null || a.isEmpty() || b.isEmpty()) return false
            return MessageDigest.isEqual(
                a.toByteArray(StandardCharsets.UTF_8),
                b.toByteArray(StandardCharsets.UTF_8),
            )
        }

        fun findAllLocalIpv4Addresses(): List<String> =
            TransferStorage.findAllNetworkEndpoints().map { it.ip }

        fun findLocalIpv4Address(): String? = findAllLocalIpv4Addresses().firstOrNull()

        private fun buildWebUiHtml(): String = """
<!doctype html>
<html lang="en">
<head>
<meta charset="utf-8" />
<meta name="viewport" content="width=device-width,initial-scale=1" />
<title>Squeeze LAN Transfer</title>
<style>
  :root { color-scheme: dark; }
  body { margin: 0; font-family: system-ui, -apple-system, sans-serif; background: #0a0e12; color: #f1f5f9; display: flex; justify-content: center; padding: 20px 14px; }
  .wrap { width: 100%; max-width: 620px; display: flex; flex-direction: column; gap: 14px; }
  .card { background: #131a20; border: 1px solid #232e38; border-radius: 20px; padding: 18px; }
  .top { display: flex; justify-content: space-between; align-items: center; gap: 10px; flex-wrap: wrap; }
  .badge { display: inline-block; background: #0e4f49; color: #c2f2eb; padding: 4px 10px; border-radius: 999px; font-size: 12px; font-weight: 700; }
  h1 { margin: 8px 0 4px; font-size: 21px; }
  p { margin: 0; color: #94a3b8; font-size: 13px; }
  .drop { border: 2px dashed #2c3945; border-radius: 16px; padding: 26px 14px; text-align: center; cursor: pointer; transition: 0.15s border-color, 0.15s background; margin-top: 12px; }
  .drop.drag { border-color: #4fd8c8; background: rgba(79,216,200,0.09); }
  .btn { display: inline-flex; align-items: center; justify-content: center; background: #4fd8c8; color: #03302b; border: none; border-radius: 12px; padding: 9px 15px; font-weight: 700; cursor: pointer; text-decoration: none; font-size: 13px; }
  .btn:disabled { opacity: 0.45; cursor: not-allowed; }
  .btn.ghost { background: #1e2832; color: #e2e8f0; }
  .row { display: flex; justify-content: space-between; align-items: center; padding: 10px 12px; background: #1b242c; border-radius: 12px; margin-top: 8px; gap: 10px; }
  .name { overflow: hidden; text-overflow: ellipsis; white-space: nowrap; font-size: 13px; font-weight: 600; }
  .meta { color: #94a3b8; font-size: 12px; }
  .pill { background: #0e4f49; color: #c2f2eb; border-radius: 999px; padding: 2px 8px; font-size: 11px; font-weight: 700; margin-left: 6px; }
  .bar-bg { width: 100%; height: 8px; background: #1e2832; border-radius: 999px; overflow: hidden; margin-top: 8px; display: none; }
  .bar-fill { height: 100%; width: 0%; background: #4fd8c8; transition: width 0.12s linear; }
  .pin-box { display: flex; gap: 8px; margin-top: 12px; align-items: center; }
  .pin-input { width: 180px; padding: 10px 12px; border-radius: 12px; border: 1px solid #334155; background: #0e1318; color: #f1f5f9; font-size: 16px; letter-spacing: 3px; text-align: center; }
  #status { margin-top: 10px; font-size: 13px; color: #4fd8c8; min-height: 18px; }
</style>
</head>
<body>
<div class="wrap">
  <div id="pinCard" class="card" style="display:none">
    <span class="badge">PIN Protected</span>
    <h1>Enter 8-Digit Session PIN</h1>
    <p>Shown on your Squeeze phone screen.</p>
    <div class="pin-box">
      <input id="pinInput" class="pin-input" maxlength="8" inputmode="numeric" placeholder="00000000" />
      <button class="btn" onclick="submitPin()">Unlock</button>
    </div>
    <div id="pinErr" class="meta" style="color:#f87171;margin-top:8px"></div>
  </div>

  <div id="consoleMain" class="wrap" style="padding:0">
    <div class="card">
      <div class="top">
        <span class="badge" id="destBadge">Direct LAN Stream</span>
        <button id="cancelUploadBtn" class="btn ghost" style="display:none" onclick="cancelUpload()">Cancel Upload</button>
      </div>
      <h1>Squeeze LAN Transfer</h1>
      <p>No file size cap. Large files stream in parallel 8 MB resumable chunks straight to phone storage.</p>
      <div id="drop" class="drop">
        <div style="font-weight:600;margin-bottom:6px">Drop files here or click to choose</div>
        <div class="meta">Unlimited size • Resumable parallel chunks for files over 16 MB</div>
        <input id="picker" type="file" multiple style="display:none" />
      </div>
      <div id="uploadBarWrap" class="bar-bg"><div id="uploadBar" class="bar-fill"></div></div>
      <div id="status"></div>
    </div>

    <div id="xferCard" class="card" style="display:none">
      <div style="font-weight:700">Saved on Phone (<span id="xCount">0</span>)</div>
      <div id="xferList" style="margin-top:6px"></div>
    </div>

    <div class="card">
      <div class="top">
        <div style="font-weight:700">Compress Queue (<span id="qCount">0</span>)</div>
        <button id="squeezeBtn" class="btn" style="display:none" onclick="triggerSqueeze()">Squeeze Now</button>
      </div>
      <div id="procBarWrap" class="bar-bg"><div id="procBar" class="bar-fill"></div></div>
      <div id="procText" class="meta" style="margin-top:6px"></div>
      <div id="queueList" style="margin-top:6px"><p>Queue is empty.</p></div>
    </div>

    <div class="card">
      <div class="top">
        <div style="font-weight:700">Ready Outputs (<span id="oCount">0</span>)</div>
        <a class="btn" id="zipBtn" href="/download-all.zip" style="display:none">Download ZIP</a>
      </div>
      <div id="outputs" style="margin-top:6px"><p>Waiting for outputs...</p></div>
    </div>
  </div>
</div>
<script>
const urlParams = new URLSearchParams(window.location.search);
if ((urlParams.has('pin') || urlParams.has('key') || urlParams.has('fp')) && window.history && window.history.replaceState) {
  window.history.replaceState({}, '', window.location.pathname);
}

const CHUNK_THRESHOLD = 16 * 1024 * 1024;
const CHUNK_SIZE = 8 * 1024 * 1024;
const drop = document.getElementById('drop');
const picker = document.getElementById('picker');
const statusEl = document.getElementById('status');
const uploadBarWrap = document.getElementById('uploadBarWrap');
const uploadBar = document.getElementById('uploadBar');
const cancelUploadBtn = document.getElementById('cancelUploadBtn');
let activeAborters = [];
let uploadAborted = false;

drop.onclick = () => picker.click();
drop.ondragover = e => { e.preventDefault(); drop.classList.add('drag'); };
drop.ondragleave = () => drop.classList.remove('drag');
drop.ondrop = e => { e.preventDefault(); drop.classList.remove('drag'); uploadFiles(e.dataTransfer.files); };
picker.onchange = () => uploadFiles(picker.files);

async function submitPin() {
  const pin = document.getElementById('pinInput').value.trim();
  const res = await fetch('/auth', {
    method: 'POST',
    credentials: 'same-origin',
    headers: { 'X-Squeeze-Pin': pin },
  });
  if (res.ok) {
    document.getElementById('pinErr').textContent = '';
    refreshStatus();
  } else {
    document.getElementById('pinErr').textContent = (await res.text()) || 'Incorrect PIN';
  }
}

function cancelUpload() {
  uploadAborted = true;
  activeAborters.forEach(fn => { try { fn(); } catch (_) {} });
  activeAborters = [];
}

function sendSingleXhr(file, idx, total) {
  return new Promise((resolve, reject) => {
    const xhr = new XMLHttpRequest();
    activeAborters = [() => xhr.abort()];
    xhr.open('POST', '/upload', true);
    xhr.withCredentials = true;
    xhr.setRequestHeader('X-File-Name', encodeURIComponent(file.name));
    xhr.setRequestHeader('Content-Type', file.type || 'application/octet-stream');
    xhr.upload.onprogress = e => {
      if (e.lengthComputable) {
        const pct = Math.round((e.loaded / e.total) * 100);
        uploadBar.style.width = pct + '%';
        statusEl.textContent = 'Sending ' + file.name + ' (' + (idx + 1) + '/' + total + ') • ' + pct + '%';
      }
    };
    xhr.onload = () => (xhr.status >= 200 && xhr.status < 300) ? resolve() : reject(new Error(xhr.responseText || ('HTTP ' + xhr.status)));
    xhr.onerror = () => reject(new Error('Network error'));
    xhr.onabort = () => reject(new Error('Cancelled'));
    xhr.send(file);
  });
}

function sha256HexSync(bytes) {
  const K = [
    0x428a2f98,0x71374491,0xb5c0fbcf,0xe9b5dba5,0x3956c25b,0x59f111f1,0x923f82a4,0xab1c5ed5,
    0xd807aa98,0x12835b01,0x243185be,0x550c7dc3,0x72be5d74,0x80deb1fe,0x9bdc06a7,0xc19bf174,
    0xe49b69c1,0xefbe4786,0x0fc19dc6,0x240ca1cc,0x2de92c6f,0x4a7484aa,0x5cb0a9dc,0x76f988da,
    0x983e5152,0xa831c66d,0xb00327c8,0xbf597fc7,0xc6e00bf3,0xd5a79147,0x06ca6351,0x14292967,
    0x27b70a85,0x2e1b2138,0x4d2c6dfc,0x53380d13,0x650a7354,0x766a0abb,0x81c2c92e,0x92722c85,
    0xa2bfe8a1,0xa81a664b,0xc24b8b70,0xc76c51a3,0xd192e819,0xd6990624,0xf40e3585,0x106aa070,
    0x19a4c116,0x1e376c08,0x2748774c,0x34b0bcb5,0x391c0cb3,0x4ed8aa4a,0x5b9cca4f,0x682e6ff3,
    0x748f82ee,0x78a5636f,0x84c87814,0x8cc70208,0x90befffa,0xa4506ceb,0xbef9a3f7,0xc67178f2
  ];
  const H = [0x6a09e667,0xbb67ae85,0x3c6ef372,0xa54ff53a,0x510e527f,0x9b05688c,0x1f83d9ab,0x5be0cd19];
  const len = bytes.length, bitLen = len * 8;
  const padLen = ((len + 9 + 63) >> 6) << 6;
  const buf = new Uint8Array(padLen);
  buf.set(bytes);
  buf[len] = 0x80;
  const dv = new DataView(buf.buffer);
  dv.setUint32(padLen - 8, Math.floor(bitLen / 0x100000000), false);
  dv.setUint32(padLen - 4, bitLen >>> 0, false);
  const w = new Uint32Array(64);
  const rotr = (n, x) => (x >>> n) | (x << (32 - n));
  for (let i = 0; i < padLen; i += 64) {
    for (let t = 0; t < 16; t++) w[t] = dv.getUint32(i + t * 4, false);
    for (let t = 16; t < 64; t++) {
      const s0 = rotr(7, w[t-15]) ^ rotr(18, w[t-15]) ^ (w[t-15] >>> 3);
      const s1 = rotr(17, w[t-2]) ^ rotr(19, w[t-2]) ^ (w[t-2] >>> 10);
      w[t] = (w[t-16] + s0 + w[t-7] + s1) >>> 0;
    }
    let [a,b,c,d,e,f,g,h] = H;
    for (let t = 0; t < 64; t++) {
      const S1 = rotr(6,e) ^ rotr(11,e) ^ rotr(25,e);
      const ch = (e & f) ^ (~e & g);
      const t1 = (h + S1 + ch + K[t] + w[t]) >>> 0;
      const S0 = rotr(2,a) ^ rotr(13,a) ^ rotr(22,a);
      const maj = (a & b) ^ (a & c) ^ (b & c);
      const t2 = (S0 + maj) >>> 0;
      h = g; g = f; f = e; e = (d + t1) >>> 0; d = c; c = b; b = a; a = (t1 + t2) >>> 0;
    }
    H[0]=(H[0]+a)>>>0; H[1]=(H[1]+b)>>>0; H[2]=(H[2]+c)>>>0; H[3]=(H[3]+d)>>>0;
    H[4]=(H[4]+e)>>>0; H[5]=(H[5]+f)>>>0; H[6]=(H[6]+g)>>>0; H[7]=(H[7]+h)>>>0;
  }
  return H.map(v => v.toString(16).padStart(8, '0')).join('');
}

async function computeBrowserFileTag(file) {
  const sample = 65536;
  const head = new Uint8Array(await file.slice(0, Math.min(sample, file.size)).arrayBuffer());
  const tailStart = Math.max(0, file.size - sample);
  const tail = file.size > sample ? new Uint8Array(await file.slice(tailStart, file.size).arrayBuffer()) : new Uint8Array(0);
  const combined = new Uint8Array(head.length + tail.length);
  combined.set(head, 0);
  combined.set(tail, head.length);
  return String(file.lastModified || 0) + ':' + sha256HexSync(combined);
}

async function sendChunkedParallel(file, idx, total) {
  const clientFileTag = await computeBrowserFileTag(file);
  const initRes = await fetch('/api/v1/sessions', {
    method: 'POST',
    credentials: 'same-origin',
    headers: { 'Content-Type': 'application/json' },
    body: JSON.stringify({
      fileName: file.name,
      mimeType: file.type || 'application/octet-stream',
      totalSize: file.size,
      chunkSize: CHUNK_SIZE,
      clientFileTag: clientFileTag,
    }),
  });
  if (!initRes.ok) throw new Error((await initRes.text()) || ('HTTP ' + initRes.status));
  const sess = await initRes.json();
  const doneSet = new Set(sess.completedChunks || []);
  const pending = [];
  for (let i = 0; i < sess.totalChunks; i++) {
    if (!doneSet.has(i)) pending.push(i);
  }
  let finishedChunks = doneSet.size;
  const controllers = new Set();
  activeAborters = [() => controllers.forEach(c => c.abort())];

  async function worker() {
    while (pending.length && !uploadAborted) {
      const ci = pending.shift();
      const start = ci * sess.chunkSize;
      const end = Math.min(file.size, start + sess.chunkSize);
      const blob = file.slice(start, end);
      const ctrl = new AbortController();
      controllers.add(ctrl);
      try {
        const putRes = await fetch('/api/v1/sessions/' + sess.sessionId + '/chunks/' + ci, {
          method: 'PUT',
          credentials: 'same-origin',
          signal: ctrl.signal,
          body: blob,
        });
        if (!putRes.ok) throw new Error((await putRes.text()) || ('Chunk ' + ci + ' failed'));
        finishedChunks++;
        const pct = Math.round((finishedChunks / sess.totalChunks) * 100);
        uploadBar.style.width = pct + '%';
        statusEl.textContent = 'Sending ' + file.name + ' (' + (idx + 1) + '/' + total + ') • ' + pct + '%';
      } finally {
        controllers.delete(ctrl);
      }
    }
  }

  const workers = Array.from({ length: Math.min(4, Math.max(1, pending.length)) }, () => worker());
  await Promise.all(workers);
  if (uploadAborted) throw new Error('Cancelled');

  statusEl.textContent = 'Verifying ' + file.name + ' on phone...';
  let commitRes = await fetch('/api/v1/sessions/' + sess.sessionId + '/commit', {
    method: 'POST',
    credentials: 'same-origin',
  });
  while (commitRes.status === 202 && !uploadAborted) {
    await new Promise(r => setTimeout(r, 1200));
    commitRes = await fetch('/api/v1/sessions/' + sess.sessionId, { credentials: 'same-origin' });
  }
  if (!commitRes.ok) throw new Error((await commitRes.text()) || 'Commit failed');
}

async function uploadFiles(files) {
  if (!files || !files.length) return;
  uploadAborted = false;
  uploadBarWrap.style.display = 'block';
  cancelUploadBtn.style.display = 'inline-flex';
  let sent = 0;
  for (let i = 0; i < files.length; i++) {
    if (uploadAborted) break;
    uploadBar.style.width = '0%';
    try {
      if (files[i].size > CHUNK_THRESHOLD) {
        await sendChunkedParallel(files[i], i, files.length);
      } else {
        await sendSingleXhr(files[i], i, files.length);
      }
      sent++;
    } catch (err) {
      statusEl.textContent = files[i].name + ': ' + err.message;
      break;
    }
  }
  activeAborters = [];
  cancelUploadBtn.style.display = 'none';
  uploadBarWrap.style.display = 'none';
  if (!uploadAborted && sent === files.length) {
    statusEl.textContent = 'Transferred ' + sent + ' file(s) to phone.';
  }
  picker.value = '';
  refreshStatus();
}

async function triggerSqueeze() {
  const btn = document.getElementById('squeezeBtn');
  btn.disabled = true;
  const res = await fetch('/squeeze', { method: 'POST', credentials: 'same-origin' });
  if (!res.ok) statusEl.textContent = await res.text();
  refreshStatus();
}

function esc(s) { return String(s).replace(/&/g,'&amp;').replace(/</g,'&lt;').replace(/>/g,'&gt;'); }

async function refreshStatus() {
  try {
    const res = await fetch('/status', { credentials: 'same-origin' });
    if (res.status === 401 || res.status === 429) {
      document.getElementById('pinCard').style.display = 'block';
      document.getElementById('consoleMain').style.display = 'none';
      if (res.status === 429) {
        document.getElementById('pinErr').textContent = await res.text();
      }
      return;
    }
    const data = await res.json();
    document.getElementById('pinCard').style.display = 'none';
    document.getElementById('consoleMain').style.display = 'flex';
    if (data.destinationLabel) {
      document.getElementById('destBadge').textContent = 'Target: ' + data.destinationLabel;
    }

    const qCount = data.queue ? data.queue.length : 0;
    document.getElementById('qCount').textContent = qCount;
    const squeezeBtn = document.getElementById('squeezeBtn');
    squeezeBtn.style.display = data.canSqueeze ? 'inline-flex' : 'none';
    squeezeBtn.disabled = false;

    const procWrap = document.getElementById('procBarWrap');
    const procBar = document.getElementById('procBar');
    const procText = document.getElementById('procText');
    if (data.processing && data.processing.active) {
      procWrap.style.display = 'block';
      procBar.style.width = Math.round((data.processing.fraction || 0) * 100) + '%';
      procText.textContent = 'Squeezing ' + (data.processing.text || '...');
    } else {
      procWrap.style.display = 'none';
      procText.textContent = '';
    }

    const xfers = data.transfers || [];
    const xCard = document.getElementById('xferCard');
    xCard.style.display = xfers.length ? 'block' : 'none';
    document.getElementById('xCount').textContent = xfers.length;
    document.getElementById('xferList').innerHTML = xfers.map(x =>
      '<div class="row"><div style="min-width:0"><div class="name">' + esc(x.name) + '</div><div class="meta">' + esc(x.size) + ' • ' + esc(x.destination) + '</div></div></div>'
    ).join('');

    const qEl = document.getElementById('queueList');
    qEl.innerHTML = qCount ? data.queue.map(q =>
      '<div class="row"><div style="min-width:0"><div class="name">' + esc(q.name) + '</div><div class="meta">' + esc(q.kind) + ' • ' + esc(q.size) + '</div></div></div>'
    ).join('') : '<p>Queue is empty.</p>';

    const outs = data.outputs || [];
    document.getElementById('oCount').textContent = outs.length;
    const zipBtn = document.getElementById('zipBtn');
    zipBtn.href = '/download-all.zip';
    zipBtn.style.display = outs.length > 1 ? 'inline-flex' : 'none';

    const outEl = document.getElementById('outputs');
    outEl.innerHTML = outs.length ? outs.map(it =>
      '<div class="row"><div style="min-width:0;flex:1"><div class="name">' + esc(it.name) +
      (it.savedPct > 0 ? '<span class="pill">-' + it.savedPct + '%</span>' : '') +
      '</div><div class="meta">' + esc(it.size) + (it.note ? ' • ' + esc(it.note) : '') +
      '</div></div><a class="btn" href="/download/' + it.index + '">Save</a></div>'
    ).join('') : '<p>Waiting for outputs...</p>';
  } catch (_) {}
}
refreshStatus();
setInterval(refreshStatus, 2500);
</script>
</body>
</html>
        """.trimIndent()
    }
}
