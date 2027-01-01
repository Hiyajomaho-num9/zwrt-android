package com.zwrt.mobile.net

import android.net.Network
import com.zerotier.sockets.ZeroTierNative
import com.zerotier.sockets.ZeroTierStreamBridge
import com.zerotier.sockets.ZeroTierUdpBeacon
import com.zwrt.mobile.model.ActiveChannel
import com.zwrt.mobile.model.RouterProfile
import java.io.BufferedInputStream
import java.io.BufferedOutputStream
import java.io.ByteArrayOutputStream
import java.io.EOFException
import java.io.IOException
import java.net.InetAddress
import java.net.InetSocketAddress
import java.net.ServerSocket
import java.net.Socket
import java.util.concurrent.ConcurrentHashMap
import java.util.concurrent.Executors
import java.util.concurrent.Semaphore
import java.util.concurrent.TimeUnit
import java.util.concurrent.atomic.AtomicBoolean
import javax.net.ssl.SSLSocket

/**
 * Localhost HTTP/TCP bridge for the in-app LuCI & standalone plugin WebView.
 *
 * Key stability guarantees:
 * 1. Dedicated LuCI slot (`127.0.0.1:48080`) with dynamic upstream `(routerPort, proto)` updated
 *    from `/v1/luci/sso` (supports custom uhttpd HTTP & HTTPS ports without invalidating cache).
 * 2. Collision-free standalone service slots (`48100..62999`) using `UpstreamProto.AUTO`
 *    (`/v1/webproxy/auto/<port>`), eliminating `ERR_SSL_PROTOCOL_ERROR` on HTTP/HTTPS services.
 * 3. Clean **one-request-per-connection (`Connection: close`)** upstream & loopback framing on
 *    proxied channels, guarded by a timed `Semaphore(8)` (`tryAcquire(8, SECONDS)`):
 *    - Zero Keep-Alive stream desync / cross-request body contamination
 *    - Zero `CLOSE-WAIT` socket pileup on `127.0.0.1:48080`
 *    - Zero 3-slot queue starvation when WebView concurrently fetches LuCI JS/CSS/menu/ubus.
 */
object LuciLocalBridge {

    private const val KEY_LUCI = "luci"
    private const val LUCI_LOCAL_PORT = 48080
    private const val SVC_PORT_BASE = 48100
    private const val SVC_PORT_RANGE = 14000
    private const val MAX_CONCURRENT_PROXY_REQS = 8

    private enum class UpstreamProto(val seg: String) {
        HTTP("http"),
        HTTPS("https"),
        AUTO("auto")
    }

    private data class BridgeTarget(
        val routerPort: Int,
        val proto: UpstreamProto
    )

    private class PortBridge(
        val slotKey: String,
        val server: ServerSocket,
        val running: AtomicBoolean,
        @Volatile var target: BridgeTarget
    )

    private data class ParsedHttpRequest(
        val method: String,
        val target: String,
        val version: String,
        val headers: List<Pair<String, String>>,
        val body: ByteArray,
        val rawHeadBytes: ByteArray
    ) {
        fun firstHeader(name: String): String =
            headers.firstOrNull { it.first.equals(name, ignoreCase = true) }?.second.orEmpty()

        fun joinedHeader(name: String, sep: String = "; "): String =
            headers.filter { it.first.equals(name, ignoreCase = true) }
                .joinToString(sep) { it.second }

        val isWebSocketUpgrade: Boolean
            get() = firstHeader("upgrade").contains("websocket", ignoreCase = true)

        val isIdempotent: Boolean
            get() = method == "GET" || method == "HEAD" || method == "OPTIONS"
    }

    private data class ProxyHttpResponse(
        val statusCode: Int,
        val statusText: String,
        val headers: List<Pair<String, String>>,
        val body: ByteArray
    )

    private val bridgeLock = Any()
    private val proxySemaphore = Semaphore(MAX_CONCURRENT_PROXY_REQS)
    private val rawZtSemaphore = Semaphore(4)

    private val bridges = ConcurrentHashMap<String, PortBridge>()
    private val localPorts = ConcurrentHashMap.newKeySet<Int>()
    private val executor = Executors.newCachedThreadPool()

