package com.zwrt.mobile.ui.screens

import android.Manifest
import android.content.Context
import android.content.pm.PackageManager
import android.graphics.Paint
import android.net.ConnectivityManager
import android.net.Network
import android.net.wifi.WifiInfo
import android.net.wifi.WifiManager
import android.os.Build
import android.os.SystemClock
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.*
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.PathEffect
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.nativeCanvas
import androidx.compose.ui.graphics.toArgb
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.core.content.ContextCompat
import com.zwrt.mobile.model.ActiveChannel
import com.zwrt.mobile.net.HttpEndpoint
import com.zwrt.mobile.net.PhysicalNetworkMonitor
import com.zwrt.mobile.net.RouterSessionEngine
import com.zwrt.mobile.net.ZwrtApiClient
import com.zwrt.mobile.ui.ZwrtViewModel
import com.zwrt.mobile.ui.theme.*
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.net.DatagramPacket
import java.net.DatagramSocket
import java.net.InetAddress
import java.net.InetSocketAddress
import java.net.Socket
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale
import kotlin.math.max
import kotlin.math.min

private data class WifiRadioSnap(
    val ssid: String = "",
    val bssid: String = "",
    val rssiDbm: Int = -127,
    val freqMhz: Int = 0,
    val channel: Int = 0,
    val band: String = "-",
    val txMbps: Int = 0,
    val rxMbps: Int = 0,
    val standardLabel: String = "Wi-Fi"
) {
    val hasValidBssid: Boolean
        get() = bssid.isNotBlank() && bssid != "02:00:00:00:00:00" && bssid != "00:00:00:00:00:00"
    val hasValidRssi: Boolean
        get() = rssiDbm in -115..-10
}

private data class RoamSample(
    val elapsedMs: Long,
    val rssiDbm: Int,
    val rttMs: Int, // -1 means dropped packet
    val bssid: String,
    val isRoamPoint: Boolean = false
)

private data class RoamEvent(
    val index: Int,
    val timeText: String,
    val locationTag: String,
    val fromLabel: String,
    val fromBssid: String,
    val fromBand: String,
    val fromChannel: Int,
    val fromRssi: Int,
    val toLabel: String,
    val toBssid: String,
    val toBand: String,
    val toChannel: Int,
    val toRssi: Int,
    val roamType: String,
    val switchDurationMs: Long,
    val droppedPackets: Int
)

private data class VisitedApNode(
    val bssid: String,
    val label: String,
    val band: String,
    val channel: Int,
    val dwellMs: Long,
    val rssiSum: Long,
    val rssiCount: Int,
    val minRssi: Int,
    val maxRssi: Int,
    val lastRssi: Int,
    val isMainRouter: Boolean
) {
    val avgRssi: Int get() = if (rssiCount > 0) (rssiSum / rssiCount).toInt() else lastRssi
}

private data class SingleProbeResult(
    val ok: Boolean,
    val rttMs: Int,
    val wrongRouter: Boolean = false,
    val needRebind: Boolean = false
)

private val ROAM_LOCATION_TAGS = listOf("客厅", "主卧", "次卧", "书房", "厨房", "卫生间", "阳台")

