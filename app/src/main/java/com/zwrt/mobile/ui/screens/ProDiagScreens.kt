package com.zwrt.mobile.ui.screens

import android.Manifest
import android.content.Context
import android.content.pm.PackageManager
import android.graphics.Paint
import android.graphics.Typeface
import android.net.wifi.ScanResult
import android.net.wifi.WifiManager
import android.os.Build
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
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
import androidx.compose.ui.graphics.*
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.core.content.ContextCompat
import com.zwrt.mobile.model.*
import com.zwrt.mobile.net.ZwrtApiClient
import com.zwrt.mobile.ui.ZwrtViewModel
import com.zwrt.mobile.ui.theme.*
import kotlinx.coroutines.delay
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import java.net.Inet4Address
import java.net.Inet6Address
import java.net.NetworkInterface
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale
import kotlin.math.ln
import kotlin.math.max
import kotlin.math.roundToInt

// ============================================================================
// 1. ZTE 15-ITEM 3-DOMAIN DEEP NETWORK HEALTH CHECK & ONE-KEY OPTIMIZE
// ============================================================================

@Composable
fun HealthCheckSubScreen(vm: ZwrtViewModel) {
    val p = LocalZwrtPalette.current
    val scope = rememberCoroutineScope()

    var scanning by remember { mutableStateOf(true) }
    var scanStageText by remember { mutableStateOf("正在检测外网拨号、光功率与有线网口...") }
    var scanProgress by remember { mutableStateOf(0.18f) }
    var result by remember { mutableStateOf<HealthCheckResult?>(null) }
    var optimizing by remember { mutableStateOf(false) }

    fun startInspection() {
        scanning = true
        scanProgress = 0.15f
        scanStageText = "第 1/3 阶段：正在检测外网拨号、DNS 延迟与光路物理层..."
        scope.launch {
            delay(260)
            scanProgress = 0.52f
            scanStageText = "第 2/3 阶段：正在扫描 2.4G/5G 频谱底噪与周边同频干扰系数..."
            val fetched = runCatching { ZwrtApiClient.fetchHealthCheck(vm.activeProfile) }.getOrNull()
            scanProgress = 0.88f
            scanStageText = "第 3/3 阶段：正在审计防火墙暴露面与 NPU 硬件加速流表..."
            delay(240)
            scanProgress = 1.0f
            result = fetched
            scanning = false
        }
    }

    LaunchedEffect(Unit) {
        startInspection()
    }

    Column(modifier = Modifier.fillMaxSize().background(p.bg)) {
        SubPageTopBar(
            title = "一键深度体检",
            onBack = { vm.closeSub() },
            saveText = "重新检测",
            saving = scanning,
            onSave = { startInspection() }
        )

        Column(
            modifier = Modifier
                .fillMaxSize()
                .verticalScroll(rememberScrollState())
                .padding(14.dp),
            verticalArrangement = Arrangement.spacedBy(12.dp)
        ) {
            // Hero Score & Progress Card
            Surface(
                shape = RoundedCornerShape(22.dp),
                color = Color.Transparent,
                shadowElevation = 2.dp,
                modifier = Modifier.fillMaxWidth()
            ) {
                val scoreVal = result?.score ?: 96
                val gradColors = when {
                    scanning -> listOf(p.brandDark, p.brand)
                    scoreVal >= 90 -> listOf(Color(0xFF047857), Color(0xFF10B981))
                    scoreVal >= 75 -> listOf(Color(0xFFB45309), Color(0xFFF59E0B))
                    else -> listOf(Color(0xFFB91C1C), Color(0xFFEF4444))
                }
                Column(
                    modifier = Modifier
                        .background(Brush.linearGradient(gradColors))
                        .padding(18.dp),
                    verticalArrangement = Arrangement.spacedBy(12.dp)
                ) {
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.SpaceBetween
                    ) {
                        Column(modifier = Modifier.weight(1f).padding(end = 12.dp)) {
                            Text(
                                text = if (scanning) "正在全方位扫描路由器..." else "路由器深度体检已完成",
                                color = Color.White,
                                fontSize = 16.sp,
                                fontWeight = FontWeight.Bold
                            )
                            Spacer(modifier = Modifier.height(4.dp))
                            Text(
                                text = if (scanning) {
                                    scanStageText
                                } else {
                                    val total = result?.items?.size ?: 0
                                    val opt = result?.optimizableCount ?: 0
                                    if (opt > 0) "共完成 $total 项检测，发现 $opt 项可一键优化"
                                    else "共完成 $total 项物理层、射频与安全检测，状态极佳"
                                },
                                color = Color.White.copy(alpha = 0.90f),
                                fontSize = 12.5.sp,
                                lineHeight = 17.sp
                            )
                        }

                        Box(
                            modifier = Modifier.size(82.dp),
                            contentAlignment = Alignment.Center
                        ) {
                            Canvas(modifier = Modifier.fillMaxSize().padding(4.dp)) {
                                drawArc(
                                    color = Color.White.copy(alpha = 0.25f),
                                    startAngle = 135f,
                                    sweepAngle = 270f,
                                    useCenter = false,
                                    style = Stroke(width = 6.5.dp.toPx(), cap = StrokeCap.Round)
                                )
                                val sweep = if (scanning) 270f * scanProgress else 270f * (scoreVal / 100f)
                                drawArc(
                                    color = Color.White,
                                    startAngle = 135f,
                                    sweepAngle = sweep,
                                    useCenter = false,
                                    style = Stroke(width = 6.5.dp.toPx(), cap = StrokeCap.Round)
                                )
                            }
                            Column(horizontalAlignment = Alignment.CenterHorizontally) {
                                Text(
                                    text = if (scanning) "${(scanProgress * 100).roundToInt()}%" else "$scoreVal",
                                    color = Color.White,
                                    fontSize = 22.sp,
                                    fontWeight = FontWeight.Bold
                                )
                                if (!scanning) {
                                    Text("健康分", color = Color.White.copy(alpha = 0.85f), fontSize = 10.sp)
                                }
                            }
                        }
                    }

                    val optCnt = result?.optimizableCount ?: 0
                    if (!scanning && optCnt > 0) {
                        Button(
                            enabled = !optimizing,
                            onClick = {
                                optimizing = true
                                scope.launch {
                                    runCatching {
                                        val applied = ZwrtApiClient.optimizeHealthIssues(vm.activeProfile)
                                        vm.showToast(applied.joinToString("；"))
                                    }.onFailure {
                                        vm.showToast("优化执行失败: ${it.message}")
                                    }
                                    optimizing = false
                                    startInspection()
                                }
                            },
                            shape = RoundedCornerShape(12.dp),
                            colors = ButtonDefaults.buttonColors(containerColor = Color.White),
                            modifier = Modifier.fillMaxWidth()
                        ) {
                            Icon(Icons.Rounded.AutoFixHigh, contentDescription = null, tint = Color(0xFFB45309), modifier = Modifier.size(18.dp))
                            Spacer(modifier = Modifier.width(6.dp))
                            Text(
                                text = if (optimizing) "正在应用最优参数..." else "立即一键优化 ($optCnt 项)",
                                color = Color(0xFFB45309),
                                fontWeight = FontWeight.Bold,
                                fontSize = 13.5.sp
                            )
                        }
                    }
                }
            }

            if (!scanning && result == null) {
                ZwrtCard {
                    Text("未能获取体检数据，请检查与路由器的网络连接后点击右上角重新检测。", color = p.err, fontSize = 13.sp)
                }
            }

            // Grouped 3-Domain 15-Item Report
            val grouped = result?.items?.groupBy { it.domain }.orEmpty()
            grouped.forEach { (domainName, domainItems) ->
                val warnInDom = domainItems.count { it.status != "ok" }
                ZwrtCard {
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.SpaceBetween,
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        Text(domainName, color = p.text, fontSize = 14.sp, fontWeight = FontWeight.Bold)
                        StatusPill(
                            text = if (warnInDom == 0) "${domainItems.size}项全部正常" else "发现 ${warnInDom} 项注意",
                            fg = if (warnInDom == 0) p.ok else p.warn,
                            bg = if (warnInDom == 0) p.okBg else p.warnBg
                        )
                    }

                    domainItems.forEach { it ->
                        Surface(
                            shape = RoundedCornerShape(13.dp),
                            color = p.mutedBg,
                            border = BorderStroke(
                                1.dp,
                                when (it.status) {
                                    "err" -> p.err.copy(alpha = 0.45f)
                                    "warn" -> p.warn.copy(alpha = 0.45f)
                                    else -> p.border
                                }
                            ),
                            modifier = Modifier.fillMaxWidth()
                        ) {
                            Column(
                                modifier = Modifier.padding(11.dp),
                                verticalArrangement = Arrangement.spacedBy(4.dp)
                            ) {
                                Row(
                                    modifier = Modifier.fillMaxWidth(),
                                    horizontalArrangement = Arrangement.SpaceBetween,
                                    verticalAlignment = Alignment.CenterVertically
                                ) {
                                    Text(
                                        text = it.title,
                                        color = p.text,
                                        fontSize = 13.sp,
                                        fontWeight = FontWeight.SemiBold,
                                        modifier = Modifier.weight(1f).padding(end = 8.dp)
                                    )
                                    val (lbl, fg, bg) = when {
                                        it.optimizable -> Triple("可一键优化", p.warn, p.warnBg)
                                        it.status == "ok" -> Triple("正常", p.ok, p.okBg)
                                        it.status == "warn" -> Triple("注意", p.warn, p.warnBg)
                                        else -> Triple("异常", p.err, p.errBg)
                                    }
                                    StatusPill(lbl, fg, bg)
                                }
                                Text(
                                    text = it.valueText,
                                    color = if (it.status == "ok") p.brand else p.warn,
                                    fontSize = 12.5.sp,
                                    fontWeight = FontWeight.Bold
                                )
                                Text(
                                    text = it.detail,
                                    color = p.sub,
                                    fontSize = 11.5.sp,
                                    lineHeight = 16.sp
                                )
                            }
                        }
                    }
                }
            }
        }
    }
}

