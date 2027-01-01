package com.zwrt.mobile.net

import android.content.Context
import android.net.ConnectivityManager
import android.net.Network
import android.net.NetworkCapabilities
import android.net.NetworkRequest
import com.zwrt.mobile.model.DiscoveredRouter
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.withContext
import org.json.JSONObject
import java.net.DatagramPacket
import java.net.DatagramSocket
import java.net.Inet4Address
import java.net.InetAddress
import java.util.concurrent.atomic.AtomicBoolean
import java.util.concurrent.atomic.AtomicLong

data class PhysicalNetSnapshot(
    val wifiNetwork: Network? = null,
    val wifiHandle: Long = 0L,
    val wifiGatewayIp: String = "",
    val wifiBroadcastIp: String = "",
    val cellularNetwork: Network? = null,
    val cellularHandle: Long = 0L,
    val vpnActive: Boolean = false,
    val hasAnyInternet: Boolean = true,
    val generation: Long = 0L
) {
    val hasWifi: Boolean get() = wifiNetwork != null
    val hasCellular: Boolean get() = cellularNetwork != null
    val bestPhysicalHandle: Long
        get() = when {
            wifiHandle != 0L -> wifiHandle
            cellularHandle != 0L -> cellularHandle
            else -> 0L
        }
    val transportHeader: String
        get() = when {
            hasWifi -> "wifi"
            hasCellular -> "cellular"
            else -> "other"
        }

    fun sameTopologyAs(other: PhysicalNetSnapshot): Boolean =
        wifiHandle == other.wifiHandle &&
            wifiGatewayIp == other.wifiGatewayIp &&
            cellularHandle == other.cellularHandle &&
            vpnActive == other.vpnActive &&
            hasAnyInternet == other.hasAnyInternet
}

/**
 * Single Source of Truth for Android physical interfaces (non-VPN Wi-Fi & Cellular).
 *
 * Exposes exact [Network] handles so:
 * 1. LAN HTTP sockets & UDP :9089 discovery sockets bind directly to the physical WLAN
 *    interface ([Network.socketFactory] / [Network.bindSocket]), completely immune to
 *    third-party VPN apps (v2rayN/Clash tun0) hijacking 10.0.0.0/8 or 192.168.0.0/16!
 * 2. ZeroTier's native Binder receives live physical network handle updates.
 * 3. [RouterSessionEngine] observes exact Wi-Fi arrival/loss/change events for seamless
 *    Make-Before-Break LAN promotion and immediate LAN -> ZeroTier failover.
 */
object PhysicalNetworkMonitor {

    private const val DISCOVERY_PORT = 9089
    private const val DISCOVERY_MAGIC = "ZWRT_DISCOVER_V1"

    private val initialized = AtomicBoolean(false)
    private val generationCounter = AtomicLong(0L)

    @Volatile
    private var appContext: Context? = null

    private val _snapshot = MutableStateFlow(PhysicalNetSnapshot())
    val snapshot: StateFlow<PhysicalNetSnapshot> = _snapshot.asStateFlow()

    fun init(context: Context) {
        val ctx = context.applicationContext
        appContext = ctx
        refreshNow()

        if (!initialized.compareAndSet(false, true)) return
        val cm = ctx.getSystemService(Context.CONNECTIVITY_SERVICE) as? ConnectivityManager ?: return
        try {
            val req = NetworkRequest.Builder()
                .addCapability(NetworkCapabilities.NET_CAPABILITY_INTERNET)
                .removeCapability(NetworkCapabilities.NET_CAPABILITY_NOT_VPN)
                .build()
            cm.registerNetworkCallback(req, object : ConnectivityManager.NetworkCallback() {
                override fun onAvailable(network: Network) {
                    refreshNow()
                }

                override fun onLost(network: Network) {
                    refreshNow()
                }

                override fun onCapabilitiesChanged(network: Network, networkCapabilities: NetworkCapabilities) {
                    refreshNow()
                }

                override fun onLinkPropertiesChanged(network: Network, linkProperties: android.net.LinkProperties) {
                    refreshNow()
                }
            })
        } catch (_: Exception) {
            initialized.set(false)
        }
    }

    @Suppress("DEPRECATION")
    fun refreshNow(): PhysicalNetSnapshot {
        val ctx = appContext ?: return _snapshot.value
        val cm = ctx.getSystemService(Context.CONNECTIVITY_SERVICE) as? ConnectivityManager ?: return _snapshot.value

        var validatedWifi: Network? = null
        var anyWifi: Network? = null
        var validatedCell: Network? = null
        var anyCell: Network? = null
        var vpnActive = false
        var anyInternet = false

        try {
            for (net in cm.allNetworks) {
                val caps = cm.getNetworkCapabilities(net) ?: continue
                if (caps.hasTransport(NetworkCapabilities.TRANSPORT_VPN)) {
                    vpnActive = true
                    if (caps.hasCapability(NetworkCapabilities.NET_CAPABILITY_INTERNET)) {
                        anyInternet = true
                    }
                    continue
                }
                val hasInternet = caps.hasCapability(NetworkCapabilities.NET_CAPABILITY_INTERNET)
                val validated = caps.hasCapability(NetworkCapabilities.NET_CAPABILITY_VALIDATED)
                if (hasInternet) anyInternet = true

                if (caps.hasTransport(NetworkCapabilities.TRANSPORT_WIFI)) {
                    // Accept local-only Wi-Fi even before INTERNET validation completes (router WAN down / captive)
                    if (validated && validatedWifi == null) validatedWifi = net
                    if (anyWifi == null) anyWifi = net
                } else if (caps.hasTransport(NetworkCapabilities.TRANSPORT_CELLULAR) && hasInternet) {
                    if (validated && validatedCell == null) validatedCell = net
                    if (anyCell == null) anyCell = net
                }
            }
        } catch (_: Exception) {
        }

        val chosenWifi = validatedWifi ?: anyWifi
        val chosenCell = validatedCell ?: anyCell
        val (gwIp, bcastIp) = if (chosenWifi != null) extractGatewayAndBroadcast(cm, chosenWifi) else ("" to "")

        val prev = _snapshot.value
        val candidate = PhysicalNetSnapshot(
            wifiNetwork = chosenWifi,
            wifiHandle = chosenWifi?.networkHandle ?: 0L,
            wifiGatewayIp = gwIp,
            wifiBroadcastIp = bcastIp,
            cellularNetwork = chosenCell,
            cellularHandle = chosenCell?.networkHandle ?: 0L,
            vpnActive = vpnActive,
            hasAnyInternet = anyInternet || chosenWifi != null || chosenCell != null,
            generation = prev.generation
        )

        if (!candidate.sameTopologyAs(prev)) {
            val updated = candidate.copy(generation = generationCounter.incrementAndGet())
            _snapshot.value = updated
            ZwrtApiClient.clientTransportHeader = updated.transportHeader
            return updated
        }
        ZwrtApiClient.clientTransportHeader = prev.transportHeader
        return prev
    }

