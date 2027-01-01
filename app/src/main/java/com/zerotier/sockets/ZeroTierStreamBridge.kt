package com.zerotier.sockets

import java.net.Socket
import java.net.SocketTimeoutException
import java.util.concurrent.ExecutorService
import java.util.concurrent.LinkedBlockingQueue
import java.util.concurrent.atomic.AtomicBoolean

data class BridgeTransferStats(
    val txBytes: Long,
    val rxBytes: Long,
    val reason: String
)

/**
 * Single-thread-owner bidirectional stream pump between a local loopback [Socket] and a
 * libzt [zfd] TCP socket.
 *
 * Why single-thread ownership on [zfd]:
 * libzt builds lwIP with LWIP_NETCONN_FULLDUPLEX=0 and LWIP_NETCONN_SEM_PER_THREAD=0.
 * Calling lwip_read(zfd) and lwip_write(zfd) concurrently from two threads on the same
 * socket is explicitly unsupported by lwIP and causes deadlocks / timeouts.
 *
 * Here, the helper thread ONLY reads from the Java loopback InputStream into [upQueue]
 * and never touches [zfd]. The calling thread owns [zfd] exclusively in non-blocking mode,
 * multiplexing writes, reads, select(), shutdown(), and close() without any thread race.
 */
object ZeroTierStreamBridge {

    private val EOF_SENTINEL = ByteArray(0)
    private const val ERR_EINTR = -4
    // Match zwrt-agentd 55s HTTP/1.1 Keep-Alive timeout so a single TLS tunnel stays hot across foreground polls
    private const val IDLE_TIMEOUT_MS = 65_000L

    fun pumpBidirectional(
        zfd: Int,
        localSock: Socket,
        executor: ExecutorService
    ): BridgeTransferStats {
        if (zfd !in 0..1023) {
            runCatching { localSock.close() }
            runCatching { ZeroTierNative.zts_bsd_close(zfd) }
            return BridgeTransferStats(0L, 0L, "invalid_zfd=$zfd")
        }

        val upQueue = LinkedBlockingQueue<ByteArray>(64)
        val stopReader = AtomicBoolean(false)

        localSock.tcpNoDelay = true
        localSock.soTimeout = 1000

        val readerFuture = executor.submit {
            try {
                val ins = localSock.getInputStream()
                val tmp = ByteArray(16 * 1024)
                while (!stopReader.get()) {
                    val n = try {
                        ins.read(tmp)
                    } catch (_: SocketTimeoutException) {
                        continue
                    }
                    if (n <= 0) break
                    upQueue.put(tmp.copyOf(n))
                }
            } catch (_: Exception) {
            } finally {
                upQueue.offer(EOF_SENTINEL)
            }
        }

        var txBytes = 0L
        var rxBytes = 0L
        var reason = "ok"

        try {
            ZeroTierNative.zts_set_blocking(zfd, 0)

            val outs = localSock.getOutputStream()
            val rxBuf = ByteArray(16 * 1024)
            val readFds = ZeroTierFileDescriptorSet()
            val writeFds = ZeroTierFileDescriptorSet()
            val exceptFds = ZeroTierFileDescriptorSet()

            var pendingChunk: ByteArray? = null
            var pendingOff = 0
            var upEof = false
            var sentHalfClose = false
            var lastActivityMs = System.currentTimeMillis()
            var done = false

            while (!done) {
                var writeWouldBlock = false

                // 1. Drain local loopback -> ZeroTier non-blocking writes
                while (!writeWouldBlock) {
                    if (pendingChunk == null && !upEof) {
                        val next = upQueue.poll() ?: break
                        if (next.isEmpty()) {
                            upEof = true
                            break
                        }
                        pendingChunk = next
                        pendingOff = 0
                    }
                    val chunk = pendingChunk ?: break
                    val rem = chunk.size - pendingOff
                    val w = ZeroTierNative.zts_bsd_write_offset(zfd, chunk, pendingOff, rem)
                    if (w > 0) {
                        pendingOff += w
                        txBytes += w
                        lastActivityMs = System.currentTimeMillis()
                        if (pendingOff >= chunk.size) {
                            pendingChunk = null
                            pendingOff = 0
                        }
                    } else if (w == -ZeroTierNative.ZTS_EAGAIN || w == -ZeroTierNative.ZTS_EWOULDBLOCK || w == ERR_EINTR) {
                        writeWouldBlock = true
                    } else {
                        reason = "write_err=$w"
                        done = true
                        break
                    }
                }
                if (done) break

                if (upEof && pendingChunk == null && !sentHalfClose) {
                    runCatching { ZeroTierNative.zts_bsd_shutdown(zfd, ZeroTierNative.ZTS_SHUT_WR) }
                    sentHalfClose = true
                }

                // 2. Drain ZeroTier -> local loopback non-blocking reads
                while (true) {
                    val n = ZeroTierNative.zts_bsd_read(zfd, rxBuf)
                    if (n > 0) {
                        outs.write(rxBuf, 0, n)
                        outs.flush()
                        rxBytes += n
                        lastActivityMs = System.currentTimeMillis()
                    } else if (n == 0) {
                        reason = "remote_eof"
                        done = true
                        break
                    } else if (n == -ZeroTierNative.ZTS_EAGAIN || n == -ZeroTierNative.ZTS_EWOULDBLOCK || n == ERR_EINTR) {
                        break
                    } else {
                        reason = "read_err=$n"
                        done = true
                        break
                    }
                }
                if (done) break

                // If more uplink chunks arrived while we were reading, send them with 0ms delay
                if (!writeWouldBlock && !upEof && upQueue.isNotEmpty()) {
                    continue
                }

                if (System.currentTimeMillis() - lastActivityMs > IDLE_TIMEOUT_MS) {
                    reason = "idle_timeout"
                    break
                }

                // 3. Wait for remote packet (0ms wake) or re-check uplink queue every 5ms
                readFds.ZERO()
                readFds.SET(zfd)
                exceptFds.ZERO()
                exceptFds.SET(zfd)
                val wfds = if (writeWouldBlock) {
                    writeFds.ZERO()
                    writeFds.SET(zfd)
                    writeFds
                } else {
                    null
                }

                val sel = ZeroTierNative.zts_bsd_select(zfd + 1, readFds, wfds, exceptFds, 0, 5_000)
                if (sel < 0 && sel != ERR_EINTR) {
                    reason = "select_err=$sel"
                    break
                }
            }
        } catch (e: Exception) {
            reason = "local_io=${e.javaClass.simpleName}"
        } finally {
            stopReader.set(true)
            runCatching { localSock.close() }
            runCatching { ZeroTierNative.zts_bsd_shutdown(zfd, ZeroTierNative.ZTS_SHUT_RDWR) }
            runCatching { ZeroTierNative.zts_bsd_close(zfd) }
            runCatching { readerFuture.cancel(true) }
        }

        return BridgeTransferStats(txBytes, rxBytes, reason)
    }
}
