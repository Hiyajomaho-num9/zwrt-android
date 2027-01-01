package com.zwrt.mobile.net

import android.content.Context
import android.net.Network
import com.zwrt.mobile.model.DiscoveredRouter
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.async
import kotlinx.coroutines.awaitAll
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.withContext
import org.json.JSONObject
import java.net.DatagramPacket
import java.net.DatagramSocket
import java.net.InetAddress
import java.util.concurrent.ConcurrentHashMap

/**
 * Multi-strategy zero-config LAN router discovery bound directly to the physical WLAN
 * [Network] (bypassing any active VPN tun0 on the phone):
 * 1. Physical-Wi-Fi-bound UDP broadcast beacon ("ZWRT_DISCOVER_V1") to :9089.
 * 2. Parallel physical-Wi-Fi-bound HTTP /v1/ping probe against detected DHCP gateway + common gateways.
 */
object LanRouterDiscovery {

    private const val DISCOVERY_PORT = 9089
    private const val DISCOVERY_MAGIC = "ZWRT_DISCOVER_V1"

    suspend fun scanLanRouters(context: Context): List<DiscoveredRouter> = withContext(Dispatchers.IO) {
        PhysicalNetworkMonitor.init(context)
        val snap = PhysicalNetworkMonitor.refreshNow()
        val wifiNet = snap.wifiNetwork
        val wifiGw = snap.wifiGatewayIp.ifBlank { null }
        val subnetBcast = snap.wifiBroadcastIp.ifBlank { null }
        val found = ConcurrentHashMap<String, DiscoveredRouter>()

        coroutineScope {
            // Strategy A: UDP LAN Broadcast discovery bound to physical Wi-Fi socket
            val udpJob = async {
                runCatching {
                    val sock = DatagramSocket()
                    if (wifiNet != null) {
                        runCatching { wifiNet.bindSocket(sock) }
                    }
                    sock.broadcast = true
                    sock.soTimeout = 450
                    val payload = DISCOVERY_MAGIC.toByteArray(Charsets.UTF_8)
                    val targets = linkedSetOf("255.255.255.255")
                    if (!subnetBcast.isNullOrBlank()) targets.add(subnetBcast)
                    targets.forEach { dst ->
                        runCatching {
                            val pkt = DatagramPacket(payload, payload.size, InetAddress.getByName(dst), DISCOVERY_PORT)
                            sock.send(pkt)
                        }
                    }
                    val tEnd = System.currentTimeMillis() + 950L
                    val rxBuf = ByteArray(1024)
                    while (System.currentTimeMillis() < tEnd) {
                        val rxPkt = DatagramPacket(rxBuf, rxBuf.size)
                        try {
                            val t0 = System.currentTimeMillis()
                            sock.receive(rxPkt)
                            val txt = String(rxPkt.data, 0, rxPkt.length, Charsets.UTF_8)
                            val o = JSONObject(txt)
                            if (o.optBoolean("ok", false) && o.optString("agent") == "zwrt-agentd") {
                                val ip = o.optString("lan_ip").ifBlank { rxPkt.address.hostAddress ?: "" }
                                if (ip.isNotBlank()) {
                                    found[ip] = DiscoveredRouter(
                                        ip = ip,
                                        routerId = o.optString("router_id"),
                                        httpPort = o.optInt("http_port", 9088),
                                        httpsPort = o.optInt("https_port", 9443),
                                        model = o.optString("model", "ZWRT 路由器"),
                                        hostname = o.optString("hostname", "ZWRT"),
                                        latencyMs = (System.currentTimeMillis() - t0).coerceAtLeast(1L),
                                        source = "udp"
                                    )
                                }
                            }
                        } catch (_: Exception) {
                            break
                        }
                    }
                    sock.close()
                }
            }

            // Strategy B: Parallel HTTP /v1/ping against detected Wi-Fi gateway + common gateways
            val candidates = linkedSetOf<String>()
            if (!wifiGw.isNullOrBlank()) candidates.add(wifiGw)
            candidates.addAll(
                listOf("10.0.0.1", "192.168.1.1", "192.168.2.1", "192.168.10.1", "192.168.31.1", "192.168.100.1", "192.168.0.1")
            )

            val httpJobs = candidates.map { ip ->
                async {
                    val res = probeHttpPing(ip, 9088, if (ip == wifiGw) 900 else 650, wifiNet)
                    if (res != null) {
                        found.putIfAbsent(ip, res)
                    }
                }
            }

            udpJob.await()
            httpJobs.awaitAll()
        }

        found.values.sortedWith(
            compareBy<DiscoveredRouter> { if (it.ip == wifiGw) 0 else 1 }
                .thenBy { it.latencyMs }
        )
    }

    private fun probeHttpPing(ip: String, port: Int, timeoutMs: Int, wifiNet: Network?): DiscoveredRouter? {
        return try {
            val t0 = System.currentTimeMillis()
            val conn = ZwrtTlsFactory.openStreamingConnection(
                fullUrl = "http://$ip:$port/v1/ping",
                method = "GET",
                token = "",
                timeoutMs = timeoutMs,
                boundNetwork = wifiNet,
                transportHeader = "wifi"
            )
            val code = conn.responseCode
            val txt = if (code == 200) conn.inputStream.bufferedReader().use { it.readText() } else ""
            conn.disconnect()
            if (code == 200) {
                val o = JSONObject(txt)
                if (o.optBoolean("ok", false)) {
                    return DiscoveredRouter(
                        ip = ip,
                        routerId = o.optString("router_id"),
                        httpPort = port,
                        httpsPort = 9443,
                        model = o.optString("model", "ZWRT 路由器"),
                        hostname = o.optString("hostname", "ZWRT"),
                        latencyMs = (System.currentTimeMillis() - t0).coerceAtLeast(1L),
                        source = "gateway"
                    )
                }
            }
            null
        } catch (_: Exception) {
            null
        }
    }
}
