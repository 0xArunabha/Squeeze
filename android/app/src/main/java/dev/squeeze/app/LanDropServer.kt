package dev.squeeze.app

import android.content.Context
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import java.io.BufferedInputStream
import java.io.ByteArrayOutputStream
import java.io.File
import java.io.FileOutputStream
import java.io.InputStream
import java.net.Inet4Address
import java.net.NetworkInterface
import java.net.ServerSocket
import java.net.Socket
import java.net.URLDecoder
import java.nio.charset.StandardCharsets
import java.security.SecureRandom
import java.util.UUID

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
)

/**
 * Local-Wi-Fi HTTP/1.1 server for bidirectional file transfer between desktop browsers and Squeeze,
 * with optional 4-digit PIN authentication, upload completeness checks, and live phone status sync.
 */
class LanDropServer(
    private val context: Context,
    private val snapshotProvider: () -> LanDropSnapshot,
    private val onFileReceived: (tempFile: File, displayName: String, mimeType: String) -> Boolean,
    private val onTriggerSqueeze: () -> Boolean,
) {
    private var serverSocket: ServerSocket? = null
    private var scope: CoroutineScope? = null
    private var acceptJob: Job? = null

    @Volatile
    var pinEnabled: Boolean = true

    val sessionPin: String = generateFourDigitPin()

    val baseUrl: String?
        get() {
            val port = serverSocket?.localPort ?: return null
            val ip = findLocalIpv4Address() ?: "127.0.0.1"
            return "http://$ip:$port"
        }

    val qrUrl: String?
        get() {
            val base = baseUrl ?: return null
            return if (pinEnabled) "$base/?pin=$sessionPin" else base
        }

    fun start(): String {
        stop()
        val socket = openListeningSocket()
        serverSocket = socket
        val serverScope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
        scope = serverScope
        acceptJob = serverScope.launch {
            while (isActive && !socket.isClosed) {
                val client = runCatching { socket.accept() }.getOrNull() ?: break
                launch {
                    runCatching { handleClient(client) }
                        .also { runCatching { client.close() } }
                }
            }
        }
        return baseUrl ?: "http://127.0.0.1:${socket.localPort}"
    }

    fun stop() {
        runCatching { acceptJob?.cancel() }
        acceptJob = null
        runCatching { serverSocket?.close() }
        serverSocket = null
        runCatching { scope?.cancel() }
        scope = null
    }

    private fun openListeningSocket(): ServerSocket {
        for (port in 8765..8775) {
            runCatching { return ServerSocket(port) }
        }
        return ServerSocket(0)
    }

    private fun handleClient(socket: Socket) {
        socket.soTimeout = 45_000
        val input = BufferedInputStream(socket.getInputStream())
        val rawHeaders = readHeaderBlock(input) ?: return
        val lines = rawHeaders.split("\r\n")
        if (lines.isEmpty()) return

        val requestParts = lines[0].split(' ')
        if (requestParts.size < 2) return
        val method = requestParts[0].uppercase()
        val fullTarget = requestParts[1]
        val path = fullTarget.substringBefore('?')
        val queryString = fullTarget.substringAfter('?', "").takeIf { '?' in fullTarget }

        val headers = HashMap<String, String>()
        for (i in 1 until lines.size) {
            val colon = lines[i].indexOf(':')
            if (colon > 0) {
                val key = lines[i].substring(0, colon).trim().lowercase()
                val value = lines[i].substring(colon + 1).trim()
                headers[key] = value
            }
        }

        val authorized = isAuthorizedRequest(
            pinEnabled = pinEnabled,
            expectedPin = sessionPin,
            queryString = queryString,
            headerPin = headers["x-squeeze-pin"],
            cookieHeader = headers["cookie"],
        )

        val out = socket.getOutputStream()
        when {
            method == "GET" && path == "/" -> {
                val queryPin = extractQueryParam(queryString, "pin")
                val setCookie = if (pinEnabled && queryPin == sessionPin) {
                    "squeeze_pin=$sessionPin; Path=/; SameSite=Strict"
                } else {
                    null
                }
                val html = buildWebUiHtml().toByteArray(StandardCharsets.UTF_8)
                writeResponseHeaders(
                    out = out,
                    code = 200,
                    reason = "OK",
                    contentType = "text/html; charset=utf-8",
                    contentLength = html.size.toLong(),
                    extraHeaders = if (setCookie != null) listOf("Set-Cookie: $setCookie") else emptyList(),
                )
                out.write(html)
                out.flush()
            }

            method == "POST" && path == "/auth" -> {
                val len = headers["content-length"]?.toLongOrNull() ?: 0L
                if (len in 1..256) {
                    copyBoundedBytes(input, len)
                }
                val candidate = headers["x-squeeze-pin"] ?: extractQueryParam(queryString, "pin").orEmpty()
                if (!pinEnabled || candidate == sessionPin) {
                    val ok = "{\"ok\":true}".toByteArray(StandardCharsets.UTF_8)
                    val cookie = if (pinEnabled) listOf("Set-Cookie: squeeze_pin=$sessionPin; Path=/; SameSite=Strict") else emptyList()
                    writeResponseHeaders(out, 200, "OK", "application/json", ok.size.toLong(), cookie)
                    out.write(ok)
                    out.flush()
                } else {
                    writeTextError(out, 401, "Invalid PIN")
                }
            }

            method == "GET" && path == "/status" -> {
                if (!authorized) {
                    val lockedJson = "{\"locked\":true,\"requiresPin\":true}".toByteArray(StandardCharsets.UTF_8)
                    writeResponseHeaders(out, 401, "Unauthorized", "application/json; charset=utf-8", lockedJson.size.toLong())
                    out.write(lockedJson)
                    out.flush()
                    return
                }
                val snap = snapshotProvider()
                val json = buildStatusJson(snap, pinEnabled).toByteArray(StandardCharsets.UTF_8)
                writeResponseHeaders(out, 200, "OK", "application/json; charset=utf-8", json.size.toLong())
                out.write(json)
                out.flush()
            }

            method == "GET" && path == "/outputs" -> {
                if (!authorized) {
                    writeTextError(out, 401, "PIN required")
                    return
                }
                val items = snapshotProvider().outputs
                val json = buildOutputsJsonArray(items).toByteArray(StandardCharsets.UTF_8)
                writeResponseHeaders(out, 200, "OK", "application/json; charset=utf-8", json.size.toLong())
                out.write(json)
                out.flush()
            }

            method == "POST" && path == "/squeeze" -> {
                if (!authorized) {
                    writeTextError(out, 401, "PIN required")
                    return
                }
                val started = onTriggerSqueeze()
                if (started) {
                    val ok = "{\"started\":true}".toByteArray(StandardCharsets.UTF_8)
                    writeResponseHeaders(out, 202, "Accepted", "application/json", ok.size.toLong())
                    out.write(ok)
                    out.flush()
                } else {
                    writeTextError(out, 409, "Queue empty, busy, or locked PDF needs unlock on phone")
                }
            }

            method == "GET" && path == "/download-all.zip" -> {
                if (!authorized) {
                    writeTextError(out, 401, "PIN required")
                    return
                }
                val items = snapshotProvider().outputs
                if (items.isEmpty()) {
                    writeTextError(out, 404, "No squeezed outputs ready")
                    return
                }
                val zipFile = File(context.cacheDir, "tmp/lan_${UUID.randomUUID()}.zip").apply {
                    parentFile?.mkdirs()
                }
                try {
                    ZipExporter.bundleOutputs(items, zipFile)
                    writeFileResponse(out, zipFile, "squeezed_bundle.zip", "application/zip")
                } finally {
                    runCatching { zipFile.delete() }
                }
            }

            method == "GET" && path.startsWith("/download/") -> {
                if (!authorized) {
                    writeTextError(out, 401, "PIN required")
                    return
                }
                val idx = path.removePrefix("/download/").toIntOrNull()
                val items = snapshotProvider().outputs
                val target = idx?.let { items.getOrNull(it) }
                if (target == null || !target.outputFile.exists()) {
                    writeTextError(out, 404, "Output not found")
                    return
                }
                writeFileResponse(out, target.outputFile, target.displayName, target.mimeType)
            }

            method == "POST" && path == "/upload" -> {
                val contentLength = headers["content-length"]?.toLongOrNull() ?: -1L
                if (!authorized) {
                    writeTextError(out, 401, "PIN required")
                    return
                }
                if (contentLength <= 0L || contentLength > 150L * 1024L * 1024L) {
                    writeTextError(out, 400, "Invalid or empty file upload")
                    return
                }
                val encodedName = headers["x-file-name"] ?: "lan_upload_${System.currentTimeMillis()}"
                val decodedName = runCatching {
                    URLDecoder.decode(encodedName, StandardCharsets.UTF_8.name())
                }.getOrDefault(encodedName)
                val cleanName = sanitizeUploadName(decodedName)
                val mime = headers["content-type"].orEmpty()

                val tmpDir = File(context.cacheDir, "tmp").apply { mkdirs() }
                val tempFile = File(tmpDir, "lan_${UUID.randomUUID()}_$cleanName")
                try {
                    val complete = copyExactBytes(input, tempFile, contentLength)
                    if (!complete || tempFile.length() != contentLength) {
                        writeTextError(out, 400, "Incomplete upload stream")
                        return
                    }
                    val accepted = onFileReceived(tempFile, cleanName, mime)
                    if (!accepted) {
                        writeTextError(out, 415, "Unsupported file format ($cleanName)")
                        return
                    }
                    val okJson = "{\"status\":\"ok\"}".toByteArray(StandardCharsets.UTF_8)
                    writeResponseHeaders(out, 200, "OK", "application/json", okJson.size.toLong())
                    out.write(okJson)
                    out.flush()
                } finally {
                    runCatching { tempFile.delete() }
                }
            }

            else -> writeTextError(out, 404, "Not found")
        }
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

    private fun copyBoundedBytes(input: InputStream, length: Long) {
        val buf = ByteArray(256)
        var rem = length
        while (rem > 0) {
            val n = input.read(buf, 0, minOf(buf.size.toLong(), rem).toInt())
            if (n <= 0) break
            rem -= n
        }
    }

    private fun copyExactBytes(input: InputStream, dest: File, length: Long): Boolean {
        val buffer = ByteArray(16_384)
        var remaining = length
        FileOutputStream(dest).use { fos ->
            while (remaining > 0L) {
                val toRead = minOf(buffer.size.toLong(), remaining).toInt()
                val read = input.read(buffer, 0, toRead)
                if (read <= 0) return false
                fos.write(buffer, 0, read)
                remaining -= read
            }
        }
        return remaining == 0L
    }

    private fun writeFileResponse(
        out: java.io.OutputStream,
        file: File,
        downloadName: String,
        mimeType: String,
    ) {
        val safeName = sanitizeUploadName(downloadName)
        val header = buildString {
            append("HTTP/1.1 200 OK\r\n")
            append("Content-Type: $mimeType\r\n")
            append("Content-Length: ${file.length()}\r\n")
            append("Content-Disposition: attachment; filename=\"$safeName\"\r\n")
            append("Connection: close\r\n\r\n")
        }.toByteArray(StandardCharsets.US_ASCII)
        out.write(header)
        file.inputStream().use { it.copyTo(out) }
        out.flush()
    }

    private fun writeResponseHeaders(
        out: java.io.OutputStream,
        code: Int,
        reason: String,
        contentType: String,
        contentLength: Long,
        extraHeaders: List<String> = emptyList(),
    ) {
        val headers = buildString {
            append("HTTP/1.1 $code $reason\r\n")
            append("Content-Type: $contentType\r\n")
            append("Content-Length: $contentLength\r\n")
            append("Cache-Control: no-store\r\n")
            extraHeaders.forEach { append(it).append("\r\n") }
            append("Connection: close\r\n\r\n")
        }.toByteArray(StandardCharsets.US_ASCII)
        out.write(headers)
    }

    private fun writeTextError(out: java.io.OutputStream, code: Int, message: String) {
        val bytes = message.toByteArray(StandardCharsets.UTF_8)
        writeResponseHeaders(out, code, message, "text/plain; charset=utf-8", bytes.size.toLong())
        out.write(bytes)
        out.flush()
    }

    private fun buildStatusJson(snap: LanDropSnapshot, requiresPin: Boolean): String = buildString {
        append('{')
        append("\"locked\":false,")
        append("\"requiresPin\":$requiresPin,")
        append("\"canSqueeze\":${snap.canTriggerSqueeze},")
        append("\"processing\":{")
        append("\"active\":${snap.isProcessing},")
        append("\"fraction\":${snap.progressFraction},")
        append("\"text\":\"${escapeJson(snap.progressText)}\"")
        append("},")
        append("\"queue\":[")
        snap.queue.forEachIndexed { idx, q ->
            if (idx > 0) append(',')
            append("{\"name\":\"${escapeJson(q.name)}\",\"size\":\"${escapeJson(q.sizeLabel)}\",\"kind\":\"${escapeJson(q.kind)}\"}")
        }
        append("],")
        append("\"outputs\":${buildOutputsJsonArray(snap.outputs)}")
        append('}')
    }

    private fun buildOutputsJsonArray(items: List<SqueezeResultItem>): String = buildString {
        append('[')
        items.forEachIndexed { idx, item ->
            if (idx > 0) append(',')
            val pct = if (item.inputBytes > 0L && item.outputBytes < item.inputBytes) {
                (((item.inputBytes - item.outputBytes).toDouble() / item.inputBytes) * 100.0).toInt()
            } else {
                0
            }
            append(
                "{\"index\":$idx,\"name\":\"${escapeJson(item.displayName)}\"," +
                    "\"size\":\"${escapeJson(SizeUtils.formatSize(item.outputBytes))}\"," +
                    "\"savedPct\":$pct,\"note\":\"${escapeJson(item.note)}\"}",
            )
        }
        append(']')
    }

    private fun escapeJson(raw: String): String = raw
        .replace("\\", "\\\\")
        .replace("\"", "\\\"")
        .replace("\n", " ")
        .replace("\r", "")

    companion object {
        private val random = SecureRandom()

        fun generateFourDigitPin(): String = String.format(java.util.Locale.US, "%04d", 1000 + random.nextInt(9000))

        fun sanitizeUploadName(rawName: String): String {
            val base = rawName.substringAfterLast('/').substringAfterLast('\\')
                .trim()
                .trimStart('.')
            val cleaned = base.replace(Regex("[^A-Za-z0-9._ -]"), "_")
                .replace(Regex("_{2,}"), "_")
                .take(120)
                .trim()
            return if (cleaned.isEmpty() || cleaned == "." || cleaned == "..") {
                "file_${System.currentTimeMillis()}"
            } else {
                cleaned
            }
        }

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
        ): Boolean {
            if (!pinEnabled || expectedPin.isBlank()) return true
            if (headerPin == expectedPin) return true
            if (extractQueryParam(queryString, "pin") == expectedPin) return true
            if (extractCookie(cookieHeader, "squeeze_pin") == expectedPin) return true
            return false
        }

        fun findAllLocalIpv4Addresses(): List<String> {
            val interfaces = runCatching { NetworkInterface.getNetworkInterfaces() }.getOrNull() ?: return emptyList()
            val candidates = mutableListOf<Pair<Int, String>>()
            while (interfaces.hasMoreElements()) {
                val iface = interfaces.nextElement()
                val ifaceName = iface.name.lowercase()
                if (!iface.isUp || iface.isLoopback || iface.isVirtual) continue
                if (ifaceName.startsWith("tun") || ifaceName.startsWith("ppp") ||
                    ifaceName.startsWith("dummy") || ifaceName.startsWith("rmnet")
                ) {
                    continue
                }
                val addrs = iface.inetAddresses
                while (addrs.hasMoreElements()) {
                    val addr = addrs.nextElement()
                    if (addr is Inet4Address && !addr.isLoopbackAddress && addr.isSiteLocalAddress) {
                        val ip = addr.hostAddress ?: continue
                        val score = when {
                            ifaceName.startsWith("wlan") || ifaceName.startsWith("swlan") || ifaceName.startsWith("ap") -> 4
                            ip.startsWith("192.168.") -> 3
                            ifaceName.startsWith("eth") || ifaceName.startsWith("rndis") || ifaceName.startsWith("usb") -> 2
                            else -> 1
                        }
                        candidates.add(score to ip)
                    }
                }
            }
            return candidates.sortedByDescending { it.first }.map { it.second }.distinct()
        }

        fun findLocalIpv4Address(): String? = findAllLocalIpv4Addresses().firstOrNull()

        private fun buildWebUiHtml(): String = """
<!doctype html>
<html lang="en">
<head>
<meta charset="utf-8" />
<meta name="viewport" content="width=device-width,initial-scale=1" />
<title>Squeeze LAN Console</title>
<style>
  :root { color-scheme: dark; }
  body { margin: 0; font-family: system-ui, -apple-system, sans-serif; background: #0a0e12; color: #f1f5f9; display: flex; justify-content: center; padding: 20px 14px; }
  .wrap { width: 100%; max-width: 600px; display: flex; flex-direction: column; gap: 14px; }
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
  .pin-box { display: none; gap: 8px; margin-top: 12px; align-items: center; }
  .pin-input { width: 120px; padding: 10px 12px; border-radius: 12px; border: 1px solid #334155; background: #0e1318; color: #f1f5f9; font-size: 16px; letter-spacing: 4px; text-align: center; }
  #status { margin-top: 10px; font-size: 13px; color: #4fd8c8; min-height: 18px; }
</style>
</head>
<body>
<div class="wrap">
  <div id="pinCard" class="card" style="display:none">
    <span class="badge">PIN Protected</span>
    <h1>Enter 4-Digit Session PIN</h1>
    <p>Shown on the Squeeze LAN Wi-Fi Drop dialog on your phone.</p>
    <div class="pin-box" style="display:flex">
      <input id="pinInput" class="pin-input" maxlength="4" inputmode="numeric" placeholder="0000" />
      <button class="btn" onclick="submitPin()">Unlock</button>
    </div>
    <div id="pinErr" class="meta" style="color:#f87171;margin-top:8px"></div>
  </div>

  <div id="consoleMain" class="wrap" style="padding:0">
    <div class="card">
      <div class="top">
        <span class="badge">Local Wi-Fi Only</span>
        <button id="cancelUploadBtn" class="btn ghost" style="display:none" onclick="cancelUpload()">Cancel Upload</button>
      </div>
      <h1>Squeeze LAN Console</h1>
      <p>Send photos/PDFs to your phone, trigger compression remotely, or pull finished outputs back.</p>
      <div id="drop" class="drop">
        <div style="font-weight:600;margin-bottom:6px">Drop files here or click to choose</div>
        <div class="meta">JPG, PNG, WebP, PDF (up to 150 MB per file)</div>
        <input id="picker" type="file" multiple accept="image/*,application/pdf,.pdf" style="display:none" />
      </div>
      <div id="uploadBarWrap" class="bar-bg"><div id="uploadBar" class="bar-fill"></div></div>
      <div id="status"></div>
    </div>

    <div class="card">
      <div class="top">
        <div style="font-weight:700">Phone Queue (<span id="qCount">0</span>)</div>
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
let activePin = urlParams.get('pin') || sessionStorage.getItem('squeeze_pin') || '';
if (urlParams.get('pin')) { sessionStorage.setItem('squeeze_pin', activePin); }

const drop = document.getElementById('drop');
const picker = document.getElementById('picker');
const statusEl = document.getElementById('status');
const uploadBarWrap = document.getElementById('uploadBarWrap');
const uploadBar = document.getElementById('uploadBar');
const cancelUploadBtn = document.getElementById('cancelUploadBtn');
let currentXhr = null;
let uploadAborted = false;

drop.onclick = () => picker.click();
drop.ondragover = e => { e.preventDefault(); drop.classList.add('drag'); };
drop.ondragleave = () => drop.classList.remove('drag');
drop.ondrop = e => { e.preventDefault(); drop.classList.remove('drag'); uploadFiles(e.dataTransfer.files); };
picker.onchange = () => uploadFiles(picker.files);

function authHeaders(extra) {
  const h = Object.assign({}, extra || {});
  if (activePin) h['X-Squeeze-Pin'] = activePin;
  return h;
}
function pinQuery() { return activePin ? ('?pin=' + encodeURIComponent(activePin)) : ''; }

async function submitPin() {
  const pin = document.getElementById('pinInput').value.trim();
  const res = await fetch('/auth', { method: 'POST', headers: { 'X-Squeeze-Pin': pin } });
  if (res.ok) {
    activePin = pin;
    sessionStorage.setItem('squeeze_pin', pin);
    document.getElementById('pinErr').textContent = '';
    refreshStatus();
  } else {
    document.getElementById('pinErr').textContent = 'Incorrect PIN';
  }
}

function cancelUpload() {
  uploadAborted = true;
  if (currentXhr) currentXhr.abort();
}

function sendOneXhr(file, idx, total) {
  return new Promise((resolve, reject) => {
    const xhr = new XMLHttpRequest();
    currentXhr = xhr;
    xhr.open('POST', '/upload' + pinQuery(), true);
    if (activePin) xhr.setRequestHeader('X-Squeeze-Pin', activePin);
    xhr.setRequestHeader('X-File-Name', encodeURIComponent(file.name));
    xhr.setRequestHeader('Content-Type', file.type || 'application/octet-stream');
    xhr.upload.onprogress = e => {
      if (e.lengthComputable) {
        const pct = Math.round((e.loaded / e.total) * 100);
        uploadBar.style.width = pct + '%';
        statusEl.textContent = 'Uploading ' + file.name + ' (' + (idx + 1) + '/' + total + ') • ' + pct + '%';
      }
    };
    xhr.onload = () => (xhr.status >= 200 && xhr.status < 300) ? resolve() : reject(new Error(xhr.responseText || ('HTTP ' + xhr.status)));
    xhr.onerror = () => reject(new Error('Network error'));
    xhr.onabort = () => reject(new Error('Cancelled'));
    xhr.send(file);
  });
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
      await sendOneXhr(files[i], i, files.length);
      sent++;
    } catch (err) {
      statusEl.textContent = files[i].name + ': ' + err.message;
      break;
    }
  }
  currentXhr = null;
  cancelUploadBtn.style.display = 'none';
  uploadBarWrap.style.display = 'none';
  if (!uploadAborted && sent === files.length) {
    statusEl.textContent = 'Sent ' + sent + ' file(s) to Squeeze queue.';
  }
  picker.value = '';
  refreshStatus();
}

async function triggerSqueeze() {
  const btn = document.getElementById('squeezeBtn');
  btn.disabled = true;
  const res = await fetch('/squeeze' + pinQuery(), { method: 'POST', headers: authHeaders() });
  if (!res.ok) statusEl.textContent = await res.text();
  refreshStatus();
}

function esc(s) { return String(s).replace(/&/g,'&amp;').replace(/</g,'&lt;').replace(/>/g,'&gt;'); }

async function refreshStatus() {
  try {
    const res = await fetch('/status' + pinQuery(), { headers: authHeaders() });
    if (res.status === 401) {
      document.getElementById('pinCard').style.display = 'block';
      document.getElementById('consoleMain').style.display = 'none';
      return;
    }
    const data = await res.json();
    document.getElementById('pinCard').style.display = 'none';
    document.getElementById('consoleMain').style.display = 'flex';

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

    const qEl = document.getElementById('queueList');
    qEl.innerHTML = qCount ? data.queue.map(q =>
      '<div class="row"><div style="min-width:0"><div class="name">' + esc(q.name) + '</div><div class="meta">' + esc(q.kind) + ' • ' + esc(q.size) + '</div></div></div>'
    ).join('') : '<p>Queue is empty.</p>';

    const outs = data.outputs || [];
    document.getElementById('oCount').textContent = outs.length;
    const zipBtn = document.getElementById('zipBtn');
    zipBtn.href = '/download-all.zip' + pinQuery();
    zipBtn.style.display = outs.length > 1 ? 'inline-flex' : 'none';

    const outEl = document.getElementById('outputs');
    outEl.innerHTML = outs.length ? outs.map(it =>
      '<div class="row"><div style="min-width:0;flex:1"><div class="name">' + esc(it.name) +
      (it.savedPct > 0 ? '<span class="pill">-' + it.savedPct + '%</span>' : '') +
      '</div><div class="meta">' + esc(it.size) + (it.note ? ' • ' + esc(it.note) : '') +
      '</div></div><a class="btn" href="/download/' + it.index + pinQuery() + '">Save</a></div>'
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
