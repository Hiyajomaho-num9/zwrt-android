package com.zwrt.mobile.net

import android.net.Network
import com.zwrt.mobile.model.*
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.async
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.withContext
import org.json.JSONArray
import org.json.JSONObject
import java.io.ByteArrayOutputStream
import java.net.HttpURLConnection
import java.util.concurrent.atomic.AtomicLong

data class SaveMutationResult(
    val ok: Boolean,
    val safeApply: Boolean = false,
    val txId: String = "",
    val expiresIn: Int = 0,
    val error: String = ""
)

object ZwrtApiClient {

    @Volatile
    var cachedBaseUrl: String = ""

    @Volatile
    var cachedChannel: ActiveChannel = ActiveChannel.OFFLINE

    @Volatile
    var lastProbeMs: Long = 0L

    @Volatile
    var clientTransportHeader: String = "unknown"

    @Volatile
    var lastProbeError: String = ""

    fun invalidateCache() {
        cachedBaseUrl = ""
        cachedChannel = ActiveChannel.OFFLINE
    }

    private fun isEmbeddedZtBridgeUrl(url: String): Boolean =
        url.startsWith("https://127.0.0.1:") || url.startsWith("http://127.0.0.1:")

    private fun resolveBoundNetworkForUrl(fullUrl: String): Network? {
        if (isEmbeddedZtBridgeUrl(fullUrl)) return null
        val activeTr = RouterSessionEngine.currentActiveTransport()
        if (activeTr != null && activeTr.channel == ActiveChannel.LAN && fullUrl.startsWith(activeTr.baseUrl)) {
            return activeTr.wifiNetwork
        }
        val ep = HttpEndpoint.parse(fullUrl) ?: return null
        if (!ep.isHttps && isPrivateIpv4Host(ep.host)) {
            return PhysicalNetworkMonitor.snapshot.value.wifiNetwork
        }
        return null
    }

    private fun isPrivateIpv4Host(host: String): Boolean =
        host.startsWith("10.") ||
            host.startsWith("192.168.") ||
            (host.startsWith("172.") && host.split('.').getOrNull(1)?.toIntOrNull()?.let { it in 16..31 } == true)

    private fun openConn(
        fullUrl: String,
        method: String,
        token: String,
        timeoutMs: Int
    ): HttpURLConnection {
        val boundNet = resolveBoundNetworkForUrl(fullUrl)
        return ZwrtTlsFactory.openStreamingConnection(
            fullUrl = fullUrl,
            method = method,
            token = token,
            timeoutMs = timeoutMs,
            boundNetwork = boundNet,
            transportHeader = clientTransportHeader
        )
    }

    private fun rawPing(baseUrl: String, timeoutMs: Int): Pair<Boolean, Long> {
        if (baseUrl.isBlank()) return false to 0L
        var conn: HttpURLConnection? = null
        return try {
            val t0 = System.currentTimeMillis()
            conn = openConn("$baseUrl/v1/ping", "GET", "", timeoutMs)
            val code = conn.responseCode
            val body = conn.inputStream.bufferedReader().use { it.readText() }
            val ok = code == 200 && JSONObject(body).optBoolean("ok", false)
            if (ok) lastProbeError = "" else lastProbeError = "HTTP $code"
            ok to (System.currentTimeMillis() - t0)
        } catch (e: Exception) {
            lastProbeError = e.message ?: e.javaClass.simpleName
            false to 0L
        } finally {
            runCatching { conn?.disconnect() }
        }
    }

    suspend fun probeEndpoint(baseUrl: String, timeoutMs: Int = 2500): Pair<Boolean, Long> =
        withContext(Dispatchers.IO) {
            val first = rawPing(baseUrl, timeoutMs)
            if (first.first || !isEmbeddedZtBridgeUrl(baseUrl)) return@withContext first
            // Auto-retry once on cold ZeroTier ARP/P2P path switch so the first tap always succeeds
            runCatching { Thread.sleep(250) }
            rawPing(baseUrl, timeoutMs)
        }

    // Delegates directly to the identity-centric RouterSessionEngine (Keep-Alive + Happy Eyeballs + LAN Promotion)
    suspend fun resolveBestChannel(
        profile: RouterProfile,
        forceProbe: Boolean = false
    ): Pair<String, ActiveChannel> {
        val tr = RouterSessionEngine.ensureConnected(
            profile = profile,
            forceReconnect = forceProbe,
            resumeAwayMs = if (forceProbe) 5_000L else -1L
        )
        return if (tr != null) {
            cachedBaseUrl = tr.baseUrl
            cachedChannel = tr.channel
            tr.baseUrl to tr.channel
        } else {
            cachedBaseUrl = ""
            cachedChannel = ActiveChannel.OFFLINE
            "" to ActiveChannel.OFFLINE
        }
    }

    private suspend fun requestJson(
        profile: RouterProfile,
        path: String,
        method: String = "GET",
        bodyObj: JSONObject? = null,
        timeoutMs: Int = 6000
    ): JSONObject = RouterSessionEngine.requestJson(
        profile = profile,
        path = path,
        method = method,
        bodyObj = bodyObj,
        timeoutMs = timeoutMs
    )

    suspend fun executeAiRestAction(
        profile: RouterProfile,
        method: String,
        path: String,
        bodyObj: JSONObject? = null,
        timeoutMs: Int = 8000
    ): JSONObject = requestJson(
        profile = profile,
        path = path,
        method = method.uppercase(java.util.Locale.US),
        bodyObj = bodyObj,
        timeoutMs = timeoutMs
    )

    private fun parseZeroTierInfo(o: JSONObject?): RouterZeroTierInfo {
        if (o == null) return RouterZeroTierInfo()
        val nArr = o.optJSONArray("networks") ?: JSONArray()
        val nets = (0 until nArr.length()).map { i ->
            val n = nArr.getJSONObject(i)
            ZeroTierNetworkDetail(
                id = n.optString("id"),
                name = n.optString("name"),
                status = n.optString("status"),
                type = n.optString("type"),
                dev = n.optString("dev"),
                ipv4 = n.optString("ipv4"),
                assignedIp = n.optString("assigned_ip")
            )
        }
        return RouterZeroTierInfo(
            installed = o.optBoolean("installed", false),
            enabled = o.optBoolean("enabled", false),
            online = o.optBoolean("online", false),
            nodeId = o.optString("node_id"),
            version = o.optString("version"),
            primaryNetwork = o.optString("primary_network"),
            primaryIpv4 = o.optString("primary_ipv4"),
            primaryNetName = o.optString("primary_net_name"),
            primaryNetType = o.optString("primary_net_type"),
            httpsPort = o.optInt("https_port", 9443),
            httpPort = o.optInt("http_port", 9088),
            networks = nets
        )
    }

    suspend fun loginDirect(baseUrl: String, username: String, password: String): LoginResult = withContext(Dispatchers.IO) {
        val payload = JSONObject().apply {
            put("username", username.ifBlank { "root" })
            put("password", password)
        }
        fun attemptOnce(): LoginResult {
            val conn = openConn("$baseUrl/v1/auth/login", "POST", "", 12000)
            conn.outputStream.use { it.write(payload.toString().toByteArray(Charsets.UTF_8)) }
            val code = conn.responseCode
            val stream = if (code in 200..299) conn.inputStream else (conn.errorStream ?: conn.inputStream)
            val txt = stream.bufferedReader().use { it.readText() }
            conn.disconnect()
            val res = JSONObject(txt)
            if (code !in 200..299 || !res.optBoolean("ok", false)) {
                throw SecurityException(res.optString("error", "密码校验未通过 (HTTP $code)"))
            }
            val desc = parseDescriptor(res.optJSONObject("descriptor"))
            val lanIp = res.optString("lan_ip").ifBlank { desc.lanIp }
            return LoginResult(
                token = res.getString("token"),
                routerId = res.optString("router_id").ifBlank { desc.routerId },
                model = res.optString("model", "ZWRT Router"),
                hostname = res.optString("hostname", "ZWRT"),
                lanIp = lanIp,
                httpPort = res.optInt("http_port", desc.httpPort),
                descriptor = desc,
                capabilities = parseCaps(res.optJSONObject("capabilities") ?: JSONObject()),
                zeroTier = parseZeroTierInfo(res.optJSONObject("zerotier"))
            )
        }
        try {
            attemptOnce()
        } catch (e: SecurityException) {
            throw e
        } catch (e: Exception) {
            // Auto-retry once for embedded ZeroTier bridge on cold P2P / TLS handover transient errors
            if (isEmbeddedZtBridgeUrl(baseUrl)) {
                runCatching { Thread.sleep(250) }
                attemptOnce()
            } else {
                throw e
            }
        }
    }

