package com.zwrt.mobile.net

import android.net.Network
import java.io.BufferedInputStream
import java.io.BufferedOutputStream
import java.io.ByteArrayOutputStream
import java.io.EOFException
import java.io.IOException
import java.net.HttpURLConnection
import java.net.InetSocketAddress
import java.net.Proxy
import java.net.Socket
import java.net.URL
import java.security.SecureRandom
import java.security.cert.X509Certificate
import java.util.concurrent.atomic.AtomicReference
import javax.net.ssl.HostnameVerifier
import javax.net.ssl.HttpsURLConnection
import javax.net.ssl.SSLContext
import javax.net.ssl.SSLSocket
import javax.net.ssl.SSLSocketFactory
import javax.net.ssl.TrustManager
import javax.net.ssl.X509TrustManager

data class HttpEndpoint(
    val scheme: String,
    val host: String,
    val port: Int,
    val baseUrl: String
) {
    val isHttps: Boolean get() = scheme.equals("https", ignoreCase = true)

    companion object {
        fun parse(rawUrl: String): HttpEndpoint? {
            val clean = rawUrl.trim().trimEnd('/')
            if (clean.isBlank()) return null
            return try {
                val u = URL(clean)
                val scheme = u.protocol.lowercase()
                val host = u.host.orEmpty()
                if (host.isBlank()) return null
                val port = if (u.port > 0) u.port else if (scheme == "https") 443 else 80
                HttpEndpoint(scheme, host, port, "$scheme://$host:$port")
            } catch (_: Exception) {
                null
            }
        }
    }
}

data class RawHttpResponse(
    val statusCode: Int,
    val body: ByteArray,
    val elapsedMs: Long,
    val reusedConnection: Boolean
) {
    fun bodyString(): String = body.toString(Charsets.UTF_8)
}

/**
 * Shared TOFU TLS context & physical-network-aware connection utilities.
 */
object ZwrtTlsFactory {
    val sslSocketFactory: SSLSocketFactory by lazy {
        val trustAll = arrayOf<TrustManager>(object : X509TrustManager {
            override fun checkClientTrusted(chain: Array<out X509Certificate>?, authType: String?) {}
            override fun checkServerTrusted(chain: Array<out X509Certificate>?, authType: String?) {}
            override fun getAcceptedIssuers(): Array<X509Certificate> = emptyArray()
        })
        val ctx = SSLContext.getInstance("TLS")
        ctx.init(null, trustAll, SecureRandom())
        ctx.socketFactory
    }

    val trustAllHostnameVerifier = HostnameVerifier { _, _ -> true }

    /**
     * Opens a streaming [HttpURLConnection] bound directly to [boundNetwork] when non-null
     * (used for speedtest bulk streaming & backup tar downloads on physical Wi-Fi, bypassing VPN).
     */
    fun openStreamingConnection(
        fullUrl: String,
        method: String,
        token: String,
        timeoutMs: Int,
        boundNetwork: Network? = null,
        transportHeader: String = "unknown"
    ): HttpURLConnection {
        val url = URL(fullUrl)
        val rawConn = if (boundNetwork != null && !fullUrl.startsWith("https://127.0.0.1:") && !fullUrl.startsWith("http://127.0.0.1:")) {
            try {
                boundNetwork.openConnection(url, Proxy.NO_PROXY)
            } catch (_: Throwable) {
                url.openConnection(Proxy.NO_PROXY)
            }
        } else {
            url.openConnection(Proxy.NO_PROXY)
        }
        val conn = (rawConn as HttpURLConnection).apply {
            requestMethod = method
            connectTimeout = timeoutMs
            readTimeout = timeoutMs
            setRequestProperty("Accept", "application/json")
            setRequestProperty("X-Client-Transport", transportHeader)
            setRequestProperty("Connection", "close")
            if (token.isNotBlank()) {
                setRequestProperty("Authorization", "Bearer $token")
            }
            if (method == "POST" || method == "PUT") {
                doOutput = true
                setRequestProperty("Content-Type", "application/json; charset=utf-8")
            }
        }
        if (conn is HttpsURLConnection) {
            conn.sslSocketFactory = sslSocketFactory
            conn.hostnameVerifier = trustAllHostnameVerifier
        }
        return conn
    }
}

/**
 * Lightweight, single-stream persistent HTTP/1.1 Keep-Alive client.
 *
 * Key properties:
 * 1. When [boundNetwork] is supplied (Physical Wi-Fi LAN), sockets are created via
 *    `boundNetwork.socketFactory.createSocket()`, guaranteeing 100% bypass of any active
 *    Android VPN (v2rayN/Clash tun0).
 * 2. Reuses ONE live TCP/TLS stream across repeated requests (`Connection: keep-alive`),
 *    eliminating repeated TCP + TLS handshakes on both LAN and Embedded ZeroTier!
 * 3. Supports clean [close] on `DORMANT` (app background) so zero half-open sockets survive
 *    into OEM tombstone freeze, and safe abort via [abortInFlight] for Happy Eyeballs races.
 */