    @Volatile
    private var activeProfile: RouterProfile? = null

    fun isLocalBridgePort(port: Int): Boolean = port > 0 && localPorts.contains(port)

    fun ensureLuciPort(profile: RouterProfile, luciPort: Int, luciHttps: Boolean): Int {
        activeProfile = profile
        val proto = if (luciHttps) UpstreamProto.HTTPS else UpstreamProto.HTTP
        val safeTarget = BridgeTarget(luciPort.coerceIn(1, 65535), proto)
        return ensureSlot(KEY_LUCI, safeTarget, preferredPort = LUCI_LOCAL_PORT)
    }

    fun ensureAutoServicePort(profile: RouterProfile, routerPort: Int): Int {
        activeProfile = profile
        val safePort = routerPort.coerceIn(1, 65535)
        val key = "svc:$safePort:auto"
        val preferred = SVC_PORT_BASE + (safePort % SVC_PORT_RANGE)
        return ensureSlot(key, BridgeTarget(safePort, UpstreamProto.AUTO), preferredPort = preferred)
    }

    @Suppress("UNUSED_PARAMETER")
    fun ensureServicePort(profile: RouterProfile, routerPort: Int, isHttps: Boolean = false): Int =
        ensureAutoServicePort(profile, routerPort)

    fun ensurePort(profile: RouterProfile, routerPort: Int): Int =
        ensureAutoServicePort(profile, routerPort)

    private fun ensureSlot(slotKey: String, target: BridgeTarget, preferredPort: Int): Int {
        synchronized(bridgeLock) {
            val existing = bridges[slotKey]
            if (existing != null && existing.running.get() && !existing.server.isClosed) {
                existing.target = target
                return existing.server.localPort
            }

            val srv = bindLocalLoopbackServer(preferredPort, reserveLuciPort = (slotKey != KEY_LUCI))
            val boundLocalPort = srv.localPort
            localPorts.add(boundLocalPort)
            val runningFlag = AtomicBoolean(true)
            val entry = PortBridge(slotKey, srv, runningFlag, target)
            bridges.put(slotKey, entry)?.let { old ->
                old.running.set(false)
                localPorts.remove(old.server.localPort)
                runCatching { old.server.close() }
            }

            executor.execute {
                while (runningFlag.get() && !srv.isClosed) {
                    val clientSock = try {
                        srv.accept()
                    } catch (_: Exception) {
                        break
                    }
                    executor.execute {
                        handleConnection(clientSock, entry)
                    }
                }
                localPorts.remove(boundLocalPort)
            }
            return boundLocalPort
        }
    }

    private fun bindLocalLoopbackServer(preferredPort: Int, reserveLuciPort: Boolean): ServerSocket {
        val loopAddr = InetAddress.getByAddress(byteArrayOf(127, 0, 0, 1))
        for (offset in 0 until 24) {
            val candidate = preferredPort + offset
            if (candidate !in 1025..65500) break
            if (reserveLuciPort && candidate == LUCI_LOCAL_PORT) continue
            if (localPorts.contains(candidate)) continue
            val srv = ServerSocket()
            srv.reuseAddress = true
            try {
                srv.bind(InetSocketAddress(loopAddr, candidate), 64)
                return srv
            } catch (_: Exception) {
                runCatching { srv.close() }
            }
        }
        val fallback = ServerSocket()
        fallback.reuseAddress = true
        fallback.bind(InetSocketAddress(loopAddr, 0), 64)
        return fallback
    }

    // Kept as a no-op hook for lifecycle callers since per-request Connection:close holds zero idle sockets
    fun closeIdleProxyChannels() {
        // One-request-per-connection architecture leaves no idle upstream sockets to drain.
    }

    fun stopAll() {
        synchronized(bridgeLock) {
            val snapshot = bridges.values.toList()
            bridges.clear()
            localPorts.clear()
            snapshot.forEach { b ->
                b.running.set(false)
                runCatching { b.server.close() }
            }
        }
    }

