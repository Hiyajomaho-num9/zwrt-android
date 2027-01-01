package com.zerotier.sockets

import java.nio.charset.StandardCharsets

/**
 * Package-local helper inside com.zerotier.sockets (so it can instantiate package-private
 * ZeroTierSocketAddress) to broadcast a tiny ZWRT_DISCOVER_V1 UDP beacon over ZeroTier
 * and automatically discover the router's ZeroTier IP (e.g. 10.147.20.1) without manual typing.
 */
object ZeroTierUdpBeacon {

    /**
     * Sends lightweight unicast UDP pokes directly to the router's ZeroTier IP (UDP :9089)
     * to immediately resolve lwIP ARP + trigger ZeroTier WHOIS/P2P hole-punching in the background
     * so the user's first TCP/HTTPS click connects instantly on a hot path.
     */
    fun warmPeer(targetIp: String, port: Int = 9089, waitMs: Long = 450L): Boolean {
        val cleanIp = targetIp.trim()
        if (cleanIp.isBlank()) return false
        val zfd = ZeroTierNative.zts_bsd_socket(
            ZeroTierNative.ZTS_AF_INET,
            ZeroTierNative.ZTS_SOCK_DGRAM,
            0
        )
        if (zfd < 0) return false
        return try {
            ZeroTierNative.zts_bind(zfd, "0.0.0.0", 0)
            ZeroTierNative.zts_set_recv_timeout(zfd, 0, 220_000)
            // Use zero-fork memory-speed ZWRT_PING_V1 heartbeat (router replies ZWRT_PONG_V1 <rid>)
            val payload = "ZWRT_PING_V1".toByteArray(StandardCharsets.UTF_8)
            val dst = ZeroTierSocketAddress(cleanIp, port)
            runCatching { ZeroTierNative.zts_bsd_sendto(zfd, payload, 0, dst) }
            if (waitMs >= 200L) {
                runCatching { Thread.sleep(100) }
                runCatching { ZeroTierNative.zts_bsd_sendto(zfd, payload, 0, dst) }
            }
            val deadline = System.currentTimeMillis() + waitMs
            val rxBuf = ByteArray(512)
            while (System.currentTimeMillis() < deadline) {
                val src = ZeroTierSocketAddress()
                val n = ZeroTierNative.zts_bsd_recvfrom(zfd, rxBuf, 0, src)
                if (n > 0) return true
            }
            false
        } catch (_: Exception) {
            false
        } finally {
            runCatching { ZeroTierNative.zts_bsd_close(zfd) }
        }
    }

    @Volatile
    var lastDiscoverDiag: String = ""
        private set

    fun broadcastDiscover(myAssignedIpv4: String, port: Int = 9089, listenMs: Long = 3800L): List<Pair<String, String>> {
        val results = mutableListOf<Pair<String, String>>()
        val seenIps = HashSet<String>()
        val zfd = ZeroTierNative.zts_bsd_socket(
            ZeroTierNative.ZTS_AF_INET,
            ZeroTierNative.ZTS_SOCK_DGRAM,
            0
        )
        if (zfd < 0) {
            lastDiscoverDiag = "sock_err=$zfd"
            return results
        }

        try {
            val cleanLocalIp = myAssignedIpv4.trim()
            val bindRes = if (cleanLocalIp.isNotBlank()) {
                val r = ZeroTierNative.zts_bind(zfd, cleanLocalIp, 0)
                if (r < 0) ZeroTierNative.zts_bind(zfd, "0.0.0.0", 0) else r
            } else {
                ZeroTierNative.zts_bind(zfd, "0.0.0.0", 0)
            }
            // 320ms recv slices so we interleave periodic broadcast bursts & return fast once a router replies
            ZeroTierNative.zts_set_recv_timeout(zfd, 0, 320_000)

            val payload = "ZWRT_DISCOVER_V1".toByteArray(StandardCharsets.UTF_8)
            val targets = linkedSetOf<String>()
            val parts = cleanLocalIp.split(".")
            if (parts.size == 4) {
                targets.add("${parts[0]}.${parts[1]}.${parts[2]}.255")
                if (parts[2] != "255") {
                    targets.add("${parts[0]}.${parts[1]}.255.255")
                }
            }
            targets.add("255.255.255.255")

            var sentOk = 0
            var lastSendErr = 0
            fun sendBurst() {
                targets.forEach { dst ->
                    val r = runCatching {
                        ZeroTierNative.zts_bsd_sendto(zfd, payload, 0, ZeroTierSocketAddress(dst, port))
                    }.getOrDefault(-1)
                    if (r > 0) sentOk++ else lastSendErr = r
                }
            }

            val startMs = System.currentTimeMillis()
            val maxDeadline = startMs + listenMs
            // Interleave bursts at t=0, +600ms, +1300ms, +2100ms, +2900ms to survive cold ZeroTier
            // VERB_MULTICAST_GATHER (200-500ms RTT to controller) + router ARP/WHOIS warmup!
            val burstSchedule = longArrayOf(0L, 600L, 1300L, 2100L, 2900L)
            var nextBurstIdx = 0
            var firstReplyAt = 0L
            val rxBuf = ByteArray(1536)

            while (true) {
                val now = System.currentTimeMillis()
                if (now >= maxDeadline) break
                if (firstReplyAt > 0L && (now - firstReplyAt) >= 300L) break

                val elapsed = now - startMs
                if (firstReplyAt == 0L && nextBurstIdx < burstSchedule.size && elapsed >= burstSchedule[nextBurstIdx]) {
                    sendBurst()
                    nextBurstIdx++
                }

                val src = ZeroTierSocketAddress()
                val n = ZeroTierNative.zts_bsd_recvfrom(zfd, rxBuf, 0, src)
                if (n > 0) {
                    val txt = String(rxBuf, 0, n, StandardCharsets.UTF_8)
                    val ip = src.ipString().orEmpty()
                    if (ip.isBlank() || seenIps.add(ip)) {
                        results.add(ip to txt)
                    }
                    if (firstReplyAt == 0L) {
                        firstReplyAt = System.currentTimeMillis()
                    }
                }
            }
            lastDiscoverDiag = "bind=$bindRes sent=$sentOk lastErr=$lastSendErr replies=${results.size}"
        } catch (e: Exception) {
            lastDiscoverDiag = "ex=${e.message ?: e.javaClass.simpleName}"
        } finally {
            runCatching { ZeroTierNative.zts_bsd_close(zfd) }
        }
        return results
    }
}