// ============================================================================
// 2. ZTE SMARTLIFE DUAL-SEGMENT SMART NETWORK SPEEDTEST (智能网络 / 分段测速)
// ============================================================================

@Composable
fun SpeedTestSubScreen(vm: ZwrtViewModel) {
    val p = LocalZwrtPalette.current
    val scope = rememberCoroutineScope()

    val isLocalWifi = vm.canEditWanAndPon
    var mode by remember { mutableStateOf(if (isLocalWifi) "segment" else "wan") } // "segment" | "lan" | "wan"
    var running by remember { mutableStateOf(false) }
    var activeSegment by remember { mutableStateOf(0) } // 0=idle, 1=LAN Wi-Fi, 2=WAN Internet
    var statusText by remember { mutableStateOf("选择测速模式，一键诊断家庭 Wi-Fi 空口与外网宽带真实速率") }

    var liveGaugeMbps by remember { mutableStateOf(0.0) }
    var curvePoints by remember { mutableStateOf<List<Float>>(emptyList()) }

    var lanDownMbps by remember { mutableStateOf(0.0) }
    var lanUpMbps by remember { mutableStateOf(0.0) }
    var wanDownMbps by remember { mutableStateOf(0.0) }
    var wanUpMbps by remember { mutableStateOf(0.0) }
    var latencyMs by remember { mutableStateOf(0.0) }
    var jitterMs by remember { mutableStateOf(0.0) }
    var lossPct by remember { mutableStateOf(0) }

    var history by remember { mutableStateOf(vm.store.getSpeedHistory()) }

    DisposableEffect(Unit) {
        onDispose {
            scope.launch { ZwrtApiClient.stopWanSpeedJob(vm.activeProfile) }
        }
    }

    fun startSpeedMeasure() {
        if (running) return
        running = true
        liveGaugeMbps = 0.0
        curvePoints = emptyList()
        if (mode != "wan") { lanDownMbps = 0.0; lanUpMbps = 0.0 }
        if (mode != "lan") { wanDownMbps = 0.0; wanUpMbps = 0.0 }

        scope.launch {
            try {
                val trace = mutableListOf<Float>()

                // SEGMENT 1: Phone <-> Main Router LAN Wi-Fi Benchmark
                if (mode == "segment" || mode == "lan") {
                    activeSegment = 1
                    statusText = "正在测试第1阶段：我自己 到 主网关 的内网时延..."
                    val (lRtt, lJit) = ZwrtApiClient.measureLanRttAndJitter(vm.activeProfile)
                    latencyMs = lRtt
                    jitterMs = lJit
                    lossPct = 0

                    statusText = "正在测试第1阶段：我自己 到 主网关 的无线下行速度..."
                    val lDown = ZwrtApiClient.benchmarkLanDownload(vm.activeProfile, 3200L) { cur ->
                        liveGaugeMbps = cur
                        trace.add(cur.toFloat())
                        curvePoints = trace.toList()
                    }
                    lanDownMbps = lDown

                    statusText = "正在测试第1阶段：我自己 到 主网关 的无线上行速度..."
                    val lUp = ZwrtApiClient.benchmarkLanUpload(vm.activeProfile, 2400L) { cur ->
                        liveGaugeMbps = cur
                        trace.add(cur.toFloat())
                        curvePoints = trace.toList()
                    }
                    lanUpMbps = lUp
                }

                // SEGMENT 2: Main Router <-> Internet Multi-Dial Broadband Benchmark
                if (mode == "segment" || mode == "wan") {
                    activeSegment = 2
                    statusText = "正在测试第2阶段：主网关 到 互联网 的公网带宽..."
                    ZwrtApiClient.startWanSpeedJob(vm.activeProfile)
                    var safetyTicks = 0
                    while (isActive && running && safetyTicks < 55) {
                        delay(380)
                        val st = runCatching { ZwrtApiClient.pollWanSpeedJob(vm.activeProfile) }.getOrNull()
                        if (st == null) {
                            safetyTicks++
                            continue
                        }
                        liveGaugeMbps = st.currentMbps
                        if (st.latencyMs > 0) {
                            latencyMs = st.latencyMs
                            jitterMs = st.jitterMs
                            lossPct = st.lossPct
                        }
                        if (st.downAvgMbps > 0) wanDownMbps = st.downAvgMbps
                        if (st.upAvgMbps > 0) wanUpMbps = st.upAvgMbps
                        if (st.curve.isNotEmpty()) {
                            curvePoints = trace + st.curve
                        }
                        statusText = when (st.phase) {
                            "ping" -> "正在测量 主网关 到 互联网 时延与抖动..."
                            "download" -> "正在测量 主网关 到 互联网 的下载速率 (${st.nodeName})..."
                            "upload" -> "正在测量 主网关 到 互联网 的上传速率..."
                            else -> "外网宽带测速完成"
                        }
                        if (!st.running && (st.phase == "done" || st.phase == "error")) {
                            wanDownMbps = st.downAvgMbps
                            wanUpMbps = st.upAvgMbps
                            break
                        }
                        safetyTicks++
                    }
                }

                liveGaugeMbps = if (mode == "lan") lanDownMbps else wanDownMbps
                activeSegment = 0
                statusText = when (mode) {
                    "segment" -> "分段测速完成（共 2 段：内网无线段 + 外网宽带段）"
                    "lan" -> "内网无线空口测速完成"
                    else -> "路由器外网宽带测速完成"
                }

                val ts = SimpleDateFormat("MM-dd HH:mm", Locale.getDefault()).format(Date())
                val modeName = when (mode) {
                    "segment" -> "分段全测"
                    "lan" -> "内网测速"
                    else -> "宽带外网"
                }
                val rec = SpeedHistoryEntry(
                    timestampText = ts,
                    modeLabel = modeName,
                    lanDownMbps = lanDownMbps,
                    lanUpMbps = lanUpMbps,
                    wanDownMbps = wanDownMbps,
                    wanUpMbps = wanUpMbps,
                    latencyMs = latencyMs,
                    jitterMs = jitterMs
                )
                vm.store.prependSpeedHistory(rec)
                history = vm.store.getSpeedHistory()
            } catch (e: Exception) {
                statusText = "测速中断: ${e.message}"
            } finally {
                activeSegment = 0
                running = false
            }
        }
    }

    fun stopMeasure() {
        running = false
        activeSegment = 0
        statusText = "已手动停止测速"
        scope.launch { ZwrtApiClient.stopWanSpeedJob(vm.activeProfile) }
    }

    Column(modifier = Modifier.fillMaxSize().background(p.bg)) {
        SubPageTopBar(
            title = "智能网络测速",
            onBack = {
                if (running) stopMeasure()
                vm.closeSub()
            }
        )

        Column(
            modifier = Modifier
                .fillMaxSize()
                .verticalScroll(rememberScrollState())
                .padding(14.dp),
            verticalArrangement = Arrangement.spacedBy(12.dp)
        ) {
            // Current Environment Indicator (ZTE style)
            Surface(
                shape = RoundedCornerShape(12.dp),
                color = p.cardAlt,
                modifier = Modifier.fillMaxWidth()
            ) {
                Row(
                    modifier = Modifier.padding(horizontal = 12.dp, vertical = 8.dp),
                    horizontalArrangement = Arrangement.SpaceBetween,
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    Text(
                        text = if (isLocalWifi) "当前网络环境为：Wi-Fi（本路由内网）" else "当前网络环境为：异地/移动网络",
                        color = p.brand,
                        fontSize = 12.sp,
                        fontWeight = FontWeight.SemiBold
                    )
                    Text(
                        text = if (isLocalWifi) "支持双段全测" else "支持网关外网测速",
                        color = p.sub,
                        fontSize = 11.5.sp
                    )
                }
            }

            // 3 Mode Selector
            SegmentedRow(
                options = listOf(
                    "segment" to "分段全测 (推荐)",
                    "lan" to "内网无线测速",
                    "wan" to "网关宽带测速"
                ),
                selectedKey = mode,
                onSelect = {
                    if (!running) {
                        if (!isLocalWifi && it != "wan") {
                            vm.showToast("非本路由 Wi-Fi 环境下仅支持网关宽带测速")
                        } else {
                            mode = it
                        }
                    }
                }
            )

            // ZTE Segmented Topology Progress Card: [我自己] <---> [主网关] <---> [互联网]
            ZwrtCard {
                Text("分段测速链路拓扑", color = p.text, fontSize = 13.5.sp, fontWeight = FontWeight.Bold)
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.SpaceBetween
                ) {
                    SegmentNodeBadge(icon = Icons.Rounded.Smartphone, label = "我自己", active = activeSegment == 1)
                    SegmentLinkBridge(
                        title = "第1段·内网",
                        speedText = if (lanDownMbps > 0) "↓${lanDownMbps.roundToInt()}M\n↑${lanUpMbps.roundToInt()}M" else if (mode == "wan") "跳过" else "待测",
                        testing = activeSegment == 1,
                        modifier = Modifier.weight(1f)
                    )
                    SegmentNodeBadge(icon = Icons.Rounded.Router, label = "主网关", active = activeSegment == 1 || activeSegment == 2)
                    SegmentLinkBridge(
                        title = "第2段·外网",
                        speedText = if (wanDownMbps > 0) "↓${wanDownMbps.roundToInt()}M\n↑${wanUpMbps.roundToInt()}M" else if (mode == "lan") "跳过" else "待测",
                        testing = activeSegment == 2,
                        modifier = Modifier.weight(1f)
                    )
                    SegmentNodeBadge(icon = Icons.Rounded.Public, label = "互联网", active = activeSegment == 2)
                }
            }

            // Central Speedometer Gauge + Real-time Curve + Quality Metrics
            ZwrtCard {
                Column(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalAlignment = Alignment.CenterHorizontally,
                    verticalArrangement = Arrangement.spacedBy(8.dp)
                ) {
                    Box(modifier = Modifier.size(185.dp), contentAlignment = Alignment.Center) {
                        val brandColor = p.brand
                        val trackColor = p.mutedBg
                        Canvas(modifier = Modifier.fillMaxSize().padding(12.dp)) {
                            drawArc(
                                color = trackColor,
                                startAngle = 140f,
                                sweepAngle = 260f,
                                useCenter = false,
                                style = Stroke(width = 13.dp.toPx(), cap = StrokeCap.Round)
                            )
                            // Logarithmic sweep 0 .. 2500 Mbps
                            val norm = if (liveGaugeMbps <= 0.1) 0f
                            else (ln(liveGaugeMbps + 1.0) / ln(2501.0)).toFloat().coerceIn(0f, 1f)
                            drawArc(
                                brush = Brush.sweepGradient(listOf(brandColor, Color(0xFF10B981), brandColor)),
                                startAngle = 140f,
                                sweepAngle = 260f * norm,
                                useCenter = false,
                                style = Stroke(width = 13.dp.toPx(), cap = StrokeCap.Round)
                            )
                        }
                        Column(horizontalAlignment = Alignment.CenterHorizontally) {
                            Text(
                                text = String.format("%.1f", liveGaugeMbps),
                                color = p.text,
                                fontSize = 32.sp,
                                fontWeight = FontWeight.Bold
                            )
                            Text("Mbps", color = p.sub, fontSize = 12.5.sp, fontWeight = FontWeight.SemiBold)
                            if (activeSegment > 0) {
                                StatusPill("第${activeSegment}段测速中", p.brand, p.cardAlt, modifier = Modifier.padding(top = 4.dp))
                            }
                        }
                    }

                    Text(
                        text = statusText,
                        color = p.sub,
                        fontSize = 12.sp,
                        textAlign = TextAlign.Center,
                        lineHeight = 16.sp
                    )

                    // Real-time Speed Waveform Area Chart
                    if (curvePoints.size >= 2) {
                        val lineColor = p.brand
                        Canvas(
                            modifier = Modifier
                                .fillMaxWidth()
                                .height(64.dp)
                                .clip(RoundedCornerShape(10.dp))
                                .background(p.mutedBg)
                                .padding(horizontal = 8.dp, vertical = 6.dp)
                        ) {
                            val maxV = (curvePoints.maxOrNull() ?: 100f).coerceAtLeast(10f)
                            val stepX = size.width / (curvePoints.size - 1).coerceAtLeast(1)
                            val strokePath = Path()
                            val fillPath = Path()
                            curvePoints.forEachIndexed { idx, v ->
                                val x = idx * stepX
                                val y = size.height - (v / maxV) * size.height * 0.88f
                                if (idx == 0) {
                                    strokePath.moveTo(x, y)
                                    fillPath.moveTo(x, size.height)
                                    fillPath.lineTo(x, y)
                                } else {
                                    strokePath.lineTo(x, y)
                                    fillPath.lineTo(x, y)
                                }
                            }
                            fillPath.lineTo(size.width, size.height)
                            fillPath.close()
                            drawPath(
                                fillPath,
                                brush = Brush.verticalGradient(listOf(lineColor.copy(alpha = 0.28f), Color.Transparent))
                            )
                            drawPath(strokePath, color = lineColor, style = Stroke(width = 2.dp.toPx(), cap = StrokeCap.Round))
                        }
                    }

                    // Explicit Down / Up Summary Row + 2-Decimal Latency / Jitter / Packet Loss
                    val dispDown = if (mode == "lan") lanDownMbps else wanDownMbps
                    val dispUp = if (mode == "lan") lanUpMbps else wanUpMbps
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.spacedBy(8.dp)
                    ) {
                        MetricSmallBox("下载速率 (Mbps)", if (dispDown > 0) String.format("%.1f", dispDown) else "--", Modifier.weight(1f))
                        MetricSmallBox("上传速率 (Mbps)", if (dispUp > 0) String.format("%.1f", dispUp) else "--", Modifier.weight(1f))
                    }
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.spacedBy(8.dp)
                    ) {
                        MetricSmallBox("时延 (ms)", if (latencyMs > 0) String.format("%.2f", latencyMs) else "--", Modifier.weight(1f))
                        MetricSmallBox("抖动 (ms)", if (latencyMs > 0) String.format("%.2f", jitterMs) else "--", Modifier.weight(1f))
                        MetricSmallBox("丢包 (%)", if (latencyMs > 0) "$lossPct%" else "--", Modifier.weight(1f))
                    }

                    // Smart Bottleneck Conclusion
                    val refSpeed = if (wanDownMbps > 0) wanDownMbps else lanDownMbps
                    if (!running && refSpeed > 0) {
                        val tier = when {
                            refSpeed >= 1500 -> "2000M 超千兆光纤宽带"
                            refSpeed >= 800 -> "1000M 千兆光纤宽带"
                            refSpeed >= 400 -> "500M 高速宽带"
                            refSpeed >= 150 -> "300M 家用宽带"
                            else -> "100M 标准宽带"
                        }
                        val advice = if (lanDownMbps > 0 && wanDownMbps > 0) {
                            if (lanDownMbps >= wanDownMbps * 0.92) "内网 Wi-Fi 空口速率 (${lanDownMbps.roundToInt()}M) 高于或匹配外网带宽 (${wanDownMbps.roundToInt()}M)，无线无瓶颈。"
                            else "内网 Wi-Fi 速率 (${lanDownMbps.roundToInt()}M) 低于外网宽带 (${wanDownMbps.roundToInt()}M)，瓶颈位于当前房间无线信号或终端频宽。"
                        } else "测速已完成，为了准确性测速期间建议暂停大流量 BT 下载。"

                        Surface(shape = RoundedCornerShape(12.dp), color = p.okBg, modifier = Modifier.fillMaxWidth()) {
                            Column(modifier = Modifier.padding(11.dp), verticalArrangement = Arrangement.spacedBy(3.dp)) {
                                Text("您当前的网速相当于：$tier", color = p.ok, fontSize = 13.sp, fontWeight = FontWeight.Bold)
                                Text(advice, color = p.text, fontSize = 11.5.sp, lineHeight = 16.sp)
                            }
                        }
                    }

                    Button(
                        onClick = { if (running) stopMeasure() else startSpeedMeasure() },
                        shape = RoundedCornerShape(14.dp),
                        colors = ButtonDefaults.buttonColors(containerColor = if (running) p.err else p.brand),
                        modifier = Modifier.fillMaxWidth().height(46.dp)
                    ) {
                        Text(
                            text = if (running) "停止测速" else if (lanDownMbps > 0 || wanDownMbps > 0) "重新测速" else "开始测速",
                            color = Color.White,
                            fontSize = 14.5.sp,
                            fontWeight = FontWeight.Bold
                        )
                    }
                }
            }

            // History Records
            if (history.isNotEmpty()) {
                ZwrtCard {
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.SpaceBetween,
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        Text("测速记录 (${history.size})", color = p.text, fontSize = 13.5.sp, fontWeight = FontWeight.Bold)
                        TextButton(onClick = {
                            vm.store.clearSpeedHistory()
                            history = emptyList()
                        }) {
                            Text("清空记录", color = p.sub, fontSize = 12.sp)
                        }
                    }
                    history.forEach { h ->
                        Surface(shape = RoundedCornerShape(12.dp), color = p.mutedBg, modifier = Modifier.fillMaxWidth()) {
                            Row(
                                modifier = Modifier.padding(horizontal = 11.dp, vertical = 9.dp),
                                horizontalArrangement = Arrangement.SpaceBetween,
                                verticalAlignment = Alignment.CenterVertically
                            ) {
                                Column(modifier = Modifier.weight(1f)) {
                                    Text("${h.modeLabel} · ${h.timestampText}", color = p.text, fontSize = 12.5.sp, fontWeight = FontWeight.SemiBold)
                                    Text("时延 ${h.latencyMs}ms · 抖动 ${h.jitterMs}ms", color = p.sub, fontSize = 11.sp)
                                }
                                Column(horizontalAlignment = Alignment.End) {
                                    if (h.lanDownMbps > 0) {
                                        Text("内网 ↓${h.lanDownMbps.roundToInt()} / ↑${h.lanUpMbps.roundToInt()}M", color = p.brand, fontSize = 11.5.sp, fontWeight = FontWeight.SemiBold)
                                    }
                                    if (h.wanDownMbps > 0) {
                                        Text("外网 ↓${h.wanDownMbps.roundToInt()} / ↑${h.wanUpMbps.roundToInt()}M", color = p.ok, fontSize = 11.5.sp, fontWeight = FontWeight.SemiBold)
                                    }
                                }
                            }
                        }
                    }
                }
            }
        }
    }
}

