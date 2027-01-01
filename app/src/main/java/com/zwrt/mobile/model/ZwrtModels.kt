package com.zwrt.mobile.model

data class RouterProfile(
    val id: String,
    val title: String,
    val routerId: String = "",       // 16-char SHA-256 fingerprint of router secret.key (cryptographic identity)
    val lanUrl: String = "",         // Auto-learned & updated from RouterDescriptor / Wi-Fi discovery
    val remoteUrl: String = "",      // Optional custom DDNS/HTTPS URL
    val username: String = "root",
    val token: String = "",
    val savedPassword: String = "",
    val ztEnabled: Boolean = false,
    val ztNetworkId: String = "",    // 16-char hex ZeroTier Network ID
    val ztRouterIp: String = "",     // Router's ZeroTier managed IPv4 (e.g. 10.147.20.1)
    val ztRouterPort: Int = 9443,    // zwrt-agentd HTTPS port on router
    val ztRouterNodeId: String = "", // Router's 10-char ZeroTier Node ID
    val placeName: String = "我的家",
    val province: String = "",
    val city: String = "",
    val district: String = "",
    val addressDetail: String = ""
) {
    fun regionShort(): String {
        val p = province.replace(Regex("(特别行政区|自治区|[省市])$"), "")
        val c = city.replace(Regex("(自治州|地区|市)$"), "")
        val baseTxt = (if (p == c) listOf(c, district) else listOf(p, c, district))
            .filter { it.isNotBlank() }
            .joinToString("")
        val d = addressDetail.trim()
        return when {
            baseTxt.isNotBlank() && d.isNotBlank() -> "$baseTxt · $d"
            baseTxt.isNotBlank() -> baseTxt
            d.isNotBlank() -> d
            else -> ""
        }
    }

    fun regionFull(): String {
        if (province.isBlank() && city.isBlank() && district.isBlank()) return ""
        return if (province == city) {
            listOf(city, district).filter { it.isNotBlank() }.joinToString(" ")
        } else {
            listOf(province, city, district).filter { it.isNotBlank() }.joinToString(" ")
        }
    }
}

data class AiAccessState(
    val enabled: Boolean = false,
    val scope: String = "readonly",
    val token: String = "",
    val lanUrl: String = "",
    val ztUrl: String = "",
    val accessChannel: String = "lan"
)

data class RouterDescriptor(
    val routerId: String = "",
    val model: String = "",
    val hostname: String = "",
    val lanIp: String = "",
    val lanIps: List<String> = emptyList(),
    val httpPort: Int = 9088,
    val httpsPort: Int = 9443,
    val ztInstalled: Boolean = false,
    val ztEnabled: Boolean = false,
    val ztOnline: Boolean = false,
    val ztNodeId: String = "",
    val ztNetworkId: String = "",
    val ztRouterIp: String = "",
    val ztHttpsPort: Int = 9443
)

enum class ActiveChannel(val label: String) {
    LAN("局域网直连"),
    ZEROTIER("内置ZeroTier"),
    REMOTE("异地通道"),
    OFFLINE("未连接")
}

data class ZeroTierNetworkDetail(
    val id: String = "",
    val name: String = "",
    val status: String = "",
    val type: String = "",
    val dev: String = "",
    val ipv4: String = "",
    val assignedIp: String = ""
)

data class RouterZeroTierInfo(
    val installed: Boolean = false,
    val enabled: Boolean = false,
    val online: Boolean = false,
    val nodeId: String = "",
    val version: String = "",
    val primaryNetwork: String = "",
    val primaryIpv4: String = "",
    val primaryNetName: String = "",
    val primaryNetType: String = "",
    val httpsPort: Int = 9443,
    val httpPort: Int = 9088,
    val networks: List<ZeroTierNetworkDetail> = emptyList()
)