    private fun handleConnection(localSock: Socket, bridge: PortBridge) {
        val target = bridge.target
        val prof = activeProfile ?: RouterSessionEngine.currentProfile()
        val tr = RouterSessionEngine.currentActiveTransport()

        // 1. Home Wi-Fi LAN
        if (tr?.channel == ActiveChannel.LAN) {
            val wifiNet = tr.wifiNetwork ?: PhysicalNetworkMonitor.snapshot.value.wifiNetwork
            if (target.proto == UpstreamProto.HTTP) {
                val lanHost = resolveLanHost(prof, tr)
                if (lanHost.isNotBlank()) {
                    pumpOverLan(localSock, lanHost, target.routerPort, wifiNet)
                    return
                }
            } else if (prof.token.isNotBlank()) {
                val lanAgentEp = HttpEndpoint.parse(tr.baseUrl)
                    ?: resolveLanHost(prof, tr).takeIf { it.isNotBlank() }?.let { HttpEndpoint.parse("http://$it:9088") }
                if (lanAgentEp != null) {
                    serveSingleRequestViaWebProxy(localSock, target, lanAgentEp, wifiNet, prof.token, "")
                    return
                }
            }
        }

        // 2. Embedded ZeroTier or Remote WAN
        val useRemote = tr?.channel == ActiveChannel.REMOTE
        val useZt = tr?.channel == ActiveChannel.ZEROTIER ||
            (tr == null && !PhysicalNetworkMonitor.snapshot.value.hasWifi && prof.ztEnabled)

        if ((useZt || useRemote) && prof.token.isNotBlank()) {
            val agentEp = resolveProxyAgentEndpoint(prof, tr, useRemote)
            if (agentEp != null) {
                serveSingleRequestViaWebProxy(localSock, target, agentEp, null, prof.token, prof.ztRouterIp)
                return
            }
        }

        if (useZt && prof.ztRouterIp.isNotBlank()) {
            pumpOverZeroTier(localSock, prof.ztRouterIp, target.routerPort, null)
            return
        }

        val lanHost = resolveLanHost(prof, tr)
        val wifiNet = tr?.wifiNetwork ?: PhysicalNetworkMonitor.snapshot.value.wifiNetwork
        if (lanHost.isNotBlank()) {
            pumpOverLan(localSock, lanHost, target.routerPort, wifiNet)
        } else if (prof.ztEnabled && prof.ztRouterIp.isNotBlank()) {
            pumpOverZeroTier(localSock, prof.ztRouterIp, target.routerPort, null)
        } else {
            runCatching { localSock.close() }
        }
    }

    private fun resolveProxyAgentEndpoint(
        prof: RouterProfile,
        tr: ActiveTransport?,
        useRemote: Boolean
    ): HttpEndpoint? {
        if (useRemote) {
            tr?.baseUrl?.let { HttpEndpoint.parse(it) }?.let { return it }
            return HttpEndpoint.parse(prof.remoteUrl)
        }
        if (tr?.channel == ActiveChannel.ZEROTIER) {
            HttpEndpoint.parse(tr.baseUrl)?.let { return it }
        }
        AppZeroTierEngine.getReadyBridgeBaseUrl()?.let { HttpEndpoint.parse(it) }?.let { return it }
        if (prof.remoteUrl.isNotBlank()) {
            HttpEndpoint.parse(prof.remoteUrl)?.let { return it }
        }
        return null
    }

    private fun resolveLanHost(prof: RouterProfile, tr: ActiveTransport?): String {
        if (tr != null && tr.channel == ActiveChannel.LAN) {
            HttpEndpoint.parse(tr.baseUrl)?.host?.takeIf { it.isNotBlank() }?.let { return it }
        }
        RouterSessionEngine.snapshot.value.overview.lanIp.takeIf { it.isNotBlank() }?.let { return it }
        HttpEndpoint.parse(prof.lanUrl)?.host?.takeIf { it.isNotBlank() }?.let { return it }
        return PhysicalNetworkMonitor.snapshot.value.wifiGatewayIp
    }