    suspend fun login(profile: RouterProfile, password: String): LoginResult {
        val (base, ch) = resolveBestChannel(profile, forceProbe = true)
        if (ch == ActiveChannel.OFFLINE && base.isBlank()) {
            throw IllegalStateException("无法连接到路由器")
        }
        return loginDirect(base, profile.username, password)
    }

    suspend fun fetchRouterZeroTierInfo(profile: RouterProfile): RouterZeroTierInfo {
        val res = requestJson(profile, "/v1/zerotier/info")
        return parseZeroTierInfo(res.optJSONObject("zerotier"))
    }

    suspend fun joinRouterZeroTier(profile: RouterProfile, networkId: String): RouterZeroTierInfo {
        val res = requestJson(profile, "/v1/zerotier/join", "POST", JSONObject().put("network_id", networkId), timeoutMs = 15000)
        return parseZeroTierInfo(res.optJSONObject("zerotier"))
    }

    internal fun parseDescriptor(o: JSONObject?): RouterDescriptor {
        if (o == null) return RouterDescriptor()
        val lanArr = o.optJSONArray("lan_ips") ?: JSONArray()
        val lanIps = (0 until lanArr.length()).mapNotNull { i -> lanArr.optString(i).takeIf { it.isNotBlank() } }
        val ztObj = o.optJSONObject("zerotier")
        return RouterDescriptor(
            routerId = o.optString("router_id"),
            model = o.optString("model"),
            hostname = o.optString("hostname"),
            lanIp = o.optString("lan_ip").ifBlank { lanIps.firstOrNull().orEmpty() },
            lanIps = lanIps,
            httpPort = o.optInt("http_port", 9088),
            httpsPort = o.optInt("https_port", 9443),
            ztInstalled = ztObj?.optBoolean("installed", false) ?: false,
            ztEnabled = ztObj?.optBoolean("enabled", false) ?: false,
            ztOnline = ztObj?.optBoolean("online", false) ?: false,
            ztNodeId = ztObj?.optString("node_id").orEmpty(),
            ztNetworkId = ztObj?.optString("primary_network").orEmpty(),
            ztRouterIp = ztObj?.optString("primary_ipv4").orEmpty(),
            ztHttpsPort = ztObj?.optInt("https_port", 9443) ?: 9443
        )
    }

    internal fun parseBootstrap(o: JSONObject): BootstrapPayload {
        val desc = parseDescriptor(o.optJSONObject("descriptor"))
        val caps = parseCaps(o.optJSONObject("capabilities") ?: JSONObject())
        val ov = parseOverview(o.optJSONObject("overview") ?: JSONObject())
        val clients = parseClientsArray(o.optJSONArray("clients"))
        val plugins = parsePluginsArray(o.optJSONArray("plugins"))
        return BootstrapPayload(
            routerId = o.optString("router_id").ifBlank { desc.routerId },
            descriptor = desc,
            capabilities = caps,
            overview = ov,
            clients = clients,
            plugins = plugins
        )
    }

    internal fun parseCaps(o: JSONObject) = RouterCapabilities(
        pon = o.optBoolean("pon", false),
        zteSqm = o.optBoolean("zte_sqm", false),
        syncdial = o.optBoolean("syncdial", false),
        mwan3 = o.optBoolean("mwan3", false),
        upnp = o.optBoolean("upnp", true),
        wifi = o.optBoolean("wifi", true),
        safeTx = o.optBoolean("safe_tx", true)
    )

    suspend fun fetchCapabilities(profile: RouterProfile): RouterCapabilities {
        val res = requestJson(profile, "/v1/capabilities")
        return parseCaps(res.optJSONObject("capabilities") ?: JSONObject())
    }

    suspend fun fetchOverview(profile: RouterProfile): OverviewState {
        val o = requestJson(profile, "/v1/overview", timeoutMs = 4500)
        return parseOverview(o)
    }

    internal fun parseOverview(o: JSONObject): OverviewState {
        val linksArr = o.optJSONArray("wan_links") ?: JSONArray()
        val links = (0 until linksArr.length()).map { i ->
            val l = linksArr.getJSONObject(i)
            WanLinkInfo(
                name = l.optString("name"),
                device = l.optString("device"),
                ipv4 = l.optString("ipv4"),
                up = l.optBoolean("up"),
                rxMbps = l.optDouble("rx_mbps", 0.0),
                txMbps = l.optDouble("tx_mbps", 0.0),
                sharePct = l.optInt("share_pct", 0)
            )
        }
        val ponObj = o.optJSONObject("pon") ?: JSONObject()
        val pon = parsePonInfo(ponObj)

        val portsArr = o.optJSONArray("ports") ?: JSONArray()
        val ports = (0 until portsArr.length()).map { i ->
            val p = portsArr.getJSONObject(i)
            PhysicalPortInfo(
                id = p.optString("id"),
                label = p.optString("label"),
                role = p.optString("role", "LAN"),
                up = p.optBoolean("up"),
                speedMbps = p.optInt("speed_mbps", 0),
                statusText = p.optString("status_text", "空闲"),
                degraded = p.optBoolean("degraded", false)
            )
        }
        val txObj = o.optJSONObject("safe_tx") ?: JSONObject()
        val safeTx = SafeTxStatus(
            active = txObj.optBoolean("active", false),
            txId = txObj.optString("tx_id"),
            description = txObj.optString("description"),
            remainingSec = txObj.optInt("remaining_sec", 0),
            lastRollback = txObj.optString("last_rollback"),
            lastRollTime = txObj.optLong("last_roll_time", 0L)
        )

        return OverviewState(
            clientOnLan = o.optBoolean("client_on_lan", true),
            clientOnWifiAp = o.optBoolean("client_on_wifi_ap", false),
            model = o.optString("model", "ZWRT Router"),
            hostname = o.optString("hostname", "ZWRT"),
            uptimeText = o.optString("uptime_text", "-"),
            cpuPct = o.optInt("cpu_pct", 0),
            memPct = o.optInt("mem_pct", 0),
            tcpCca = o.optString("tcp_cca", "CUBIC"),
            rxMbps = o.optDouble("rx_mbps", 0.0),
            txMbps = o.optDouble("tx_mbps", 0.0),
            wanSummary = o.optString("wan_summary", "宽带接入"),
            primaryWanIp = o.optString("primary_wan_ip"),
            wanLinks = links,
            pon = pon,
            ports = ports,
            lanIp = o.optString("lan_ip", "10.0.0.1"),
            dhcpOn = o.optBoolean("dhcp_on", true),
            staticLeaseCnt = o.optInt("static_lease_cnt", 0),
            onlineClients = o.optInt("online_clients", 0),
            newClients = o.optInt("new_clients", 0),
            wifiSsid = o.optString("wifi_ssid"),
            dualBandMerge = o.optBoolean("dual_band_merge", false),
            guestOn = o.optBoolean("guest_on", false),
            guestBandLabel = o.optString("guest_band_label", "已关闭"),
            sqmEnabled = o.optBoolean("sqm_enabled", false),
            sqmDownMbps = o.optInt("sqm_down_mbps", 1000),
            sqmUpMbps = o.optInt("sqm_up_mbps", 100),
            sqmProfile = o.optString("sqm_profile", "smart"),
            offloadingType = o.optString("offloading_type", "2"),
            fullcone = o.optBoolean("fullcone", true),
            forwardCount = o.optInt("forward_count", 0),
            meshEnabled = o.optBoolean("mesh_enabled", false),
            meshNodeCount = o.optInt("mesh_node_count", 1),
            safeTx = safeTx
        )
    }

    private fun parsePonInfo(p: JSONObject) = PonOpticalInfo(
        present = p.optBoolean("present", false),
        model = p.optString("model"),
        mode = p.optString("mode", "xgpon"),
        state = p.optString("state", "-"),
        authState = p.optString("auth_state"),
        loid = p.optString("loid"),
        sn = p.optString("sn"),
        rxDbm = p.optDouble("rx_dbm", 0.0),
        txDbm = p.optDouble("tx_dbm", 0.0),
        tempC = p.optDouble("temp_c", 0.0),
        health = p.optString("health", "ok"),
        alertText = p.optString("alert_text")
    )

    suspend fun fetchClients(profile: RouterProfile, forceRefresh: Boolean = false): List<ClientDevice> {
        val q = if (forceRefresh) "?refresh=1" else ""
        val o = requestJson(profile, "/v1/clients$q")
        return parseClientsArray(o.optJSONArray("clients"))
    }