class PersistentHttpChannel(
    val endpoint: HttpEndpoint,
    val boundNetwork: Network? = null,
    val boundNetworkHandle: Long = 0L
) {
    private val ioLock = Any()
    private var socket: Socket? = null
    private var input: BufferedInputStream? = null
    private var output: BufferedOutputStream? = null
    private var lastUsedMs: Long = 0L
    private val activeSocketRef = AtomicReference<Socket?>(null)

    @Volatile
    private var closed: Boolean = false

    fun isUsableFor(targetBaseUrl: String, expectedNetHandle: Long): Boolean {
        if (closed) return false
        if (endpoint.baseUrl != targetBaseUrl) return false
        if (boundNetwork != null && expectedNetHandle != 0L && boundNetworkHandle != expectedNetHandle) {
            return false
        }
        return true
    }

    fun isWarm(): Boolean = synchronized(ioLock) {
        val s = socket
        !closed && s != null && !s.isClosed && s.isConnected &&
            (System.currentTimeMillis() - lastUsedMs) < 48_000L
    }

    /**
     * Immediately interrupts any in-flight blocking connect/read (for Happy Eyeballs cancellation)
     * and closes the underlying socket.
     */
    fun abortAndClose() {
        closed = true
        runCatching { activeSocketRef.getAndSet(null)?.close() }
        closeIdle()
    }

    fun closeIdle() {
        synchronized(ioLock) {
            closeSocketLocked()
        }
    }

    private fun closeSocketLocked() {
        val s = socket
        socket = null
        input = null
        output = null
        activeSocketRef.compareAndSet(s, null)
        runCatching { s?.close() }
    }

    private fun openFreshSocketLocked(connectTimeoutMs: Int, readTimeoutMs: Int): Socket {
        closeSocketLocked()
        val raw = if (boundNetwork != null) {
            boundNetwork.socketFactory.createSocket()
        } else {
            Socket(Proxy.NO_PROXY)
        }
        activeSocketRef.set(raw)
        try {
            raw.tcpNoDelay = true
            raw.soTimeout = readTimeoutMs
            raw.connect(InetSocketAddress(endpoint.host, endpoint.port), connectTimeoutMs)
            val finalSock: Socket = if (endpoint.isHttps) {
                val ssl = ZwrtTlsFactory.sslSocketFactory.createSocket(
                    raw,
                    endpoint.host,
                    endpoint.port,
                    true
                ) as SSLSocket
                activeSocketRef.set(ssl)
                ssl.soTimeout = connectTimeoutMs.coerceAtLeast(readTimeoutMs)
                ssl.startHandshake()
                ssl.soTimeout = readTimeoutMs
                ssl
            } else {
                raw
            }
            socket = finalSock
            input = BufferedInputStream(finalSock.getInputStream(), 16 * 1024)
            output = BufferedOutputStream(finalSock.getOutputStream(), 8 * 1024)
            lastUsedMs = System.currentTimeMillis()
            return finalSock
        } catch (e: Exception) {
            activeSocketRef.set(null)
            runCatching { raw.close() }
            throw e
        }
    }

    fun execute(
        method: String,
        path: String,
        token: String,
        bodyBytes: ByteArray?,
        connectTimeoutMs: Int,
        readTimeoutMs: Int,
        transportHeader: String,
        keepAlive: Boolean = true
    ): RawHttpResponse {
        if (closed) throw IOException("channel closed")
        synchronized(ioLock) {
            if (closed) throw IOException("channel closed")
            val t0 = System.currentTimeMillis()

            // Discard idle sockets older than 48s (server keep-alive timeout is 55s)
            val cur = socket
            var reused = cur != null && !cur.isClosed && cur.isConnected &&
                (t0 - lastUsedMs) < 48_000L

            if (!reused) {
                openFreshSocketLocked(connectTimeoutMs, readTimeoutMs)
            } else {
                runCatching { cur?.soTimeout = readTimeoutMs }
            }

            try {
                return sendAndReadLocked(
                    method = method,
                    path = path,
                    token = token,
                    bodyBytes = bodyBytes,
                    transportHeader = transportHeader,
                    keepAlive = keepAlive,
                    t0 = t0,
                    reused = reused
                )
            } catch (e: Exception) {
                closeSocketLocked()
                // Classic HTTP/1.1 Keep-Alive stale-socket race: if we reused an existing idle
                // connection and it broke cleanly on first write/read, transparently reconnect once!
                if (reused && !closed) {
                    val tRetry = System.currentTimeMillis()
                    openFreshSocketLocked(connectTimeoutMs, readTimeoutMs)
                    return sendAndReadLocked(
                        method = method,
                        path = path,
                        token = token,
                        bodyBytes = bodyBytes,
                        transportHeader = transportHeader,
                        keepAlive = keepAlive,
                        t0 = tRetry,
                        reused = false
                    )
                }
                throw e
            }
        }
    }

    private fun sendAndReadLocked(
        method: String,
        path: String,
        token: String,
        bodyBytes: ByteArray?,
        transportHeader: String,
        keepAlive: Boolean,
        t0: Long,
        reused: Boolean
    ): RawHttpResponse {
        val out = output ?: throw IOException("output stream closed")
        val ins = input ?: throw IOException("input stream closed")

        val safePath = if (path.startsWith("/")) path else "/$path"
        val sb = StringBuilder(256)
        sb.append(method).append(' ').append(safePath).append(" HTTP/1.1\r\n")
        sb.append("Host: ").append(endpoint.host).append(':').append(endpoint.port).append("\r\n")
        sb.append("Accept: application/json\r\n")
        sb.append("X-Client-Transport: ").append(transportHeader).append("\r\n")
        sb.append("Connection: ").append(if (keepAlive) "keep-alive" else "close").append("\r\n")
        if (token.isNotBlank()) {
            sb.append("Authorization: Bearer ").append(token).append("\r\n")
        }
        if (bodyBytes != null) {
            sb.append("Content-Type: application/json; charset=utf-8\r\n")
            sb.append("Content-Length: ").append(bodyBytes.size).append("\r\n")
        } else if (method == "POST" || method == "PUT") {
            sb.append("Content-Length: 0\r\n")
        }
        sb.append("\r\n")

        out.write(sb.toString().toByteArray(Charsets.UTF_8))
        if (bodyBytes != null && bodyBytes.isNotEmpty()) {
            out.write(bodyBytes)
        }
        out.flush()

        val statusLine = readLineCrlf(ins) ?: throw EOFException("server closed before status line")
        val statusCode = parseStatusCode(statusLine)

        var contentLength = -1
        var isChunked = false
        var serverCloses = !keepAlive

        while (true) {
            val line = readLineCrlf(ins) ?: throw EOFException("unexpected EOF in headers")
            if (line.isEmpty()) break
            val colon = line.indexOf(':')
            if (colon > 0) {
                val k = line.substring(0, colon).trim().lowercase()
                val v = line.substring(colon + 1).trim()
                when (k) {
                    "content-length" -> contentLength = v.toIntOrNull() ?: -1
                    "transfer-encoding" -> if (v.lowercase().contains("chunked")) isChunked = true
                    "connection" -> if (v.lowercase().contains("close")) serverCloses = true
                }
            }
        }

        val body: ByteArray = when {
            statusCode == 204 || statusCode == 304 || method == "HEAD" -> ByteArray(0)
            isChunked -> readChunkedBody(ins)
            contentLength >= 0 -> readExactBytes(ins, contentLength)
            else -> {
                serverCloses = true
                readUntilEof(ins)
            }
        }

        lastUsedMs = System.currentTimeMillis()
        if (serverCloses) {
            closeSocketLocked()
        }

        return RawHttpResponse(
            statusCode = statusCode,
            body = body,
            elapsedMs = (lastUsedMs - t0).coerceAtLeast(1L),
            reusedConnection = reused
        )
    }

    private fun parseStatusCode(statusLine: String): Int {
        val parts = statusLine.split(' ')
        if (parts.size < 2) throw IOException("invalid HTTP status line: $statusLine")
        return parts[1].trim().toIntOrNull()
            ?: throw IOException("invalid HTTP status code: $statusLine")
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

    private fun readExactBytes(ins: BufferedInputStream, len: Int): ByteArray {
        if (len == 0) return ByteArray(0)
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
                // Consume trailing headers/CRLF
                while (true) {
                    val tr = readLineCrlf(ins) ?: break
                    if (tr.isEmpty()) break
                }
                break
            }
            val chunk = readExactBytes(ins, chunkLen)
            out.write(chunk)
            readLineCrlf(ins) // trailing CRLF
        }
        return out.toByteArray()
    }

    private fun readUntilEof(ins: BufferedInputStream): ByteArray {
        val out = ByteArrayOutputStream()
        val buf = ByteArray(8192)
        while (true) {
            val n = ins.read(buf)
            if (n <= 0) break
            out.write(buf, 0, n)
        }
        return out.toByteArray()
    }
}