    /**
     * Handles ONE HTTP request cleanly per local & upstream connection (`Connection: close` on both legs).
     * Eliminates Keep-Alive stream desync, body cross-talk, 3-slot queue deadlocks, and `CLOSE-WAIT` leaks.
     */
    private fun serveSingleRequestViaWebProxy(
        localSock: Socket,
        target: BridgeTarget,
        agentEp: HttpEndpoint,
        wifiNet: Network?,
        token: String,
        ztRouterIp: String
    ) {
        var permitAcquired = false
        try {
            localSock.tcpNoDelay = true
            localSock.soTimeout = 30_000
            val bi = BufferedInputStream(localSock.getInputStream(), 16 * 1024)
            val bo = BufferedOutputStream(localSock.getOutputStream(), 32 * 1024)

            val req = readClientHttpRequest(bi) ?: return

            if (req.isWebSocketUpgrade && target.proto == UpstreamProto.HTTP && ztRouterIp.isNotBlank()) {
                pumpOverZeroTier(localSock, ztRouterIp, target.routerPort, req.rawHeadBytes)
                return
            }

            // Timed concurrency permit (never hangs indefinitely even if another request stalls)
            permitAcquired = runCatching { proxySemaphore.tryAcquire(8, TimeUnit.SECONDS) }.getOrDefault(false)

            val resp = try {
                executeProxyWithRetry(agentEp, wifiNet, target, req, token)
            } catch (e: Exception) {
                val errBody = "Proxy error: ${e.message ?: e.javaClass.simpleName}".toByteArray(Charsets.UTF_8)
                ProxyHttpResponse(
                    502,
                    "Bad Gateway",
                    listOf("Content-Type" to "text/plain; charset=utf-8"),
                    errBody
                )
            }

            writeLocalHttpResponse(bo, resp, closeConn = true)
        } catch (_: Exception) {
        } finally {
            if (permitAcquired) proxySemaphore.release()
            runCatching { localSock.close() }
        }
    }

    private fun executeProxyWithRetry(
        endpoint: HttpEndpoint,
        wifiNet: Network?,
        target: BridgeTarget,
        req: ParsedHttpRequest,
        token: String
    ): ProxyHttpResponse {
        val maxAttempts = if (req.isIdempotent) 2 else 1
        var lastErr: Exception? = null
        for (attempt in 1..maxAttempts) {
            try {
                return executeSingleUpstreamRequest(endpoint, wifiNet, target, req, token)
            } catch (e: Exception) {
                lastErr = e
                if (attempt >= maxAttempts) throw e
            }
        }
        throw (lastErr ?: IOException("upstream request failed"))
    }