data class DiscoveredRouter(
    val ip: String,
    val routerId: String = "",
    val httpPort: Int = 9088,
    val httpsPort: Int = 9443,
    val model: String = "ZWRT 路由器",
    val hostname: String = "ZWRT",
    val latencyMs: Long = 0L,
    val source: String = "gateway"
)

data class EmbeddedZtStatus(
    val nativeAvailable: Boolean = true,
    val running: Boolean = false,
    val phase: String = "IDLE", // IDLE | STARTING | ONLINE_JOINING | WAITING_AUTH | READY | NOT_FOUND | ERROR
    val nodeId: String = "",
    val networkId: String = "",
    val assignedIp: String = "",
    val peerMode: String = "",  // "" | "P2P直连" | "中继转发"
    val targetRouterIp: String = "",
    val targetRouterPort: Int = 9443,
    val localBridgePort: Int = 0,
    val errorMessage: String = ""
)

data class LoginResult(
    val token: String,
    val routerId: String = "",
    val model: String,
    val hostname: String,
    val lanIp: String = "",
    val httpPort: Int = 9088,
    val descriptor: RouterDescriptor = RouterDescriptor(),
    val capabilities: RouterCapabilities,
    val zeroTier: RouterZeroTierInfo
)

data class BootstrapPayload(
    val routerId: String = "",
    val descriptor: RouterDescriptor = RouterDescriptor(),
    val capabilities: RouterCapabilities = RouterCapabilities(),
    val overview: OverviewState = OverviewState(),
    val clients: List<ClientDevice> = emptyList(),
    val plugins: List<PluginServiceInfo> = emptyList()
)

data class RouterCapabilities(
    val pon: Boolean = false,
    val zteSqm: Boolean = false,
    val syncdial: Boolean = false,
    val mwan3: Boolean = false,
    val upnp: Boolean = true,
    val wifi: Boolean = true,
    val safeTx: Boolean = true
)

data class WanLinkInfo(
    val name: String,
    val device: String,
    val ipv4: String,
    val up: Boolean,
    val rxMbps: Double,
    val txMbps: Double,
    val sharePct: Int
)

data class PonOpticalInfo(
    val present: Boolean = false,
    val model: String = "",
    val mode: String = "xgpon",
    val state: String = "-",
    val authState: String = "",
    val loid: String = "",
    val sn: String = "",
    val rxDbm: Double = 0.0,
    val txDbm: Double = 0.0,
    val tempC: Double = 0.0,
    val health: String = "ok",
    val alertText: String = ""
)

data class PhysicalPortInfo(
    val id: String,
    val label: String,
    val role: String,
    val up: Boolean,
    val speedMbps: Int,
    val statusText: String,
    val degraded: Boolean
)

data class SafeTxStatus(
    val active: Boolean = false,
    val txId: String = "",
    val description: String = "",
    val remainingSec: Int = 0,
    val lastRollback: String = "",
    val lastRollTime: Long = 0L
)

data class OverviewState(
    val clientOnLan: Boolean = true,
    val clientOnWifiAp: Boolean = false,
    val model: String = "ZWRT Router",
    val hostname: String = "ZWRT",
    val uptimeText: String = "-",
    val cpuPct: Int = 0,
    val memPct: Int = 0,
    val tcpCca: String = "CUBIC",
    val rxMbps: Double = 0.0,
    val txMbps: Double = 0.0,
    val wanSummary: String = "宽带接入",
    val primaryWanIp: String = "",
    val wanLinks: List<WanLinkInfo> = emptyList(),
    val pon: PonOpticalInfo = PonOpticalInfo(),
    val ports: List<PhysicalPortInfo> = emptyList(),
    val lanIp: String = "10.0.0.1",
    val dhcpOn: Boolean = true,
    val staticLeaseCnt: Int = 0,
    val onlineClients: Int = 0,
    val newClients: Int = 0,
    val wifiSsid: String = "",
    val dualBandMerge: Boolean = false,
    val guestOn: Boolean = false,
    val guestBandLabel: String = "已关闭",
    val sqmEnabled: Boolean = false,
    val sqmDownMbps: Int = 1000,
    val sqmUpMbps: Int = 100,
    val sqmProfile: String = "smart",
    val offloadingType: String = "2",
    val fullcone: Boolean = true,
    val forwardCount: Int = 0,
    val meshEnabled: Boolean = false,
    val meshNodeCount: Int = 1,
    val safeTx: SafeTxStatus = SafeTxStatus()
)