@Composable
fun WifiRoamingSubScreen(vm: ZwrtViewModel) {
    val p = LocalZwrtPalette.current
    val ctx = LocalContext.current

    var hasLocPerm by remember {
        mutableStateOf(
            ContextCompat.checkSelfPermission(ctx, Manifest.permission.ACCESS_FINE_LOCATION) == PackageManager.PERMISSION_GRANTED
        )
    }
    val locLauncher = rememberLauncherForActivityResult(ActivityResultContracts.RequestPermission()) { granted ->
        hasLocPerm = granted
    }

    val isOnHomeWifi = vm.isOnHomeWifi
    var testing by remember { mutableStateOf(false) }
    var stopNotice by remember { mutableStateOf("") }
    var selectedTag by remember { mutableStateOf("客厅") }
    val latestTagState = rememberUpdatedState(selectedTag)

    // Live radio & router self-AP map
    var liveRadio by remember { mutableStateOf(readLiveWifiRadioSnap(ctx)) }
    var mainRouterBssids by remember { mutableStateOf<Map<String, String>>(emptyMap()) }

    // Roaming session telemetry
    var elapsedSec by remember { mutableStateOf(0) }
    var totalSent by remember { mutableStateOf(0) }
    var totalDropped by remember { mutableStateOf(0) }
    var latestRttMs by remember { mutableStateOf(-1) }
    var rttSumMs by remember { mutableStateOf(0L) }
    var rttOkCount by remember { mutableStateOf(0) }
    var maxRttMs by remember { mutableStateOf(0) }
    var samples by remember { mutableStateOf<List<RoamSample>>(emptyList()) }
    var events by remember { mutableStateOf<List<RoamEvent>>(emptyList()) }
    var visitedNodes by remember { mutableStateOf<Map<String, VisitedApNode>>(emptyMap()) }

    // Discover main router's own BSSIDs once while on home Wi-Fi so nodes get meaningful labels
    LaunchedEffect(isOnHomeWifi) {
        if (isOnHomeWifi && mainRouterBssids.isEmpty()) {
            runCatching { ZwrtApiClient.fetchWifiSpectrum(vm.activeProfile, force = false) }
                .onSuccess { spec ->
                    val map = LinkedHashMap<String, String>()
                    spec.aps.filter { it.isSelfAp && it.bssid.isNotBlank() }.forEach { ap ->
                        map[ap.bssid.uppercase()] = "主路由 ${ap.band}"
                    }
                    if (spec.connected.apBssid.isNotBlank() && spec.connected.apBssid.uppercase() !in map) {
                        val b = if (spec.connected.freqMhz in 2400..2500) "2.4G" else "5G"
                        map[spec.connected.apBssid.uppercase()] = "主路由 $b"
                    }
                    if (map.isNotEmpty()) mainRouterBssids = map
                }
        }
    }

    // Idle 1Hz Wi-Fi radio preview while screen is open and not testing
    LaunchedEffect(testing, hasLocPerm) {
        if (!testing) {
            while (isActive) {
                liveRadio = readLiveWifiRadioSnap(ctx)
                delay(1000)
            }
        }
    }

    fun resetTestStats() {
        elapsedSec = 0
        totalSent = 0
        totalDropped = 0
        latestRttMs = -1
        rttSumMs = 0L
        rttOkCount = 0
        maxRttMs = 0
        samples = emptyList()
        events = emptyList()
        visitedNodes = emptyMap()
        stopNotice = ""
    }

    // High-frequency 10Hz physical-Wi-Fi-bound probe & BSSID handover detector
    LaunchedEffect(testing) {
        if (!testing) return@LaunchedEffect
        val targetLanIp = resolveHomeLanIp(vm)
        val expectedRid = vm.activeProfile.routerId.ifBlank { RouterSessionEngine.snapshot.value.descriptor.routerId }
        if (targetLanIp.isBlank()) {
            stopNotice = "未能解析自家路由器局域网 IP，请先连接自家 Wi-Fi"
            testing = false
            return@LaunchedEffect
        }

        withContext(Dispatchers.IO) {
            var wifiNet = PhysicalNetworkMonitor.refreshNow().wifiNetwork
            var udpSock = openBoundUdpProbeSocket(wifiNet)
            var useTcpFallback = false
            var consecutiveUdpFail = 0
            var consecutiveDropCount = 0
            var noWifiSinceMs = 0L

            val startElapsed = SystemClock.elapsedRealtime()
            var lastOkElapsed = startElapsed
            var outageStartElapsed = 0L
            var outageDrops = 0
            var recentOutageEndMs = 0L
            var recentOutageDurationMs = 0L
            var recentOutageDrops = 0

            var activeBssid = ""
            var lastValidBand = "-"
            var lastValidCh = 0
            var lastValidRssi = -60
            var lastRadioPollMs = 0L
            var pendingRoamIdx = -1

            val nodeMap = LinkedHashMap<String, VisitedApNode>()
            val eventList = ArrayList<RoamEvent>()
            val sampleBuf = ArrayDeque<RoamSample>(320)
            val timeFmt = SimpleDateFormat("HH:mm:ss", Locale.getDefault())

            var sent = 0
            var dropped = 0
            var okCnt = 0
            var sumRtt = 0L
            var peakRtt = 0

            fun labelForNode(bssid: String, band: String): String {
                val up = bssid.uppercase()
                mainRouterBssids[up]?.let { return it }
                nodeMap[up]?.let { return it.label }
                val idx = nodeMap.size + 1
                val shortMac = up.takeLast(5)
                return "节点 #$idx ($band · $shortMac)"
            }

            try {
                while (isActive && testing) {
                    val loopStart = SystemClock.elapsedRealtime()
                    val elapsed = loopStart - startElapsed

                    // 1. Poll Wi-Fi radio state every ~200ms (5Hz)
                    var radio = liveRadio
                    var roamHappenedThisTick = false
                    if (loopStart - lastRadioPollMs >= 200L || lastRadioPollMs == 0L) {
                        radio = readLiveWifiRadioSnap(ctx)
                        lastRadioPollMs = loopStart

                        val curSnap = PhysicalNetworkMonitor.snapshot.value
                        if (!curSnap.hasWifi) {
                            if (noWifiSinceMs == 0L) noWifiSinceMs = loopStart
                            if (loopStart - noWifiSinceMs >= 5000L) {
                                withContext(Dispatchers.Main) {
                                    stopNotice = "已断开自家 Wi-Fi 超过 5 秒，漫游测试已自动停止"
                                    testing = false
                                }
                                break
                            }
                        } else {
                            noWifiSinceMs = 0L
                            if (curSnap.wifiNetwork != wifiNet) {
                                wifiNet = curSnap.wifiNetwork
                                runCatching { udpSock?.close() }
                                udpSock = openBoundUdpProbeSocket(wifiNet)
                            }
                        }

                        if (radio.hasValidBssid) {
                            val bssidUp = radio.bssid.uppercase()
                            val rssiVal = if (radio.hasValidRssi) radio.rssiDbm else lastValidRssi
                            val label = labelForNode(bssidUp, radio.band)
                            val existing = nodeMap[bssidUp]
                            nodeMap[bssidUp] = if (existing == null) {
                                VisitedApNode(
                                    bssid = bssidUp,
                                    label = label,
                                    band = radio.band,
                                    channel = radio.channel,
                                    dwellMs = 200L,
                                    rssiSum = rssiVal.toLong(),
                                    rssiCount = 1,
                                    minRssi = rssiVal,
                                    maxRssi = rssiVal,
                                    lastRssi = rssiVal,
                                    isMainRouter = bssidUp in mainRouterBssids
                                )
                            } else {
                                existing.copy(
                                    band = radio.band,
                                    channel = radio.channel,
                                    dwellMs = existing.dwellMs + 200L,
                                    rssiSum = existing.rssiSum + rssiVal,
                                    rssiCount = existing.rssiCount + 1,
                                    minRssi = min(existing.minRssi, rssiVal),
                                    maxRssi = max(existing.maxRssi, rssiVal),
                                    lastRssi = rssiVal
                                )
                            }

                            if (activeBssid.isNotEmpty() && activeBssid != bssidUp) {
                                roamHappenedThisTick = true
                                val fromNode = nodeMap[activeBssid]
                                val fromLabel = fromNode?.label ?: labelForNode(activeBssid, lastValidBand)
                                val rType = classifyRoamType(lastValidBand, radio.band)
                                val nowMs = SystemClock.elapsedRealtime()
                                val attachedOutage = when {
                                    outageStartElapsed > 0L -> {
                                        // Outage still in progress -> finalize once first pong recovers
                                        pendingRoamIdx = eventList.size
                                        (nowMs - outageStartElapsed) to outageDrops
                                    }
                                    recentOutageEndMs > 0L && (nowMs - recentOutageEndMs) <= 1400L -> {
                                        val pair = recentOutageDurationMs to recentOutageDrops
                                        recentOutageEndMs = 0L
                                        recentOutageDurationMs = 0L
                                        recentOutageDrops = 0
                                        pair
                                    }
                                    else -> {
                                        val seamlessMs = if (latestRttMs > 0) latestRttMs.toLong() else 12L
                                        seamlessMs to 0
                                    }
                                }
                                eventList.add(
                                    RoamEvent(
                                        index = eventList.size + 1,
                                        timeText = timeFmt.format(Date()),
                                        locationTag = latestTagState.value,
                                        fromLabel = fromLabel,
                                        fromBssid = activeBssid,
                                        fromBand = lastValidBand,
                                        fromChannel = lastValidCh,
                                        fromRssi = lastValidRssi,
                                        toLabel = label,
                                        toBssid = bssidUp,
                                        toBand = radio.band,
                                        toChannel = radio.channel,
                                        toRssi = rssiVal,
                                        roamType = rType,
                                        switchDurationMs = attachedOutage.first.coerceAtLeast(1L),
                                        droppedPackets = attachedOutage.second
                                    )
                                )
                            }
                            activeBssid = bssidUp
                            lastValidBand = radio.band
                            lastValidCh = radio.channel
                            if (radio.hasValidRssi) lastValidRssi = radio.rssiDbm
                        }
                    }

                    // 2. Execute 10Hz physical-Wi-Fi-bound probe directly to home router
                    val probeRes = if (!useTcpFallback) {
                        val r = probeHomeRouterUdp(udpSock, targetLanIp, expectedRid)
                        if (r.ok) {
                            consecutiveUdpFail = 0
                            r
                        } else {
                            consecutiveUdpFail++
                            // If UDP fails 3 times right at test start, check TCP :9088 fallback (older daemon)
                            if (okCnt == 0 && consecutiveUdpFail >= 3 && !r.wrongRouter) {
                                val tcpTry = probeHomeRouterTcp(wifiNet, targetLanIp, 9088)
                                if (tcpTry.ok) {
                                    useTcpFallback = true
                                    tcpTry
                                } else r
                            } else r
                        }
                    } else {
                        probeHomeRouterTcp(wifiNet, targetLanIp, 9088)
                    }

                    if (probeRes.wrongRouter) {
                        withContext(Dispatchers.Main) {
                            stopNotice = "检测到目标路由器身份不匹配（非本绑定自家 Wi-Fi），漫游测试已自动停止"
                            testing = false
                        }
                        break
                    }

                    sent++
                    val nowAfterProbe = SystemClock.elapsedRealtime()
                    if (probeRes.ok) {
                        okCnt++
                        sumRtt += probeRes.rttMs
                        if (probeRes.rttMs > peakRtt) peakRtt = probeRes.rttMs
                        consecutiveDropCount = 0

                        if (outageStartElapsed > 0L) {
                            val gapMs = (nowAfterProbe - outageStartElapsed).coerceAtLeast(1L)
                            if (pendingRoamIdx in eventList.indices) {
                                val ev = eventList[pendingRoamIdx]
                                eventList[pendingRoamIdx] = ev.copy(
                                    switchDurationMs = max(ev.switchDurationMs, gapMs),
                                    droppedPackets = max(ev.droppedPackets, outageDrops)
                                )
                                pendingRoamIdx = -1
                            } else {
                                recentOutageEndMs = nowAfterProbe
                                recentOutageDurationMs = gapMs
                                recentOutageDrops = outageDrops
                            }
                            outageStartElapsed = 0L
                            outageDrops = 0
                        }
                        lastOkElapsed = nowAfterProbe
                    } else {
                        dropped++
                        consecutiveDropCount++
                        if (outageStartElapsed == 0L) {
                            outageStartElapsed = lastOkElapsed
                            outageDrops = 1
                        } else {
                            outageDrops++
                        }

                        // Refresh bound socket if network handle rotated mid-roam
                        if (probeRes.needRebind || consecutiveDropCount % 4 == 0) {
                            val freshWifi = PhysicalNetworkMonitor.refreshNow().wifiNetwork
                            if (freshWifi != null) {
                                wifiNet = freshWifi
                                runCatching { udpSock?.close() }
                                udpSock = openBoundUdpProbeSocket(wifiNet)
                            }
                        }

                        // Auto-stop if completely out of home Wi-Fi range for >= 10s
                        if (nowAfterProbe - lastOkElapsed >= 10_000L && okCnt > 0) {
                            withContext(Dispatchers.Main) {
                                stopNotice = "连续 10 秒无法连接自家路由器，已自动停止漫游测试"
                                testing = false
                            }
                            break
                        }
                    }

                    // Keep scrolling 45s waveform buffer (downsample slightly or store 300 ticks = 30s)
                    if (sampleBuf.size >= 300) sampleBuf.removeFirst()
                    sampleBuf.addLast(
                        RoamSample(
                            elapsedMs = elapsed,
                            rssiDbm = if (radio.hasValidRssi) radio.rssiDbm else lastValidRssi,
                            rttMs = if (probeRes.ok) probeRes.rttMs else -1,
                            bssid = activeBssid,
                            isRoamPoint = roamHappenedThisTick
                        )
                    )

                    // Push UI state cleanly on Main
                    val snapSamples = sampleBuf.toList()
                    val snapEvents = eventList.toList()
                    val snapNodes = LinkedHashMap(nodeMap)
                    val snapRadio = radio
                    val curSec = (elapsed / 1000L).toInt()
                    val curRtt = if (probeRes.ok) probeRes.rttMs else -1
                    withContext(Dispatchers.Main) {
                        liveRadio = snapRadio
                        elapsedSec = curSec
                        totalSent = sent
                        totalDropped = dropped
                        latestRttMs = curRtt
                        rttSumMs = sumRtt
                        rttOkCount = okCnt
                        maxRttMs = peakRtt
                        samples = snapSamples
                        events = snapEvents
                        visitedNodes = snapNodes
                    }

                    val spent = SystemClock.elapsedRealtime() - loopStart
                    val wait = (100L - spent).coerceAtLeast(10L)
                    delay(wait)
                }
            } finally {
                runCatching { udpSock?.close() }
            }
        }
    }

    val lossPct = if (totalSent > 0) (totalDropped * 100.0 / totalSent) else 0.0
    val avgRtt = if (rttOkCount > 0) (rttSumMs / rttOkCount).toInt() else 0
    val maxSwitchMs = events.maxOfOrNull { it.switchDurationMs } ?: 0L

    Column(modifier = Modifier.fillMaxSize().background(p.bg)) {
        SubPageTopBar(
            title = "Wi-Fi 漫游测试",
            onBack = {
                testing = false
                vm.closeSub()
            },
            saveText = if (testing) "停止测试" else "清空",
            onSave = {
                if (testing) testing = false else resetTestStats()
            }
        )

        Column(
            modifier = Modifier
                .fillMaxSize()
                .verticalScroll(rememberScrollState())
                .padding(horizontal = 14.dp, vertical = 10.dp),
            verticalArrangement = Arrangement.spacedBy(12.dp)
        ) {
            // 1. Strict Home Wi-Fi Gate Banner (blocks testing when NOT on own router's Wi-Fi!)
            if (!isOnHomeWifi && !testing) {
                Surface(
                    shape = RoundedCornerShape(16.dp),
                    color = p.errBg,
                    border = BorderStroke(1.dp, p.err.copy(alpha = 0.35f)),
                    modifier = Modifier.fillMaxWidth()
                ) {
                    Column(modifier = Modifier.padding(14.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                        Row(
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.spacedBy(8.dp)
                        ) {
                            Icon(Icons.Rounded.WifiOff, contentDescription = null, tint = p.err, modifier = Modifier.size(20.dp))
                            Text(
                                text = "仅限连接自家 Wi-Fi 时可进行漫游测试",
                                color = p.err,
                                fontSize = 13.5.sp,
                                fontWeight = FontWeight.Bold
                            )
                        }
                        Text(
                            text = when {
                                !vm.phoneOnWifi -> "当前手机未连接 Wi-Fi（通道：${vm.activeChannel.label}）。请先将手机连入本路由器「${vm.activeProfile.title}」的自家 Wi-Fi 网络。"
                                else -> "当前所连 Wi-Fi 并非本绑定路由器「${vm.activeProfile.title}」的局域网（当前通道：${vm.activeChannel.label}），请切换回自家 Wi-Fi 后再测试。"
                            },
                            color = p.text,
                            fontSize = 12.sp,
                            lineHeight = 17.sp
                        )
                        OutlinedButton(
                            onClick = {
                                vm.refreshWifiTransportState()
                                vm.forceReconnectNow()
                            },
                            shape = RoundedCornerShape(11.dp),
                            border = BorderStroke(1.dp, p.err.copy(alpha = 0.5f))
                        ) {
                            Icon(Icons.Rounded.Refresh, contentDescription = null, tint = p.err, modifier = Modifier.size(16.dp))
                            Spacer(modifier = Modifier.width(5.dp))
                            Text("我已连上自家 Wi-Fi，立即重新校验", color = p.err, fontSize = 12.sp, fontWeight = FontWeight.SemiBold)
                        }
                    }
                }
            }

            // Location Permission Hint (needed on Android 10+ to read BSSID for AP switch detection)
            if (!hasLocPerm) {
                Surface(
                    shape = RoundedCornerShape(14.dp),
                    color = p.warnBg,
                    border = BorderStroke(1.dp, p.warn.copy(alpha = 0.35f)),
                    modifier = Modifier.fillMaxWidth()
                ) {
                    Row(
                        modifier = Modifier.padding(12.dp),
                        horizontalArrangement = Arrangement.SpaceBetween,
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        Column(modifier = Modifier.weight(1f).padding(end = 8.dp)) {
                            Text("需要位置权限识别 AP 节点切换", color = p.warn, fontSize = 12.5.sp, fontWeight = FontWeight.Bold)
                            Text("Android 系统读取 Wi-Fi BSSID（子路由/频段 MAC）需要精确定位权限", color = p.text, fontSize = 11.5.sp)
                        }
                        Button(
                            onClick = { locLauncher.launch(Manifest.permission.ACCESS_FINE_LOCATION) },
                            shape = RoundedCornerShape(10.dp),
                            colors = ButtonDefaults.buttonColors(containerColor = p.warn),
                            contentPadding = PaddingValues(horizontal = 12.dp, vertical = 6.dp)
                        ) {
                            Text("去授权", color = Color.White, fontSize = 12.sp, fontWeight = FontWeight.Bold)
                        }
                    }
                }
            }

            if (stopNotice.isNotBlank()) {
                Surface(
                    shape = RoundedCornerShape(12.dp),
                    color = p.warnBg,
                    modifier = Modifier.fillMaxWidth()
                ) {
                    Text(stopNotice, color = p.warn, fontSize = 12.sp, fontWeight = FontWeight.Medium, modifier = Modifier.padding(10.dp))
                }
            }

            // 2. Live Home AP Telemetry & Primary Action Hero Card
            ZwrtCard {
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.SpaceBetween,
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    Column(modifier = Modifier.weight(1f)) {
                        Text(
                            text = liveRadio.ssid.ifBlank { vm.overview.wifiSsid.ifBlank { "自家 Wi-Fi" } },
                            color = p.text,
                            fontSize = 16.sp,
                            fontWeight = FontWeight.Bold
                        )
                        Text(
                            text = if (liveRadio.hasValidBssid) {
                                "${mainRouterBssids[liveRadio.bssid] ?: "当前 AP"} · ${liveRadio.bssid}"
                            } else {
                                "BSSID 待授权读取"
                            },
                            color = p.sub,
                            fontSize = 11.5.sp,
                            fontFamily = FontFamily.Monospace
                        )
                    }
                    StatusPill(
                        text = when {
                            testing -> "测试中 ${elapsedSec}s"
                            isOnHomeWifi -> "已接入自家 Wi-Fi"
                            else -> "未连自家 Wi-Fi"
                        },
                        fg = when {
                            testing -> p.brand
                            isOnHomeWifi -> p.ok
                            else -> p.err
                        },
                        bg = when {
                            testing -> p.cardAlt
                            isOnHomeWifi -> p.okBg
                            else -> p.errBg
                        }
                    )
                }

                // 3-Column Radio Telemetry Strip
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .clip(RoundedCornerShape(13.dp))
                        .background(p.mutedBg)
                        .padding(vertical = 10.dp, horizontal = 8.dp),
                    horizontalArrangement = Arrangement.SpaceEvenly
                ) {
                    RoamMiniMetric(
                        label = "信号强度",
                        value = if (liveRadio.hasValidRssi) "${liveRadio.rssiDbm} dBm" else "-",
                        color = if (liveRadio.hasValidRssi) roamRssiColor(liveRadio.rssiDbm, p) else p.sub
                    )
                    RoamMiniMetric(
                        label = "频段 / 信道",
                        value = if (liveRadio.channel > 0) "${liveRadio.band} · Ch${liveRadio.channel}" else "-",
                        color = p.text
                    )
                    RoamMiniMetric(
                        label = "速率 / 制式",
                        value = if (liveRadio.txMbps > 0) "${liveRadio.txMbps}M · ${liveRadio.standardLabel}" else liveRadio.standardLabel,
                        color = p.brand
                    )
                }

                // Room/Location Tag Selector (for walking test annotation)
                Column(verticalArrangement = Arrangement.spacedBy(5.dp)) {
                    Text("当前走动点位标记（漫游事件将自动带上所在房间）", color = p.sub, fontSize = 11.5.sp)
                    Row(
                        modifier = Modifier.fillMaxWidth().horizontalScroll(rememberScrollState()),
                        horizontalArrangement = Arrangement.spacedBy(6.dp)
                    ) {
                        ROAM_LOCATION_TAGS.forEach { tag ->
                            val sel = selectedTag == tag
                            Surface(
                                shape = RoundedCornerShape(999.dp),
                                color = if (sel) p.brand else p.mutedBg,
                                border = BorderStroke(1.dp, if (sel) p.brand else p.border),
                                modifier = Modifier
                                    .clip(RoundedCornerShape(999.dp))
                                    .clickable { selectedTag = tag }
                            ) {
                                Text(
                                    text = tag,
                                    color = if (sel) Color.White else p.text,
                                    fontSize = 11.5.sp,
                                    fontWeight = if (sel) FontWeight.Bold else FontWeight.Medium,
                                    modifier = Modifier.padding(horizontal = 11.dp, vertical = 5.dp)
                                )
                            }
                        }
                    }
                }

                // Start / Stop Button (STRICTLY locked unless connected to Home Wi-Fi!)
                Button(
                    enabled = testing || isOnHomeWifi,
                    onClick = {
                        if (testing) {
                            testing = false
                        } else {
                            if (!hasLocPerm) {
                                locLauncher.launch(Manifest.permission.ACCESS_FINE_LOCATION)
                            }
                            resetTestStats()
                            testing = true
                        }
                    },
                    shape = RoundedCornerShape(14.dp),
                    colors = ButtonDefaults.buttonColors(
                        containerColor = if (testing) p.err else p.brand,
                        disabledContainerColor = p.border
                    ),
                    modifier = Modifier.fillMaxWidth().height(46.dp)
                ) {
                    Icon(
                        imageVector = if (testing) Icons.Rounded.Stop else Icons.Rounded.PlayArrow,
                        contentDescription = null,
                        tint = Color.White,
                        modifier = Modifier.size(20.dp)
                    )
                    Spacer(modifier = Modifier.width(6.dp))
                    Text(
                        text = when {
                            testing -> "停止漫游测试并查看综合评分"
                            isOnHomeWifi -> "开始 Wi-Fi 漫游测试（手持在房间间走动）"
                            else -> "请先连接自家 Wi-Fi 才可开始测试"
                        },
                        color = Color.White,
                        fontSize = 13.5.sp,
                        fontWeight = FontWeight.Bold
                    )
                }
            }

            // 3. Real-Time 4-Metric KPI Strip
            Row(modifier = Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                RoamKpiTile(
                    title = "漫游次数",
                    value = "${events.size} 次",
                    sub = "${visitedNodes.size} 个节点",
                    accent = p.brand,
                    modifier = Modifier.weight(1f)
                )
                RoamKpiTile(
                    title = "最大切换耗时",
                    value = if (events.isNotEmpty()) "${maxSwitchMs}ms" else "-",
                    sub = if (events.isNotEmpty()) roamGradeShort(maxSwitchMs, events.maxOf { it.droppedPackets }) else "等待切换",
                    accent = if (maxSwitchMs <= 50L) p.ok else if (maxSwitchMs <= 180L) p.warn else p.err,
                    modifier = Modifier.weight(1f)
                )
            }
            Row(modifier = Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                RoamKpiTile(
                    title = "网关实时延迟",
                    value = if (latestRttMs >= 0) "${latestRttMs}ms" else if (testing) "丢包" else "-",
                    sub = if (rttOkCount > 0) "均 ${avgRtt}ms · 峰 ${maxRttMs}ms" else "10Hz 直连探测",
                    accent = if (latestRttMs in 0..25) p.ok else if (latestRttMs > 25) p.warn else p.err,
                    modifier = Modifier.weight(1f)
                )
                RoamKpiTile(
                    title = "全程丢包率",
                    value = String.format(Locale.US, "%.1f%%", lossPct),
                    sub = "丢 $totalDropped / 发 $totalSent 包",
                    accent = if (lossPct <= 0.5) p.ok else if (lossPct <= 3.0) p.warn else p.err,
                    modifier = Modifier.weight(1f)
                )
            }

            // 4. Live Dual-Trace Waveform Chart (RSSI + Roam Handover Markers + Drops)
            ZwrtCard {
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.SpaceBetween,
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    Text("实时信号与漫游切换曲线", color = p.text, fontSize = 14.sp, fontWeight = FontWeight.Bold)
                    Text("蓝线:信号dBm · 金虚线:切换点 · 红点:丢包", color = p.sub, fontSize = 10.5.sp)
                }
                RoamingWaveformCanvas(samples = samples, palette = p)
            }

            // 5. Overall Roaming Grade Card (shown once any packets sent and stopped, or once >=1 roam occurred)
            if ((totalSent >= 20 && !testing) || events.isNotEmpty()) {
                val (gradeLetter, gradeTitle, gradeSummary, gradeColor, gradeBg) = evaluateRoamingReport(
                    events = events,
                    lossPct = lossPct,
                    avgRttMs = avgRtt,
                    visitedCount = visitedNodes.size,
                    p = p
                )
                Surface(
                    shape = RoundedCornerShape(18.dp),
                    color = gradeBg,
                    border = BorderStroke(1.dp, gradeColor.copy(alpha = 0.35f)),
                    modifier = Modifier.fillMaxWidth()
                ) {
                    Row(
                        modifier = Modifier.padding(14.dp),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(12.dp)
                    ) {
                        Box(
                            modifier = Modifier
                                .size(48.dp)
                                .clip(CircleShape)
                                .background(gradeColor),
                            contentAlignment = Alignment.Center
                        ) {
                            Text(gradeLetter, color = Color.White, fontSize = 22.sp, fontWeight = FontWeight.ExtraBold)
                        }
                        Column(modifier = Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(3.dp)) {
                            Text(gradeTitle, color = gradeColor, fontSize = 14.sp, fontWeight = FontWeight.Bold)
                            Text(gradeSummary, color = p.text, fontSize = 12.sp, lineHeight = 17.sp)
                        }
                    }
                }
            }

            // 6. Visited AP Nodes Breakdown
            if (visitedNodes.isNotEmpty()) {
                ZwrtCard {
                    Text("本次走动经过的 AP / 频段节点 (${visitedNodes.size})", color = p.text, fontSize = 14.sp, fontWeight = FontWeight.Bold)
                    visitedNodes.values.forEach { node ->
                        val activeNow = liveRadio.bssid.equals(node.bssid, ignoreCase = true)
                        Surface(
                            shape = RoundedCornerShape(12.dp),
                            color = if (activeNow) p.cardAlt else p.mutedBg,
                            border = BorderStroke(1.dp, if (activeNow) p.brand.copy(alpha = 0.5f) else p.border),
                            modifier = Modifier.fillMaxWidth()
                        ) {
                            Row(
                                modifier = Modifier.padding(horizontal = 11.dp, vertical = 9.dp),
                                horizontalArrangement = Arrangement.SpaceBetween,
                                verticalAlignment = Alignment.CenterVertically
                            ) {
                                Column(modifier = Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(2.dp)) {
                                    Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                                        Text(node.label, color = p.text, fontSize = 13.sp, fontWeight = FontWeight.Bold)
                                        if (activeNow) StatusPill("当前连接", p.ok, p.okBg)
                                    }
                                    Text(
                                        text = "${node.bssid} · ${node.band} Ch${node.channel} · 停留 ${node.dwellMs / 1000}s",
                                        color = p.sub,
                                        fontSize = 11.sp,
                                        fontFamily = FontFamily.Monospace
                                    )
                                }
                                Column(horizontalAlignment = Alignment.End) {
                                    Text(
                                        text = "${node.avgRssi} dBm",
                                        color = roamRssiColor(node.avgRssi, p),
                                        fontSize = 13.sp,
                                        fontWeight = FontWeight.Bold
                                    )
                                    Text(
                                        text = "${node.minRssi}~${node.maxRssi}",
                                        color = p.sub,
                                        fontSize = 10.5.sp
                                    )
                                }
                            }
                        }
                    }
                }
            }

            // 7. Roam Event Timeline
            ZwrtCard {
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.SpaceBetween,
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    Text("漫游切换日志 (${events.size})", color = p.text, fontSize = 14.sp, fontWeight = FontWeight.Bold)
                    Text("物理 Wi-Fi 绑卡探测 · 免疫 VPN 代理", color = p.sub, fontSize = 10.5.sp)
                }
                if (events.isEmpty()) {
                    Text(
                        text = if (testing) {
                            "正在持续监测 BSSID 变化与 100ms 级网关丢包... 请拿着手机在主路由与子路由 / 不同房间之间缓慢走动。"
                        } else {
                            "暂无漫游记录。连接自家 Wi-Fi 点击「开始 Wi-Fi 漫游测试」后，在房间之间走动即可自动捕捉每一次 5G/2.4G 或 FTTR/Mesh 节点切换。"
                        },
                        color = p.sub,
                        fontSize = 12.sp,
                        lineHeight = 17.sp
                    )
                } else {
                    events.asReversed().forEach { ev ->
                        val (badgeText, badgeFg, badgeBg) = roamEventGradeBadge(ev.switchDurationMs, ev.droppedPackets, p)
                        Surface(
                            shape = RoundedCornerShape(13.dp),
                            color = p.mutedBg,
                            border = BorderStroke(1.dp, p.border),
                            modifier = Modifier.fillMaxWidth()
                        ) {
                            Column(modifier = Modifier.padding(11.dp), verticalArrangement = Arrangement.spacedBy(5.dp)) {
                                Row(
                                    modifier = Modifier.fillMaxWidth(),
                                    horizontalArrangement = Arrangement.SpaceBetween,
                                    verticalAlignment = Alignment.CenterVertically
                                ) {
                                    Text(
                                        text = "#${ev.index} · ${ev.timeText} · ${ev.locationTag} · ${ev.roamType}",
                                        color = p.text,
                                        fontSize = 12.5.sp,
                                        fontWeight = FontWeight.Bold
                                    )
                                    StatusPill(badgeText, badgeFg, badgeBg)
                                }
                                Text(
                                    text = "${ev.fromLabel} (Ch${ev.fromChannel}, ${ev.fromRssi}dBm)  ->  ${ev.toLabel} (Ch${ev.toChannel}, ${ev.toRssi}dBm)",
                                    color = p.text,
                                    fontSize = 11.5.sp,
                                    lineHeight = 16.sp
                                )
                                Text(
                                    text = "切换中断: ${ev.switchDurationMs} ms · 丢包: ${ev.droppedPackets} 包 · ${ev.fromBssid.takeLast(8)} -> ${ev.toBssid.takeLast(8)}",
                                    color = p.sub,
                                    fontSize = 11.sp,
                                    fontFamily = FontFamily.Monospace
                                )
                            }
                        }
                    }
                }
            }

            Spacer(modifier = Modifier.height(14.dp))
        }
    }
}

