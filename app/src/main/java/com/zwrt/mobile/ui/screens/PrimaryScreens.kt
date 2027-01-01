package com.zwrt.mobile.ui.screens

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
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.zwrt.mobile.model.*
import com.zwrt.mobile.net.ZwrtApiClient
import com.zwrt.mobile.ui.PrimaryTab
import com.zwrt.mobile.ui.SubRoute
import com.zwrt.mobile.ui.ZwrtViewModel
import com.zwrt.mobile.ui.theme.*
import kotlinx.coroutines.launch
import org.json.JSONObject

// ======================= TAB 1: HOME SCREEN (STANDARDIZED DASHBOARD) =======================

@Composable
fun HomeScreen(
    vm: ZwrtViewModel,
    onOpenHealth: () -> Unit
) {
    val p = LocalZwrtPalette.current
    val ov = vm.overview
    val caps = vm.capabilities
    val par = vm.parentalOverview
    val meshActive = ov.meshEnabled || vm.meshState.enabled
    val meshNodeCount = maxOf(ov.meshNodeCount, vm.meshState.nodes.size + 1)

    LaunchedEffect(Unit) {
        vm.refreshParentalNow()
        if (ov.meshEnabled) {
            vm.refreshMeshNow()
        }
    }

    val upWanCount = ov.wanLinks.count { it.up }
    val wanOnline = upWanCount > 0 || ov.primaryWanIp.isNotBlank()
    val wanStatusText = when {
        upWanCount > 1 -> "互联网已连接 · $upWanCount 条在线"
        wanOnline -> "互联网已连接"
        else -> "互联网未连接"
    }

    val statByMac = remember(par.clientStats) {
        par.clientStats.associateBy { it.mac.uppercase(java.util.Locale.US) }
    }
    val vipMacSet = remember(par.rules) {
        par.rules.filter { it.mode == "vip" && it.enabled }.map { it.mac.uppercase(java.util.Locale.US) }.toSet()
    }
    val guardMacSet = remember(par.rules) {
        par.rules.filter { (it.mode.isBlank() || it.mode == "block") && it.enabled }
            .map { it.mac.uppercase(java.util.Locale.US) }.toSet()
    }
    val totalHomeBytes = remember(par.clientStats) {
        par.clientStats.sumOf { it.rxBytes + it.txBytes }
    }
    val topHomeCats = remember(par.clientStats) {
        val catTotals = LinkedHashMap<String, Long>()
        par.clientStats.forEach { cs ->
            cs.apps.forEach { a ->
                val lbl = cleanCategoryDisplay(a.catId, a.catName)
                catTotals[lbl] = (catTotals[lbl] ?: 0L) + a.bytes
            }
        }
        catTotals.entries.sortedByDescending { it.value }.take(3)
    }
    val topHomeCatSum = topHomeCats.sumOf { it.value }.coerceAtLeast(1L)

    val topClients = remember(vm.clients, statByMac) {
        vm.clients
            .sortedWith(
                compareByDescending<ClientDevice> { it.online }
                    .thenByDescending { d ->
                        val st = statByMac[d.mac.uppercase(java.util.Locale.US)]
                        (st?.rxBytes ?: 0L) + (st?.txBytes ?: 0L)
                    }
            )
            .take(3)
    }

    Column(
        modifier = Modifier
            .fillMaxSize()
            .verticalScroll(rememberScrollState())
            .padding(horizontal = 16.dp, vertical = 12.dp),
        verticalArrangement = Arrangement.spacedBy(14.dp)
    ) {
        // Offline / Reconnecting Banner
        if (vm.activeChannel == ActiveChannel.OFFLINE) {
            Surface(
                shape = RoundedCornerShape(16.dp),
                color = if (vm.isReconnecting) p.cardAlt else p.errBg,
                border = BorderStroke(1.dp, if (vm.isReconnecting) p.brand else p.err),
                modifier = Modifier.fillMaxWidth()
            ) {
                Row(
                    modifier = Modifier.padding(horizontal = 14.dp, vertical = 12.dp),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.SpaceBetween
                ) {
                    Column(modifier = Modifier.weight(1f).padding(end = 10.dp), verticalArrangement = Arrangement.spacedBy(2.dp)) {
                        Text(
                            text = if (vm.isReconnecting) "正在重新连接路由器" else "暂时无法连接路由器",
                            color = if (vm.isReconnecting) p.brand else p.err,
                            fontSize = 13.5.sp,
                            fontWeight = FontWeight.SemiBold
                        )
                        Text(
                            text = vm.reconnectHint.ifBlank { "请检查 Wi-Fi 连接或异地通道配置" },
                            color = p.sub,
                            fontSize = 12.sp,
                            maxLines = 2
                        )
                    }
                    TextButton(onClick = { vm.forceReconnectNow() }) {
                        Text("重试", color = p.brand, fontSize = 13.sp, fontWeight = FontWeight.SemiBold)
                    }
                }
            }
        }

        // 1. Primary Blue Status & Real-Time Throughput Card
        Box(
            modifier = Modifier
                .fillMaxWidth()
                .clip(RoundedCornerShape(22.dp))
                .background(Brush.linearGradient(listOf(Color(0xFF0052B4), Color(0xFF0F87F7))))
                .padding(18.dp)
        ) {
            Column(verticalArrangement = Arrangement.spacedBy(16.dp)) {
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.SpaceBetween,
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    Row(
                        modifier = Modifier
                            .clip(RoundedCornerShape(999.dp))
                            .background(Color.White.copy(alpha = 0.16f))
                            .clickable { vm.openSub(SubRoute.HomeWanStatus) }
                            .padding(horizontal = 11.dp, vertical = 6.dp),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(6.dp)
                    ) {
                        Box(
                            modifier = Modifier
                                .size(7.dp)
                                .clip(CircleShape)
                                .background(if (wanOnline) Color(0xFF4ADE80) else Color(0xFFFCA5A5))
                        )
                        Text(
                            text = wanStatusText,
                            color = Color.White,
                            fontSize = 12.5.sp,
                            fontWeight = FontWeight.Medium
                        )
                        Icon(
                            imageVector = Icons.Rounded.ChevronRight,
                            contentDescription = null,
                            tint = Color.White.copy(alpha = 0.85f),
                            modifier = Modifier.size(15.dp)
                        )
                    }
                    Text(
                        text = if (ov.uptimeText.isNotBlank() && ov.uptimeText != "-") "运行 ${ov.uptimeText}" else "",
                        color = Color.White.copy(alpha = 0.85f),
                        fontSize = 11.5.sp
                    )
                }

                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.spacedBy(12.dp)
                ) {
                    Column(modifier = Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(4.dp)) {
                        Text("实时下行", color = Color.White.copy(alpha = 0.78f), fontSize = 12.sp)
                        Row(verticalAlignment = Alignment.Bottom, horizontalArrangement = Arrangement.spacedBy(4.dp)) {
                            Text(
                                text = String.format(java.util.Locale.US, "%.1f", ov.rxMbps),
                                color = Color.White,
                                fontSize = 28.sp,
                                fontWeight = FontWeight.Bold,
                                fontFamily = FontFamily.Monospace
                            )
                            Text("Mbps", color = Color.White.copy(alpha = 0.85f), fontSize = 12.sp, modifier = Modifier.padding(bottom = 4.dp))
                        }
                    }
                    Column(modifier = Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(4.dp)) {
                        Text("实时上行", color = Color.White.copy(alpha = 0.78f), fontSize = 12.sp)
                        Row(verticalAlignment = Alignment.Bottom, horizontalArrangement = Arrangement.spacedBy(4.dp)) {
                            Text(
                                text = String.format(java.util.Locale.US, "%.1f", ov.txMbps),
                                color = Color.White,
                                fontSize = 28.sp,
                                fontWeight = FontWeight.Bold,
                                fontFamily = FontFamily.Monospace
                            )
                            Text("Mbps", color = Color.White.copy(alpha = 0.85f), fontSize = 12.sp, modifier = Modifier.padding(bottom = 4.dp))
                        }
                    }
                }

                Surface(
                    shape = RoundedCornerShape(14.dp),
                    color = Color.White.copy(alpha = 0.14f),
                    modifier = Modifier.fillMaxWidth()
                ) {
                    Row(
                        modifier = Modifier.fillMaxWidth().padding(vertical = 10.dp),
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        Column(modifier = Modifier.weight(1f), horizontalAlignment = Alignment.CenterHorizontally) {
                            Text("处理器", color = Color.White.copy(alpha = 0.78f), fontSize = 11.sp)
                            Text("${ov.cpuPct}%", color = Color.White, fontSize = 13.5.sp, fontWeight = FontWeight.SemiBold, fontFamily = FontFamily.Monospace)
                        }
                        Box(modifier = Modifier.width(1.dp).height(22.dp).background(Color.White.copy(alpha = 0.22f)))
                        Column(modifier = Modifier.weight(1f), horizontalAlignment = Alignment.CenterHorizontally) {
                            Text("内存", color = Color.White.copy(alpha = 0.78f), fontSize = 11.sp)
                            Text("${ov.memPct}%", color = Color.White, fontSize = 13.5.sp, fontWeight = FontWeight.SemiBold, fontFamily = FontFamily.Monospace)
                        }
                        Box(modifier = Modifier.width(1.dp).height(22.dp).background(Color.White.copy(alpha = 0.22f)))
                        Column(
                            modifier = Modifier
                                .weight(1f)
                                .clickable { vm.selectTab(PrimaryTab.DEVICES) },
                            horizontalAlignment = Alignment.CenterHorizontally
                        ) {
                            Text("在线终端", color = Color.White.copy(alpha = 0.78f), fontSize = 11.sp)
                            Text("${ov.onlineClients} 台", color = Color.White, fontSize = 13.5.sp, fontWeight = FontWeight.SemiBold)
                        }
                    }
                }
            }
        }

        // 2. High-Frequency Instant Utility Bar (4 Actions)
        GroupedSurface {
            Row(
                modifier = Modifier.fillMaxWidth().padding(horizontal = 8.dp, vertical = 14.dp),
                horizontalArrangement = Arrangement.SpaceEvenly,
                verticalAlignment = Alignment.CenterVertically
            ) {
                HomeQuickUtilItem(
                    icon = Icons.Rounded.QrCode2,
                    label = "扫码连网",
                    active = false,
                    onClick = { vm.openSub(SubRoute.HomeWifiQr) },
                    modifier = Modifier.weight(1f)
                )
                HomeQuickUtilItem(
                    icon = Icons.Rounded.WifiTethering,
                    label = "访客热点",
                    active = ov.guestOn,
                    onClick = { vm.openSub(SubRoute.HomeGuestQuick) },
                    modifier = Modifier.weight(1f)
                )
                HomeQuickUtilItem(
                    icon = Icons.Rounded.VerifiedUser,
                    label = "网络诊断",
                    active = false,
                    onClick = onOpenHealth,
                    modifier = Modifier.weight(1f)
                )
                HomeQuickUtilItem(
                    icon = Icons.Rounded.Speed,
                    label = "网络测速",
                    active = false,
                    onClick = { vm.openSub(SubRoute.SpeedTest) },
                    modifier = Modifier.weight(1f)
                )
            }
        }

        // 3. Conditional Lightweight Mesh Status Strip (Only visible when Mesh is enabled)
        if (meshActive) {
            GroupedSurface {
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .clickable { vm.openSub(SubRoute.Mesh) }
                        .padding(horizontal = 18.dp, vertical = 15.dp),
                    horizontalArrangement = Arrangement.SpaceBetween,
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                        Box(
                            modifier = Modifier
                                .size(34.dp)
                                .clip(RoundedCornerShape(10.dp))
                                .background(p.cardAlt),
                            contentAlignment = Alignment.Center
                        ) {
                            Icon(Icons.Rounded.Hub, contentDescription = null, tint = p.brand, modifier = Modifier.size(18.dp))
                        }
                        Text("Mesh 组网", color = p.text, fontSize = 14.5.sp, fontWeight = FontWeight.Medium)
                    }
                    Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(4.dp)) {
                        Text("$meshNodeCount 台节点在线", color = p.ok, fontSize = 13.sp, fontWeight = FontWeight.Medium)
                        Icon(Icons.Rounded.ChevronRight, contentDescription = null, tint = p.sub, modifier = Modifier.size(18.dp))
                    }
                }
            }
        }

        // 4. Standardized Physical Ports & Optical Link Card
        GroupedSurface {
            Column(
                modifier = Modifier.padding(18.dp),
                verticalArrangement = Arrangement.spacedBy(14.dp)
            ) {
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.SpaceBetween,
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    Text("物理接口", color = p.text, fontSize = 14.5.sp, fontWeight = FontWeight.SemiBold)
                    if (caps.pon || ov.pon.present) {
                        val ponOk = ov.pon.health == "ok" || ov.pon.state.equals("O5", ignoreCase = true)
                        Row(
                            modifier = Modifier
                                .clip(RoundedCornerShape(999.dp))
                                .background(if (ponOk) p.okBg else p.warnBg)
                                .clickable { vm.openSub(SubRoute.HomeOpticalStatus) }
                                .padding(horizontal = 10.dp, vertical = 4.dp),
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.spacedBy(3.dp)
                        ) {
                            Text(
                                text = if (ponOk) "光纤正常" else "光纤异常",
                                color = if (ponOk) p.ok else p.warn,
                                fontSize = 12.sp,
                                fontWeight = FontWeight.Medium
                            )
                            Icon(
                                imageVector = Icons.Rounded.ChevronRight,
                                contentDescription = null,
                                tint = if (ponOk) p.ok else p.warn,
                                modifier = Modifier.size(14.dp)
                            )
                        }
                    }
                }

                val shownPorts = ov.ports.take(4)
                if (shownPorts.isEmpty()) {
                    Text("正在读取物理网口状态...", color = p.sub, fontSize = 12.5.sp)
                } else {
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.spacedBy(8.dp)
                    ) {
                        shownPorts.forEachIndexed { idx, pt ->
                            Surface(
                                shape = RoundedCornerShape(12.dp),
                                color = if (pt.up) p.cardAlt else p.mutedBg,
                                border = BorderStroke(1.dp, if (pt.up) p.brand.copy(alpha = 0.28f) else p.border),
                                modifier = Modifier.weight(1f)
                            ) {
                                Column(
                                    modifier = Modifier.padding(vertical = 10.dp, horizontal = 4.dp),
                                    horizontalAlignment = Alignment.CenterHorizontally,
                                    verticalArrangement = Arrangement.spacedBy(4.dp)
                                ) {
                                    Box(
                                        modifier = Modifier
                                            .size(8.dp)
                                            .clip(CircleShape)
                                            .background(if (pt.up) p.ok else p.border)
                                    )
                                    Text(
                                        text = normPortLabel(pt, idx),
                                        color = p.text,
                                        fontSize = 12.5.sp,
                                        fontWeight = FontWeight.SemiBold,
                                        maxLines = 1
                                    )
                                    Text(
                                        text = normPortSpeed(pt),
                                        color = if (pt.up) p.brand else p.sub,
                                        fontSize = 11.sp,
                                        fontFamily = FontFamily.Monospace,
                                        maxLines = 1
                                    )
                                }
                            }
                        }
                    }
                }
            }
        }

        // 5. Whole-Home Today Traffic & Top 3 Active Clients
        GroupedSurface {
            Column(
                modifier = Modifier.padding(18.dp),
                verticalArrangement = Arrangement.spacedBy(12.dp)
            ) {
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.SpaceBetween,
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    Text("今日流量", color = p.text, fontSize = 14.5.sp, fontWeight = FontWeight.SemiBold)
                    Row(
                        modifier = Modifier
                            .clip(RoundedCornerShape(8.dp))
                            .clickable { vm.selectTab(PrimaryTab.DEVICES) }
                            .padding(horizontal = 4.dp, vertical = 2.dp),
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        Text("全部 ${vm.clients.size} 台", color = p.brand, fontSize = 12.5.sp, fontWeight = FontWeight.Medium)
                        Icon(Icons.Rounded.ChevronRight, contentDescription = null, tint = p.brand, modifier = Modifier.size(16.dp))
                    }
                }

                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.SpaceBetween,
                    verticalAlignment = Alignment.Bottom
                ) {
                    Text(
                        text = formatTrafficBytes(totalHomeBytes),
                        color = p.text,
                        fontSize = 20.sp,
                        fontWeight = FontWeight.SemiBold,
                        fontFamily = FontFamily.Monospace
                    )
                    Text(
                        text = "全屋累计流量",
                        color = p.sub,
                        fontSize = 12.sp
                    )
                }

                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .height(8.dp)
                        .clip(RoundedCornerShape(999.dp))
                        .background(p.mutedBg),
                    horizontalArrangement = Arrangement.spacedBy(2.dp)
                ) {
                    if (topHomeCats.isEmpty()) {
                        Box(modifier = Modifier.fillMaxSize().background(p.border))
                    } else {
                        topHomeCats.forEachIndexed { idx, e ->
                            val w = (e.value.toFloat() / topHomeCatSum.toFloat()).coerceAtLeast(0.06f)
                            Box(
                                modifier = Modifier
                                    .weight(w)
                                    .fillMaxHeight()
                                    .background(TRAFFIC_BAR_COLORS[idx % TRAFFIC_BAR_COLORS.size])
                            )
                        }
                    }
                }

                if (topHomeCats.isNotEmpty()) {
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.spacedBy(12.dp)
                    ) {
                        topHomeCats.forEachIndexed { idx, e ->
                            Row(
                                verticalAlignment = Alignment.CenterVertically,
                                horizontalArrangement = Arrangement.spacedBy(5.dp)
                            ) {
                                Box(
                                    modifier = Modifier
                                        .size(7.dp)
                                        .clip(CircleShape)
                                        .background(TRAFFIC_BAR_COLORS[idx % TRAFFIC_BAR_COLORS.size])
                                )
                                Text(
                                    text = "${e.key} ${formatTrafficBytes(e.value)}",
                                    color = p.sub,
                                    fontSize = 11.5.sp,
                                    maxLines = 1
                                )
                            }
                        }
                    }
                }
            }

            if (topClients.isNotEmpty()) {
                topClients.forEach { d ->
                    Divider(color = p.border, thickness = 0.8.dp)
                    val macUp = d.mac.uppercase(java.util.Locale.US)
                    val st = statByMac[macUp]
                    val bytes = (st?.rxBytes ?: 0L) + (st?.txBytes ?: 0L)
                    val isVip = macUp in vipMacSet
                    val isGuarded = d.blocked || d.guardEnabled || macUp in guardMacSet

                    Row(
                        modifier = Modifier
                            .fillMaxWidth()
                            .clickable { vm.openSub(SubRoute.ClientDetail(d.mac)) }
                            .padding(horizontal = 18.dp, vertical = 13.dp),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(12.dp)
                    ) {
                        Box(
                            modifier = Modifier
                                .size(36.dp)
                                .clip(RoundedCornerShape(11.dp))
                                .background(p.mutedBg),
                            contentAlignment = Alignment.Center
                        ) {
                            val ic = when {
                                d.connType == "wireless" -> Icons.Rounded.Smartphone
                                d.name.contains("nas", ignoreCase = true) -> Icons.Rounded.Dns
                                else -> Icons.Rounded.Computer
                            }
                            Icon(ic, contentDescription = null, tint = if (d.online) p.brand else p.sub, modifier = Modifier.size(18.dp))
                        }
                        Column(modifier = Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(3.dp)) {
                            Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                                Text(
                                    text = d.name.ifBlank { d.mac },
                                    color = p.text,
                                    fontSize = 14.sp,
                                    fontWeight = FontWeight.Medium,
                                    maxLines = 1,
                                    overflow = TextOverflow.Ellipsis,
                                    modifier = Modifier.weight(1f, fill = false)
                                )
                                if (isVip) StatusPill("优先", p.ok, p.okBg)
                                if (isGuarded) StatusPill("受控", p.warn, p.warnBg)
                            }
                            Text(
                                text = "${d.ip} · ${d.band}",
                                color = p.sub,
                                fontSize = 12.sp
                            )
                        }
                        Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(3.dp)) {
                            Text(
                                text = if (bytes > 0L) formatTrafficBytes(bytes) else if (d.online) "在线" else "离线",
                                color = p.sub,
                                fontSize = 12.5.sp,
                                fontFamily = FontFamily.Monospace
                            )
                            Icon(Icons.Rounded.ChevronRight, contentDescription = null, tint = p.sub, modifier = Modifier.size(18.dp))
                        }
                    }
                }
            }
        }

        Spacer(modifier = Modifier.height(6.dp))
    }
}