@Composable
private fun SegmentNodeBadge(icon: androidx.compose.ui.graphics.vector.ImageVector, label: String, active: Boolean) {
    val p = LocalZwrtPalette.current
    Column(horizontalAlignment = Alignment.CenterHorizontally, verticalArrangement = Arrangement.spacedBy(4.dp)) {
        Box(
            modifier = Modifier
                .size(36.dp)
                .clip(CircleShape)
                .background(if (active) p.brand else p.mutedBg),
            contentAlignment = Alignment.Center
        ) {
            Icon(icon, contentDescription = null, tint = if (active) Color.White else p.brand, modifier = Modifier.size(19.dp))
        }
        Text(label, color = p.text, fontSize = 11.sp, fontWeight = FontWeight.SemiBold)
    }
}

@Composable
private fun SegmentLinkBridge(title: String, speedText: String, testing: Boolean, modifier: Modifier = Modifier) {
    val p = LocalZwrtPalette.current
    Column(
        modifier = modifier.padding(horizontal = 4.dp),
        horizontalAlignment = Alignment.CenterHorizontally,
        verticalArrangement = Arrangement.spacedBy(2.dp)
    ) {
        Text(title, color = if (testing) p.brand else p.sub, fontSize = 10.5.sp, fontWeight = FontWeight.SemiBold)
        Box(
            modifier = Modifier
                .fillMaxWidth()
                .height(2.5.dp)
                .clip(RoundedCornerShape(2.dp))
                .background(if (testing) p.brand else p.border)
        )
        Text(
            text = speedText,
            color = if (testing) p.brand else p.text,
            fontSize = 10.5.sp,
            fontWeight = FontWeight.Bold,
            textAlign = TextAlign.Center,
            lineHeight = 13.sp
        )
    }
}