    internal fun parseClientsArray(arr: JSONArray?): List<ClientDevice> {
        val a = arr ?: return emptyList()
        return (0 until a.length()).map { i ->
            val c = a.getJSONObject(i)
            ClientDevice(
                mac = c.optString("mac"),
                name = c.optString("name"),
                hostname = c.optString("hostname"),
                ip = c.optString("ip"),
                band = c.optString("band"),
                connType = c.optString("conn_type"),
                rssiDbm = c.optInt("rssi_dbm", 0),
                bitrateText = c.optString("bitrate_text"),
                online = c.optBoolean("online", false),
                staticIp = c.optBoolean("static_ip", false),
                isNew = c.optBoolean("is_new", false),
                blocked = c.optBoolean("blocked", false),
                downLimitMbps = c.optInt("down_limit_mbps", 0),
                upLimitMbps = c.optInt("up_limit_mbps", 0),
                guardEnabled = c.optBoolean("guard_enabled", false),
                guardTime = c.optString("guard_time", "22:30-07:00")
            )
        }
    }

    suspend fun postClientAction(profile: RouterProfile, payload: JSONObject) {
        requestJson(profile, "/v1/clients/action", "POST", payload)
    }

    suspend fun toggleGuestWifiQuick(profile: RouterProfile, enabled: Boolean) {
        requestJson(profile, "/v1/wifi/guest-quick", "POST", JSONObject().put("enabled", enabled))
    }

    suspend fun confirmSafeTx(profile: RouterProfile, txId: String) {
        requestJson(profile, "/v1/tx/confirm", "POST", JSONObject().put("tx_id", txId))
    }

    suspend fun rollbackSafeTx(profile: RouterProfile, txId: String) {
        requestJson(profile, "/v1/tx/rollback", "POST", JSONObject().put("tx_id", txId))
    }

    private fun parseMutationRes(o: JSONObject) = SaveMutationResult(
        ok = o.optBoolean("ok", false),
        safeApply = o.optBoolean("safe_apply", false),
        txId = o.optString("tx_id"),
        expiresIn = o.optInt("expires_in", 0),
        error = o.optString("error")
    )

    // --- WAN ---
    suspend fun fetchWan(profile: RouterProfile): WanFullConfig {
        val o = requestJson(profile, "/v1/network/wan")
        fun parseLine(w: JSONObject?) = if (w == null) WanLineForm() else WanLineForm(
            proto = w.optString("proto", "pppoe"),
            pppoeUser = w.optString("pppoe_user"),
            pppoePass = w.optString("pppoe_pass"),
            staticIp = w.optString("static_ip"),
            staticMask = w.optString("static_mask", "255.255.255.0"),
            staticGw = w.optString("static_gw"),
            vlanEnable = w.optBoolean("vlan_enable", false),
            vlanId = w.optInt("vlan_id", 41),
            mtu = w.optInt("mtu", 1492),
            ipv6Mode = w.optString("ipv6_mode", "dhcpv6_pd"),
            dnsMode = w.optString("dns_mode", "auto"),
            dns1 = w.optString("dns1", "223.5.5.5"),
            dns2 = w.optString("dns2", "119.29.29.29"),
            multidialEnable = w.optBoolean("multidial_enable", false),
            multidialCount = w.optInt("multidial_count", 2),
            multidialMinOnline = w.optInt("multidial_min_online", 1)
        )
        val pol = o.optJSONObject("mwan_policy") ?: JSONObject()
        return WanFullConfig(
            wanArch = o.optString("wan_arch", "single"),
            wan2PhysPort = o.optString("wan2_phys_port", "LAN1"),
            wan1 = parseLine(o.optJSONObject("wan1")),
            wan2 = parseLine(o.optJSONObject("wan2")),
            balanceMode = pol.optString("mode", "balance"),
            wan1Weight = pol.optInt("wan1_weight", 1),
            wan2Weight = pol.optInt("wan2_weight", 1),
            stickyHttps = pol.optBoolean("sticky_https", true)
        )
    }

    suspend fun saveWan(profile: RouterProfile, cfg: WanFullConfig, safeApply: Boolean): SaveMutationResult {
        fun lineJson(w: WanLineForm) = JSONObject().apply {
            put("proto", w.proto)
            put("pppoe_user", w.pppoeUser)
            put("pppoe_pass", w.pppoePass)
            put("static_ip", w.staticIp)
            put("static_mask", w.staticMask)
            put("static_gw", w.staticGw)
            put("vlan_enable", w.vlanEnable)
            put("vlan_id", w.vlanId)
            put("mtu", w.mtu)
            put("ipv6_mode", w.ipv6Mode)
            put("dns_mode", w.dnsMode)
            put("dns1", w.dns1)
            put("dns2", w.dns2)
            put("multidial_enable", w.multidialEnable)
            put("multidial_count", w.multidialCount)
            put("multidial_min_online", w.multidialMinOnline)
        }
        val body = JSONObject().apply {
            put("safe_apply", safeApply)
            put("wan_arch", cfg.wanArch)
            put("wan2_phys_port", cfg.wan2PhysPort)
            put("wan1", lineJson(cfg.wan1))
            put("wan2", lineJson(cfg.wan2))
            put("mwan_policy", JSONObject().apply {
                put("mode", cfg.balanceMode)
                put("wan1_weight", cfg.wan1Weight)
                put("wan2_weight", cfg.wan2Weight)
                put("sticky_https", cfg.stickyHttps)
            })
        }
        return parseMutationRes(requestJson(profile, "/v1/network/wan", "PUT", body))
    }

    // --- PON ---
    suspend fun fetchPon(profile: RouterProfile): PonFormConfig {
        val o = requestJson(profile, "/v1/network/pon")
        return PonFormConfig(
            optical = parsePonInfo(o.optJSONObject("optical") ?: JSONObject()),
            mode = o.optString("mode", "xgpon"),
            loid = o.optString("loid"),
            loidPass = o.optString("loid_pass"),
            sn = o.optString("sn"),
            enhSecMode = o.optString("enh_sec_mode", "auto"),
            mcastGem = o.optString("mcast_gem", "auto"),
            iptvEnable = o.optBoolean("iptv_enable", false),
            iptvVlan = o.optInt("iptv_vlan", 43),
            mcastVlan = o.optInt("mcast_vlan", 50),
            iptvPort = o.optString("iptv_port", "LAN3")
        )
    }

    suspend fun savePon(profile: RouterProfile, cfg: PonFormConfig, safeApply: Boolean): SaveMutationResult {
        val body = JSONObject().apply {
            put("safe_apply", safeApply)
            put("mode", cfg.mode)
            put("loid", cfg.loid)
            put("loid_pass", cfg.loidPass)
            put("sn", cfg.sn)
            put("enh_sec_mode", cfg.enhSecMode)
            put("mcast_gem", cfg.mcastGem)
            put("iptv_enable", cfg.iptvEnable)
            put("iptv_port", cfg.iptvPort)
            put("iptv_vlan", cfg.iptvVlan)
            put("mcast_vlan", cfg.mcastVlan)
        }
        return parseMutationRes(requestJson(profile, "/v1/network/pon", "PUT", body))
    }

    // --- LAN ---
    suspend fun fetchLan(profile: RouterProfile): LanFormConfig {
        val o = requestJson(profile, "/v1/network/lan")
        val arr = o.optJSONArray("static_leases") ?: JSONArray()
        val leases = (0 until arr.length()).map { i ->
            val l = arr.getJSONObject(i)
            StaticLeaseItem(l.optString("name"), l.optString("mac"), l.optString("ip"))
        }
        return LanFormConfig(
            ip = o.optString("ip", "10.0.0.1"),
            mask = o.optString("mask", "255.255.255.0"),
            dhcpEnable = o.optBoolean("dhcp_enable", true),
            startOffset = o.optInt("start_offset", 100),
            limitCount = o.optInt("limit_count", 150),
            leaseTime = o.optString("lease_time", "12h"),
            customGw = o.optString("custom_gw"),
            customDns = o.optString("custom_dns"),
            staticLeases = leases
        )
    }

    suspend fun saveLan(profile: RouterProfile, cfg: LanFormConfig, safeApply: Boolean): SaveMutationResult {
        val arr = JSONArray()
        cfg.staticLeases.forEach {
            arr.put(JSONObject().put("name", it.name).put("mac", it.mac).put("ip", it.ip))
        }
        val body = JSONObject().apply {
            put("safe_apply", safeApply)
            put("ip", cfg.ip)
            put("mask", cfg.mask)
            put("dhcp_enable", cfg.dhcpEnable)
            put("start_offset", cfg.startOffset)
            put("limit_count", cfg.limitCount)
            put("lease_time", cfg.leaseTime)
            put("custom_gw", cfg.customGw)
            put("custom_dns", cfg.customDns)
            put("static_leases", arr)
        }
        return parseMutationRes(requestJson(profile, "/v1/network/lan", "PUT", body))
    }