data class ClientDevice(
    val mac: String,
    val name: String,
    val hostname: String,
    val ip: String,
    val band: String,
    val connType: String,
    val rssiDbm: Int,
    val bitrateText: String,
    val online: Boolean,
    val staticIp: Boolean,
    val isNew: Boolean,
    val blocked: Boolean,
    val downLimitMbps: Int,
    val upLimitMbps: Int,
    val guardEnabled: Boolean,
    val guardTime: String
)

data class WanLineForm(
    val proto: String = "pppoe",
    val pppoeUser: String = "",
    val pppoePass: String = "",
    val staticIp: String = "",
    val staticMask: String = "255.255.255.0",
    val staticGw: String = "",
    val vlanEnable: Boolean = false,
    val vlanId: Int = 41,
    val mtu: Int = 1492,
    val ipv6Mode: String = "dhcpv6_pd",
    val dnsMode: String = "auto",
    val dns1: String = "223.5.5.5",
    val dns2: String = "119.29.29.29",
    val multidialEnable: Boolean = false,
    val multidialCount: Int = 2,
    val multidialMinOnline: Int = 1
)

data class WanFullConfig(
    val wanArch: String = "single",
    val wan2PhysPort: String = "LAN1",
    val wan1: WanLineForm = WanLineForm(),
    val wan2: WanLineForm = WanLineForm(proto = "dhcp", mtu = 1500),
    val balanceMode: String = "balance",
    val wan1Weight: Int = 1,
    val wan2Weight: Int = 1,
    val stickyHttps: Boolean = true
)

data class PonFormConfig(
    val optical: PonOpticalInfo = PonOpticalInfo(),
    val mode: String = "xgpon",
    val loid: String = "",
    val loidPass: String = "",
    val sn: String = "",
    val enhSecMode: String = "auto",
    val mcastGem: String = "auto",
    val iptvEnable: Boolean = false,
    val iptvVlan: Int = 43,
    val mcastVlan: Int = 50,
    val iptvPort: String = "LAN3"
)

data class StaticLeaseItem(
    val name: String,
    val mac: String,
    val ip: String
)

data class LanFormConfig(
    val ip: String = "10.0.0.1",
    val mask: String = "255.255.255.0",
    val dhcpEnable: Boolean = true,
    val startOffset: Int = 100,
    val limitCount: Int = 150,
    val leaseTime: String = "12h",
    val customGw: String = "",
    val customDns: String = "",
    val staticLeases: List<StaticLeaseItem> = emptyList()
)

data class WifiFormConfig(
    val dualBandMerge: Boolean = false,
    val ssid5g: String = "",
    val pass5g: String = "",
    val ssid2g: String = "",
    val pass2g: String = "",
    val pwrMode: String = "100",
    val ch5g: String = "36",
    val bw5g: String = "HE160",
    val ch2g: String = "auto",
    val enc5g: String = "psk2",
    val kvrRoam: Boolean = false,
    val qrMain: String = "",
    val guestOn: Boolean = false,
    val guestBand: String = "dual",
    val guestSsid: String = "",
    val guestPass: String = "88888888",
    val guestIsolate: Boolean = true,
    val qrGuest: String = ""
)