    private fun executeSingleUpstreamRequest(
        endpoint: HttpEndpoint,
        wifiNet: Network?,
        target: BridgeTarget,
        req: ParsedHttpRequest,
        token: String
    ): ProxyHttpResponse {
        var activeSock: Socket? = null
        try {
            val isLoopback = endpoint.host == "127.0.0.1" || endpoint.host == "localhost"
            val raw = if (!isLoopback && wifiNet != null) {
                runCatching { wifiNet.socketFactory.createSocket() }.getOrElse { Socket() }
            } else {
                Socket()
            }
            raw.tcpNoDelay = true
            raw.soTimeout = 45_000
            raw.connect(InetSocketAddress(endpoint.host, endpoint.port), 12_000)

            val sock: Socket = if (endpoint.isHttps) {
                val ssl = ZwrtTlsFactory.sslSocketFactory.createSocket(
                    raw, endpoint.host, endpoint.port, true
                ) as SSLSocket
                ssl.soTimeout = 45_000
                ssl.startHandshake()
                ssl
            } else {
                raw
            }
            activeSock = sock

            val bi = BufferedInputStream(sock.getInputStream(), 32 * 1024)
            val bo = BufferedOutputStream(sock.getOutputStream(), 16 * 1024)

            val cleanTarget = normalizeRequestTarget(req.target)
            val proxyPath = "/v1/webproxy/${target.proto.seg}/${target.routerPort}$cleanTarget"

            val sb = StringBuilder(512)
            sb.append(req.method).append(' ').append(proxyPath).append(" HTTP/1.1\r\n")
            sb.append("Host: ").append(endpoint.host).append(':').append(endpoint.port).append("\r\n")
            sb.append("Authorization: Bearer ").append(token).append("\r\n")
            sb.append("Connection: close\r\n")
            val clientAe = req.firstHeader("accept-encoding").lowercase()
            if (clientAe.contains("gzip")) {
                sb.append("Accept-Encoding: gzip\r\n")
            } else {
                sb.append("Accept-Encoding: identity\r\n")
            }

            val cookieVal = req.joinedHeader("cookie", "; ")
            if (cookieVal.isNotEmpty()) {
                sb.append("Cookie: ").append(cookieVal).append("\r\n")
            }
            val forwardKeys = arrayOf(
                "content-type", "accept", "accept-language",
                "x-requested-with", "if-none-match", "if-modified-since",
                "origin", "referer", "range", "user-agent"
            )
            for (k in forwardKeys) {
                val v = req.firstHeader(k)
                if (v.isNotEmpty()) {
                    sb.append(k).append(": ").append(v).append("\r\n")
                }
            }
            val upstreamAuth = req.firstHeader("authorization")
            if (upstreamAuth.isNotEmpty()) {
                sb.append("X-Upstream-Authorization: ").append(upstreamAuth).append("\r\n")
            }
            if (req.body.isNotEmpty() || req.method == "POST" || req.method == "PUT" || req.method == "PATCH") {
                sb.append("Content-Length: ").append(req.body.size).append("\r\n")
            }
            sb.append("\r\n")

            bo.write(sb.toString().toByteArray(Charsets.UTF_8))
            if (req.body.isNotEmpty()) {
                bo.write(req.body)
            }
            bo.flush()

            val statusLine = readLineCrlf(bi)
                ?: throw EOFException("agentd closed before status line")
            val sp1 = statusLine.indexOf(' ')
            if (sp1 <= 0) throw IOException("bad status line: $statusLine")
            val afterVer = statusLine.substring(sp1 + 1).trimStart()
            val sp2 = afterVer.indexOf(' ')
            val statusCode = (if (sp2 > 0) afterVer.substring(0, sp2) else afterVer)
                .toIntOrNull() ?: throw IOException("bad status code: $statusLine")
            val statusText = if (sp2 > 0) afterVer.substring(sp2 + 1).trim() else "OK"

            val respHeaders = ArrayList<Pair<String, String>>(16)
            var contentLength = -1
            var isChunked = false

            while (true) {
                val line = readLineCrlf(bi) ?: throw EOFException("agentd EOF in headers")
                if (line.isEmpty()) break
                val colon = line.indexOf(':')
                if (colon > 0) {
                    val k = line.substring(0, colon).trim()
                    val v = line.substring(colon + 1).trim()
                    when (k.lowercase()) {
                        "content-length" -> contentLength = v.toIntOrNull() ?: -1
                        "transfer-encoding" -> {
                            if (v.lowercase().contains("chunked")) isChunked = true
                        }
                        "connection", "keep-alive" -> { /* always Connection: close */ }
                        else -> respHeaders.add(k to v)
                    }
                }
            }

            val body: ByteArray = when {
                req.method == "HEAD" || statusCode == 204 || statusCode == 304 -> ByteArray(0)
                isChunked -> readChunkedBody(bi)
                contentLength >= 0 -> readExactBytes(bi, contentLength)
                else -> readUntilEof(bi)
            }

            return ProxyHttpResponse(statusCode, statusText, respHeaders, body)
        } finally {
            runCatching { activeSock?.close() }
        }
    }

    private fun readClientHttpRequest(bi: BufferedInputStream): ParsedHttpRequest? {
        val rawHead = ByteArrayOutputStream(512)
        val reqLine = readLineCrlfRecording(bi, rawHead) ?: return null
        if (reqLine.isBlank()) return null

        val parts = reqLine.split(' ')
        if (parts.size < 2) return null
        val method = parts[0].trim().uppercase()
        val target = parts[1].trim()
        val version = if (parts.size >= 3) parts[2].trim() else "HTTP/1.1"

        val headers = ArrayList<Pair<String, String>>(16)
        var contentLength = 0
        var isChunked = false

        while (true) {
            val line = readLineCrlfRecording(bi, rawHead) ?: return null
            if (line.isEmpty()) break
            val colon = line.indexOf(':')
            if (colon > 0) {
                val k = line.substring(0, colon).trim()
                val v = line.substring(colon + 1).trim()
                headers.add(k to v)
                when (k.lowercase()) {
                    "content-length" -> contentLength = v.toIntOrNull() ?: 0
                    "transfer-encoding" -> if (v.lowercase().contains("chunked")) isChunked = true
                }
            }
        }

        val body: ByteArray = when {
            isChunked -> readChunkedBody(bi)
            contentLength > 0 -> readExactBytes(bi, contentLength)
            else -> ByteArray(0)
        }

        return ParsedHttpRequest(method, target, version, headers, body, rawHead.toByteArray())
    }