    // --- WI-FI ---
    suspend fun fetchWifi(profile: RouterProfile): WifiFormConfig {
        val o = requestJson(profile, "/v1/network/wifi")
        return WifiFormConfig(
            dualBandMerge = o.optBoolean("dual_band_merge", false),
            ssid5g = o.optString("ssid_5g"),
            pass5g = o.optString("pass_5g"),
            ssid2g = o.optString("ssid_2g"),
            pass2g = o.optString("pass_2g"),
            pwrMode = o.optString("pwr_mode", "100"),
            ch5g = o.optString("ch_5g", "36"),
            bw5g = o.optString("bw_5g", "HE160"),
            ch2g = o.optString("ch_2g", "auto"),
            enc5g = o.optString("enc_5g", "psk2"),
            kvrRoam = o.optBoolean("kvr_roam", false),
            qrMain = o.optString("qr_main"),
            guestOn = o.optBoolean("guest_on", false),
            guestBand = o.optString("guest_band", "dual"),
            guestSsid = o.optString("guest_ssid"),
            guestPass = o.optString("guest_pass", "88888888"),
            guestIsolate = o.optBoolean("guest_isolate", true),
            qrGuest = o.optString("qr_guest")
        )
    }

    suspend fun saveWifi(profile: RouterProfile, cfg: WifiFormConfig, safeApply: Boolean): SaveMutationResult {
        val body = JSONObject().apply {
            put("safe_apply", safeApply)
            put("dual_band_merge", cfg.dualBandMerge)
            put("ssid_5g", cfg.ssid5g)
            put("pass_5g", cfg.pass5g)
            put("ssid_2g", cfg.ssid2g)
            put("pass_2g", cfg.pass2g)
            put("pwr_mode", cfg.pwrMode)
            put("ch_5g", cfg.ch5g)
            put("bw_5g", cfg.bw5g)
            put("ch2g", cfg.ch2g)
            put("ch_2g", cfg.ch2g)
            put("enc_5g", cfg.enc5g)
            put("kvr_roam", cfg.kvrRoam)
            put("guest_on", cfg.guestOn)
            put("guest_band", cfg.guestBand)
            put("guest_ssid", cfg.guestSsid)
            put("guest_pass", cfg.guestPass)
            put("guest_isolate", cfg.guestIsolate)
        }
        return parseMutationRes(requestJson(profile, "/v1/network/wifi", "PUT", body))
    }

    // --- SQM ---
    suspend fun fetchSqm(profile: RouterProfile): SqmFormConfig {
        val o = requestJson(profile, "/v1/network/sqm")
        return SqmFormConfig(
            hasNpu = o.optBoolean("has_npu", true),
            enabled = o.optBoolean("enabled", true),
            passthroughActive = o.optBoolean("passthrough_active", false),
            scene = o.optString("scene", if (o.optString("profile", "smart") == "balanced") "balanced" else "smart"),
            downloadMbps = o.optInt("download_mbps", 1000),
            uploadMbps = o.optInt("upload_mbps", 100),
            profile = o.optString("profile", "smart"),
            dsBtMode = o.optString("ds_bt_mode", "auto"),
            dsBtPct = o.optInt("ds_bt_pct", 65),
            dsBulkPct = o.optInt("ds_bulk_pct", 85),
            dlPipeMode = o.optString("dl_pipe_mode", "plcr"),
            ecnCeMark = o.optBoolean("ecn_ce_mark", true),
            ecnCirPct = o.optInt("ecn_cir_pct", 85),
            pcqDownPirMbps = o.optInt("pcq_down_pir_mbps", 0),
            pcqUpPirMbps = o.optInt("pcq_up_pir_mbps", 0),
            autorate = o.optBoolean("autorate", false),
            reflectors = o.optString("reflectors"),
            minPct = o.optInt("min_pct", 35),
            maxPct = o.optInt("max_pct", 105),
            enableOafDb = o.optBoolean("enable_oaf_db", true),
            oafDbPresent = o.optBoolean("oaf_db_present", true)
        )
    }

    suspend fun saveSqm(profile: RouterProfile, cfg: SqmFormConfig): SaveMutationResult {
        val body = JSONObject().apply {
            put("enabled", cfg.enabled)
            put("scene", cfg.scene)
            put("download_mbps", cfg.downloadMbps)
            put("upload_mbps", cfg.uploadMbps)
            put("profile", cfg.profile)
            put("ds_bt_mode", cfg.dsBtMode)
            put("ds_bt_pct", cfg.dsBtPct)
            put("ds_bulk_pct", cfg.dsBulkPct)
            put("dl_pipe_mode", cfg.dlPipeMode)
            put("ecn_ce_mark", cfg.ecnCeMark)
            put("pcq_down_pir_mbps", cfg.pcqDownPirMbps)
            put("pcq_up_pir_mbps", cfg.pcqUpPirMbps)
            put("autorate", cfg.autorate)
            put("reflectors", cfg.reflectors)
            put("min_pct", cfg.minPct)
            put("max_pct", cfg.maxPct)
            put("enable_oaf_db", cfg.enableOafDb)
        }
        return parseMutationRes(requestJson(profile, "/v1/network/sqm", "PUT", body))
    }

    // --- FIREWALL ---
    suspend fun fetchFirewall(profile: RouterProfile): FirewallFormConfig {
        val o = requestJson(profile, "/v1/network/firewall")
        val fArr = o.optJSONArray("forwards") ?: JSONArray()
        val forwards = (0 until fArr.length()).map { i ->
            val f = fArr.getJSONObject(i)
            PortForwardRule(
                name = f.optString("name"),
                proto = f.optString("proto", "tcp udp"),
                srcDport = f.optString("src_dport"),
                destIp = f.optString("dest_ip"),
                destPort = f.optString("dest_port"),
                reflection = f.optBoolean("reflection", true),
                reflectionSrc = f.optString("reflection_src", "internal"),
                enabled = f.optBoolean("enabled", true)
            )
        }
        val sArr = o.optJSONArray("snats") ?: JSONArray()
        val snats = (0 until sArr.length()).map { i ->
            val s = sArr.getJSONObject(i)
            SnatRuleItem(
                name = s.optString("name"),
                srcIp = s.optString("src_ip"),
                target = s.optString("target", "MASQUERADE"),
                snatIp = s.optString("snat_ip")
            )
        }
        val uArr = o.optJSONArray("upnp_leases") ?: JSONArray()
        val upnps = (0 until uArr.length()).map { i ->
            val u = uArr.getJSONObject(i)
            UpnpLeaseItem(u.optString("desc"), u.optString("proto"), u.optString("ext_port"), u.optString("dst"))
        }
        return FirewallFormConfig(
            offloadingType = o.optString("offloading_type", "2"),
            fullcone = o.optBoolean("fullcone", true),
            fullcone6 = o.optBoolean("fullcone6", false),
            synfloodProtect = o.optBoolean("synflood_protect", true),
            dropInvalid = o.optBoolean("drop_invalid", false),
            tcpcca = o.optString("tcpcca", "cubic"),
            wanMasq = o.optBoolean("wan_masq", true),
            wanMasq6 = o.optBoolean("wan_masq6", false),
            wanMtuFix = o.optBoolean("wan_mtu_fix", true),
            allowWanPing = o.optBoolean("allow_wan_ping", false),
            forwards = forwards,
            snats = snats,
            upnpOn = o.optBoolean("upnp_on", true),
            upnpLeases = upnps
        )
    }

    suspend fun saveFirewall(profile: RouterProfile, cfg: FirewallFormConfig, safeApply: Boolean): SaveMutationResult {
        val fArr = JSONArray()
        cfg.forwards.forEach { f ->
            fArr.put(JSONObject().apply {
                put("name", f.name)
                put("proto", f.proto)
                put("src_dport", f.srcDport)
                put("dest_ip", f.destIp)
                put("dest_port", f.destPort)
                put("reflection", f.reflection)
                put("reflection_src", f.reflectionSrc)
                put("enabled", f.enabled)
            })
        }
        val sArr = JSONArray()
        cfg.snats.forEach { s ->
            sArr.put(JSONObject().apply {
                put("name", s.name)
                put("src_ip", s.srcIp)
                put("target", s.target)
                put("snat_ip", s.snatIp)
            })
        }
        val body = JSONObject().apply {
            put("safe_apply", safeApply)
            put("offloading_type", cfg.offloadingType)
            put("fullcone", cfg.fullcone)
            put("fullcone6", cfg.fullcone6)
            put("synflood_protect", cfg.synfloodProtect)
            put("drop_invalid", cfg.dropInvalid)
            put("tcpcca", cfg.tcpcca)
            put("wan_masq", cfg.wanMasq)
            put("wan_masq6", cfg.wanMasq6)
            put("wan_mtu_fix", cfg.wanMtuFix)
            put("allow_wan_ping", cfg.allowWanPing)
            put("forwards", fArr)
            put("snats", sArr)
            put("upnp_on", cfg.upnpOn)
        }
        return parseMutationRes(requestJson(profile, "/v1/network/firewall", "PUT", body))
    }