@Composable
private fun RoamMiniMetric(label: String, value: String, color: Color) {
    val p = LocalZwrtPalette.current
    Column(horizontalAlignment = Alignment.CenterHorizontally, verticalArrangement = Arrangement.spacedBy(2.dp)) {
        Text(label, color = p.sub, fontSize = 10.5.sp)
        Text(value, color = color, fontSize = 12.5.sp, fontWeight = FontWeight.Bold, textAlign = TextAlign.Center)
    }
}

@Composable
private fun RoamKpiTile(
    title: String,
    value: String,
    sub: String,
    accent: Color,
    modifier: Modifier = Modifier
) {
    val p = LocalZwrtPalette.current
    Surface(
        shape = RoundedCornerShape(16.dp),
        color = p.card,
        border = BorderStroke(1.dp, p.border),
        modifier = modifier
    ) {
        Column(modifier = Modifier.padding(12.dp), verticalArrangement = Arrangement.spacedBy(3.dp)) {
            Text(title, color = p.sub, fontSize = 11.5.sp)
            Text(value, color = accent, fontSize = 18.sp, fontWeight = FontWeight.ExtraBold)
            Text(sub, color = p.sub, fontSize = 11.sp)
        }
    }
}

@Composable
private fun RoamingWaveformCanvas(samples: List<RoamSample>, palette: ZwrtPalette) {
    val gridColor = palette.border
    val lineColor = palette.brand
    val roamMarkerColor = Color(0xFFF59E0B)
    val dropColor = palette.err
    val labelArgb = palette.sub.toArgb()

    Canvas(
        modifier = Modifier
            .fillMaxWidth()
            .height(165.dp)
            .clip(RoundedCornerShape(12.dp))
            .background(palette.mutedBg)
    ) {
        val leftPad = 34.dp.toPx()
        val rightPad = 10.dp.toPx()
        val topPad = 12.dp.toPx()
        val bottomPad = 18.dp.toPx()
        val plotW = (size.width - leftPad - rightPad).coerceAtLeast(1f)
        val plotH = (size.height - topPad - bottomPad).coerceAtLeast(1f)

        val minDbm = -92f
        val maxDbm = -28f
        fun yForDbm(dbm: Int): Float {
            val clamped = dbm.toFloat().coerceIn(minDbm, maxDbm)
            val norm = (clamped - minDbm) / (maxDbm - minDbm)
            return topPad + plotH * (1f - norm)
        }

        val textPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            color = labelArgb
            textSize = 9.5.sp.toPx()
            textAlign = Paint.Align.RIGHT
        }

        listOf(-30, -50, -70, -90).forEach { level ->
            val y = yForDbm(level)
            drawLine(
                color = gridColor,
                start = Offset(leftPad, y),
                end = Offset(leftPad + plotW, y),
                strokeWidth = 1.dp.toPx(),
                pathEffect = PathEffect.dashPathEffect(floatArrayOf(6f, 6f))
            )
            drawContext.canvas.nativeCanvas.drawText("$level", leftPad - 4.dp.toPx(), y + 3.dp.toPx(), textPaint)
        }

        if (samples.size < 2) return@Canvas

        val n = samples.size
        val stepX = plotW / max(1, n - 1).toFloat()
        val linePath = Path()
        val fillPath = Path()

        samples.forEachIndexed { idx, s ->
            val x = leftPad + idx * stepX
            val y = yForDbm(s.rssiDbm)
            if (idx == 0) {
                linePath.moveTo(x, y)
                fillPath.moveTo(x, topPad + plotH)
                fillPath.lineTo(x, y)
            } else {
                linePath.lineTo(x, y)
                fillPath.lineTo(x, y)
            }
        }
        fillPath.lineTo(leftPad + (n - 1) * stepX, topPad + plotH)
        fillPath.close()

        drawPath(
            path = fillPath,
            brush = Brush.verticalGradient(
                colors = listOf(lineColor.copy(alpha = 0.28f), lineColor.copy(alpha = 0.02f)),
                startY = topPad,
                endY = topPad + plotH
            )
        )
        drawPath(
            path = linePath,
            color = lineColor,
            style = Stroke(width = 2.dp.toPx(), cap = StrokeCap.Round)
        )

        // Overlay Roam Event vertical dashed lines & dropped-packet ticks
        samples.forEachIndexed { idx, s ->
            val x = leftPad + idx * stepX
            if (s.isRoamPoint) {
                drawLine(
                    color = roamMarkerColor,
                    start = Offset(x, topPad),
                    end = Offset(x, topPad + plotH),
                    strokeWidth = 1.8.dp.toPx(),
                    pathEffect = PathEffect.dashPathEffect(floatArrayOf(8f, 5f))
                )
                drawCircle(color = roamMarkerColor, radius = 3.5.dp.toPx(), center = Offset(x, yForDbm(s.rssiDbm)))
            }
            if (s.rttMs < 0) {
                drawCircle(color = dropColor, radius = 2.8.dp.toPx(), center = Offset(x, topPad + plotH - 4.dp.toPx()))
            }
        }
    }
}