@Composable
private fun HomeQuickUtilItem(
    icon: ImageVector,
    label: String,
    active: Boolean,
    onClick: () -> Unit,
    modifier: Modifier = Modifier
) {
    val p = LocalZwrtPalette.current
    Column(
        modifier = modifier
            .clip(RoundedCornerShape(14.dp))
            .clickable(onClick = onClick)
            .padding(vertical = 6.dp, horizontal = 4.dp),
        horizontalAlignment = Alignment.CenterHorizontally,
        verticalArrangement = Arrangement.spacedBy(7.dp)
    ) {
        Box(
            modifier = Modifier
                .size(44.dp)
                .clip(RoundedCornerShape(14.dp))
                .background(if (active) p.okBg else p.cardAlt),
            contentAlignment = Alignment.Center
        ) {
            Icon(
                imageVector = icon,
                contentDescription = label,
                tint = if (active) p.ok else p.brand,
                modifier = Modifier.size(22.dp)
            )
        }
        Text(
            text = label,
            color = if (active) p.ok else p.text,
            fontSize = 12.sp,
            fontWeight = FontWeight.Medium,
            maxLines = 1
        )
    }
}

// ======================= TAB 2: DEVICES & UNIFIED TRAFFIC OVERVIEW =======================

@Composable
fun DevicesScreen(vm: ZwrtViewModel) {
    val p = LocalZwrtPalette.current
    val all = vm.clients
    val par = vm.parentalOverview
    val newDevices = all.filter { it.isNew }

    LaunchedEffect(Unit) {
        vm.refreshClientsNow()
        vm.refreshParentalNow()
    }

    val statByMac = remember(par.clientStats) {
        par.clientStats.associateBy { it.mac.uppercase(java.util.Locale.US) }
    }
    val vipMacSet = remember(par.rules) {
        par.rules.filter { it.mode == "vip" && it.enabled }.map { it.mac.uppercase(java.util.Locale.US) }.toSet()
    }
    val blockRuleMacSet = remember(par.rules) {
        par.rules.filter { (it.mode.isBlank() || it.mode == "block") && it.enabled }
            .map { it.mac.uppercase(java.util.Locale.US) }.toSet()
    }
    val appLimitMacSet = remember(par.appLimits) {
        par.appLimits.filter { it.mac.isNotBlank() && !it.mac.equals("any", ignoreCase = true) }
            .map { it.mac.uppercase(java.util.Locale.US) }.toSet()
    }

    fun isManaged(d: ClientDevice): Boolean {
        val m = d.mac.uppercase(java.util.Locale.US)
        return d.blocked || d.guardEnabled || d.downLimitMbps > 0 || d.upLimitMbps > 0 ||
            m in blockRuleMacSet || m in appLimitMacSet
    }

    val vipCount = all.count { it.mac.uppercase(java.util.Locale.US) in vipMacSet }
    val managedCount = all.count { isManaged(it) }

    val sortedAll = remember(all, statByMac) {
        all.sortedWith(
            compareByDescending<ClientDevice> { it.online }
                .thenByDescending { d ->
                    val s = statByMac[d.mac.uppercase(java.util.Locale.US)]
                    (s?.rxBytes ?: 0L) + (s?.txBytes ?: 0L)
                }
        )
    }

    val filtered = when (vm.devicesTabFilter) {
        "vip" -> sortedAll.filter { it.mac.uppercase(java.util.Locale.US) in vipMacSet }
        "managed" -> sortedAll.filter { isManaged(it) }
        else -> sortedAll
    }

    val totalHomeBytes = remember(par.clientStats) {
        par.clientStats.sumOf { it.rxBytes + it.txBytes }
    }
    val topHomeCats = remember(par.clientStats) {
        val catTotals = LinkedHashMap<String, Long>()
        par.clientStats.forEach { cs ->
            cs.apps.forEach { a ->
                val lbl = cleanCategoryDisplay(a.catId, a.catName)
                catTotals[lbl] = (catTotals[lbl] ?: 0L) + a.bytes
            }
        }
        catTotals.entries.sortedByDescending { it.value }.take(3)
    }
    val topHomeCatSum = topHomeCats.sumOf { it.value }.coerceAtLeast(1L)

    Column(
        modifier = Modifier
            .fillMaxSize()
            .verticalScroll(rememberScrollState())
            .padding(horizontal = 16.dp, vertical = 14.dp),
        verticalArrangement = Arrangement.spacedBy(14.dp)
    ) {
        if (newDevices.isNotEmpty()) {
            Surface(
                shape = RoundedCornerShape(16.dp),
                color = p.warnBg,
                border = BorderStroke(1.dp, p.warn),
                modifier = Modifier.fillMaxWidth()
            ) {
                Row(
                    modifier = Modifier.padding(14.dp),
                    horizontalArrangement = Arrangement.SpaceBetween,
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    Column(modifier = Modifier.weight(1f).padding(end = 8.dp)) {
                        Text("发现 ${newDevices.size} 台首次连入的新终端", color = p.warn, fontSize = 13.5.sp, fontWeight = FontWeight.SemiBold)
                        Text("点击下方终端可重命名或限制联网", color = p.text, fontSize = 12.sp)
                    }
                    TextButton(onClick = { vm.ackAllStrangers() }) {
                        Text("标为已知", color = p.warn, fontSize = 12.5.sp, fontWeight = FontWeight.SemiBold)
                    }
                }
            }
        }

        // Whole-Home Today Traffic Summary Card
        GroupedSurface {
            Column(
                modifier = Modifier.padding(18.dp),
                verticalArrangement = Arrangement.spacedBy(12.dp)
            ) {
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.SpaceBetween,
                    verticalAlignment = Alignment.Bottom
                ) {
                    Column(verticalArrangement = Arrangement.spacedBy(4.dp)) {
                        Text("今日网络总流量", color = p.sub, fontSize = 12.sp)
                        Text(
                            text = formatTrafficBytes(totalHomeBytes),
                            color = p.text,
                            fontSize = 19.sp,
                            fontWeight = FontWeight.SemiBold,
                            fontFamily = androidx.compose.ui.text.font.FontFamily.Monospace
                        )
                    }
                    Row(horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                        Text("优先 $vipCount", color = p.ok, fontSize = 12.5.sp, fontWeight = FontWeight.Medium)
                        Text("受控 $managedCount", color = p.warn, fontSize = 12.5.sp, fontWeight = FontWeight.Medium)
                    }
                }

                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .height(8.dp)
                        .clip(RoundedCornerShape(999.dp))
                        .background(p.mutedBg),
                    horizontalArrangement = Arrangement.spacedBy(2.dp)
                ) {
                    if (topHomeCats.isEmpty()) {
                        Box(modifier = Modifier.fillMaxSize().background(p.border))
                    } else {
                        topHomeCats.forEachIndexed { idx, e ->
                            val w = (e.value.toFloat() / topHomeCatSum.toFloat()).coerceAtLeast(0.05f)
                            Box(
                                modifier = Modifier
                                    .weight(w)
                                    .fillMaxHeight()
                                    .background(TRAFFIC_BAR_COLORS[idx % TRAFFIC_BAR_COLORS.size])
                            )
                        }
                    }
                }

                if (topHomeCats.isNotEmpty()) {
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.spacedBy(14.dp)
                    ) {
                        topHomeCats.forEachIndexed { idx, e ->
                            Row(
                                verticalAlignment = Alignment.CenterVertically,
                                horizontalArrangement = Arrangement.spacedBy(5.dp)
                            ) {
                                Box(
                                    modifier = Modifier
                                        .size(7.dp)
                                        .clip(CircleShape)
                                        .background(TRAFFIC_BAR_COLORS[idx % TRAFFIC_BAR_COLORS.size])
                                )
                                Text(
                                    text = "${e.key} ${formatTrafficBytes(e.value)}",
                                    color = p.sub,
                                    fontSize = 11.5.sp,
                                    maxLines = 1
                                )
                            }
                        }
                    }
                }
            }
        }

        // Unified 3-Segment Filter
        UnifiedSegmentStrip(
            options = listOf(
                "all" to "全部 (${all.size})",
                "vip" to "优先终端",
                "managed" to "受控终端"
            ),
            selectedKey = vm.devicesTabFilter,
            onSelect = { vm.devicesTabFilter = it }
        )

        // Clean Airy Grouped Device List
        GroupedSurface {
            if (filtered.isEmpty()) {
                Text(
                    text = "当前筛选下暂无终端设备",
                    color = p.sub,
                    fontSize = 13.5.sp,
                    textAlign = TextAlign.Center,
                    modifier = Modifier.fillMaxWidth().padding(vertical = 32.dp)
                )
            } else {
                filtered.forEachIndexed { idx, d ->
                    if (idx > 0) Divider(color = p.border, thickness = 0.8.dp)
                    val macUp = d.mac.uppercase(java.util.Locale.US)
                    val stat = statByMac[macUp]
                    val bytes = (stat?.rxBytes ?: 0L) + (stat?.txBytes ?: 0L)
                    val isVip = macUp in vipMacSet
                    val hasGuard = macUp in blockRuleMacSet || d.guardEnabled
                    val hasLim = d.downLimitMbps > 0 || d.upLimitMbps > 0 || macUp in appLimitMacSet

                    Row(
                        modifier = Modifier
                            .fillMaxWidth()
                            .clickable { vm.openSub(SubRoute.ClientDetail(d.mac)) }
                            .padding(horizontal = 16.dp, vertical = 14.dp),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(12.dp)
                    ) {
                        Box(
                            modifier = Modifier
                                .size(40.dp)
                                .clip(RoundedCornerShape(13.dp))
                                .background(if (d.blocked) p.errBg else if (d.online) p.mutedBg else p.bg),
                            contentAlignment = Alignment.Center
                        ) {
                            val ic = when {
                                d.connType == "wireless" -> Icons.Rounded.Smartphone
                                d.name.contains("nas", ignoreCase = true) || d.name.contains("esxi", ignoreCase = true) -> Icons.Rounded.Dns
                                else -> Icons.Rounded.Computer
                            }
                            Icon(
                                imageVector = ic,
                                contentDescription = null,
                                tint = if (d.blocked) p.err else if (d.online) p.brand else p.sub,
                                modifier = Modifier.size(20.dp)
                            )
                        }

                        Column(
                            modifier = Modifier.weight(1f),
                            verticalArrangement = Arrangement.spacedBy(4.dp)
                        ) {
                            Row(
                                verticalAlignment = Alignment.CenterVertically,
                                horizontalArrangement = Arrangement.spacedBy(6.dp)
                            ) {
                                Text(
                                    text = d.name,
                                    color = p.text,
                                    fontSize = 14.5.sp,
                                    fontWeight = FontWeight.Medium,
                                    maxLines = 1,
                                    overflow = TextOverflow.Ellipsis,
                                    modifier = Modifier.weight(1f, fill = false)
                                )
                                if (d.isNew) StatusPill("新设备", p.warn, p.warnBg)
                                if (isVip) StatusPill("优先", p.ok, p.okBg)
                                if (d.blocked) StatusPill("禁网", p.err, p.errBg)
                                if (hasGuard) StatusPill("管控", p.warn, p.warnBg)
                                if (hasLim) StatusPill("限速", p.brand, p.cardAlt)
                            }
                            val sigPart = if (d.rssiDbm != 0) " (${d.rssiDbm}dBm)" else ""
                            val meshPrefix = if (vm.overview.meshEnabled || vm.meshState.enabled) {
                                val nodeName = vm.meshState.clientNodeMap[macUp] ?: "主路由"
                                "$nodeName · "
                            } else ""
                            Text(
                                text = "$meshPrefix${d.ip} · ${d.band}$sigPart",
                                color = p.sub,
                                fontSize = 12.sp
                            )
                        }

                        Row(
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.spacedBy(4.dp)
                        ) {
                            Text(
                                text = if (bytes > 0L) formatTrafficBytes(bytes) else if (d.online) "在线" else "离线",
                                color = p.sub,
                                fontSize = 12.5.sp,
                                fontFamily = androidx.compose.ui.text.font.FontFamily.Monospace
                            )
                            Icon(
                                imageVector = Icons.Rounded.ChevronRight,
                                contentDescription = null,
                                tint = p.sub,
                                modifier = Modifier.size(18.dp)
                            )
                        }
                    }
                }
            }
        }
    }
}