    // --- DEEP 15-ITEM HEALTH CHECK & ONE-KEY OPTIMIZE ---
    suspend fun fetchHealthCheck(profile: RouterProfile): HealthCheckResult {
        val o = requestJson(profile, "/v1/toolbox/health", timeoutMs = 12000)
        val itemsArr = o.optJSONArray("items") ?: JSONArray()
        val deepItems = (0 until itemsArr.length()).map { i ->
            val it = itemsArr.getJSONObject(i)
            DeepHealthCheckItem(
                id = it.optString("id"),
                domain = it.optString("domain", "系统检测"),
                title = it.optString("title"),
                status = it.optString("status", "ok"),
                valueText = it.optString("value_text"),
                detail = it.optString("detail"),
                optimizable = it.optBoolean("optimizable", false)
            )
        }
        val arr = o.optJSONArray("checks") ?: JSONArray()
        val list = (0 until arr.length()).map { i ->
            val c = arr.getJSONObject(i)
            Triple(c.optString("title"), c.optString("status"), c.optString("detail"))
        }
        return HealthCheckResult(
            score = o.optInt("score", 95),
            optimizableCount = o.optInt("optimizable_count", 0),
            items = deepItems,
            checks = list
        )
    }

    suspend fun optimizeHealthIssues(profile: RouterProfile): List<String> {
        val o = requestJson(profile, "/v1/toolbox/health/optimize", "POST", JSONObject(), timeoutMs = 10000)
        val arr = o.optJSONArray("applied") ?: JSONArray()
        return (0 until arr.length()).map { arr.optString(it) }
    }

    // --- CELLULAR-Z GRADE WI-FI SPECTRUM ---
    suspend fun fetchWifiSpectrum(profile: RouterProfile, force: Boolean): WifiSpectrumPayload {
        val q = if (force) "?force=1" else ""
        val o = requestJson(profile, "/v1/wifi/spectrum$q", timeoutMs = 12000)
        val c = o.optJSONObject("connected") ?: JSONObject()
        val txBr = c.optInt("tx_bitrate_mbps", 0)
        val rxBr = c.optInt("rx_bitrate_mbps", 0)
        val conn = ConnectedLinkInfo(
            phoneIpv4 = c.optString("client_ip"),
            apSsid = c.optString("ap_ssid"),
            apBssid = c.optString("ap_bssid"),
            band = c.optString("band", "5G"),
            freqMhz = c.optInt("freq_mhz", 5180),
            channel = c.optInt("channel", 36),
            bandwidthMhz = c.optInt("bandwidth_mhz", 160),
            rssiDbm = c.optInt("rssi_dbm", -55),
            linkSpeedMbps = maxOf(txBr, rxBr).let { if (it > 0) it else 1200 },
            noiseDbm = c.optInt("noise_dbm", -92),
            busyPct = c.optInt("busy_pct", 1),
            standard = c.optString("standard", "802.11AX"),
            wifiGen = c.optInt("wifi_gen", 6),
            security = c.optString("security", "WPA2-PSK"),
            gatewayIp = c.optString("gateway_ip", "10.0.0.1"),
            dnsIp = c.optString("dns_ip", "10.0.0.1"),
            publicWanIp = c.optString("public_wan_ip")
        )
        val arr = o.optJSONArray("aps") ?: JSONArray()
        val aps = (0 until arr.length()).map { i ->
            val a = arr.getJSONObject(i)
            SpectrumApEntry(
                ssid = a.optString("ssid"),
                bssid = a.optString("bssid"),
                band = a.optString("band", "2.4G"),
                freqMhz = a.optInt("freq_mhz", 2412),
                primaryChannel = a.optInt("primary_channel", 1),
                centerChannel = a.optInt("center_channel", a.optInt("primary_channel", 1)),
                bandwidthMhz = a.optInt("bandwidth_mhz", 20),
                signalDbm = a.optInt("signal_dbm", -85),
                standard = a.optString("standard", "802.11AX"),
                wifiGen = a.optInt("wifi_gen", 6),
                security = a.optString("security", "WPA2-PSK"),
                isSelfAp = a.optBoolean("is_self_ap", false),
                isConnected = a.optBoolean("is_connected", false)
            )
        }
        return WifiSpectrumPayload(
            connected = conn,
            aps = aps,
            bestCh2g = o.optInt("best_ch_2g", 11),
            bestCh5g = o.optInt("best_ch_5g", 36),
            radio2gNoise = o.optInt("radio_2g_noise", -91),
            radio2gBusy = o.optInt("radio_2g_busy", 2),
            radio5gNoise = o.optInt("radio_5g_noise", -92),
            radio5gBusy = o.optInt("radio_5g_busy", 1)
        )
    }

    suspend fun applyOptimalChannel(profile: RouterProfile, ch2g: Int, ch5g: Int) {
        val body = JSONObject().put("ch_2g", ch2g).put("ch_5g", ch5g)
        requestJson(profile, "/v1/wifi/optimize-channel", "POST", body)
    }

    // --- ZTE SEGMENTED SPEEDTEST (PHONE <-> ROUTER & ROUTER <-> INTERNET) ---
    suspend fun measureLanRttAndJitter(profile: RouterProfile): Pair<Double, Double> = withContext(Dispatchers.IO) {
        val (base, _) = resolveBestChannel(profile, forceProbe = false)
        val rtts = mutableListOf<Double>()
        repeat(6) {
            val (ok, ms) = rawPing(base, 1500)
            if (ok) rtts.add(ms.toDouble())
        }
        if (rtts.isEmpty()) return@withContext (3.0 to 0.8)
        val avg = Math.round((rtts.average()) * 10.0) / 10.0
        val jit = if (rtts.size >= 2) {
            val diffs = (1 until rtts.size).map { kotlin.math.abs(rtts[it] - rtts[it - 1]) }
            Math.round((diffs.average()) * 10.0) / 10.0
        } else 0.5
        avg to jit
    }

    suspend fun benchmarkLanDownload(
        profile: RouterProfile,
        durationMs: Long = 3500L,
        onProgress: (Double) -> Unit
    ): Double = withContext(Dispatchers.IO) {
        val (base, _) = resolveBestChannel(profile, forceProbe = false)
        val tStart = System.currentTimeMillis()
        val totalBytes = AtomicLong(0L)
        val samples = mutableListOf<Double>()

        coroutineScope {
            // 4 parallel TCP streams to saturate Wi-Fi 6 HE160 1000~1800 Mbps air-link
            val workers = (0 until 4).map { idx ->
                async(Dispatchers.IO) {
                    val buf = ByteArray(128 * 1024)
                    while (System.currentTimeMillis() - tStart < durationMs) {
                        val conn = openConn("$base/v1/speedtest/lan-down?mb=64&w=$idx&t=${System.nanoTime()}", "GET", profile.token, 6000)
                        try {
                            conn.inputStream.use { ins ->
                                while (System.currentTimeMillis() - tStart < durationMs) {
                                    val n = ins.read(buf)
                                    if (n <= 0) break
                                    totalBytes.addAndGet(n.toLong())
                                }
                            }
                        } catch (_: Exception) {
                            break
                        } finally {
                            conn.disconnect()
                        }
                    }
                }
            }
            var lastTick = tStart
            var lastBytes = 0L
            while (System.currentTimeMillis() - tStart < durationMs) {
                kotlinx.coroutines.delay(260)
                val now = System.currentTimeMillis()
                val cur = totalBytes.get()
                val dt = ((now - lastTick) / 1000.0).coerceAtLeast(0.05)
                val mbps = Math.round(((cur - lastBytes) * 8.0 / (dt * 1_000_000.0)) * 10.0) / 10.0
                samples.add(mbps)
                onProgress(mbps)
                lastBytes = cur
                lastTick = now
            }
            workers.forEach { runCatching { it.await() } }
        }
        val elapsed = ((System.currentTimeMillis() - tStart) / 1000.0).coerceAtLeast(0.1)
        val rawAvg = Math.round((totalBytes.get() * 8.0 / (elapsed * 1_000_000.0)) * 10.0) / 10.0
        if (samples.size >= 4) {
            val steady = Math.round((samples.drop(2).average()) * 10.0) / 10.0
            maxOf(rawAvg, steady)
        } else rawAvg
    }