private fun resolveHomeLanIp(vm: ZwrtViewModel): String {
    val activeTr = RouterSessionEngine.currentActiveTransport()
    if (activeTr != null && activeTr.channel == ActiveChannel.LAN) {
        HttpEndpoint.parse(activeTr.baseUrl)?.host?.takeIf { it.isNotBlank() }?.let { return it }
    }
    if (vm.overview.lanIp.isNotBlank()) return vm.overview.lanIp
    HttpEndpoint.parse(vm.activeProfile.lanUrl)?.host?.takeIf { it.isNotBlank() }?.let { return it }
    return PhysicalNetworkMonitor.snapshot.value.wifiGatewayIp
}

private fun openBoundUdpProbeSocket(wifiNet: Network?): DatagramSocket? {
    return runCatching {
        val sock = DatagramSocket()
        if (wifiNet != null) {
            runCatching { wifiNet.bindSocket(sock) }
        }
        sock.soTimeout = 115
        sock
    }.getOrNull()
}

private fun probeHomeRouterUdp(
    sock: DatagramSocket?,
    lanIp: String,
    expectedRouterId: String
): SingleProbeResult {
    if (sock == null || sock.isClosed) {
        return SingleProbeResult(ok = false, rttMs = -1, needRebind = true)
    }
    return try {
        val payload = "ZWRT_PING_V1".toByteArray(Charsets.UTF_8)
        val addr = InetAddress.getByName(lanIp)
        val t0 = SystemClock.elapsedRealtimeNanos()
        sock.send(DatagramPacket(payload, payload.size, addr, 9089))
        val rxBuf = ByteArray(128)
        val rxPkt = DatagramPacket(rxBuf, rxBuf.size)
        sock.receive(rxPkt)
        val rttMs = max(1, ((SystemClock.elapsedRealtimeNanos() - t0) / 1_000_000L).toInt())
        val txt = String(rxPkt.data, 0, rxPkt.length, Charsets.UTF_8).trim()
        if (!txt.startsWith("ZWRT_PONG_V1")) {
            return SingleProbeResult(ok = false, rttMs = -1)
        }
        val rid = txt.removePrefix("ZWRT_PONG_V1").trim()
        if (expectedRouterId.isNotBlank() && rid.isNotBlank() && rid != expectedRouterId) {
            return SingleProbeResult(ok = false, rttMs = -1, wrongRouter = true)
        }
        SingleProbeResult(ok = true, rttMs = rttMs)
    } catch (e: Exception) {
        val msg = e.message.orEmpty()
        val rebind = msg.contains("EPERM", ignoreCase = true) ||
            msg.contains("ENETUNREACH", ignoreCase = true) ||
            msg.contains("closed", ignoreCase = true)
        SingleProbeResult(ok = false, rttMs = -1, needRebind = rebind)
    }
}