@Composable
private fun MetricSmallBox(label: String, value: String, modifier: Modifier = Modifier) {
    val p = LocalZwrtPalette.current
    Surface(shape = RoundedCornerShape(12.dp), color = p.mutedBg, modifier = modifier) {
        Column(
            modifier = Modifier.padding(vertical = 8.dp, horizontal = 6.dp),
            horizontalAlignment = Alignment.CenterHorizontally,
            verticalArrangement = Arrangement.spacedBy(2.dp)
        ) {
            Text(label, color = p.sub, fontSize = 11.sp)
            Text(value, color = p.text, fontSize = 14.sp, fontWeight = FontWeight.Bold)
        }
    }
}

// ============================================================================
// 3. CELLULAR-Z PRO WI-FI SPECTRUM, CONNECTED LINK HUD & BSSID ANALYZER
// ============================================================================

private val CzBg = Color(0xFF10151F)
private val CzCard = Color(0xFF182030)
private val CzBorder = Color(0xFF2B374F)
private val CzGold = Color(0xFFE5B84B)
private val CzText = Color(0xFFF1F5F9)
private val CzSub = Color(0xFF94A3B8)

private val SpectrumPalette = listOf(
    Color(0xFF22C55E),
    Color(0xFF38BDF8),
    Color(0xFFF59E0B),
    Color(0xFFA855F7),
    Color(0xFFEC4899),
    Color(0xFF14B8A6),
    Color(0xFFFB7185),
    Color(0xFFEAB308)
)