    suspend fun benchmarkLanUpload(
        profile: RouterProfile,
        durationMs: Long = 2800L,
        onProgress: (Double) -> Unit
    ): Double = withContext(Dispatchers.IO) {
        val (base, _) = resolveBestChannel(profile, forceProbe = false)
        val tStart = System.currentTimeMillis()
        val totalSent = AtomicLong(0L)
        val samples = mutableListOf<Double>()

        coroutineScope {
            val workers = (0 until 3).map {
                async(Dispatchers.IO) {
                    val chunk = ByteArray(128 * 1024) { (it and 0xff).toByte() }
                    while (System.currentTimeMillis() - tStart < durationMs) {
                        val conn = openConn("$base/v1/speedtest/lan-up", "POST", profile.token, 6000)
                        conn.setChunkedStreamingMode(128 * 1024)
                        try {
                            conn.outputStream.use { os ->
                                var batch = 0
                                while (System.currentTimeMillis() - tStart < durationMs && batch < 192) {
                                    os.write(chunk)
                                    totalSent.addAndGet(chunk.size.toLong())
                                    batch++
                                }
                                os.flush()
                            }
                            conn.responseCode
                        } catch (_: Exception) {
                            break
                        } finally {
                            conn.disconnect()
                        }
                    }
                }
            }
            var lastTick = tStart
            var lastSent = 0L
            while (System.currentTimeMillis() - tStart < durationMs) {
                kotlinx.coroutines.delay(260)
                val now = System.currentTimeMillis()
                val cur = totalSent.get()
                val dt = ((now - lastTick) / 1000.0).coerceAtLeast(0.05)
                val mbps = Math.round(((cur - lastSent) * 8.0 / (dt * 1_000_000.0)) * 10.0) / 10.0
                samples.add(mbps)
                onProgress(mbps)
                lastSent = cur
                lastTick = now
            }
            workers.forEach { runCatching { it.await() } }
        }
        val elapsed = ((System.currentTimeMillis() - tStart) / 1000.0).coerceAtLeast(0.1)
        val rawAvg = Math.round((totalSent.get() * 8.0 / (elapsed * 1_000_000.0)) * 10.0) / 10.0
        if (samples.size >= 3) {
            val steady = Math.round((samples.drop(1).average()) * 10.0) / 10.0
            maxOf(rawAvg, steady)
        } else rawAvg
    }

    suspend fun startWanSpeedJob(profile: RouterProfile) {
        requestJson(profile, "/v1/speedtest/wan-start", "POST", JSONObject())
    }

    suspend fun pollWanSpeedJob(profile: RouterProfile): WanSpeedPollState {
        val o = requestJson(profile, "/v1/speedtest/wan-status", timeoutMs = 4500)
        val s = o.optJSONObject("state") ?: JSONObject()
        val cArr = s.optJSONArray("curve") ?: JSONArray()
        val curve = (0 until cArr.length()).map { cArr.optDouble(it, 0.0).toFloat() }
        return WanSpeedPollState(
            running = s.optBoolean("running", false),
            phase = s.optString("phase", "idle"),
            progressPct = s.optInt("progress_pct", 0),
            nodeName = s.optString("node_name", "国内多线千兆节点"),
            currentMbps = s.optDouble("current_mbps", 0.0),
            downAvgMbps = s.optDouble("down_avg_mbps", 0.0),
            downPeakMbps = s.optDouble("down_peak_mbps", 0.0),
            upAvgMbps = s.optDouble("up_avg_mbps", 0.0),
            latencyMs = s.optDouble("latency_ms", 0.0),
            jitterMs = s.optDouble("jitter_ms", 0.0),
            lossPct = s.optInt("loss_pct", 0),
            curve = curve,
            error = s.optString("error")
        )
    }

    suspend fun stopWanSpeedJob(profile: RouterProfile) {
        runCatching { requestJson(profile, "/v1/speedtest/wan-stop", "POST", JSONObject()) }
    }

    suspend fun runPingDiag(profile: RouterProfile, target: String, mode: String): String {
        val body = JSONObject().put("target", target).put("mode", mode)
        val o = requestJson(profile, "/v1/toolbox/ping", "POST", body, timeoutMs = 12000)
        return o.optString("output", "无输出")
    }

    suspend fun fetchChannels(profile: RouterProfile): List<String> {
        val o = requestJson(profile, "/v1/toolbox/channels")
        val arr = o.optJSONArray("radios") ?: JSONArray()
        return (0 until arr.length()).map { i ->
            val r = arr.getJSONObject(i)
            "${r.optString("band")} (${r.optString("ssid")}): 信道 ${r.optString("channel")} · 功率 ${r.optString("txpower")}"
        }
    }

    suspend fun fetchConnections(profile: RouterProfile): Pair<String, List<String>> {
        val o = requestJson(profile, "/v1/toolbox/connections")
        val summary = "活跃连接: ${o.optInt("total")} / ${o.optInt("max")} (硬件卸载 ${o.optInt("offloaded")} 条)"
        val arr = o.optJSONArray("flows") ?: JSONArray()
        val flows = (0 until arr.length()).map { arr.optString(it) }
        return summary to flows
    }

    suspend fun fetchSystemTools(profile: RouterProfile): SystemToolsState {
        val o = requestJson(profile, "/v1/toolbox/system")
        val gArr = o.optJSONArray("avail_governors") ?: JSONArray()
        val govs = (0 until gArr.length()).map { gArr.optString(it) }.ifEmpty {
            listOf("schedutil", "performance", "powersave")
        }
        return SystemToolsState(
            cpuGovernor = o.optString("cpu_governor", "schedutil"),
            availGovernors = govs,
            ledOn = o.optBoolean("led_on", true),
            rebootCronOn = o.optBoolean("reboot_cron_on", false),
            rebootCronTime = o.optString("reboot_cron_time", "04:30")
        )
    }

    suspend fun postSystemTools(profile: RouterProfile, body: JSONObject) {
        requestJson(profile, "/v1/toolbox/system", "POST", body)
    }

    suspend fun downloadBackupBytes(profile: RouterProfile): ByteArray = withContext(Dispatchers.IO) {
        val (base, _) = resolveBestChannel(profile, forceProbe = false)
        val conn = openConn("$base/v1/toolbox/backup", "GET", profile.token, 15000)
        if (conn.responseCode != 200) throw IllegalStateException("导出备份失败")
        val bos = ByteArrayOutputStream()
        conn.inputStream.use { it.copyTo(bos) }
        conn.disconnect()
        bos.toByteArray()
    }

    suspend fun fetchPlugins(profile: RouterProfile): List<PluginServiceInfo> {
        val o = requestJson(profile, "/v1/plugins")
        return parsePluginsArray(o.optJSONArray("plugins"))
    }

    internal fun parsePluginsArray(arr: JSONArray?): List<PluginServiceInfo> {
        val a = arr ?: return emptyList()
        return (0 until a.length()).map { i ->
            val p = a.getJSONObject(i)
            PluginServiceInfo(
                id = p.optString("id"),
                name = p.optString("name"),
                category = p.optString("category"),
                running = p.optBoolean("running"),
                summary = p.optString("summary"),
                hasService = p.optBoolean("has_service", true),
                luciPath = p.optString("luci_path"),
                webPort = p.optInt("web_port", 0)
            )
        }
    }

    suspend fun togglePlugin(profile: RouterProfile, id: String, enabled: Boolean) {
        requestJson(profile, "/v1/plugins/toggle", "POST", JSONObject().put("id", id).put("enabled", enabled))
    }

    suspend fun fetchLuciSso(profile: RouterProfile): LuciSsoTicket {
        val reqBody = JSONObject().apply {
            put("username", profile.username.ifBlank { "root" })
            if (profile.savedPassword.isNotBlank()) {
                put("password", profile.savedPassword)
            }
        }
        val o = requestJson(profile, "/v1/luci/sso", "POST", reqBody, timeoutMs = 8000)
        return LuciSsoTicket(
            sid = o.optString("sid"),
            cookieName = o.optString("cookie_name", "sysauth_http").ifBlank { "sysauth_http" },
            luciPort = o.optInt("luci_port", 80).coerceIn(1, 65535),
            luciHttps = o.optBoolean("luci_https", false)
        )
    }