data class SqmFormConfig(
    val hasNpu: Boolean = true,
    val enabled: Boolean = true,
    val passthroughActive: Boolean = false,
    val scene: String = "smart",
    val downloadMbps: Int = 1000,
    val uploadMbps: Int = 100,
    val profile: String = "smart",
    val dsBtMode: String = "auto",
    val dsBtPct: Int = 65,
    val dsBulkPct: Int = 85,
    val dlPipeMode: String = "plcr",
    val ecnCeMark: Boolean = true,
    val ecnCirPct: Int = 85,
    val pcqDownPirMbps: Int = 0,
    val pcqUpPirMbps: Int = 0,
    val autorate: Boolean = false,
    val reflectors: String = "223.5.5.5 119.29.29.29 114.114.114.114",
    val minPct: Int = 35,
    val maxPct: Int = 105,
    val enableOafDb: Boolean = true,
    val oafDbPresent: Boolean = true
)

data class PortForwardRule(
    val name: String,
    val proto: String = "tcp udp",
    val srcDport: String,
    val destIp: String,
    val destPort: String = "",
    val reflection: Boolean = true,
    val reflectionSrc: String = "internal",
    val enabled: Boolean = true
)

data class SnatRuleItem(
    val name: String,
    val srcIp: String,
    val target: String = "MASQUERADE",
    val snatIp: String = ""
)

data class UpnpLeaseItem(
    val desc: String,
    val proto: String,
    val extPort: String,
    val dst: String
)

data class FirewallFormConfig(
    val offloadingType: String = "2",
    val fullcone: Boolean = true,
    val fullcone6: Boolean = false,
    val synfloodProtect: Boolean = true,
    val dropInvalid: Boolean = false,
    val tcpcca: String = "cubic",
    val wanMasq: Boolean = true,
    val wanMasq6: Boolean = false,
    val wanMtuFix: Boolean = true,
    val allowWanPing: Boolean = false,
    val forwards: List<PortForwardRule> = emptyList(),
    val snats: List<SnatRuleItem> = emptyList(),
    val upnpOn: Boolean = true,
    val upnpLeases: List<UpnpLeaseItem> = emptyList()
)

data class PluginServiceInfo(
    val id: String,
    val name: String,
    val category: String,
    val running: Boolean,
    val summary: String,
    val hasService: Boolean = true,
    val luciPath: String = "",
    val webPort: Int = 0
)

data class LuciSsoTicket(
    val sid: String = "",
    val cookieName: String = "sysauth_http",
    val luciPort: Int = 80,
    val luciHttps: Boolean = false
)

data class DeepHealthCheckItem(
    val id: String,
    val domain: String,
    val title: String,
    val status: String, // "ok" | "warn" | "err"
    val valueText: String,
    val detail: String,
    val optimizable: Boolean = false
)

data class HealthCheckResult(
    val score: Int,
    val optimizableCount: Int = 0,
    val items: List<DeepHealthCheckItem> = emptyList(),
    val checks: List<Triple<String, String, String>> = emptyList()
)

data class SpectrumApEntry(
    val ssid: String,
    val bssid: String,
    val band: String, // "2.4G" | "5G"
    val freqMhz: Int,
    val primaryChannel: Int,
    val centerChannel: Int,
    val bandwidthMhz: Int,
    val signalDbm: Int,
    val standard: String,
    val wifiGen: Int, // 4, 5, 6, 7
    val security: String,
    val isSelfAp: Boolean = false,
    val isConnected: Boolean = false
)

data class ConnectedLinkInfo(
    val phoneModel: String = "",
    val phoneIpv4: String = "",
    val phoneIpv6: String = "",
    val apSsid: String = "",
    val apBssid: String = "",
    val band: String = "5G",
    val freqMhz: Int = 5180,
    val channel: Int = 36,
    val bandwidthMhz: Int = 160,
    val rssiDbm: Int = -55,
    val linkSpeedMbps: Int = 1200,
    val noiseDbm: Int = -92,
    val busyPct: Int = 1,
    val standard: String = "802.11AX",
    val wifiGen: Int = 6,
    val security: String = "WPA2-PSK",
    val gatewayIp: String = "10.0.0.1",
    val dnsIp: String = "10.0.0.1",
    val publicWanIp: String = ""
)