@Composable
fun ChannelAnalyzerSubScreen(vm: ZwrtViewModel) {
    val ctx = LocalContext.current
    val scope = rememberCoroutineScope()

    var payload by remember { mutableStateOf(WifiSpectrumPayload()) }
    var scanning by remember { mutableStateOf(true) }
    var bandTab by remember { mutableStateOf("dual") } // "dual" | "2.4G" | "5G"
    var sortBySignal by remember { mutableStateOf(true) }
    var hideBlankSsid by remember { mutableStateOf(false) }

    // Live 60-second RSSI rolling waveform history (1 sample / sec)
    var rssiHistory by remember { mutableStateOf<List<Int>>(emptyList()) }
    var livePhoneInfo by remember { mutableStateOf(readLocalPhoneNetworkSnapshot(ctx)) }
    var hasLocPerm by remember {
        mutableStateOf(
            ContextCompat.checkSelfPermission(ctx, Manifest.permission.ACCESS_FINE_LOCATION) == PackageManager.PERMISSION_GRANTED
        )
    }

    val locLauncher = rememberLauncherForActivityResult(ActivityResultContracts.RequestPermission()) { granted ->
        hasLocPerm = granted
    }

    fun refreshSpectrum(forceRouterScan: Boolean) {
        scanning = true
        scope.launch {
            if (hasLocPerm) {
                runCatching {
                    val wm = ctx.applicationContext.getSystemService(Context.WIFI_SERVICE) as? WifiManager
                    @Suppress("DEPRECATION")
                    wm?.startScan()
                }
            }
            val routerSpec = runCatching { ZwrtApiClient.fetchWifiSpectrum(vm.activeProfile, force = forceRouterScan) }
                .getOrDefault(payload)
            val merged = mergeRouterAndPhoneScan(ctx, hasLocPerm, routerSpec)
            payload = merged
            livePhoneInfo = readLocalPhoneNetworkSnapshot(ctx)
            scanning = false
        }
    }

    LaunchedEffect(Unit) {
        if (!hasLocPerm) {
            locLauncher.launch(Manifest.permission.ACCESS_FINE_LOCATION)
        }
        refreshSpectrum(forceRouterScan = true)
    }

    // 1Hz Live RSSI Telemetry Waveform Sampler + 8s Background Spectrum Refresh
    LaunchedEffect(hasLocPerm) {
        var sec = 0
        while (isActive) {
            val snap = readLocalPhoneNetworkSnapshot(ctx)
            livePhoneInfo = snap
            val curRssi = when {
                snap.wifiRssi in -100..-20 -> snap.wifiRssi
                payload.connected.rssiDbm in -100..-20 -> payload.connected.rssiDbm
                else -> -56
            }
            rssiHistory = (rssiHistory + curRssi).takeLast(60)
            sec++
            if (sec % 8 == 0) {
                val routerSpec = runCatching { ZwrtApiClient.fetchWifiSpectrum(vm.activeProfile, force = false) }.getOrNull()
                if (routerSpec != null) {
                    payload = mergeRouterAndPhoneScan(ctx, hasLocPerm, routerSpec)
                }
            }
            delay(1000)
        }
    }

    val conn = payload.connected
    val dispRssi = if (livePhoneInfo.wifiRssi in -100..-20) livePhoneInfo.wifiRssi else conn.rssiDbm
    val dispSpeed = if (livePhoneInfo.linkMbps > 0) livePhoneInfo.linkMbps else conn.linkSpeedMbps
    val dispFreq = if (livePhoneInfo.freqMhz > 0) livePhoneInfo.freqMhz else conn.freqMhz
    val dispCh = if (livePhoneInfo.freqMhz > 0) freqToChAndroid(livePhoneInfo.freqMhz) else conn.channel
    val dispIpv4 = livePhoneInfo.ipv4.ifBlank { conn.phoneIpv4.ifBlank { "10.0.0.x" } }
    val dispIpv6 = livePhoneInfo.ipv6.ifBlank { "fe80::zwrt:sta" }
    val dispSsid = livePhoneInfo.ssid.ifBlank { conn.apSsid.ifBlank { "ZWRT_WiFi" } }

    Column(modifier = Modifier.fillMaxSize().background(CzBg)) {
        // Dark Cellular-Z Top Header
        Surface(color = CzCard, shadowElevation = 2.dp) {
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(horizontal = 10.dp, vertical = 9.dp),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.SpaceBetween
            ) {
                TextButton(onClick = { vm.closeSub() }, contentPadding = PaddingValues(horizontal = 6.dp)) {
                    Icon(Icons.Rounded.ChevronLeft, contentDescription = null, tint = CzText)
                    Text("返回", color = CzText, fontSize = 13.sp)
                }
                Text("Wi-Fi 频谱与信道分析", color = CzGold, fontSize = 15.sp, fontWeight = FontWeight.Bold)
                Surface(
                    shape = RoundedCornerShape(999.dp),
                    color = CzGold.copy(alpha = 0.18f),
                    border = BorderStroke(1.dp, CzGold),
                    modifier = Modifier.clip(RoundedCornerShape(999.dp)).clickable { refreshSpectrum(true) }
                ) {
                    Text(
                        text = if (scanning) "扫描中" else "刷新扫描",
                        color = CzGold,
                        fontSize = 11.5.sp,
                        fontWeight = FontWeight.Bold,
                        modifier = Modifier.padding(horizontal = 11.dp, vertical = 5.dp)
                    )
                }
            }
        }

        Column(
            modifier = Modifier
                .fillMaxSize()
                .verticalScroll(rememberScrollState())
                .padding(12.dp),
            verticalArrangement = Arrangement.spacedBy(12.dp)
        ) {
            // ================= PANEL 1: 已连接 (Cellular-Z Connected Link + 60s RSSI Chart) =================
            Surface(
                shape = RoundedCornerShape(16.dp),
                color = CzCard,
                border = BorderStroke(1.dp, CzBorder),
                modifier = Modifier.fillMaxWidth()
            ) {
                Column(modifier = Modifier.padding(12.dp), verticalArrangement = Arrangement.spacedBy(10.dp)) {
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.SpaceBetween,
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        Text("已连接", color = CzText, fontSize = 14.sp, fontWeight = FontWeight.Bold)
                        Text(
                            text = "底噪 ${conn.noiseDbm}dBm · 空口占用 ${conn.busyPct}%",
                            color = CzGold,
                            fontSize = 11.sp,
                            fontWeight = FontWeight.Medium
                        )
                    }

                    // 3-Column Cellular-Z Link Header: [Phone] | [Link Air Params] | [Router AP]
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        // Col 1: Phone
                        Column(
                            modifier = Modifier.weight(1f),
                            horizontalAlignment = Alignment.CenterHorizontally,
                            verticalArrangement = Arrangement.spacedBy(2.dp)
                        ) {
                            Icon(Icons.Rounded.Smartphone, contentDescription = null, tint = CzText, modifier = Modifier.size(26.dp))
                            Text(livePhoneInfo.brandModel, color = CzGold, fontSize = 11.5.sp, fontWeight = FontWeight.SemiBold, textAlign = TextAlign.Center)
                            Text(dispIpv4, color = CzGold.copy(alpha = 0.9f), fontSize = 10.5.sp, textAlign = TextAlign.Center)
                            Text(dispIpv6, color = CzSub, fontSize = 9.5.sp, textAlign = TextAlign.Center, lineHeight = 12.sp)
                        }

                        Box(modifier = Modifier.width(1.dp).height(68.dp).background(CzBorder))

                        // Col 2: Air Link Params
                        Column(
                            modifier = Modifier.weight(1.15f).padding(horizontal = 4.dp),
                            horizontalAlignment = Alignment.CenterHorizontally,
                            verticalArrangement = Arrangement.spacedBy(1.5.dp)
                        ) {
                            Text("\"$dispSsid\"", color = CzGold, fontSize = 11.5.sp, fontWeight = FontWeight.Bold, textAlign = TextAlign.Center, lineHeight = 14.sp)
                            Text("$dispRssi dBm", color = rssiToneColor(dispRssi), fontSize = 12.5.sp, fontWeight = FontWeight.Bold)
                            Text("$dispSpeed Mbps", color = CzGold, fontSize = 11.sp)
                            Text("$dispFreq MHz · 信道$dispCh", color = CzSub, fontSize = 10.5.sp, textAlign = TextAlign.Center)
                            Text("<────────>", color = CzText, fontSize = 11.sp, fontWeight = FontWeight.Bold)
                        }

                        Box(modifier = Modifier.width(1.dp).height(68.dp).background(CzBorder))

                        // Col 3: Router AP
                        Column(
                            modifier = Modifier.weight(1f),
                            horizontalAlignment = Alignment.CenterHorizontally,
                            verticalArrangement = Arrangement.spacedBy(2.dp)
                        ) {
                            Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(4.dp)) {
                                Icon(Icons.Rounded.Router, contentDescription = null, tint = CzText, modifier = Modifier.size(25.dp))
                                WifiGenCircleBadge(gen = conn.wifiGen)
                            }
                            Text(conn.gatewayIp, color = CzGold, fontSize = 11.sp, textAlign = TextAlign.Center)
                            Text(conn.apBssid.lowercase(), color = CzGold.copy(alpha = 0.88f), fontSize = 9.5.sp, fontFamily = FontFamily.Monospace, textAlign = TextAlign.Center)
                            Text("${conn.standard} ${conn.security}", color = CzSub, fontSize = 9.5.sp, textAlign = TextAlign.Center, lineHeight = 12.sp)
                        }
                    }

                    Text(
                        text = "DNS:${conn.dnsIp}   外网:${conn.publicWanIp.ifBlank { "双拨在线" }}   频宽:${conn.bandwidthMhz}MHz",
                        color = CzGold.copy(alpha = 0.88f),
                        fontSize = 11.sp,
                        textAlign = TextAlign.Center,
                        modifier = Modifier.fillMaxWidth()
                    )

                    // Live 60s RSSI Waveform Canvas
                    RssiHistoryWaveformCanvas(samples = rssiHistory)
                }
            }

            // ================= PANEL 2: 信道 (Cellular-Z Parabolic Bell-Curve Spectrum) =================
            Surface(
                shape = RoundedCornerShape(16.dp),
                color = CzCard,
                border = BorderStroke(1.dp, CzBorder),
                modifier = Modifier.fillMaxWidth()
            ) {
                Column(modifier = Modifier.padding(12.dp), verticalArrangement = Arrangement.spacedBy(10.dp)) {
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.SpaceBetween,
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        Text("信道频谱", color = CzText, fontSize = 14.sp, fontWeight = FontWeight.Bold)
                        Row(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                            listOf("dual" to "双频", "2.4G" to "2.4G", "5G" to "5G").forEach { (k, lbl) ->
                                val active = bandTab == k
                                Surface(
                                    shape = RoundedCornerShape(999.dp),
                                    color = if (active) CzGold else CzBg,
                                    border = BorderStroke(1.dp, if (active) CzGold else CzBorder),
                                    modifier = Modifier.clip(RoundedCornerShape(999.dp)).clickable { bandTab = k }
                                ) {
                                    Text(
                                        text = lbl,
                                        color = if (active) Color(0xFF10151F) else CzSub,
                                        fontSize = 11.5.sp,
                                        fontWeight = FontWeight.Bold,
                                        modifier = Modifier.padding(horizontal = 11.dp, vertical = 4.dp)
                                    )
                                }
                            }
                        }
                    }

                    CellularZParabolaSpectrumCanvas(
                        aps = payload.aps,
                        bandMode = bandTab
                    )

                    // Smart Optimal Channel Bar + 1-Tap Apply
                    Surface(
                        shape = RoundedCornerShape(11.dp),
                        color = CzBg,
                        border = BorderStroke(1.dp, CzBorder),
                        modifier = Modifier.fillMaxWidth()
                    ) {
                        Row(
                            modifier = Modifier.padding(horizontal = 10.dp, vertical = 8.dp),
                            horizontalArrangement = Arrangement.SpaceBetween,
                            verticalAlignment = Alignment.CenterVertically
                        ) {
                            Column(modifier = Modifier.weight(1f).padding(end = 8.dp)) {
                                Text(
                                    text = "最优低干扰信道推荐：2.4G 信道 ${payload.bestCh2g} · 5G 信道 ${payload.bestCh5g}",
                                    color = CzGold,
                                    fontSize = 11.5.sp,
                                    fontWeight = FontWeight.SemiBold
                                )
                                Text(
                                    text = "综合周边 ${payload.aps.count { !it.isSelfAp }} 个邻区 AP 频宽重叠功率计算",
                                    color = CzSub,
                                    fontSize = 10.5.sp
                                )
                            }
                            Surface(
                                shape = RoundedCornerShape(9.dp),
                                color = CzGold,
                                modifier = Modifier
                                    .clip(RoundedCornerShape(9.dp))
                                    .clickable {
                                        scope.launch {
                                            runCatching {
                                                ZwrtApiClient.applyOptimalChannel(vm.activeProfile, payload.bestCh2g, payload.bestCh5g)
                                                vm.showToast("已下发最优信道 (2.4G:${payload.bestCh2g} / 5G:${payload.bestCh5g})")
                                                delay(1800)
                                                refreshSpectrum(true)
                                            }.onFailure { vm.showToast("切换未成功: ${it.message}") }
                                        }
                                    }
                            ) {
                                Text(
                                    text = "一键优化",
                                    color = Color(0xFF10151F),
                                    fontSize = 11.5.sp,
                                    fontWeight = FontWeight.Bold,
                                    modifier = Modifier.padding(horizontal = 10.dp, vertical = 6.dp)
                                )
                            }
                        }
                    }
                }
            }

            // ================= PANEL 3: 热点列表 (Cellular-Z 7-Column AP Table) =================
            val visibleAps = payload.aps
                .filter { bandTab == "dual" || it.band == bandTab }
                .filter { !hideBlankSsid || it.ssid.isNotBlank() }
                .let { list ->
                    if (sortBySignal) list.sortedByDescending { it.signalDbm }
                    else list.sortedWith(compareBy({ it.band }, { it.primaryChannel }, { -it.signalDbm }))
                }

            Surface(
                shape = RoundedCornerShape(16.dp),
                color = CzCard,
                border = BorderStroke(1.dp, CzBorder),
                modifier = Modifier.fillMaxWidth()
            ) {
                Column(modifier = Modifier.padding(11.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.SpaceBetween,
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        Text("热点列表 (${visibleAps.size})", color = CzText, fontSize = 14.sp, fontWeight = FontWeight.Bold)
                        Row(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                            Surface(
                                shape = RoundedCornerShape(999.dp),
                                color = if (hideBlankSsid) CzGold else CzBg,
                                border = BorderStroke(1.dp, CzBorder),
                                modifier = Modifier.clip(RoundedCornerShape(999.dp)).clickable { hideBlankSsid = !hideBlankSsid }
                            ) {
                                Text(
                                    text = if (hideBlankSsid) "已滤空名" else "含隐藏AP",
                                    color = if (hideBlankSsid) Color(0xFF10151F) else CzSub,
                                    fontSize = 10.5.sp,
                                    fontWeight = FontWeight.SemiBold,
                                    modifier = Modifier.padding(horizontal = 9.dp, vertical = 4.dp)
                                )
                            }
                            Surface(
                                shape = RoundedCornerShape(999.dp),
                                color = CzGold,
                                modifier = Modifier.clip(RoundedCornerShape(999.dp)).clickable { sortBySignal = !sortBySignal }
                            ) {
                                Text(
                                    text = if (sortBySignal) "按强度↓" else "按信道↑",
                                    color = Color(0xFF10151F),
                                    fontSize = 10.5.sp,
                                    fontWeight = FontWeight.Bold,
                                    modifier = Modifier.padding(horizontal = 9.dp, vertical = 4.dp)
                                )
                            }
                        }
                    }

                    // Table Header
                    Row(
                        modifier = Modifier
                            .fillMaxWidth()
                            .background(CzBg, RoundedCornerShape(8.dp))
                            .padding(vertical = 6.dp, horizontal = 4.dp),
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        Text("名称 / BSSID", color = CzSub, fontSize = 10.5.sp, fontWeight = FontWeight.SemiBold, modifier = Modifier.weight(2.3f))
                        Text("强度", color = CzSub, fontSize = 10.5.sp, textAlign = TextAlign.Center, modifier = Modifier.weight(0.75f))
                        Text("频率", color = CzSub, fontSize = 10.5.sp, textAlign = TextAlign.Center, modifier = Modifier.weight(0.85f))
                        Text("信道", color = CzSub, fontSize = 10.5.sp, textAlign = TextAlign.Center, modifier = Modifier.weight(0.65f))
                        Text("带宽", color = CzSub, fontSize = 10.5.sp, textAlign = TextAlign.Center, modifier = Modifier.weight(0.65f))
                        Text("标准", color = CzSub, fontSize = 10.5.sp, textAlign = TextAlign.Center, modifier = Modifier.weight(0.6f))
                    }

                    visibleAps.forEach { ap ->
                        val rowTint = if (ap.isConnected || ap.isSelfAp) Color(0xFF5EEAD4) else CzGold
                        Row(
                            modifier = Modifier
                                .fillMaxWidth()
                                .background(
                                    if (ap.isConnected) Color(0x2214B8A6) else Color.Transparent,
                                    RoundedCornerShape(8.dp)
                                )
                                .padding(vertical = 5.dp, horizontal = 4.dp),
                            verticalAlignment = Alignment.CenterVertically
                        ) {
                            Column(modifier = Modifier.weight(2.3f)) {
                                Text(
                                    text = ap.ssid.ifBlank { "(隐藏网络)" } + if (ap.isSelfAp) " [本机]" else "",
                                    color = rowTint,
                                    fontSize = 11.5.sp,
                                    fontWeight = FontWeight.SemiBold,
                                    lineHeight = 14.sp
                                )
                                Text(
                                    text = ap.bssid.lowercase(),
                                    color = CzSub,
                                    fontSize = 10.sp,
                                    fontFamily = FontFamily.Monospace,
                                    lineHeight = 12.sp
                                )
                            }
                            Text(
                                text = "${ap.signalDbm}",
                                color = rssiToneColor(ap.signalDbm),
                                fontSize = 11.5.sp,
                                fontWeight = FontWeight.Bold,
                                textAlign = TextAlign.Center,
                                modifier = Modifier.weight(0.75f)
                            )
                            Text(
                                text = "${ap.freqMhz}",
                                color = CzGold,
                                fontSize = 11.sp,
                                textAlign = TextAlign.Center,
                                modifier = Modifier.weight(0.85f)
                            )
                            Text(
                                text = "${ap.primaryChannel}",
                                color = CzText,
                                fontSize = 11.sp,
                                fontWeight = FontWeight.SemiBold,
                                textAlign = TextAlign.Center,
                                modifier = Modifier.weight(0.65f)
                            )
                            Text(
                                text = "${ap.bandwidthMhz}",
                                color = CzGold,
                                fontSize = 11.sp,
                                textAlign = TextAlign.Center,
                                modifier = Modifier.weight(0.65f)
                            )
                            Box(modifier = Modifier.weight(0.6f), contentAlignment = Alignment.Center) {
                                WifiGenCircleBadge(gen = ap.wifiGen)
                            }
                        }
                        Divider(color = CzBorder.copy(alpha = 0.55f), thickness = 0.6.dp)
                    }
                }
            }
        }
    }
}