// ======================= TAB 3: NETWORK (STANDARDIZED 3-GROUP NAVIGATION) =======================

@Composable
fun NetworkScreen(vm: ZwrtViewModel) {
    val p = LocalZwrtPalette.current
    val ov = vm.overview
    val caps = vm.capabilities
    val meshActive = ov.meshEnabled || vm.meshState.enabled
    val meshNodes = maxOf(ov.meshNodeCount, vm.meshState.nodes.size + 1)

    LaunchedEffect(ov.meshEnabled) {
        if (ov.meshEnabled) {
            vm.refreshMeshNow()
        }
    }

    val upWanCount = ov.wanLinks.count { it.up }
    val wanVal = when {
        upWanCount > 0 -> "${normWanProtoShort(ov.wanSummary)} · $upWanCount 条在线"
        ov.primaryWanIp.isNotBlank() -> normWanProtoShort(ov.wanSummary)
        else -> "未连接"
    }
    val ponVal = "${normPonModeName(ov.pon.mode)} · ${normPonAuthLabel(ov.pon)}"

    Column(
        modifier = Modifier
            .fillMaxSize()
            .verticalScroll(rememberScrollState())
            .padding(horizontal = 16.dp, vertical = 14.dp),
        verticalArrangement = Arrangement.spacedBy(16.dp)
    ) {
        // Group 1: Broadband & Fiber
        Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
            Text(
                text = "外网接入",
                color = p.sub,
                fontSize = 12.5.sp,
                fontWeight = FontWeight.Medium,
                modifier = Modifier.padding(horizontal = 4.dp)
            )
            GroupedSurface {
                SettingNavRow(
                    title = "外网连接",
                    valueText = wanVal,
                    onClick = { vm.openSub(SubRoute.Wan) }
                )
                if (caps.pon || ov.pon.present) {
                    Divider(color = p.border, thickness = 0.8.dp)
                    SettingNavRow(
                        title = "光纤接入",
                        valueText = ponVal,
                        onClick = { vm.openSub(SubRoute.Pon) }
                    )
                }
            }
            if (!vm.canEditWanAndPon) {
                Text(
                    text = "当前未连接本路由器局域网 Wi-Fi，外网、光纤、无线与组网核心开关仅支持只读查看。",
                    color = p.sub,
                    fontSize = 11.5.sp,
                    lineHeight = 17.sp,
                    modifier = Modifier.padding(horizontal = 4.dp)
                )
            }
        }

        // Group 2: Wireless & Mesh
        Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
            Text(
                text = "无线设置",
                color = p.sub,
                fontSize = 12.5.sp,
                fontWeight = FontWeight.Medium,
                modifier = Modifier.padding(horizontal = 4.dp)
            )
            GroupedSurface {
                SettingNavRow(
                    title = "无线网络",
                    valueText = ov.wifiSsid.ifBlank { "未配置" },
                    onClick = { vm.openSub(SubRoute.Wifi(initialGuest = false)) }
                )
                Divider(color = p.border, thickness = 0.8.dp)
                SettingNavRow(
                    title = "访客网络",
                    valueText = if (ov.guestOn) ov.guestBandLabel else "已关闭",
                    onClick = { vm.openSub(SubRoute.GuestWifi) }
                )
                Divider(color = p.border, thickness = 0.8.dp)
                SettingNavRow(
                    title = "Mesh 组网",
                    valueText = if (meshActive) "$meshNodes 台节点在线" else "未开启",
                    onClick = { vm.openSub(SubRoute.Mesh) }
                )
            }
        }

        // Group 3: LAN, QoS & Security
        Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
            Text(
                text = "高级网络",
                color = p.sub,
                fontSize = 12.5.sp,
                fontWeight = FontWeight.Medium,
                modifier = Modifier.padding(horizontal = 4.dp)
            )
            GroupedSurface {
                SettingNavRow(
                    title = "局域网设置",
                    valueText = ov.lanIp,
                    onClick = { vm.openSub(SubRoute.Lan) }
                )
                Divider(color = p.border, thickness = 0.8.dp)
                SettingNavRow(
                    title = "智能流控",
                    valueText = if (ov.sqmEnabled) sqmSceneTitle(ov.sqmProfile) else "未开启",
                    onClick = { vm.openSub(SubRoute.Sqm) }
                )
                Divider(color = p.border, thickness = 0.8.dp)
                SettingNavRow(
                    title = "端口转发",
                    valueText = if (ov.forwardCount > 0) "${ov.forwardCount} 条规则" else "未配置",
                    onClick = { vm.openSub(SubRoute.PortForwards) }
                )
                Divider(color = p.border, thickness = 0.8.dp)
                SettingNavRow(
                    title = "防火墙",
                    valueText = normOffloadLabel(ov.offloadingType),
                    onClick = { vm.openSub(SubRoute.Firewall("zones")) }
                )
            }
        }

        Spacer(modifier = Modifier.height(6.dp))
    }
}