data class WifiSpectrumPayload(
    val connected: ConnectedLinkInfo = ConnectedLinkInfo(),
    val aps: List<SpectrumApEntry> = emptyList(),
    val bestCh2g: Int = 11,
    val bestCh5g: Int = 36,
    val radio2gNoise: Int = -91,
    val radio2gBusy: Int = 2,
    val radio5gNoise: Int = -92,
    val radio5gBusy: Int = 1
)

data class WanSpeedPollState(
    val running: Boolean = false,
    val phase: String = "idle",
    val progressPct: Int = 0,
    val nodeName: String = "国内多线千兆节点",
    val currentMbps: Double = 0.0,
    val downAvgMbps: Double = 0.0,
    val downPeakMbps: Double = 0.0,
    val upAvgMbps: Double = 0.0,
    val latencyMs: Double = 0.0,
    val jitterMs: Double = 0.0,
    val lossPct: Int = 0,
    val curve: List<Float> = emptyList(),
    val error: String = ""
)

data class SpeedHistoryEntry(
    val timestampText: String,
    val modeLabel: String,
    val lanDownMbps: Double,
    val lanUpMbps: Double,
    val wanDownMbps: Double,
    val wanUpMbps: Double,
    val latencyMs: Double,
    val jitterMs: Double
)

data class SystemToolsState(
    val cpuGovernor: String = "schedutil",
    val availGovernors: List<String> = listOf("schedutil", "performance", "powersave"),
    val ledOn: Boolean = true,
    val rebootCronOn: Boolean = false,
    val rebootCronTime: String = "04:30"
)

// ======================= OAF / ZOAF v3 PARENTAL CONTROL MODELS =======================

data class ParentalCategoryItem(
    val id: Int,
    val name: String,
    val appCount: Int = 0
)

data class ParentalAppItem(
    val id: Int,
    val catId: Int,
    val name: String,
    val custom: Boolean = false,
    val col: Int = -1,
    val row: Int = -1
)

data class ParentalAppRef(
    val id: Int,
    val catId: Int = 0,
    val name: String,
    val col: Int = -1,
    val row: Int = -1
)

data class ParentalRuleItem(
    val id: String = "",
    val name: String = "",
    val enabled: Boolean = true,
    val mac: String = "",
    val clientName: String = "",
    val clientIp: String = "",
    val clientOnline: Boolean = false,
    val mode: String = "block", // "block" | "low" | "vip" | "queue"
    val targetQueue: Int = 1,
    val weekdays: String = "all",
    val daysMask: Int = 0x7f,
    val startTime: String = "00:00",
    val endTime: String = "24:00",
    val cats: List<Int> = emptyList(),
    val catNames: List<String> = emptyList(),
    val apps: List<ParentalAppRef> = emptyList(),
    val quotaMin: Int = 0,
    val quotaMb: Int = 0,
    val usedSec: Int = 0,
    val usedMb: Int = 0,
    val quotaHit: Boolean = false,
    val upKbps: Int = 0,
    val downKbps: Int = 0,
    val quicFallback: Boolean = true,
    val blockDoh: Boolean = false,
    val active: Boolean = false
)

data class ParentalAppLimitItem(
    val id: String = "",
    val name: String = "",
    val enabled: Boolean = true,
    val mac: String = "",
    val clientName: String = "全网所有终端",
    val appId: Int = 0,
    val catId: Int = 0,
    val targetName: String = "",
    val upKbps: Int = 0,
    val downKbps: Int = 0
)

data class ParentalClientAppUsage(
    val appId: Int,
    val catId: Int,
    val catName: String,
    val appName: String,
    val activeSec: Long,
    val bytes: Long,
    val hits: Long,
    val col: Int = -1,
    val row: Int = -1
)

data class ParentalClientStat(
    val mac: String,
    val ip: String,
    val hostname: String,
    val displayName: String,
    val online: Boolean,
    val policy: String,
    val isP2p: Boolean,
    val isPcdn: Boolean,
    val quotaHit: Boolean,
    val rxBytes: Long,
    val txBytes: Long,
    val slots: List<Long>,
    val apps: List<ParentalClientAppUsage>
)