@Composable
private fun WifiGenCircleBadge(gen: Int) {
    Box(
        modifier = Modifier
            .size(18.dp)
            .clip(CircleShape)
            .background(CzGold),
        contentAlignment = Alignment.Center
    ) {
        Text(
            text = gen.coerceIn(4, 7).toString(),
            color = Color(0xFF10151F),
            fontSize = 10.5.sp,
            fontWeight = FontWeight.ExtraBold
        )
    }
}

private fun rssiToneColor(dbm: Int): Color = when {
    dbm >= -62 -> Color(0xFF34D399)
    dbm >= -75 -> CzGold
    else -> Color(0xFFF87171)
}

@Composable
private fun RssiHistoryWaveformCanvas(samples: List<Int>) {
    Canvas(
        modifier = Modifier
            .fillMaxWidth()
            .height(92.dp)
            .clip(RoundedCornerShape(10.dp))
            .background(CzBg)
            .padding(top = 8.dp, bottom = 4.dp, start = 6.dp, end = 8.dp)
    ) {
        val leftPad = 28.dp.toPx()
        val bottomPad = 16.dp.toPx()
        val plotW = size.width - leftPad - 4.dp.toPx()
        val plotH = size.height - bottomPad - 4.dp.toPx()

        fun dbmToY(dbm: Int): Float {
            val clamped = dbm.coerceIn(-95, -35)
            return ((clamped - (-35)) / -60f) * plotH + 2.dp.toPx()
        }

        val labelPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            color = 0xFF94A3B8.toInt()
            textSize = 9.5.sp.toPx()
        }

        // Reference dBm horizontal lines (-40, -70, -90)
        listOf(-40, -70, -90).forEach { ref ->
            val y = dbmToY(ref)
            drawLine(
                color = CzBorder,
                start = Offset(leftPad, y),
                end = Offset(leftPad + plotW, y),
                strokeWidth = 1f
            )
            drawContext.canvas.nativeCanvas.drawText("$ref", 2f, y + 4f, labelPaint)
        }

        // Time axis labels (1分钟前, 40S前, 20S前, 现在)
        val timeLabels = listOf(0f to "1分钟前", 0.33f to "40S前", 0.66f to "20S前", 0.94f to "现在")
        timeLabels.forEach { (frac, txt) ->
            drawContext.canvas.nativeCanvas.drawText(
                txt,
                leftPad + plotW * frac,
                size.height - 2f,
                labelPaint
            )
        }

        if (samples.isNotEmpty()) {
            val path = Path()
            val maxSlots = 60
            val startSlot = (maxSlots - samples.size).coerceAtLeast(0)
            samples.forEachIndexed { i, dbm ->
                val slot = startSlot + i
                val x = leftPad + (slot / 59f) * plotW
                val y = dbmToY(dbm)
                if (i == 0) path.moveTo(x, y) else path.lineTo(x, y)
            }
            drawPath(
                path = path,
                color = CzGold,
                style = Stroke(width = 2.dp.toPx(), cap = StrokeCap.Round, join = StrokeJoin.Round)
            )
        }
    }
}