// ======================= TAB 4: TOOLBOX (ZERO DUPLICATION WITH NETWORK) =======================

@Composable
fun ToolboxScreen(
    vm: ZwrtViewModel,
    onOpenHealth: () -> Unit
) {
    val p = LocalZwrtPalette.current
    val scope = rememberCoroutineScope()

    var activeModal by remember { mutableStateOf<String?>(null) }
    var pingTarget by remember { mutableStateOf("223.5.5.5") }
    var pingOutput by remember { mutableStateOf("点击下方按钮从路由器发起实时探测...") }
    var pingBusy by remember { mutableStateOf(false) }

    var connSummary by remember { mutableStateOf("加载中...") }
    var connFlows by remember { mutableStateOf<List<String>>(emptyList()) }

    var sysState by remember { mutableStateOf(SystemToolsState()) }
    var newAdminPwd by remember { mutableStateOf("") }

    LaunchedEffect(Unit) {
        vm.refreshPluginsNow()
    }

    data class GridTool(val label: String, val icon: ImageVector, val onClick: () -> Unit)

    val diagTools = listOf(
        GridTool("网络测速", Icons.Rounded.Speed) { vm.openSub(SubRoute.SpeedTest) },
        GridTool("网络体检", Icons.Rounded.VerifiedUser) { vm.openSub(SubRoute.HealthCheck) },
        GridTool("信道分析", Icons.Rounded.BarChart) { vm.openSub(SubRoute.ChannelAnalyzer) },
        GridTool("漫游测试", Icons.Rounded.SwapCalls) { vm.openSub(SubRoute.WifiRoaming) },
        GridTool("Ping诊断", Icons.Rounded.Timeline) { activeModal = "ping" },
        GridTool("活动连接", Icons.Rounded.SwapHoriz) {
            activeModal = "conns"
            scope.launch {
                runCatching { ZwrtApiClient.fetchConnections(vm.activeProfile) }.onSuccess {
                    connSummary = it.first
                    connFlows = it.second
                }
            }
        },
        GridTool("访问控制", Icons.Rounded.Shield) { vm.devicesTabFilter = "managed"; vm.selectTab(PrimaryTab.DEVICES) },
        GridTool("远程唤醒", Icons.Rounded.PowerSettingsNew) { activeModal = "wol" }
    )

    val sysTools = listOf(
        GridTool("CPU调频", Icons.Rounded.Memory) {
            activeModal = "sys"
            scope.launch { runCatching { sysState = ZwrtApiClient.fetchSystemTools(vm.activeProfile) } }
        },
        GridTool("指示灯", Icons.Rounded.Lightbulb) {
            activeModal = "sys"
            scope.launch { runCatching { sysState = ZwrtApiClient.fetchSystemTools(vm.activeProfile) } }
        },
        GridTool("定时重启", Icons.Rounded.Schedule) {
            activeModal = "sys"
            scope.launch { runCatching { sysState = ZwrtApiClient.fetchSystemTools(vm.activeProfile) } }
        },
        GridTool("管理密码", Icons.Rounded.Key) {
            newAdminPwd = ""
            activeModal = "pwd"
        },
        GridTool("AI窗口", Icons.Rounded.AutoAwesome) { vm.openSub(SubRoute.AiWindow) },
        GridTool("AI访问口", Icons.Rounded.Terminal) { vm.openSub(SubRoute.AiAccessPort) },
        GridTool("备份恢复", Icons.Rounded.CloudDownload) { vm.exportAndShareBackup() },
        GridTool("立即重启", Icons.Rounded.RestartAlt) { activeModal = "reboot" }
    )

    Column(
        modifier = Modifier
            .fillMaxSize()
            .verticalScroll(rememberScrollState())
            .padding(horizontal = 14.dp, vertical = 10.dp),
        verticalArrangement = Arrangement.spacedBy(12.dp)
    ) {
        ZwrtCard {
            Text("网络工具", color = p.sub, fontSize = 12.5.sp, fontWeight = FontWeight.SemiBold)
            ToolIconGrid(items = diagTools.map { Triple(it.label, it.icon, it.onClick) }, tint = p.brand)
        }

        ZwrtCard {
            Text("系统管理", color = p.sub, fontSize = 12.5.sp, fontWeight = FontWeight.SemiBold)
            ToolIconGrid(items = sysTools.map { Triple(it.label, it.icon, it.onClick) }, tint = p.brand)
        }

        ZwrtCard {
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically
            ) {
                Column(verticalArrangement = Arrangement.spacedBy(2.dp)) {
                    Text("已安装扩展服务 (${vm.plugins.size})", color = p.text, fontSize = 13.5.sp, fontWeight = FontWeight.Bold)
                    Text("自动检索已安装的第三方服务插件 · 点击免密进入 LuCI", color = p.sub, fontSize = 11.sp)
                }
                IconButton(
                    onClick = { vm.refreshPluginsNow() },
                    modifier = Modifier.size(32.dp)
                ) {
                    Icon(Icons.Rounded.Refresh, contentDescription = "刷新插件", tint = p.brand, modifier = Modifier.size(18.dp))
                }
            }

            if (vm.plugins.isEmpty()) {
                Text("正在从路由器检索已安装的 LuCI 扩展服务...", color = p.sub, fontSize = 12.sp)
            } else {
                vm.plugins.forEach { pl ->
                    val catTag = when (pl.category) {
                        "services" -> "服务"
                        "vpn" -> "VPN"
                        "nas", "docker" -> "应用"
                        "network" -> "网络"
                        "system" -> "系统"
                        else -> "扩展"
                    }
                    Surface(
                        shape = RoundedCornerShape(14.dp),
                        color = p.mutedBg,
                        border = BorderStroke(1.dp, p.border),
                        modifier = Modifier
                            .fillMaxWidth()
                            .clip(RoundedCornerShape(14.dp))
                            .clickable {
                                val path = pl.luciPath.ifBlank { "/cgi-bin/luci/admin/services/${pl.id}" }
                                vm.openSub(SubRoute.ExtensionControl(pluginId = pl.id, title = pl.name, luciPath = path, webPort = pl.webPort))
                            }
                    ) {
                        Row(
                            modifier = Modifier.padding(horizontal = 12.dp, vertical = 10.dp),
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.SpaceBetween
                        ) {
                            Column(modifier = Modifier.weight(1f).padding(end = 8.dp), verticalArrangement = Arrangement.spacedBy(2.dp)) {
                                Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                                    Text(
                                        text = pl.name,
                                        color = p.text,
                                        fontSize = 13.5.sp,
                                        fontWeight = FontWeight.SemiBold,
                                        maxLines = 1,
                                        modifier = Modifier.weight(1f, fill = false)
                                    )
                                    StatusPill(catTag, p.brand, p.cardAlt)
                                    if (pl.webPort > 0) {
                                        StatusPill(":${pl.webPort}", p.sub, p.card)
                                    }
                                }
                                Text(pl.summary, color = p.sub, fontSize = 11.5.sp, maxLines = 1)
                            }
                            Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(4.dp)) {
                                if (pl.hasService) {
                                    Button(
                                        onClick = { vm.togglePluginService(pl) },
                                        shape = RoundedCornerShape(999.dp),
                                        colors = ButtonDefaults.buttonColors(
                                            containerColor = if (pl.running) p.ok else p.sub
                                        ),
                                        contentPadding = PaddingValues(horizontal = 11.dp, vertical = 3.dp),
                                        modifier = Modifier.height(30.dp)
                                    ) {
                                        Text(if (pl.running) "运行中" else "已停止", color = Color.White, fontSize = 11.sp)
                                    }
                                } else {
                                    StatusPill("进LuCI", p.brand, p.card)
                                }
                                Icon(Icons.Rounded.ChevronRight, contentDescription = null, tint = p.sub, modifier = Modifier.size(18.dp))
                            }
                        }
                    }
                }
            }

            OutlinedButton(
                onClick = {
                    vm.openSub(SubRoute.LuciWeb(title = "LuCI 完整后台", luciPath = "/cgi-bin/luci/admin/status/overview", webPort = 0))
                },
                shape = RoundedCornerShape(12.dp),
                modifier = Modifier.fillMaxWidth()
            ) {
                Icon(Icons.Rounded.Language, contentDescription = null, modifier = Modifier.size(16.dp))
                Spacer(modifier = Modifier.width(6.dp))
                Text("进入完整 LuCI 管理后台（免密直连）", fontSize = 12.5.sp, fontWeight = FontWeight.SemiBold)
            }
        }
    }

    // --- Toolbox Modals ---
    when (activeModal) {
        "ping" -> AlertDialog(
            onDismissRequest = { activeModal = null },
            title = { Text("Ping / 路由追踪诊断", fontSize = 16.sp, fontWeight = FontWeight.Bold) },
            text = {
                Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
                    ZwrtTextField("目标域名或 IP", pingTarget, { pingTarget = it })
                    Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                        Button(
                            enabled = !pingBusy,
                            onClick = {
                                pingBusy = true
                                pingOutput = "正在从路由器执行 Ping..."
                                scope.launch {
                                    pingOutput = runCatching { ZwrtApiClient.runPingDiag(vm.activeProfile, pingTarget, "ping") }
                                        .getOrElse { "执行出错: ${it.message}" }
                                    pingBusy = false
                                }
                            },
                            modifier = Modifier.weight(1f)
                        ) { Text("Ping 测试") }
                        OutlinedButton(
                            enabled = !pingBusy,
                            onClick = {
                                pingBusy = true
                                pingOutput = "正在追踪路由跳数..."
                                scope.launch {
                                    pingOutput = runCatching { ZwrtApiClient.runPingDiag(vm.activeProfile, pingTarget, "traceroute") }
                                        .getOrElse { "执行出错: ${it.message}" }
                                    pingBusy = false
                                }
                            },
                            modifier = Modifier.weight(1f)
                        ) { Text("路由追踪") }
                    }
                    Surface(shape = RoundedCornerShape(10.dp), color = p.mutedBg, modifier = Modifier.fillMaxWidth()) {
                        Text(
                            text = pingOutput,
                            fontFamily = FontFamily.Monospace,
                            fontSize = 11.sp,
                            color = p.text,
                            modifier = Modifier.padding(10.dp)
                        )
                    }
                }
            },
            confirmButton = { TextButton(onClick = { activeModal = null }) { Text("关闭") } }
        )

        "conns" -> AlertDialog(
            onDismissRequest = { activeModal = null },
            title = { Text("活动连接", fontSize = 16.sp, fontWeight = FontWeight.Bold) },
            text = {
                Column(
                    modifier = Modifier.heightIn(max = 360.dp).verticalScroll(rememberScrollState()),
                    verticalArrangement = Arrangement.spacedBy(6.dp)
                ) {
                    Text(connSummary, fontWeight = FontWeight.SemiBold, color = p.brand, fontSize = 13.sp)
                    connFlows.forEach { fl ->
                        Text(fl, fontFamily = FontFamily.Monospace, fontSize = 11.sp, color = p.text)
                    }
                }
            },
            confirmButton = { TextButton(onClick = { activeModal = null }) { Text("关闭") } }
        )

        "wol" -> AlertDialog(
            onDismissRequest = { activeModal = null },
            title = { Text("选择要远程唤醒 (WoL) 的设备", fontSize = 16.sp, fontWeight = FontWeight.Bold) },
            text = {
                Column(
                    modifier = Modifier.heightIn(max = 340.dp).verticalScroll(rememberScrollState()),
                    verticalArrangement = Arrangement.spacedBy(8.dp)
                ) {
                    val targets = vm.clients
                    if (targets.isEmpty()) Text("暂无已知局域网设备", fontSize = 13.sp)
                    targets.forEach { c ->
                        Surface(
                            shape = RoundedCornerShape(12.dp),
                            color = p.mutedBg,
                            modifier = Modifier
                                .fillMaxWidth()
                                .clip(RoundedCornerShape(12.dp))
                                .clickable {
                                    vm.sendWol(c.mac, c.name, starDefault = true)
                                    activeModal = null
                                }
                        ) {
                            Row(
                                modifier = Modifier.padding(11.dp),
                                horizontalArrangement = Arrangement.SpaceBetween,
                                verticalAlignment = Alignment.CenterVertically
                            ) {
                                Column(modifier = Modifier.weight(1f)) {
                                    Text(c.name, fontWeight = FontWeight.SemiBold, fontSize = 13.5.sp, color = p.text)
                                    Text("${c.ip} · ${c.mac}", fontSize = 11.5.sp, color = p.sub)
                                }
                                StatusPill("唤醒", p.brand, p.cardAlt)
                            }
                        }
                    }
                }
            },
            confirmButton = { TextButton(onClick = { activeModal = null }) { Text("取消") } }
        )

        "sys" -> AlertDialog(
            onDismissRequest = { activeModal = null },
            title = { Text("CPU 调频 / 指示灯 / 定时重启", fontSize = 16.sp, fontWeight = FontWeight.Bold) },
            text = {
                Column(verticalArrangement = Arrangement.spacedBy(12.dp)) {
                    Text("CPU 性能调速器", fontSize = 12.5.sp, color = p.sub)
                    SegmentedRow(
                        options = listOf("schedutil" to "动态按需", "performance" to "全速性能", "powersave" to "低温节能"),
                        selectedKey = sysState.cpuGovernor,
                        onSelect = { sysState = sysState.copy(cpuGovernor = it) }
                    )
                    ZwrtSwitchRow("面板指示灯总开关", null, sysState.ledOn) {
                        sysState = sysState.copy(ledOn = it)
                    }
                    ZwrtSwitchRow("每日定时自动重启", null, sysState.rebootCronOn) {
                        sysState = sysState.copy(rebootCronOn = it)
                    }
                    if (sysState.rebootCronOn) {
                        ZwrtTextField("重启时间 (HH:MM)", sysState.rebootCronTime, { sysState = sysState.copy(rebootCronTime = it) })
                    }
                }
            },
            confirmButton = {
                Button(onClick = {
                    scope.launch {
                        runCatching {
                            ZwrtApiClient.postSystemTools(
                                vm.activeProfile,
                                JSONObject().apply {
                                    put("action", "save")
                                    put("cpu_governor", sysState.cpuGovernor)
                                    put("led_on", sysState.ledOn)
                                    put("reboot_cron_on", sysState.rebootCronOn)
                                    put("reboot_cron_time", sysState.rebootCronTime)
                                }
                            )
                            vm.showToast("系统硬件维护设置已生效")
                            activeModal = null
                        }.onFailure { vm.showToast("保存失败: ${it.message}") }
                    }
                }) { Text("保存应用") }
            },
            dismissButton = { TextButton(onClick = { activeModal = null }) { Text("取消") } }
        )

        "pwd" -> AlertDialog(
            onDismissRequest = { activeModal = null },
            title = { Text("修改路由器管理密码", fontSize = 16.sp, fontWeight = FontWeight.Bold) },
            text = {
                ZwrtTextField("输入新管理员密码 (至少4位)", newAdminPwd, { newAdminPwd = it })
            },
            confirmButton = {
                Button(onClick = {
                    scope.launch {
                        runCatching {
                            ZwrtApiClient.postSystemTools(
                                vm.activeProfile,
                                JSONObject().put("action", "password").put("new_password", newAdminPwd)
                            )
                            vm.showToast("管理员密码已更新")
                            activeModal = null
                        }.onFailure { vm.showToast("修改失败: ${it.message}") }
                    }
                }) { Text("更新密码") }
            },
            dismissButton = { TextButton(onClick = { activeModal = null }) { Text("取消") } }
        )

        "reboot" -> AlertDialog(
            onDismissRequest = { activeModal = null },
            title = { Text("确认立即重启路由器？", fontSize = 16.sp, fontWeight = FontWeight.Bold) },
            text = { Text("重启过程约需 45~60 秒，期间家庭无线网络及宽带将短暂中断。", fontSize = 13.sp) },
            confirmButton = {
                Button(
                    colors = ButtonDefaults.buttonColors(containerColor = p.err),
                    onClick = {
                        scope.launch {
                            runCatching {
                                ZwrtApiClient.postSystemTools(vm.activeProfile, JSONObject().put("action", "reboot"))
                                vm.showToast("已下发重启指令")
                            }
                            activeModal = null
                        }
                    }
                ) { Text("立即重启", color = Color.White) }
            },
            dismissButton = { TextButton(onClick = { activeModal = null }) { Text("取消") } }
        )
    }
}