data class ParentalTopAppHit(
    val appId: Int,
    val catId: Int,
    val name: String,
    val hits: Long,
    val queue: Int,
    val col: Int = -1,
    val row: Int = -1
)

data class ParentalOverviewPayload(
    val engine: String = "zoaf_npu",
    val oafDbPresent: Boolean = true,
    val oafAppCount: Int = 0,
    val dpiSigHits: Long = 0L,
    val curSlot: Int = 0,
    val curWday: Int = 1,
    val curMinOfDay: Int = 0,
    val iconPackReady: Boolean = false,
    val categories: List<ParentalCategoryItem> = emptyList(),
    val rules: List<ParentalRuleItem> = emptyList(),
    val appLimits: List<ParentalAppLimitItem> = emptyList(),
    val clientStats: List<ParentalClientStat> = emptyList(),
    val topApps: List<ParentalTopAppHit> = emptyList()
)

data class ParentalCatalogPayload(
    val categories: List<ParentalCategoryItem> = emptyList(),
    val apps: List<ParentalAppItem> = emptyList(),
    val iconTile: Int = 16,
    val iconCols: Int = 24,
    val iconRows: Int = 12,
    val hasSprite: Boolean = false
)


data class PasswallNodeOption(
    val id: String,
    val label: String,
    val remarks: String = "",
    val protocol: String = "",
    val type: String = "",
    val address: String = ""
)

data class PasswallShuntRuleItem(
    val key: String,
    val label: String,
    val value: String
)

data class PasswallSubItem(
    val id: String,
    val remark: String,
    val hasUrl: Boolean
)

data class PasswallConnectivityResult(
    val baiduOk: Boolean,
    val baiduMs: Long,
    val googleOk: Boolean,
    val googleMs: Long,
    val githubOk: Boolean,
    val githubMs: Long
)

data class PasswallNativeData(
    val enabled: Boolean,
    val node: String,
    val localhostProxy: Boolean,
    val clientProxy: Boolean,
    val socksEnabled: Boolean,
    val remoteDns: String,
    val shuntNodeId: String,
    val shuntRules: List<PasswallShuntRuleItem>,
    val nodes: List<PasswallNodeOption>,
    val subscriptions: List<PasswallSubItem>
)

data class GatelyNativeData(
    val listen: String,
    val httpsListen: String,
    val forceHttps: Boolean,
    val lanOnly: Boolean,
    val uciPort: String,
    val uciSafePath: String,
    val effectivePort: Int,
    val effectiveHttps: Boolean,
    val effectivePath: String
)

data class UciFormField(
    val key: String,
    val label: String,
    val type: String,
    val value: String
)

data class UciFormNativeData(
    val hint: String,
    val section: String,
    val hasTestPush: Boolean,
    val fields: List<UciFormField>
)

data class ExtensionDetailPayload(
    val id: String,
    val name: String,
    val summary: String,
    val luciPath: String,
    val hasService: Boolean,
    val running: Boolean,
    val bootEnabled: Boolean,
    val pid: Int,
    val rssKb: Long,
    val webPort: Int,
    val webPath: String,
    val kind: String,
    val passwall: PasswallNativeData? = null,
    val gately: GatelyNativeData? = null,
    val uciForm: UciFormNativeData? = null
)

data class MeshNodeInfo(
    val id: String = "",
    val name: String = "",
    val stack: String = "zwrt",
    val model: String = "",
    val fwVer: String = "",
    val backhaul: String = "wired",
    val bhPort: String = "",
    val bhRate: String = "",
    val rssiDbm: Int = 0,
    val ip: String = "",
    val mac: String = "",
    val cpuPct: Int = 0,
    val memPct: Int = 0,
    val ledOn: Boolean = true,
    val nightLed: Boolean = false,
    val nightStart: String = "23:00",
    val nightEnd: String = "07:00",
    val authMode: String = "inherit",
    val authOk: Boolean = false,
    val online: Boolean = true,
    val attachedClients: Int = 0
)