    suspend fun fetchExtensionDetail(profile: RouterProfile, pluginId: String): ExtensionDetailPayload {
        val encoded = java.net.URLEncoder.encode(pluginId, "UTF-8")
        val o = requestJson(profile, "/v1/extensions/detail?id=$encoded", timeoutMs = 9000)
        val kind = o.optString("kind", "generic")
        val data = o.optJSONObject("data") ?: JSONObject()

        val pwData = if (kind == "passwall2") {
            val nodesArr = data.optJSONArray("nodes") ?: JSONArray()
            val nodes = (0 until nodesArr.length()).map { i ->
                val n = nodesArr.getJSONObject(i)
                PasswallNodeOption(
                    id = n.optString("id"),
                    label = n.optString("label"),
                    remarks = n.optString("remarks"),
                    protocol = n.optString("protocol"),
                    type = n.optString("type"),
                    address = n.optString("address")
                )
            }
            val shuntArr = data.optJSONArray("shunt_rules") ?: JSONArray()
            val shunts = (0 until shuntArr.length()).map { i ->
                val r = shuntArr.getJSONObject(i)
                PasswallShuntRuleItem(
                    key = r.optString("key"),
                    label = r.optString("label"),
                    value = r.optString("value")
                )
            }
            val subArr = data.optJSONArray("subscriptions") ?: JSONArray()
            val subs = (0 until subArr.length()).map { i ->
                val s = subArr.getJSONObject(i)
                PasswallSubItem(
                    id = s.optString("id"),
                    remark = s.optString("remark"),
                    hasUrl = s.optBoolean("has_url", false)
                )
            }
            PasswallNativeData(
                enabled = data.optBoolean("enabled", false),
                node = data.optString("node"),
                localhostProxy = data.optBoolean("localhost_proxy", true),
                clientProxy = data.optBoolean("client_proxy", true),
                socksEnabled = data.optBoolean("socks_enabled", false),
                remoteDns = data.optString("remote_dns", "1.1.1.1"),
                shuntNodeId = data.optString("shunt_node_id"),
                shuntRules = shunts,
                nodes = nodes,
                subscriptions = subs
            )
        } else null

        val gatelyData = if (kind == "gately") {
            GatelyNativeData(
                listen = data.optString("listen", ":16680"),
                httpsListen = data.optString("https_listen"),
                forceHttps = data.optBoolean("force_https", false),
                lanOnly = data.optBoolean("lan_only", false),
                uciPort = data.optString("uci_port"),
                uciSafePath = data.optString("uci_safe_path"),
                effectivePort = data.optInt("effective_port", 16680),
                effectiveHttps = data.optBoolean("effective_https", false),
                effectivePath = data.optString("effective_path", "/")
            )
        } else null

        val formData = if (kind == "uci_form") {
            val fArr = data.optJSONArray("fields") ?: JSONArray()
            val fields = (0 until fArr.length()).map { i ->
                val f = fArr.getJSONObject(i)
                UciFormField(
                    key = f.optString("key"),
                    label = f.optString("label"),
                    type = f.optString("type", "text"),
                    value = f.optString("value")
                )
            }
            UciFormNativeData(
                hint = data.optString("hint"),
                section = data.optString("section"),
                hasTestPush = data.optBoolean("has_test_push", false),
                fields = fields
            )
        } else null

        return ExtensionDetailPayload(
            id = o.optString("id", pluginId),
            name = o.optString("name", pluginId),
            summary = o.optString("summary"),
            luciPath = o.optString("luci_path"),
            hasService = o.optBoolean("has_service", true),
            running = o.optBoolean("running", false),
            bootEnabled = o.optBoolean("boot_enabled", false),
            pid = o.optInt("pid", 0),
            rssKb = o.optLong("rss_kb", 0L),
            webPort = o.optInt("web_port", 0),
            webPath = o.optString("web_path", "/"),
            kind = kind,
            passwall = pwData,
            gately = gatelyData,
            uciForm = formData
        )
    }

    suspend fun saveExtensionUci(
        profile: RouterProfile,
        pluginId: String,
        values: Map<String, String>,
        shuntValues: Map<String, String> = emptyMap(),
        section: String = ""
    ): String {
        val vObj = JSONObject().apply { values.forEach { (k, v) -> put(k, v) } }
        val sObj = JSONObject().apply { shuntValues.forEach { (k, v) -> put(k, v) } }
        val body = JSONObject().apply {
            put("id", pluginId)
            put("values", vObj)
            put("shunt_values", sObj)
            put("section", section)
        }
        val res = requestJson(profile, "/v1/extensions/save", "POST", body, timeoutMs = 10000)
        return res.optString("message", "已保存并应用")
    }

    suspend fun runExtensionAction(profile: RouterProfile, pluginId: String, action: String): JSONObject {
        val body = JSONObject().put("id", pluginId).put("action", action)
        return requestJson(profile, "/v1/extensions/action", "POST", body, timeoutMs = 12000)
    }

    // --- OAF / ZOAF v3 PARENTAL CONTROL ---

    suspend fun fetchParentalOverview(profile: RouterProfile): ParentalOverviewPayload {
        val o = requestJson(profile, "/v1/parental/overview", timeoutMs = 8000)

        val catArr = o.optJSONArray("categories") ?: JSONArray()
        val cats = (0 until catArr.length()).map { i ->
            val c = catArr.getJSONObject(i)
            ParentalCategoryItem(
                id = c.optInt("id"),
                name = c.optString("name"),
                appCount = c.optInt("app_count")
            )
        }

        val ruleArr = o.optJSONArray("rules") ?: JSONArray()
        val rules = (0 until ruleArr.length()).map { i ->
            val r = ruleArr.getJSONObject(i)
            val rcArr = r.optJSONArray("cats") ?: JSONArray()
            val rCats = (0 until rcArr.length()).map { rcArr.optInt(it) }
            val rcnArr = r.optJSONArray("cat_names") ?: JSONArray()
            val rCatNames = (0 until rcnArr.length()).map { rcnArr.optString(it) }
            val raArr = r.optJSONArray("apps") ?: JSONArray()
            val rApps = (0 until raArr.length()).map { idx ->
                val a = raArr.getJSONObject(idx)
                ParentalAppRef(
                    id = a.optInt("id"),
                    catId = a.optInt("cat_id"),
                    name = a.optString("name"),
                    col = a.optInt("col", -1),
                    row = a.optInt("row", -1)
                )
            }
            ParentalRuleItem(
                id = r.optString("id"),
                name = r.optString("name"),
                enabled = r.optBoolean("enabled", true),
                mac = r.optString("mac"),
                clientName = r.optString("client_name"),
                clientIp = r.optString("client_ip"),
                clientOnline = r.optBoolean("client_online", false),
                mode = r.optString("mode", "block"),
                targetQueue = r.optInt("target_queue", 1),
                weekdays = r.optString("weekdays", "all"),
                daysMask = r.optInt("days_mask", 0x7f),
                startTime = r.optString("start_time", "00:00"),
                endTime = r.optString("end_time", "24:00"),
                cats = rCats,
                catNames = rCatNames,
                apps = rApps,
                quotaMin = r.optInt("quota_min", 0),
                quotaMb = r.optInt("quota_mb", 0),
                usedSec = r.optInt("used_sec", 0),
                usedMb = r.optInt("used_mb", 0),
                quotaHit = r.optBoolean("quota_hit", false),
                upKbps = r.optInt("up_kbps", 0),
                downKbps = r.optInt("down_kbps", 0),
                quicFallback = r.optBoolean("quic_fallback", true),
                blockDoh = r.optBoolean("block_doh", false),
                active = r.optBoolean("active", false)
            )
        }

        val limArr = o.optJSONArray("app_limits") ?: JSONArray()
        val limits = (0 until limArr.length()).map { i ->
            val l = limArr.getJSONObject(i)
            ParentalAppLimitItem(
                id = l.optString("id"),
                name = l.optString("name"),
                enabled = l.optBoolean("enabled", true),
                mac = l.optString("mac"),
                clientName = l.optString("client_name", "全网所有终端"),
                appId = l.optInt("app_id", 0),
                catId = l.optInt("cat_id", 0),
                targetName = l.optString("target_name"),
                upKbps = l.optInt("up_kbps", 0),
                downKbps = l.optInt("down_kbps", 0)
            )
        }

        val csArr = o.optJSONArray("client_stats") ?: JSONArray()
        val clientStats = (0 until csArr.length()).map { i ->
            val cs = csArr.getJSONObject(i)
            val slArr = cs.optJSONArray("slots") ?: JSONArray()
            val slots = (0 until slArr.length()).map { slArr.optLong(it, 0L) }
            val aArr = cs.optJSONArray("apps") ?: JSONArray()
            val apps = (0 until aArr.length()).map { idx ->
                val a = aArr.getJSONObject(idx)
                ParentalClientAppUsage(
                    appId = a.optInt("app_id"),
                    catId = a.optInt("cat_id"),
                    catName = a.optString("cat_name"),
                    appName = a.optString("app_name"),
                    activeSec = a.optLong("active_sec", 0L),
                    bytes = a.optLong("bytes", 0L),
                    hits = a.optLong("hits", 0L),
                    col = a.optInt("col", -1),
                    row = a.optInt("row", -1)
                )
            }
            ParentalClientStat(
                mac = cs.optString("mac"),
                ip = cs.optString("ip"),
                hostname = cs.optString("hostname"),
                displayName = cs.optString("display_name"),
                online = cs.optBoolean("online", false),
                policy = cs.optString("policy", "none"),
                isP2p = cs.optBoolean("is_p2p", false),
                isPcdn = cs.optBoolean("is_pcdn", false),
                quotaHit = cs.optBoolean("quota_hit", false),
                rxBytes = cs.optLong("rx_bytes", 0L),
                txBytes = cs.optLong("tx_bytes", 0L),
                slots = slots,
                apps = apps
            )
        }

        val taArr = o.optJSONArray("top_apps") ?: JSONArray()
        val topApps = (0 until taArr.length()).map { i ->
            val t = taArr.getJSONObject(i)
            ParentalTopAppHit(
                appId = t.optInt("app_id"),
                catId = t.optInt("cat_id"),
                name = t.optString("name"),
                hits = t.optLong("hits", 0L),
                queue = t.optInt("queue", 0),
                col = t.optInt("col", -1),
                row = t.optInt("row", -1)
            )
        }

        return ParentalOverviewPayload(
            engine = o.optString("engine", "zoaf_npu"),
            oafDbPresent = o.optBoolean("oaf_db_present", false),
            oafAppCount = o.optInt("oaf_app_count", 0),
            dpiSigHits = o.optLong("dpi_sig_hits", 0L),
            curSlot = o.optInt("cur_slot", 0),
            curWday = o.optInt("cur_wday", 1),
            curMinOfDay = o.optInt("cur_min_of_day", 0),
            iconPackReady = o.optBoolean("icon_pack_ready", false),
            categories = cats,
            rules = rules,
            appLimits = limits,
            clientStats = clientStats,
            topApps = topApps
        )
    }