private fun probeHomeRouterTcp(wifiNet: Network?, lanIp: String, port: Int): SingleProbeResult {
    var s: Socket? = null
    return try {
        val t0 = SystemClock.elapsedRealtimeNanos()
        s = wifiNet?.socketFactory?.createSocket() ?: Socket()
        s.connect(InetSocketAddress(lanIp, port), 120)
        val rttMs = max(1, ((SystemClock.elapsedRealtimeNanos() - t0) / 1_000_000L).toInt())
        SingleProbeResult(ok = true, rttMs = rttMs)
    } catch (_: Exception) {
        SingleProbeResult(ok = false, rttMs = -1)
    } finally {
        runCatching { s?.close() }
    }
}

private fun readLiveWifiRadioSnap(context: Context): WifiRadioSnap {
    var capInfo: WifiInfo? = null
    if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) {
        runCatching {
            val cm = context.applicationContext.getSystemService(Context.CONNECTIVITY_SERVICE) as? ConnectivityManager
            val wifiNet = PhysicalNetworkMonitor.snapshot.value.wifiNetwork
            if (cm != null && wifiNet != null) {
                capInfo = cm.getNetworkCapabilities(wifiNet)?.transportInfo as? WifiInfo
            }
        }
    }
    var wmInfo: WifiInfo? = null
    runCatching {
        val wm = context.applicationContext.getSystemService(Context.WIFI_SERVICE) as? WifiManager
        @Suppress("DEPRECATION")
        wmInfo = wm?.connectionInfo
    }

    val best = listOfNotNull(capInfo, wmInfo).firstOrNull { info ->
        !info.bssid.isNullOrBlank() && info.bssid != "02:00:00:00:00:00"
    } ?: capInfo ?: wmInfo ?: return WifiRadioSnap()

    val rawSsid = best.ssid?.removePrefix("\"")?.removeSuffix("\"").orEmpty()
    val ssid = if (rawSsid.isNotBlank() && rawSsid != "<unknown ssid>") rawSsid else ""
    val rawBssid = best.bssid.orEmpty().uppercase()
    val bssid = if (rawBssid != "02:00:00:00:00:00" && rawBssid != "00:00:00:00:00:00") rawBssid else ""
    val freq = best.frequency
    val (band, ch) = freqToBandAndChannel(freq)
    val tx = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) max(0, best.txLinkSpeedMbps) else max(0, best.linkSpeed)
    val rx = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) max(0, best.rxLinkSpeedMbps) else max(0, best.linkSpeed)
    val std = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.R) {
        when (best.wifiStandard) {
            8 -> "Wi-Fi 7"
            6 -> "Wi-Fi 6"
            5 -> "Wi-Fi 5"
            4 -> "Wi-Fi 4"
            else -> "Wi-Fi"
        }
    } else "Wi-Fi"

    return WifiRadioSnap(
        ssid = ssid,
        bssid = bssid,
        rssiDbm = best.rssi,
        freqMhz = freq,
        channel = ch,
        band = band,
        txMbps = tx,
        rxMbps = rx,
        standardLabel = std
    )
}