@Composable
private fun CellularZParabolaSpectrumCanvas(
    aps: List<SpectrumApEntry>,
    bandMode: String
) {
    Canvas(
        modifier = Modifier
            .fillMaxWidth()
            .height(225.dp)
            .clip(RoundedCornerShape(12.dp))
            .background(CzBg)
            .padding(top = 10.dp, bottom = 6.dp, start = 6.dp, end = 8.dp)
    ) {
        val leftPad = 28.dp.toPx()
        val bottomPad = 22.dp.toPx()
        val topPad = 14.dp.toPx()
        val plotW = size.width - leftPad - 6.dp.toPx()
        val baseLineY = size.height - bottomPad
        val plotH = baseLineY - topPad

        fun dbmToY(dbm: Int): Float {
            val c = dbm.coerceIn(-96, -32)
            val norm = (c - (-96)) / 64f // 0 at -96dBm, 1 at -32dBm
            return baseLineY - norm * plotH
        }

        val axisPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            color = 0xFF94A3B8.toInt()
            textSize = 9.5.sp.toPx()
        }

        // Horizontal dBm lines (-40, -60, -80)
        listOf(-40, -60, -80).forEach { ref ->
            val y = dbmToY(ref)
            drawLine(
                color = CzBorder,
                start = Offset(leftPad, y),
                end = Offset(leftPad + plotW, y),
                strokeWidth = 1f,
                pathEffect = PathEffect.dashPathEffect(floatArrayOf(6f, 6f), 0f)
            )
            drawContext.canvas.nativeCanvas.drawText("$ref", 0f, y + 3.5f, axisPaint)
        }
        drawLine(color = CzBorder, start = Offset(leftPad, baseLineY), end = Offset(leftPad + plotW, baseLineY), strokeWidth = 1.4f)

        // Coordinate mapper: maps (band, channelFloat) -> X pixel & halfSpanChannels -> pixelHalfWidth
        fun mapChannelX(band: String, ch: Float): Float {
            return when (bandMode) {
                "2.4G" -> {
                    // Range -1 .. 15
                    leftPad + ((ch + 1f) / 16f) * plotW
                }
                "5G" -> {
                    // Dual-zone 5G: Low UNII (30..68 -> 0..0.56), High UNII (145..169 -> 0.63..1.0)
                    if (ch < 100f) {
                        leftPad + ((ch - 30f) / 38f).coerceIn(0f, 1f) * (plotW * 0.56f)
                    } else {
                        leftPad + (plotW * 0.63f) + ((ch - 145f) / 24f).coerceIn(0f, 1f) * (plotW * 0.37f)
                    }
                }
                else -> {
                    // "dual" Cellular-Z Combined View: Left 40% = 2.4G (-1..15), Right 54% = 5G (32..66 & 145..167)
                    if (band == "2.4G") {
                        leftPad + ((ch + 1f) / 16f).coerceIn(0f, 1f) * (plotW * 0.40f)
                    } else {
                        val base5 = leftPad + plotW * 0.46f
                        val w5 = plotW * 0.54f
                        if (ch < 100f) {
                            base5 + ((ch - 30f) / 38f).coerceIn(0f, 1f) * (w5 * 0.58f)
                        } else {
                            base5 + (w5 * 0.65f) + ((ch - 145f) / 24f).coerceIn(0f, 1f) * (w5 * 0.35f)
                        }
                    }
                }
            }
        }

        // Draw X-axis channel tick labels (matching Cellular-Z screenshot!)
        val tickPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            color = 0xFFCBD5E1.toInt()
            textSize = 9.5.sp.toPx()
            textAlign = Paint.Align.CENTER
        }
        val tickY = size.height - 4.dp.toPx()
        if (bandMode == "2.4G" || bandMode == "dual") {
            listOf(1, 3, 5, 7, 9, 11, 13).forEach { ch ->
                drawContext.canvas.nativeCanvas.drawText("$ch", mapChannelX("2.4G", ch.toFloat()), tickY, tickPaint)
            }
        }
        if (bandMode == "dual") {
            drawContext.canvas.nativeCanvas.drawText("...", leftPad + plotW * 0.43f, tickY, tickPaint)
        }
        if (bandMode == "5G" || bandMode == "dual") {
            val ticks5Low = if (bandMode == "5G") listOf(36, 40, 44, 48, 52, 60) else listOf(36, 44, 52, 60)
            ticks5Low.forEach { ch ->
                drawContext.canvas.nativeCanvas.drawText("$ch", mapChannelX("5G", ch.toFloat()), tickY, tickPaint)
            }
            val gapX = if (bandMode == "5G") leftPad + plotW * 0.595f else leftPad + plotW * (0.46f + 0.54f * 0.615f)
            drawContext.canvas.nativeCanvas.drawText("...", gapX, tickY, tickPaint)
            listOf(149, 157, 165).forEach { ch ->
                drawContext.canvas.nativeCanvas.drawText("$ch", mapChannelX("5G", ch.toFloat()), tickY, tickPaint)
            }
        }

        // Draw Parabolic Bell Curves for filtered APs (weakest first so strongest/self AP sits crisply on top!)
        val filtered = aps
            .filter { bandMode == "dual" || it.band == bandMode }
            .sortedBy { it.signalDbm }

        filtered.forEach { ap ->
            val color = if (ap.isConnected || ap.isSelfAp) {
                Color(0xFF38BDF8)
            } else {
                SpectrumPalette[(ap.bssid.hashCode() and 0x7fffffff) % SpectrumPalette.size]
            }

            // Channel half-span: 20MHz = +-2 ch, 40MHz = +-4 ch, 80MHz = +-8 ch, 160MHz = +-16 ch
            val halfChSpan = when {
                ap.bandwidthMhz >= 160 -> 16f
                ap.bandwidthMhz >= 80 -> 8f
                ap.bandwidthMhz >= 40 -> 4f
                else -> 2.2f
            }
            val centerCh = ap.centerChannel.toFloat()
            val xLeft = mapChannelX(ap.band, centerCh - halfChSpan).coerceAtLeast(leftPad)
            val xRight = mapChannelX(ap.band, centerCh + halfChSpan).coerceAtMost(leftPad + plotW)
            val xCenter = (xLeft + xRight) / 2f
            val halfPx = ((xRight - xLeft) / 2f).coerceAtLeast(8.dp.toPx())
            val peakY = dbmToY(ap.signalDbm)

            val fillPath = Path()
            val strokePath = Path()
            val steps = 32
            for (s in 0..steps) {
                val t = -1f + (2f * s / steps) // -1 .. +1
                val x = xCenter + t * halfPx
                val y = baseLineY - (baseLineY - peakY) * (1f - t * t)
                if (s == 0) {
                    fillPath.moveTo(x, baseLineY)
                    fillPath.lineTo(x, y)
                    strokePath.moveTo(x, y)
                } else {
                    fillPath.lineTo(x, y)
                    strokePath.lineTo(x, y)
                }
            }
            fillPath.lineTo(xCenter + halfPx, baseLineY)
            fillPath.close()

            drawPath(
                path = fillPath,
                brush = Brush.verticalGradient(
                    colors = listOf(color.copy(alpha = if (ap.isSelfAp) 0.30f else 0.16f), color.copy(alpha = 0.03f)),
                    startY = peakY,
                    endY = baseLineY
                )
            )
            drawPath(
                path = strokePath,
                color = color,
                style = Stroke(width = if (ap.isSelfAp || ap.isConnected) 2.2.dp.toPx() else 1.4.dp.toPx(), cap = StrokeCap.Round)
            )

            // Draw SSID label above parabola apex if non-empty
            if (ap.ssid.isNotBlank()) {
                val ssidPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
                    this.color = color.toArgb()
                    textSize = 9.5.sp.toPx()
                    textAlign = Paint.Align.CENTER
                    typeface = if (ap.isSelfAp) Typeface.DEFAULT_BOLD else Typeface.DEFAULT
                }
                drawContext.canvas.nativeCanvas.drawText(
                    ap.ssid,
                    xCenter.coerceIn(leftPad + 24f, leftPad + plotW - 24f),
                    (peakY - 4.dp.toPx()).coerceAtLeast(11.dp.toPx()),
                    ssidPaint
                )
            }
        }
    }
}