    suspend fun fetchParentalCatalog(profile: RouterProfile): ParentalCatalogPayload {
        val o = requestJson(profile, "/v1/parental/catalog", timeoutMs = 8000)
        val catArr = o.optJSONArray("categories") ?: JSONArray()
        val cats = (0 until catArr.length()).map { i ->
            val c = catArr.getJSONObject(i)
            ParentalCategoryItem(c.optInt("id"), c.optString("name"), c.optInt("app_count"))
        }
        val appArr = o.optJSONArray("apps") ?: JSONArray()
        val apps = (0 until appArr.length()).map { i ->
            val a = appArr.getJSONObject(i)
            ParentalAppItem(
                id = a.optInt("id"),
                catId = a.optInt("cat_id"),
                name = a.optString("name"),
                custom = a.optBoolean("custom", false),
                col = a.optInt("col", -1),
                row = a.optInt("row", -1)
            )
        }
        return ParentalCatalogPayload(
            categories = cats,
            apps = apps,
            iconTile = o.optInt("icon_tile", 16),
            iconCols = o.optInt("icon_cols", 24),
            iconRows = o.optInt("icon_rows", 12),
            hasSprite = o.optBoolean("has_sprite", false)
        )
    }

    suspend fun fetchParentalIconSpriteBytes(profile: RouterProfile): ByteArray? = withContext(Dispatchers.IO) {
        try {
            val (base, _) = resolveBestChannel(profile, forceProbe = false)
            if (base.isBlank()) return@withContext null
            val conn = openConn("$base/v1/parental/icon-sprite", "GET", profile.token, 6000)
            if (conn.responseCode != 200) {
                conn.disconnect()
                return@withContext null
            }
            val bos = ByteArrayOutputStream()
            conn.inputStream.use { it.copyTo(bos) }
            conn.disconnect()
            bos.toByteArray()
        } catch (_: Exception) {
            null
        }
    }

    suspend fun postParentalRule(profile: RouterProfile, body: JSONObject) {
        requestJson(profile, "/v1/parental/rule", "POST", body, timeoutMs = 15000)
    }

    suspend fun postParentalAppLimit(profile: RouterProfile, body: JSONObject) {
        requestJson(profile, "/v1/parental/app-limit", "POST", body, timeoutMs = 8000)
    }

    suspend fun postParentalClearStats(profile: RouterProfile, mac: String = "all") {
        requestJson(profile, "/v1/parental/clear-stats", "POST", JSONObject().put("mac", mac), timeoutMs = 8000)
    }

    // --- HYBRID MESH (ZWRT prplMesh + ZTE zMesh) ---
    private fun parseMeshOverview(o: JSONObject): MeshOverviewState {
        val nArr = o.optJSONArray("nodes") ?: JSONArray()
        val nodes = (0 until nArr.length()).map { i ->
            val n = nArr.getJSONObject(i)
            MeshNodeInfo(
                id = n.optString("id"),
                name = n.optString("name", "Mesh 子路由"),
                stack = n.optString("stack", "zwrt"),
                model = n.optString("model"),
                fwVer = n.optString("fw_ver"),
                backhaul = n.optString("backhaul", "wired"),
                bhPort = n.optString("bh_port"),
                bhRate = n.optString("bh_rate"),
                rssiDbm = n.optInt("rssi_dbm", 0),
                ip = n.optString("ip"),
                mac = n.optString("mac"),
                cpuPct = n.optInt("cpu_pct", 0),
                memPct = n.optInt("mem_pct", 0),
                ledOn = n.optBoolean("led_on", true),
                nightLed = n.optBoolean("night_led", false),
                nightStart = n.optString("night_start", "23:00"),
                nightEnd = n.optString("night_end", "07:00"),
                authMode = n.optString("auth_mode", "inherit"),
                authOk = n.optBoolean("auth_ok", false),
                online = n.optBoolean("online", true),
                attachedClients = n.optInt("attached_clients", 0)
            )
        }
        val cmap = LinkedHashMap<String, String>()
        val cmObj = o.optJSONObject("client_node_map")
        if (cmObj != null) {
            val keys = cmObj.keys()
            while (keys.hasNext()) {
                val k = keys.next()
                cmap[k.uppercase(java.util.Locale.US)] = cmObj.optString(k)
            }
        }
        return MeshOverviewState(
            prplmeshInstalled = o.optBoolean("prplmesh_installed", true),
            enabled = o.optBoolean("enabled", false),
            role = o.optString("role", "controller"),
            kvrRoam = o.optBoolean("kvr_roam", true),
            bandSteering = o.optBoolean("band_steering", true),
            roamThresh = o.optString("roam_thresh", "-70"),
            autoAdopt = o.optBoolean("auto_adopt", true),
            backhaulBand = o.optString("backhaul_band", "auto"),
            wpsRemainingSec = o.optInt("wps_remaining_sec", 0),
            nodes = nodes,
            clientNodeMap = cmap
        )
    }

    suspend fun fetchMesh(profile: RouterProfile): MeshOverviewState {
        val o = requestJson(profile, "/v1/network/mesh", timeoutMs = 10000)
        return parseMeshOverview(o)
    }

    suspend fun saveMesh(profile: RouterProfile, cfg: MeshOverviewState): SaveMutationResult {
        val body = JSONObject().apply {
            put("enabled", cfg.enabled)
            put("role", cfg.role)
            put("kvr_roam", cfg.kvrRoam)
            put("band_steering", cfg.bandSteering)
            put("roam_thresh", cfg.roamThresh)
            put("auto_adopt", cfg.autoAdopt)
            put("backhaul_band", cfg.backhaulBand)
        }
        return parseMutationRes(requestJson(profile, "/v1/network/mesh", "PUT", body, timeoutMs = 20000))
    }

    suspend fun postMeshWps(profile: RouterProfile, action: String): Int {
        val o = requestJson(profile, "/v1/network/mesh/wps", "POST", JSONObject().put("action", action), timeoutMs = 10000)
        return o.optInt("wps_remaining_sec", 0)
    }

    suspend fun postMeshScan(profile: RouterProfile): MeshOverviewState {
        val o = requestJson(profile, "/v1/network/mesh/scan", "POST", JSONObject(), timeoutMs = 12000)
        return parseMeshOverview(o)
    }

    suspend fun postMeshNodeAction(profile: RouterProfile, body: JSONObject): JSONObject {
        return requestJson(profile, "/v1/network/mesh/node/action", "POST", body, timeoutMs = 12000)
    }

    private fun parseAiAccess(o: JSONObject): AiAccessState = AiAccessState(
        enabled = o.optBoolean("enabled", false),
        scope = o.optString("scope", "readonly").ifBlank { "readonly" },
        token = o.optString("token", ""),
        lanUrl = o.optString("lan_url", ""),
        ztUrl = o.optString("zt_url", ""),
        accessChannel = o.optString("access_channel", "lan")
    )

    suspend fun fetchAiAccess(profile: RouterProfile): AiAccessState {
        val o = requestJson(profile, "/v1/ai/access", timeoutMs = 8000)
        return parseAiAccess(o)
    }

    suspend fun saveAiAccess(
        profile: RouterProfile,
        enabled: Boolean,
        scope: String,
        regenerate: Boolean = false
    ): AiAccessState {
        val body = JSONObject().apply {
            put("enabled", enabled)
            put("scope", scope)
            put("regenerate", regenerate)
        }
        val o = requestJson(profile, "/v1/ai/access", "PUT", body, timeoutMs = 10000)
        return parseAiAccess(o)
    }
}