private fun freqToBandAndChannel(freq: Int): Pair<String, Int> = when {
    freq == 2484 -> "2.4G" to 14
    freq in 2412..2472 -> "2.4G" to ((freq - 2407) / 5)
    freq in 5170..5895 -> "5G" to ((freq - 5000) / 5)
    freq in 5955..7115 -> "6G" to ((freq - 5950) / 5)
    else -> "-" to 0
}

private fun classifyRoamType(fromBand: String, toBand: String): String = when {
    fromBand == "5G" && toBand == "5G" -> "5G 同频节点漫游"
    fromBand == "2.4G" && toBand == "2.4G" -> "2.4G 同频节点漫游"
    fromBand == "5G" && toBand == "2.4G" -> "跨频段降切 (5G->2.4G)"
    fromBand == "2.4G" && toBand == "5G" -> "跨频段优选 (2.4G->5G)"
    else -> "节点切换 ($fromBand->$toBand)"
}

private fun roamRssiColor(rssi: Int, p: ZwrtPalette): Color = when {
    rssi >= -60 -> p.ok
    rssi >= -72 -> p.warn
    else -> p.err
}

private fun roamGradeShort(ms: Long, drops: Int): String = when {
    ms <= 60L && drops == 0 -> "极佳 · 无感"
    ms <= 160L && drops <= 1 -> "良好 · 流畅"
    ms <= 400L -> "一般 · 轻微抖动"
    else -> "较慢 · 易卡顿"
}