    private fun extractGatewayAndBroadcast(cm: ConnectivityManager, net: Network): Pair<String, String> {
        return try {
            val lp = cm.getLinkProperties(net) ?: return "" to ""
            val gw = lp.routes.firstOrNull { it.isDefaultRoute && it.gateway is Inet4Address }
                ?.gateway?.hostAddress.orEmpty()
            var bcast = ""
            val v4Link = lp.linkAddresses.firstOrNull { it.address is Inet4Address }
            if (v4Link != null) {
                val addrBytes = v4Link.address.address
                val prefix = v4Link.prefixLength.coerceIn(1, 32)
                val mask = if (prefix == 32) -1 else (-1 shl (32 - prefix))
                val ipInt = ((addrBytes[0].toInt() and 0xff) shl 24) or
                    ((addrBytes[1].toInt() and 0xff) shl 16) or
                    ((addrBytes[2].toInt() and 0xff) shl 8) or
                    (addrBytes[3].toInt() and 0xff)
                val bInt = ipInt or mask.inv()
                val bArr = byteArrayOf(
                    ((bInt ushr 24) and 0xff).toByte(),
                    ((bInt ushr 16) and 0xff).toByte(),
                    ((bInt ushr 8) and 0xff).toByte(),
                    (bInt and 0xff).toByte()
                )
                bcast = InetAddress.getByAddress(bArr).hostAddress.orEmpty()
            }
            gw to bcast
        } catch (_: Exception) {
            "" to ""
        }
    }

    /**
     * Sends a physical-Wi-Fi-bound UDP :9089 discovery probe (`wifiNetwork.bindSocket`) so even
     * routers in AP / secondary-router mode or changed LAN subnets are found cleanly despite VPNs.
     */
    suspend fun discoverUdpOnWifi(
        wifiNet: Network,
        broadcastIp: String,
        expectedRouterId: String = "",
        listenMs: Long = 350L
    ): List<DiscoveredRouter> = withContext(Dispatchers.IO) {
        val out = LinkedHashMap<String, DiscoveredRouter>()
        var sock: DatagramSocket? = null
        try {
            sock = DatagramSocket()
            runCatching { wifiNet.bindSocket(sock) }
            sock.broadcast = true
            sock.soTimeout = 180

            val payload = DISCOVERY_MAGIC.toByteArray(Charsets.UTF_8)
            val targets = linkedSetOf("255.255.255.255")
            if (broadcastIp.isNotBlank()) targets.add(broadcastIp)

            val tStart = System.currentTimeMillis()
            for (dst in targets) {
                runCatching {
                    val pkt = DatagramPacket(payload, payload.size, InetAddress.getByName(dst), DISCOVERY_PORT)
                    sock.send(pkt)
                }
            }

            val deadline = tStart + listenMs
            val rxBuf = ByteArray(1024)
            while (System.currentTimeMillis() < deadline) {
                val rxPkt = DatagramPacket(rxBuf, rxBuf.size)
                try {
                    sock.receive(rxPkt)
                    val txt = String(rxPkt.data, 0, rxPkt.length, Charsets.UTF_8)
                    val o = JSONObject(txt)
                    if (o.optBoolean("ok", false) && o.optString("agent") == "zwrt-agentd") {
                        val rid = o.optString("router_id")
                        val ip = o.optString("lan_ip").ifBlank { rxPkt.address.hostAddress.orEmpty() }
                        if (ip.isNotBlank()) {
                            val dev = DiscoveredRouter(
                                ip = ip,
                                routerId = rid,
                                httpPort = o.optInt("http_port", 9088),
                                httpsPort = o.optInt("https_port", 9443),
                                model = o.optString("model", "ZWRT 路由器"),
                                hostname = o.optString("hostname", "ZWRT"),
                                latencyMs = (System.currentTimeMillis() - tStart).coerceAtLeast(1L),
                                source = "udp"
                            )
                            out[ip] = dev
                            if (expectedRouterId.isNotBlank() && rid == expectedRouterId) {
                                // Exact target router found on physical WLAN: stop listening immediately!
                                break
                            }
                        }
                    }
                } catch (_: Exception) {
                    break
                }
            }
        } catch (_: Exception) {
        } finally {
            runCatching { sock?.close() }
        }
        out.values.toList()
    }
}