    private fun writeLocalHttpResponse(
        bo: BufferedOutputStream,
        resp: ProxyHttpResponse,
        closeConn: Boolean
    ) {
        val sb = StringBuilder(512)
        sb.append("HTTP/1.1 ").append(resp.statusCode).append(' ')
            .append(resp.statusText.ifBlank { "OK" }).append("\r\n")
        for ((k, v) in resp.headers) {
            val kl = k.lowercase()
            if (kl == "connection" || kl == "keep-alive" || kl == "content-length" || kl == "transfer-encoding") {
                continue
            }
            sb.append(k).append(": ").append(v).append("\r\n")
        }
        sb.append("Content-Length: ").append(resp.body.size).append("\r\n")
        sb.append("Connection: ").append(if (closeConn) "close" else "keep-alive").append("\r\n")
        sb.append("\r\n")
        bo.write(sb.toString().toByteArray(Charsets.UTF_8))
        if (resp.body.isNotEmpty()) {
            bo.write(resp.body)
        }
        bo.flush()
    }

    private fun normalizeRequestTarget(raw: String): String {
        val trimmed = raw.trim()
        if (trimmed.startsWith("/")) return trimmed
        val lower = trimmed.lowercase()
        if (lower.startsWith("http://") || lower.startsWith("https://")) {
            val idx = trimmed.indexOf('/', startIndex = if (lower.startsWith("https://")) 8 else 7)
            return if (idx >= 0) trimmed.substring(idx) else "/"
        }
        return "/$trimmed"
    }

    private fun readLineCrlf(ins: BufferedInputStream): String? {
        val buf = ByteArrayOutputStream(128)
        var prev = -1
        while (true) {
            val b = ins.read()
            if (b == -1) {
                return if (buf.size() == 0) null else buf.toString(Charsets.UTF_8.name())
            }
            if (b == '\n'.code) {
                val bytes = buf.toByteArray()
                val len = if (prev == '\r'.code && bytes.isNotEmpty()) bytes.size - 1 else bytes.size
                return String(bytes, 0, len, Charsets.UTF_8)
            }
            buf.write(b)
            prev = b
            if (buf.size() > 32 * 1024) throw IOException("HTTP header line too long")
        }
    }

    private fun readLineCrlfRecording(ins: BufferedInputStream, record: ByteArrayOutputStream): String? {
        val buf = ByteArrayOutputStream(128)
        var prev = -1
        while (true) {
            val b = ins.read()
            if (b == -1) {
                return if (buf.size() == 0) null else buf.toString(Charsets.UTF_8.name())
            }
            record.write(b)
            if (b == '\n'.code) {
                val bytes = buf.toByteArray()
                val len = if (prev == '\r'.code && bytes.isNotEmpty()) bytes.size - 1 else bytes.size
                return String(bytes, 0, len, Charsets.UTF_8)
            }
            buf.write(b)
            prev = b
            if (buf.size() > 32 * 1024) throw IOException("HTTP header line too long")
        }
    }

    private fun readExactBytes(ins: BufferedInputStream, len: Int): ByteArray {
        if (len <= 0) return ByteArray(0)
        val out = ByteArray(len)
        var off = 0
        while (off < len) {
            val n = ins.read(out, off, len - off)
            if (n <= 0) throw EOFException("truncated HTTP body ($off/$len)")
            off += n
        }
        return out
    }