private fun roamEventGradeBadge(ms: Long, drops: Int, p: ZwrtPalette): Triple<String, Color, Color> = when {
    ms <= 60L && drops == 0 -> Triple("无感切换", p.ok, p.okBg)
    ms <= 160L && drops <= 1 -> Triple("流畅漫游", p.brand, p.cardAlt)
    ms <= 400L -> Triple("轻微卡顿", p.warn, p.warnBg)
    else -> Triple("中断明显", p.err, p.errBg)
}

private data class RoamReportResult(
    val letter: String,
    val title: String,
    val summary: String,
    val fg: Color,
    val bg: Color
)

private fun evaluateRoamingReport(
    events: List<RoamEvent>,
    lossPct: Double,
    avgRttMs: Int,
    visitedCount: Int,
    p: ZwrtPalette
): RoamReportResult {
    if (events.isEmpty()) {
        val stable = lossPct <= 1.0 && avgRttMs <= 25
        return RoamReportResult(
            letter = if (stable) "A" else "B",
            title = if (stable) "单节点信号稳定（未触发漫游）" else "当前区域未触发漫游，但存在延迟抖动",
            summary = "共经过 $visitedCount 个节点，全程平均延迟 ${avgRttMs}ms，丢包率 ${String.format(Locale.US, "%.1f", lossPct)}%。若家中有子路由/FTTR，请继续走近另一节点或检查 802.11k/v/r 开关。",
            fg = if (stable) p.ok else p.warn,
            bg = if (stable) p.okBg else p.warnBg
        )
    }

    val maxMs = events.maxOf { it.switchDurationMs }
    val totalRoamDrops = events.sumOf { it.droppedPackets }
    val minTriggerRssi = events.minOf { it.fromRssi }
    val stickyHint = if (minTriggerRssi <= -78) "（切换前临界信号跌至 ${minTriggerRssi}dBm，偏粘滞，可适当提高弱信号踢除阈值）" else ""

    return when {
        maxMs <= 60L && totalRoamDrops == 0 && lossPct <= 0.8 -> RoamReportResult(
            letter = "S",
            title = "极佳 · 电竞级无感漫游",
            summary = "共完成 ${events.size} 次切换，最大耗时 ${maxMs}ms，漫游 0 丢包，语音/游戏通话完全无感$stickyHint。",
            fg = p.ok,
            bg = p.okBg
        )
        maxMs <= 180L && totalRoamDrops <= 2 && lossPct <= 2.5 -> RoamReportResult(
            letter = "A",
            title = "良好 · 流畅无缝漫游",
            summary = "共完成 ${events.size} 次切换，最大耗时 ${maxMs}ms，漫游丢包 $totalRoamDrops 包，视频/微信通话基本无感$stickyHint。",
            fg = p.brand,
            bg = p.cardAlt
        )
        maxMs <= 450L && lossPct <= 6.0 -> RoamReportResult(
            letter = "B",
            title = "一般 · 切换有轻微停顿",
            summary = "共完成 ${events.size} 次切换，最大耗时 ${maxMs}ms，丢包 $totalRoamDrops 包；建议检查主从路由是否开启 802.11k/v/r 快速漫游$stickyHint。",
            fg = p.warn,
            bg = p.warnBg
        )
        else -> RoamReportResult(
            letter = "C",
            title = "待优化 · 切换断流较明显",
            summary = "共完成 ${events.size} 次切换，最大中断 ${maxMs}ms，总丢包率 ${String.format(Locale.US, "%.1f", lossPct)}%；建议调整子路由摆放重叠区并开启 802.11k/v/r$stickyHint。",
            fg = p.err,
            bg = p.errBg
        )
    }
}