data class MeshOverviewState(
    val prplmeshInstalled: Boolean = true,
    val enabled: Boolean = false,
    val role: String = "controller",
    val kvrRoam: Boolean = true,
    val bandSteering: Boolean = true,
    val roamThresh: String = "-70",
    val autoAdopt: Boolean = true,
    val backhaulBand: String = "auto",
    val wpsRemainingSec: Int = 0,
    val nodes: List<MeshNodeInfo> = emptyList(),
    val clientNodeMap: Map<String, String> = emptyMap()
)


data class AiProviderPreset(
    val id: String,
    val name: String,
    val baseUrl: String,
    val defaultModel: String,
    val desc: String
)

data class AiChannelProfile(
    val id: String,
    val name: String,
    val providerId: String = "custom",
    val baseUrl: String = "",
    val apiKey: String = "",
    val model: String = "",
    val cachedModels: List<String> = emptyList()
) {
    fun isReady(): Boolean {
        val u = baseUrl.trim()
        val urlOk = u.startsWith("http://") || u.startsWith("https://")
        if (!urlOk || model.isBlank()) return false
        return providerId == "ollama" || apiKey.isNotBlank()
    }
}

data class AiWindowConfig(
    val showEntryButton: Boolean = true,
    val activeChannelId: String = "",
    val channels: List<AiChannelProfile> = emptyList(),
    val providerId: String = "deepseek",
    val baseUrl: String = "https://api.deepseek.com/v1",
    val model: String = "deepseek-chat",
    val apiKey: String = ""
) {
    fun activeChannel(): AiChannelProfile? =
        channels.firstOrNull { it.id == activeChannelId } ?: channels.firstOrNull()

    fun effectiveProviderId(): String = activeChannel()?.providerId ?: providerId
    fun effectiveBaseUrl(): String = activeChannel()?.baseUrl ?: baseUrl
    fun effectiveModel(): String = activeChannel()?.model ?: model
    fun effectiveApiKey(): String = activeChannel()?.apiKey ?: apiKey
    fun effectiveChannelName(): String = activeChannel()?.name?.ifBlank { null } ?: ""

    fun hasRemoteModelReady(): Boolean {
        val ch = activeChannel()
        if (ch != null) return ch.isReady()
        val u = baseUrl.trim()
        val urlOk = u.startsWith("http://") || u.startsWith("https://")
        if (!urlOk || model.isBlank()) return false
        return providerId == "ollama" || apiKey.isNotBlank()
    }
}

data class AiMetricRow(
    val label: String,
    val value: String,
    val accent: String = "normal" // "normal" | "ok" | "warn" | "err" | "brand"
)

data class AiMetricCard(
    val title: String,
    val subtitle: String = "",
    val rows: List<AiMetricRow> = emptyList()
)

data class AiActionProposal(
    val routerId: String,
    val routerTitle: String,
    val routerRegion: String,
    val channelLabel: String,
    val isLanChannel: Boolean,
    val method: String,
    val path: String,
    val bodyJson: String,
    val title: String,
    val summary: String,
    val status: String = "pending", // "pending" | "executing" | "done" | "cancelled" | "failed"
    val resultDetail: String = ""
)

data class AiGuardBlockCard(
    val code: String,
    val title: String,
    val routerTitle: String,
    val routerRegion: String,
    val channelLabel: String,
    val reason: String,
    val isZeroTierGuard: Boolean
)

data class AiChatMessage(
    val id: String,
    val isUser: Boolean,
    val text: String,
    val metricCard: AiMetricCard? = null,
    val actionProposal: AiActionProposal? = null,
    val guardBlock: AiGuardBlockCard? = null,
    val timestampMs: Long = System.currentTimeMillis()
)