private data class LocalPhoneNetSnap(
    val brandModel: String,
    val ipv4: String,
    val ipv6: String,
    val ssid: String,
    val bssid: String,
    val wifiRssi: Int,
    val linkMbps: Int,
    val freqMhz: Int
)

private fun freqToChAndroid(freq: Int): Int = when {
    freq == 2484 -> 14
    freq in 2412..2472 -> (freq - 2407) / 5
    freq in 5170..5835 -> (freq - 5000) / 5
    else -> 36
}

private fun readLocalPhoneNetworkSnapshot(context: Context): LocalPhoneNetSnap {
    val brand = Build.BRAND.replaceFirstChar { it.uppercase() }
    var ipv4 = ""
    var ipv6 = ""
    runCatching {
        val ifaces = NetworkInterface.getNetworkInterfaces()
        while (ifaces != null && ifaces.hasMoreElements()) {
            val nif = ifaces.nextElement()
            if (!nif.isUp || nif.isLoopback) continue
            if (!nif.name.startsWith("wlan") && ipv4.isNotBlank()) continue
            val addrs = nif.inetAddresses
            while (addrs.hasMoreElements()) {
                val a = addrs.nextElement()
                if (a is Inet4Address && !a.isLoopbackAddress) {
                    ipv4 = a.hostAddress ?: ""
                } else if (a is Inet6Address && !a.isLoopbackAddress && ipv6.isBlank()) {
                    ipv6 = (a.hostAddress ?: "").substringBefore("%")
                }
            }
        }
    }

    var ssid = ""
    var bssid = ""
    var rssi = -127
    var linkSpd = 0
    var freq = 0
    runCatching {
        val wm = context.applicationContext.getSystemService(Context.WIFI_SERVICE) as? WifiManager
        @Suppress("DEPRECATION")
        val info = wm?.connectionInfo
        if (info != null) {
            val rawSsid = info.ssid?.removePrefix("\"")?.removeSuffix("\"") ?: ""
            if (rawSsid.isNotBlank() && rawSsid != "<unknown ssid>") ssid = rawSsid
            if (!info.bssid.isNullOrBlank() && info.bssid != "02:00:00:00:00:00") bssid = info.bssid.uppercase()
            rssi = info.rssi
            linkSpd = max(0, info.linkSpeed)
            freq = info.frequency
        }
    }
    return LocalPhoneNetSnap(brand, ipv4, ipv6, ssid, bssid, rssi, linkSpd, freq)
}

private fun mergeRouterAndPhoneScan(
    context: Context,
    hasLocPerm: Boolean,
    routerPayload: WifiSpectrumPayload
): WifiSpectrumPayload {
    if (!hasLocPerm) return routerPayload
    return runCatching {
        val wm = context.applicationContext.getSystemService(Context.WIFI_SERVICE) as? WifiManager ?: return routerPayload
        @Suppress("MissingPermission")
        val phoneResults = wm.scanResults.orEmpty()
        if (phoneResults.isEmpty()) return routerPayload

        val map = LinkedHashMap<String, SpectrumApEntry>()
        routerPayload.aps.forEach { map[it.bssid.uppercase()] = it }

        val snap = readLocalPhoneNetworkSnapshot(context)
        for (sr in phoneResults) {
            val bssid = (sr.BSSID ?: continue).uppercase()
            val freq = sr.frequency
            val band = if (freq < 3000) "2.4G" else "5G"
            val priCh = freqToChAndroid(freq)
            val bw = when (sr.channelWidth) {
                ScanResult.CHANNEL_WIDTH_160MHZ -> 160
                ScanResult.CHANNEL_WIDTH_80MHZ, ScanResult.CHANNEL_WIDTH_80MHZ_PLUS_MHZ -> 80
                ScanResult.CHANNEL_WIDTH_40MHZ -> 40
                else -> 20
            }
            val centerFreq = if (sr.centerFreq0 > 2400) sr.centerFreq0 else freq
            val centerCh = freqToChAndroid(centerFreq)
            val gen = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.R) {
                when (sr.wifiStandard) {
                    8 -> 7 // 11be
                    ScanResult.WIFI_STANDARD_11AX -> 6
                    ScanResult.WIFI_STANDARD_11AC -> 5
                    else -> 4
                }
            } else {
                map[bssid]?.wifiGen ?: 6
            }
            val std = when (gen) {
                7 -> "802.11BE"
                6 -> "802.11AX"
                5 -> "802.11AC"
                else -> "802.11N"
            }
            val caps = sr.capabilities.orEmpty()
            val sec = when {
                caps.contains("SAE") -> "WPA3-SAE"
                caps.contains("WPA2") -> "WPA2-PSK"
                caps.contains("WPA") -> "WPA-PSK"
                else -> "OPEN"
            }
            @Suppress("DEPRECATION")
            val ssidStr = sr.SSID.orEmpty()
            val existing = map[bssid]
            map[bssid] = SpectrumApEntry(
                ssid = ssidStr.ifBlank { existing?.ssid.orEmpty() },
                bssid = bssid,
                band = band,
                freqMhz = freq,
                primaryChannel = priCh,
                centerChannel = if (bw > 20) centerCh else priCh,
                bandwidthMhz = max(bw, existing?.bandwidthMhz ?: 20),
                signalDbm = sr.level, // Real phone-position dBm!
                standard = std,
                wifiGen = gen,
                security = sec,
                isSelfAp = existing?.isSelfAp == true,
                isConnected = (snap.bssid.isNotBlank() && snap.bssid == bssid) || existing?.isConnected == true
            )
        }
        routerPayload.copy(aps = map.values.toList())
    }.getOrDefault(routerPayload)
}