    private fun readChunkedBody(ins: BufferedInputStream): ByteArray {
        val out = ByteArrayOutputStream()
        while (true) {
            val sizeLine = readLineCrlf(ins) ?: throw EOFException("truncated chunk size")
            val hex = sizeLine.substringBefore(';').trim()
            val chunkLen = hex.toIntOrNull(16) ?: throw IOException("invalid chunk len: $sizeLine")
            if (chunkLen == 0) {
                while (true) {
                    val tr = readLineCrlf(ins) ?: break
                    if (tr.isEmpty()) break
                }
                break
            }
            out.write(readExactBytes(ins, chunkLen))
            readLineCrlf(ins)
        }
        return out.toByteArray()
    }

    private fun readUntilEof(ins: BufferedInputStream): ByteArray {
        val out = ByteArrayOutputStream()
        val buf = ByteArray(16 * 1024)
        while (true) {
            val n = ins.read(buf)
            if (n <= 0) break
            out.write(buf, 0, n)
        }
        return out.toByteArray()
    }

    private fun pumpOverLan(localSock: Socket, host: String, port: Int, wifiNet: Network?) {
        var remote: Socket? = null
        var upFuture: java.util.concurrent.Future<*>? = null
        try {
            localSock.tcpNoDelay = true
            remote = wifiNet?.socketFactory?.createSocket() ?: Socket()
            remote.tcpNoDelay = true
            remote.soTimeout = 45_000
            remote.connect(InetSocketAddress(host, port), 5000)

            val rSock = remote
            upFuture = executor.submit {
                copyStreamQuietly(localSock.getInputStream(), rSock.getOutputStream())
                runCatching { rSock.shutdownOutput() }
            }
            copyStreamQuietly(rSock.getInputStream(), localSock.getOutputStream())
            runCatching { localSock.shutdownOutput() }
        } catch (_: Exception) {
        } finally {
            runCatching { remote?.close() }
            runCatching { localSock.close() }
            runCatching { upFuture?.cancel(true) }
        }
    }

    private fun pumpOverZeroTier(localSock: Socket, ztIp: String, port: Int, prefixBytes: ByteArray?) {
        var acquired = false
        var zfd = -1
        try {
            rawZtSemaphore.acquire()
            acquired = true
            val fd1 = openZtTcp(ztIp, port, 9000)
            if (fd1 >= 0) {
                zfd = fd1
            } else {
                runCatching { ZeroTierUdpBeacon.warmPeer(ztIp, 9089, 300L) }
                zfd = openZtTcp(ztIp, port, 12000)
            }
            if (zfd < 0) {
                runCatching { localSock.close() }
                return
            }
            if (prefixBytes != null && prefixBytes.isNotEmpty()) {
                var off = 0
                while (off < prefixBytes.size) {
                    val w = ZeroTierNative.zts_bsd_write_offset(zfd, prefixBytes, off, prefixBytes.size - off)
                    if (w <= 0) {
                        runCatching { localSock.close() }
                        runCatching { ZeroTierNative.zts_bsd_close(zfd) }
                        return
                    }
                    off += w
                }
            }
            val owned = zfd
            zfd = -1
            ZeroTierStreamBridge.pumpBidirectional(owned, localSock, executor)
        } catch (_: Exception) {
            runCatching { localSock.close() }
            if (zfd >= 0) runCatching { ZeroTierNative.zts_bsd_close(zfd) }
        } finally {
            if (acquired) rawZtSemaphore.release()
        }
    }

    private fun openZtTcp(targetIp: String, port: Int, timeoutMs: Int): Int {
        val fd = ZeroTierNative.zts_bsd_socket(
            ZeroTierNative.ZTS_AF_INET,
            ZeroTierNative.ZTS_SOCK_STREAM,
            0
        )
        if (fd < 0) return -1
        ZeroTierNative.zts_set_no_delay(fd, 1)
        val err = ZeroTierNative.zts_connect(fd, targetIp, port, timeoutMs)
        if (err < 0) {
            runCatching { ZeroTierNative.zts_bsd_close(fd) }
            return -1
        }
        return fd
    }

    private fun copyStreamQuietly(input: java.io.InputStream, output: java.io.OutputStream) {
        val buf = ByteArray(16384)
        try {
            while (true) {
                val n = input.read(buf)
                if (n <= 0) break
                output.write(buf, 0, n)
                output.flush()
            }
        } catch (_: Exception) {
        }
    }
}