@Composable
private fun ToolIconGrid(
    items: List<Triple<String, ImageVector, () -> Unit>>,
    tint: Color
) {
    val p = LocalZwrtPalette.current
    val rows = items.chunked(4)
    Column(verticalArrangement = Arrangement.spacedBy(12.dp)) {
        rows.forEach { rowItems ->
            Row(modifier = Modifier.fillMaxWidth()) {
                for (i in 0 until 4) {
                    if (i < rowItems.size) {
                        val (label, ic, act) = rowItems[i]
                        Column(
                            modifier = Modifier
                                .weight(1f)
                                .clip(RoundedCornerShape(12.dp))
                                .clickable(onClick = act)
                                .padding(vertical = 4.dp),
                            horizontalAlignment = Alignment.CenterHorizontally,
                            verticalArrangement = Arrangement.spacedBy(6.dp)
                        ) {
                            Box(
                                modifier = Modifier
                                    .size(44.dp)
                                    .clip(RoundedCornerShape(15.dp))
                                    .background(p.cardAlt),
                                contentAlignment = Alignment.Center
                            ) {
                                Icon(ic, contentDescription = label, tint = tint, modifier = Modifier.size(21.dp))
                            }
                            Text(
                                text = label,
                                color = p.text,
                                fontSize = 12.sp,
                                textAlign = TextAlign.Center,
                                lineHeight = 15.sp
                            )
                        }
                    } else {
                        Spacer(modifier = Modifier.weight(1f))
                    }
                }
            }
        }
    }
}
