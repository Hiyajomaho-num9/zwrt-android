package com.zwrt.mobile.ui.screens

import androidx.activity.compose.BackHandler
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.*
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.zwrt.mobile.model.*
import com.zwrt.mobile.net.ZwrtApiClient
import com.zwrt.mobile.ui.SubRoute
import com.zwrt.mobile.ui.ZwrtViewModel
import com.zwrt.mobile.ui.theme.*
import com.zwrt.mobile.util.QrCodeHelper
import kotlinx.coroutines.launch
import java.util.Locale

// ======================= STANDARDIZED DISPLAY NORMALIZERS =======================

internal fun normWanProtoFull(protoOrSummary: String): String {
    val raw = protoOrSummary.lowercase(Locale.US)
    return when {
        "pppoe" in raw -> "PPPoE 拨号"
        "static" in raw -> "静态 IP"
        "dhcp" in raw -> "动态 IP (DHCP)"
        else -> "宽带接入"
    }
}

internal fun normWanProtoShort(protoOrSummary: String): String {
    val raw = protoOrSummary.lowercase(Locale.US)
    return when {
        "pppoe" in raw -> "PPPoE"
        "static" in raw -> "静态 IP"
        "dhcp" in raw -> "动态 IP"
        else -> "宽带"
    }
}

internal fun normPonModeName(mode: String): String = when (mode.lowercase(Locale.US)) {
    "xgspon" -> "XGS-PON"
    "xgpon" -> "XG-PON"
    "gpon" -> "GPON"
    "epon" -> "EPON"
    else -> mode.uppercase(Locale.US).ifBlank { "光纤接入" }
}

internal fun normPonAuthLabel(pon: PonOpticalInfo): String {
    val st = pon.state.uppercase(Locale.US)
    val auth = pon.authState.lowercase(Locale.US)
    return when {
        st == "O5" || auth == "authenticated" -> "已认证"
        st == "O1" || st == "O2" -> "未检测到光信号"
        st == "O3" || st == "O4" -> "正在注册认证"
        else -> "状态检测中"
    }
}

internal fun normPortLabel(pt: PhysicalPortInfo, idx: Int): String {
    val raw = (pt.id.ifBlank { pt.label }).uppercase(Locale.US)
    val m = Regex("LAN\\s*(\\d+)").find(raw)
    if (m != null) return "LAN${m.groupValues[1]}"
    if ("WAN" in raw) return "WAN"
    return "网口 ${idx + 1}"
}

internal fun normPortSpeed(pt: PhysicalPortInfo): String {
    if (!pt.up) return "未连接"
    val spd = pt.speedMbps
    return when {
        spd >= 1000 -> {
            val g = spd / 1000.0
            if (spd % 1000 == 0) "${spd / 1000} Gbps" else String.format(Locale.US, "%.1f Gbps", g)
        }
        spd > 0 -> "$spd Mbps"
        else -> "已连接"
    }
}

internal fun normOffloadLabel(code: String): String = when (code) {
    "2" -> "NPU 硬件加速"
    "1" -> "软件流量卸载"
    else -> "未开启"
}

private val WAN_PROTO_OPTS = listOf("pppoe" to "PPPoE 拨号", "dhcp" to "动态 IP (DHCP)", "static" to "静态 IP")
private val WAN_IPV6_OPTS = listOf("dhcpv6_pd" to "原生自动获取 (DHCPv6-PD)", "relay" to "中继透传模式", "off" to "关闭 IPv6")
private val PON_MODE_OPTS = listOf("xgpon" to "XG-PON (10G 非对称)", "xgspon" to "XGS-PON (10G 对称)", "gpon" to "GPON", "epon" to "EPON")
private val WIFI_ENC_OPTS = listOf("sae-mixed" to "WPA2 / WPA3 混合加密", "sae" to "WPA3 个人版", "psk2" to "WPA2 个人版", "none" to "不加密")
private val WIFI_PWR_OPTS = listOf("100" to "穿墙增强", "75" to "标准均衡", "50" to "节能低辐射")
private val WIFI_BW5G_OPTS = listOf("HE160" to "160 MHz", "HE80" to "80 MHz", "HE40" to "40 MHz", "HE20" to "20 MHz")
private val GUEST_BAND_OPTS = listOf("dual" to "2.4G 与 5G 双频", "5g" to "仅 5G 频段", "2g" to "仅 2.4G 频段")
private val LEASE_TIME_OPTS = listOf("2h" to "2 小时", "12h" to "12 小时", "24h" to "24 小时", "7d" to "7 天")
private val FWD_PROTO_OPTS = listOf("tcp udp" to "TCP + UDP", "tcp" to "仅 TCP", "udp" to "仅 UDP")

// ======================= HOME LIGHTWEIGHT STATUS & QUICK SUBSCREENS =======================

@Composable
fun HomeWanStatusSubScreen(vm: ZwrtViewModel) {
    val p = LocalZwrtPalette.current
    val ov = vm.overview
    val upLinks = ov.wanLinks.filter { it.up && it.ipv4.isNotBlank() }
    val online = ov.primaryWanIp.isNotBlank() || upLinks.isNotEmpty()
    val displayLinks = if (ov.wanLinks.isNotEmpty()) ov.wanLinks else if (ov.primaryWanIp.isNotBlank()) {
        listOf(WanLinkInfo("主线路", "", ov.primaryWanIp, true, ov.rxMbps, ov.txMbps, 100))
    } else emptyList()

    Column(modifier = Modifier.fillMaxSize().background(p.bg)) {
        UnifiedNavBar(title = "外网连接状态", onBack = { vm.closeSub() })
        Column(
            modifier = Modifier.fillMaxSize().verticalScroll(rememberScrollState()).padding(18.dp),
            verticalArrangement = Arrangement.spacedBy(16.dp)
        ) {
            GroupedSurface {
                InfoKvRow("连接状态", if (online) "已连接" else "未连接")
                Divider(color = p.border, thickness = 0.8.dp)
                InfoKvRow("接入方式", normWanProtoFull(ov.wanSummary))
                Divider(color = p.border, thickness = 0.8.dp)
                InfoKvRow("在线线路", "${if (upLinks.isNotEmpty()) upLinks.size else if (online) 1 else 0} 条")
            }

            displayLinks.forEachIndexed { idx, lk ->
                val isUp = lk.up && lk.ipv4.isNotBlank()
                GroupedSurface {
                    Row(
                        modifier = Modifier.fillMaxWidth().padding(horizontal = 18.dp, vertical = 14.dp),
                        horizontalArrangement = Arrangement.SpaceBetween,
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        Text(
                            text = if (displayLinks.size > 1) "宽带线路 ${idx + 1}" else "主宽带线路",
                            color = p.text,
                            fontSize = 14.5.sp,
                            fontWeight = FontWeight.SemiBold
                        )
                        StatusPill(
                            text = if (isUp) "已连接" else "未连接",
                            fg = if (isUp) p.ok else p.sub,
                            bg = if (isUp) p.okBg else p.mutedBg
                        )
                    }
                    Divider(color = p.border, thickness = 0.8.dp)
                    InfoKvRow("IPv4 地址", lk.ipv4.ifBlank { "未获取" }, mono = true)
                    Divider(color = p.border, thickness = 0.8.dp)
                    InfoKvRow("下行速率", String.format(Locale.US, "%.1f Mbps", lk.rxMbps), mono = true)
                    Divider(color = p.border, thickness = 0.8.dp)
                    InfoKvRow("上行速率", String.format(Locale.US, "%.1f Mbps", lk.txMbps), mono = true)
                }
            }
        }
    }
}

@Composable
fun HomeOpticalStatusSubScreen(vm: ZwrtViewModel) {
    val p = LocalZwrtPalette.current
    val pon = vm.overview.pon
    val optOk = pon.health == "ok"

    Column(modifier = Modifier.fillMaxSize().background(p.bg)) {
        UnifiedNavBar(title = "光纤状态", onBack = { vm.closeSub() })
        Column(
            modifier = Modifier.fillMaxSize().verticalScroll(rememberScrollState()).padding(18.dp),
            verticalArrangement = Arrangement.spacedBy(16.dp)
        ) {
            GroupedSurface {
                InfoKvRow("链路状态", if (optOk) "正常" else "异常")
                Divider(color = p.border, thickness = 0.8.dp)
                InfoKvRow("接入制式", normPonModeName(pon.mode))
                Divider(color = p.border, thickness = 0.8.dp)
                InfoKvRow("认证状态", normPonAuthLabel(pon))
                Divider(color = p.border, thickness = 0.8.dp)
                InfoKvRow("接收光功率", String.format(Locale.US, "%.2f dBm", pon.rxDbm), mono = true)
                Divider(color = p.border, thickness = 0.8.dp)
                InfoKvRow("发射光功率", String.format(Locale.US, "%.2f dBm", pon.txDbm), mono = true)
                Divider(color = p.border, thickness = 0.8.dp)
                InfoKvRow("模块温度", String.format(Locale.US, "%.1f °C", pon.tempC), mono = true)
            }
        }
    }
}

@Composable
fun HomeWifiQrSubScreen(vm: ZwrtViewModel) {
    val p = LocalZwrtPalette.current
    val ctx = LocalContext.current
    var cfg by remember { mutableStateOf<WifiFormConfig?>(null) }
    var showPass by remember { mutableStateOf(false) }

    LaunchedEffect(Unit) {
        runCatching { ZwrtApiClient.fetchWifi(vm.activeProfile) }.onSuccess { cfg = it }
    }

    val ssid = cfg?.ssid5g?.ifBlank { vm.overview.wifiSsid } ?: vm.overview.wifiSsid.ifBlank { "无线网络" }
    val pass = cfg?.pass5g ?: ""
    val qrBmp = remember(ssid, pass) { QrCodeHelper.generateQrBitmap(QrCodeHelper.buildWifiPayload(ssid, pass), 520) }

    Column(modifier = Modifier.fillMaxSize().background(p.bg)) {
        UnifiedNavBar(
            title = "扫码连网",
            onBack = { vm.closeSub() },
            rightText = "分享",
            onRightClick = { QrCodeHelper.shareWifiQrCard(ctx, "无线网络二维码", ssid, pass) }
        )
        Column(
            modifier = Modifier.fillMaxSize().verticalScroll(rememberScrollState()).padding(18.dp),
            verticalArrangement = Arrangement.spacedBy(16.dp)
        ) {
            GroupedSurface {
                Column(
                    modifier = Modifier.fillMaxWidth().padding(24.dp),
                    horizontalAlignment = Alignment.CenterHorizontally,
                    verticalArrangement = Arrangement.spacedBy(14.dp)
                ) {
                    Text("主无线网络", color = p.sub, fontSize = 12.5.sp)
                    Text(ssid, color = p.text, fontSize = 18.sp, fontWeight = FontWeight.SemiBold)
                    Surface(
                        shape = RoundedCornerShape(18.dp),
                        color = Color.White,
                        border = BorderStroke(1.dp, p.border)
                    ) {
                        Image(
                            bitmap = qrBmp.asImageBitmap(),
                            contentDescription = "Wi-Fi 二维码",
                            modifier = Modifier.size(210.dp).padding(12.dp)
                        )
                    }
                    Text("使用手机系统相机扫描二维码即可接入", color = p.sub, fontSize = 12.5.sp)
                }
            }
            GroupedSurface {
                InfoKvRow("无线名称", ssid)
                Divider(color = p.border, thickness = 0.8.dp)
                Row(
                    modifier = Modifier.fillMaxWidth().padding(horizontal = 18.dp, vertical = 14.dp),
                    horizontalArrangement = Arrangement.SpaceBetween,
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    Text("无线密码", color = p.text, fontSize = 14.5.sp, fontWeight = FontWeight.Medium)
                    Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                        Text(
                            text = if (showPass) pass.ifBlank { "无密码" } else "••••••••",
                            color = p.sub,
                            fontSize = 13.5.sp,
                            fontFamily = FontFamily.Monospace
                        )
                        Text(
                            text = if (showPass) "隐藏" else "显示",
                            color = p.brand,
                            fontSize = 13.sp,
                            fontWeight = FontWeight.Medium,
                            modifier = Modifier.clickable { showPass = !showPass }
                        )
                    }
                }
            }
        }
    }
}

@Composable
fun HomeGuestQuickSubScreen(vm: ZwrtViewModel) {
    val p = LocalZwrtPalette.current
    val scope = rememberCoroutineScope()
    var cfg by remember { mutableStateOf<WifiFormConfig?>(null) }
    var guestOn by remember { mutableStateOf(vm.overview.guestOn) }
    var busy by remember { mutableStateOf(false) }

    LaunchedEffect(Unit) {
        runCatching { ZwrtApiClient.fetchWifi(vm.activeProfile) }.onSuccess {
            cfg = it
            guestOn = it.guestOn
        }
    }

    val gBand = GUEST_BAND_OPTS.firstOrNull { it.first == (cfg?.guestBand ?: "dual") }?.second ?: "2.4G 与 5G 双频"

    Column(modifier = Modifier.fillMaxSize().background(p.bg)) {
        UnifiedNavBar(title = "访客热点", onBack = { vm.closeSub() })
        Column(
            modifier = Modifier.fillMaxSize().verticalScroll(rememberScrollState()).padding(18.dp),
            verticalArrangement = Arrangement.spacedBy(16.dp)
        ) {
            GroupedSurface {
                SettingSwitchRow(
                    title = "启用访客热点",
                    subtitle = "为来访亲友提供独立无线网络，自动隔离主局域网设备",
                    checked = guestOn,
                    enabled = !busy,
                    onCheckedChange = { next ->
                        busy = true
                        scope.launch {
                            try {
                                ZwrtApiClient.toggleGuestWifiQuick(vm.activeProfile, next)
                                guestOn = next
                                vm.refreshAllImmediate()
                                vm.showToast(if (next) "访客热点已开启" else "访客热点已关闭")
                            } catch (e: Exception) {
                                vm.showToast("操作失败: ${e.message}")
                            } finally {
                                busy = false
                            }
                        }
                    }
                )
            }

            GroupedSurface {
                InfoKvRow("热点名称", cfg?.guestSsid?.ifBlank { "${vm.overview.wifiSsid}_Guest" } ?: "${vm.overview.wifiSsid}_Guest")
                Divider(color = p.border, thickness = 0.8.dp)
                InfoKvRow("开放频段", gBand)
                Divider(color = p.border, thickness = 0.8.dp)
                InfoKvRow("内网隔离", if (cfg?.guestIsolate != false) "已启用" else "未启用")
                Divider(color = p.border, thickness = 0.8.dp)
                SettingNavRow(
                    title = "修改访客热点参数",
                    valueText = "前往设置",
                    onClick = { vm.openSub(SubRoute.GuestWifi) }
                )
            }
        }
    }
}

// ======================= 1. 外网连接 (WAN) — 零按钮堆砌分层架构 =======================

@Composable
fun WanSubScreen(vm: ZwrtViewModel) {
    val p = LocalZwrtPalette.current
    val scope = rememberCoroutineScope()
    val locked = !vm.canEditWanAndPon

    var cfg by remember { mutableStateOf(WanFullConfig()) }
    var loading by remember { mutableStateOf(true) }
    var saving by remember { mutableStateOf(false) }
    var lineIdx by remember { mutableStateOf(1) }

    var page by remember { mutableStateOf("root") }
    val stack = remember { mutableStateListOf<String>() }

    fun push(next: String) {
        if (page != next) { stack.add(page); page = next }
    }
    fun pop() {
        if (stack.isNotEmpty()) page = stack.removeAt(stack.lastIndex) else vm.closeSub()
    }
    BackHandler(enabled = page != "root") { pop() }

    LaunchedEffect(Unit) {
        loading = true
        runCatching { ZwrtApiClient.fetchWan(vm.activeProfile) }.onSuccess { cfg = it }
        loading = false
    }

    val curLine = if (lineIdx == 2) cfg.wan2 else cfg.wan1
    fun updateLine(mut: (WanLineForm) -> WanLineForm) {
        cfg = if (lineIdx == 2) cfg.copy(wan2 = mut(cfg.wan2)) else cfg.copy(wan1 = mut(cfg.wan1))
    }

    Column(modifier = Modifier.fillMaxSize().background(p.bg)) {
        when (page) {
            "pick_arch" -> {
                UnifiedNavBar(title = "接入模式", onBack = { pop() })
                Column(modifier = Modifier.fillMaxSize().verticalScroll(rememberScrollState()).padding(18.dp)) {
                    GroupedSurface {
                        RadioOptionRow(
                            title = "单宽带接入",
                            subtitle = "使用默认广域网口或光纤口单线接入",
                            selected = cfg.wanArch != "dual",
                            onClick = { if (!locked) { cfg = cfg.copy(wanArch = "single"); lineIdx = 1 }; pop() }
                        )
                        Divider(color = p.border, thickness = 0.8.dp)
                        RadioOptionRow(
                            title = "双宽带接入",
                            subtitle = "指定任一局域网网口作为第二外网并发或主备容灾",
                            selected = cfg.wanArch == "dual",
                            onClick = { if (!locked) cfg = cfg.copy(wanArch = "dual"); pop() }
                        )
                    }
                }
            }

            "pick_wan2port" -> {
                UnifiedNavBar(title = "第二外网网口", onBack = { pop() })
                Column(modifier = Modifier.fillMaxSize().verticalScroll(rememberScrollState()).padding(18.dp)) {
                    GroupedSurface {
                        listOf("LAN1", "LAN2", "LAN3", "LAN4").forEachIndexed { idx, pt ->
                            if (idx > 0) Divider(color = p.border, thickness = 0.8.dp)
                            RadioOptionRow(
                                title = pt,
                                selected = cfg.wan2PhysPort == pt,
                                onClick = { if (!locked) cfg = cfg.copy(wan2PhysPort = pt); pop() }
                            )
                        }
                    }
                }
            }

            "pick_line" -> {
                UnifiedNavBar(title = "选择配置线路", onBack = { pop() })
                Column(modifier = Modifier.fillMaxSize().verticalScroll(rememberScrollState()).padding(18.dp)) {
                    GroupedSurface {
                        RadioOptionRow(
                            title = "宽带线路 1 (主外网)",
                            subtitle = normWanProtoFull(cfg.wan1.proto),
                            selected = lineIdx == 1,
                            onClick = { lineIdx = 1; pop() }
                        )
                        Divider(color = p.border, thickness = 0.8.dp)
                        RadioOptionRow(
                            title = "宽带线路 2 (${cfg.wan2PhysPort})",
                            subtitle = normWanProtoFull(cfg.wan2.proto),
                            selected = lineIdx == 2,
                            onClick = { lineIdx = 2; pop() }
                        )
                    }
                }
            }

            "mwan_policy" -> {
                UnifiedNavBar(title = "多线调度策略", onBack = { pop() })
                Column(
                    modifier = Modifier.fillMaxSize().verticalScroll(rememberScrollState()).padding(18.dp),
                    verticalArrangement = Arrangement.spacedBy(14.dp)
                ) {
                    GroupedSurface {
                        RadioOptionRow(
                            title = "均衡负载",
                            subtitle = "按线路权重自动分摊多连接流量",
                            selected = cfg.balanceMode != "failover",
                            onClick = { if (!locked) cfg = cfg.copy(balanceMode = "balance") }
                        )
                        Divider(color = p.border, thickness = 0.8.dp)
                        RadioOptionRow(
                            title = "主备容灾",
                            subtitle = "平时仅走主宽带，主线故障自动切换至副线",
                            selected = cfg.balanceMode == "failover",
                            onClick = { if (!locked) cfg = cfg.copy(balanceMode = "failover") }
                        )
                    }
                    GroupedSurface {
                        Column(modifier = Modifier.padding(18.dp), verticalArrangement = Arrangement.spacedBy(14.dp)) {
                            ZwrtTextField(
                                label = "线路 1 负载权重",
                                value = cfg.wan1Weight.toString(),
                                onValueChange = { if (!locked) cfg = cfg.copy(wan1Weight = it.toIntOrNull()?.coerceIn(1, 10) ?: 1) }
                            )
                            ZwrtTextField(
                                label = "线路 2 负载权重",
                                value = cfg.wan2Weight.toString(),
                                onValueChange = { if (!locked) cfg = cfg.copy(wan2Weight = it.toIntOrNull()?.coerceIn(1, 10) ?: 1) }
                            )
                        }
                    }
                    GroupedSurface {
                        SettingSwitchRow(
                            title = "HTTPS 会话源地址保持",
                            subtitle = "防止网银与登录态因双线出口 IP 变化掉线",
                            checked = cfg.stickyHttps,
                            enabled = !locked,
                            onCheckedChange = { cfg = cfg.copy(stickyHttps = it) }
                        )
                    }
                }
            }

            "pick_proto" -> {
                UnifiedNavBar(title = "联网方式", onBack = { pop() })
                Column(modifier = Modifier.fillMaxSize().verticalScroll(rememberScrollState()).padding(18.dp)) {
                    GroupedSurface {
                        WAN_PROTO_OPTS.forEachIndexed { idx, (k, t) ->
                            if (idx > 0) Divider(color = p.border, thickness = 0.8.dp)
                            RadioOptionRow(
                                title = t,
                                selected = curLine.proto == k,
                                onClick = { if (!locked) updateLine { it.copy(proto = k) }; pop() }
                            )
                        }
                    }
                }
            }

            "wan_vlan" -> {
                UnifiedNavBar(title = "VLAN 标签", onBack = { pop() })
                Column(
                    modifier = Modifier.fillMaxSize().verticalScroll(rememberScrollState()).padding(18.dp),
                    verticalArrangement = Arrangement.spacedBy(14.dp)
                ) {
                    GroupedSurface {
                        SettingSwitchRow(
                            title = "启用 802.1Q VLAN 标签",
                            checked = curLine.vlanEnable,
                            enabled = !locked,
                            onCheckedChange = { v -> updateLine { it.copy(vlanEnable = v) } }
                        )
                    }
                    if (curLine.vlanEnable) {
                        GroupedSurface {
                            Column(modifier = Modifier.padding(18.dp)) {
                                ZwrtTextField(
                                    label = "互联网 VLAN ID (1 - 4094)",
                                    value = curLine.vlanId.toString(),
                                    onValueChange = { if (!locked) updateLine { l -> l.copy(vlanId = it.toIntOrNull()?.coerceIn(1, 4094) ?: l.vlanId) } }
                                )
                            }
                        }
                    }
                }
            }

            "wan_multidial" -> {
                UnifiedNavBar(title = "单线多拨", onBack = { pop() })
                Column(
                    modifier = Modifier.fillMaxSize().verticalScroll(rememberScrollState()).padding(18.dp),
                    verticalArrangement = Arrangement.spacedBy(14.dp)
                ) {
                    GroupedSurface {
                        SettingSwitchRow(
                            title = "启用单线并发多拨",
                            subtitle = "同一宽带账号发起多条虚拟 PPPoE 会话叠加带宽",
                            checked = curLine.multidialEnable,
                            enabled = !locked,
                            onCheckedChange = { v -> updateLine { it.copy(multidialEnable = v) } }
                        )
                    }
                    if (curLine.multidialEnable) {
                        GroupedSurface {
                            Column(modifier = Modifier.padding(18.dp), verticalArrangement = Arrangement.spacedBy(14.dp)) {
                                ZwrtTextField(
                                    label = "并发拨号数量 (2 - 8)",
                                    value = curLine.multidialCount.toString(),
                                    onValueChange = { if (!locked) updateLine { l -> l.copy(multidialCount = it.toIntOrNull()?.coerceIn(2, 8) ?: l.multidialCount) } }
                                )
                                ZwrtTextField(
                                    label = "最低在线保障数",
                                    value = curLine.multidialMinOnline.toString(),
                                    onValueChange = { if (!locked) updateLine { l -> l.copy(multidialMinOnline = it.toIntOrNull()?.coerceIn(1, 8) ?: l.multidialMinOnline) } }
                                )
                            }
                        }
                    }
                }
            }

            "wan_adv" -> {
                UnifiedNavBar(title = "高级网络参数", onBack = { pop() })
                Column(
                    modifier = Modifier.fillMaxSize().verticalScroll(rememberScrollState()).padding(18.dp),
                    verticalArrangement = Arrangement.spacedBy(14.dp)
                ) {
                    GroupedSurface {
                        SettingNavRow(
                            title = "IPv6 协议模式",
                            valueText = WAN_IPV6_OPTS.firstOrNull { it.first == curLine.ipv6Mode }?.second ?: "原生自动获取",
                            onClick = { push("pick_ipv6") }
                        )
                        Divider(color = p.border, thickness = 0.8.dp)
                        SettingNavRow(
                            title = "DNS 服务器",
                            valueText = if (curLine.dnsMode == "custom") "手动指定" else "自动获取",
                            onClick = { push("wan_dns") }
                        )
                    }
                    GroupedSurface {
                        Column(modifier = Modifier.padding(18.dp)) {
                            ZwrtTextField(
                                label = "数据包最大传输单元 (MTU)",
                                value = curLine.mtu.toString(),
                                onValueChange = { if (!locked) updateLine { l -> l.copy(mtu = it.toIntOrNull() ?: l.mtu) } }
                            )
                        }
                    }
                }
            }

            "pick_ipv6" -> {
                UnifiedNavBar(title = "IPv6 协议模式", onBack = { pop() })
                Column(modifier = Modifier.fillMaxSize().verticalScroll(rememberScrollState()).padding(18.dp)) {
                    GroupedSurface {
                        WAN_IPV6_OPTS.forEachIndexed { idx, (k, t) ->
                            if (idx > 0) Divider(color = p.border, thickness = 0.8.dp)
                            RadioOptionRow(
                                title = t,
                                selected = curLine.ipv6Mode == k,
                                onClick = { if (!locked) updateLine { it.copy(ipv6Mode = k) }; pop() }
                            )
                        }
                    }
                }
            }

            "wan_dns" -> {
                UnifiedNavBar(title = "DNS 服务器", onBack = { pop() })
                Column(
                    modifier = Modifier.fillMaxSize().verticalScroll(rememberScrollState()).padding(18.dp),
                    verticalArrangement = Arrangement.spacedBy(14.dp)
                ) {
                    GroupedSurface {
                        RadioOptionRow(
                            title = "运营商自动分配",
                            selected = curLine.dnsMode != "custom",
                            onClick = { if (!locked) updateLine { it.copy(dnsMode = "auto") } }
                        )
                        Divider(color = p.border, thickness = 0.8.dp)
                        RadioOptionRow(
                            title = "手动指定 DNS",
                            selected = curLine.dnsMode == "custom",
                            onClick = { if (!locked) updateLine { it.copy(dnsMode = "custom") } }
                        )
                    }
                    if (curLine.dnsMode == "custom") {
                        GroupedSurface {
                            Column(modifier = Modifier.padding(18.dp), verticalArrangement = Arrangement.spacedBy(14.dp)) {
                                ZwrtTextField(label = "首选 DNS 地址", value = curLine.dns1, onValueChange = { if (!locked) updateLine { l -> l.copy(dns1 = it) } })
                                ZwrtTextField(label = "备用 DNS 地址", value = curLine.dns2, onValueChange = { if (!locked) updateLine { l -> l.copy(dns2 = it) } })
                            }
                        }
                    }
                }
            }

            else -> {
                UnifiedNavBar(
                    title = "外网连接",
                    onBack = { vm.closeSub() },
                    rightText = if (locked) null else if (saving) "保存中" else "保存",
                    rightEnabled = !saving && !loading && !locked,
                    onRightClick = {
                        saving = true
                        scope.launch {
                            try {
                                val res = ZwrtApiClient.saveWan(vm.activeProfile, cfg, vm.safeApplyEnabled)
                                vm.handleMutationResponse(res, "外网连接配置")
                            } catch (e: Exception) {
                                vm.showToast("保存失败: ${e.message}")
                            } finally {
                                saving = false
                            }
                        }
                    }
                )
                if (loading) {
                    Box(modifier = Modifier.fillMaxSize(), contentAlignment = Alignment.Center) {
                        CircularProgressIndicator(color = p.brand)
                    }
                } else {
                    Column(
                        modifier = Modifier.fillMaxSize().verticalScroll(rememberScrollState()).padding(18.dp),
                        verticalArrangement = Arrangement.spacedBy(16.dp)
                    ) {
                        if (locked) WifiOnlyLockBanner("外网连接")

                        GroupedSurface {
                            SettingNavRow(
                                title = "接入模式",
                                valueText = if (cfg.wanArch == "dual") "双宽带接入" else "单宽带接入",
                                onClick = { push("pick_arch") }
                            )
                            if (cfg.wanArch == "dual") {
                                Divider(color = p.border, thickness = 0.8.dp)
                                SettingNavRow("第二外网网口", cfg.wan2PhysPort) { push("pick_wan2port") }
                                Divider(color = p.border, thickness = 0.8.dp)
                                SettingNavRow("多线调度策略", if (cfg.balanceMode == "failover") "主备容灾" else "均衡负载") { push("mwan_policy") }
                                Divider(color = p.border, thickness = 0.8.dp)
                                SettingNavRow("当前配置线路", if (lineIdx == 2) "宽带线路 2 (${cfg.wan2PhysPort})" else "宽带线路 1 (主外网)") { push("pick_line") }
                            }
                            Divider(color = p.border, thickness = 0.8.dp)
                            SettingNavRow("联网方式", normWanProtoFull(curLine.proto)) { push("pick_proto") }
                        }

                        when (curLine.proto) {
                            "pppoe" -> GroupedSurface {
                                Column(modifier = Modifier.padding(18.dp), verticalArrangement = Arrangement.spacedBy(14.dp)) {
                                    ZwrtTextField(label = "宽带账号", value = curLine.pppoeUser, onValueChange = { if (!locked) updateLine { l -> l.copy(pppoeUser = it) } })
                                    ZwrtTextField(label = "宽带密码", value = curLine.pppoePass, onValueChange = { if (!locked) updateLine { l -> l.copy(pppoePass = it) } }, isPassword = true)
                                }
                            }
                            "static" -> GroupedSurface {
                                Column(modifier = Modifier.padding(18.dp), verticalArrangement = Arrangement.spacedBy(14.dp)) {
                                    ZwrtTextField(label = "IPv4 地址", value = curLine.staticIp, onValueChange = { if (!locked) updateLine { l -> l.copy(staticIp = it) } })
                                    ZwrtTextField(label = "子网掩码", value = curLine.staticMask, onValueChange = { if (!locked) updateLine { l -> l.copy(staticMask = it) } })
                                    ZwrtTextField(label = "默认网关", value = curLine.staticGw, onValueChange = { if (!locked) updateLine { l -> l.copy(staticGw = it) } })
                                }
                            }
                            else -> GroupedSurface {
                                Text(
                                    text = "由上级网关或光猫自动分配 IPv4 地址、子网掩码与 DNS。",
                                    color = p.sub,
                                    fontSize = 12.5.sp,
                                    modifier = Modifier.padding(18.dp)
                                )
                            }
                        }

                        GroupedSurface {
                            SettingNavRow("VLAN 标签", if (curLine.vlanEnable) "VLAN ${curLine.vlanId}" else "未开启") { push("wan_vlan") }
                            if (curLine.proto == "pppoe") {
                                Divider(color = p.border, thickness = 0.8.dp)
                                SettingNavRow("单线多拨", if (curLine.multidialEnable) "${curLine.multidialCount} 拨并发" else "未开启") { push("wan_multidial") }
                            }
                            Divider(color = p.border, thickness = 0.8.dp)
                            val ipv6Txt = if (curLine.ipv6Mode == "off") "IPv6 关闭" else "IPv6 开启"
                            SettingNavRow("高级网络参数", "MTU ${curLine.mtu} · $ipv6Txt") { push("wan_adv") }
                        }
                    }
                }
            }
        }
    }
}

// ======================= 2. 光纤接入 (PON) — 零按钮堆砌分层架构 =======================

@Composable
fun PonSubScreen(vm: ZwrtViewModel) {
    val p = LocalZwrtPalette.current
    val scope = rememberCoroutineScope()
    val locked = !vm.canEditWanAndPon

    var cfg by remember { mutableStateOf(PonFormConfig()) }
    var loading by remember { mutableStateOf(true) }
    var saving by remember { mutableStateOf(false) }

    var page by remember { mutableStateOf("root") }
    val stack = remember { mutableStateListOf<String>() }
    fun push(n: String) { if (page != n) { stack.add(page); page = n } }
    fun pop() { if (stack.isNotEmpty()) page = stack.removeAt(stack.lastIndex) else vm.closeSub() }
    BackHandler(enabled = page != "root") { pop() }

    LaunchedEffect(Unit) {
        loading = true
        runCatching { ZwrtApiClient.fetchPon(vm.activeProfile) }.onSuccess { cfg = it }
        loading = false
    }

    val secMap = listOf("auto" to "自动协商", "on" to "强制开启", "off" to "关闭")
    val gemMap = listOf("auto" to "自动识别", "allow" to "允许全部组播", "strict" to "严格过滤")

    Column(modifier = Modifier.fillMaxSize().background(p.bg)) {
        when (page) {
            "pick_mode" -> {
                UnifiedNavBar(title = "光接入制式", onBack = { pop() })
                Column(modifier = Modifier.fillMaxSize().verticalScroll(rememberScrollState()).padding(18.dp)) {
                    GroupedSurface {
                        PON_MODE_OPTS.forEachIndexed { idx, (k, t) ->
                            if (idx > 0) Divider(color = p.border, thickness = 0.8.dp)
                            RadioOptionRow(title = t, selected = cfg.mode == k, onClick = { if (!locked) cfg = cfg.copy(mode = k); pop() })
                        }
                    }
                }
            }

            "pon_iptv" -> {
                UnifiedNavBar(title = "IPTV 专网桥接", onBack = { pop() })
                Column(
                    modifier = Modifier.fillMaxSize().verticalScroll(rememberScrollState()).padding(18.dp),
                    verticalArrangement = Arrangement.spacedBy(14.dp)
                ) {
                    GroupedSurface {
                        SettingSwitchRow(
                            title = "启用 IPTV 机顶盒专口",
                            checked = cfg.iptvEnable,
                            enabled = !locked,
                            onCheckedChange = { cfg = cfg.copy(iptvEnable = it) }
                        )
                    }
                    if (cfg.iptvEnable) {
                        GroupedSurface {
                            SettingNavRow("绑定物理网口", cfg.iptvPort) { push("pick_iptv_port") }
                        }
                        GroupedSurface {
                            Column(modifier = Modifier.padding(18.dp), verticalArrangement = Arrangement.spacedBy(14.dp)) {
                                ZwrtTextField(label = "单播 VLAN ID", value = cfg.iptvVlan.toString(), onValueChange = { if (!locked) cfg = cfg.copy(iptvVlan = it.toIntOrNull() ?: cfg.iptvVlan) })
                                ZwrtTextField(label = "组播 VLAN ID", value = cfg.mcastVlan.toString(), onValueChange = { if (!locked) cfg = cfg.copy(mcastVlan = it.toIntOrNull() ?: cfg.mcastVlan) })
                            }
                        }
                    }
                }
            }

            "pick_iptv_port" -> {
                UnifiedNavBar(title = "绑定物理网口", onBack = { pop() })
                Column(modifier = Modifier.fillMaxSize().verticalScroll(rememberScrollState()).padding(18.dp)) {
                    GroupedSurface {
                        listOf("LAN1", "LAN2", "LAN3", "LAN4").forEachIndexed { idx, pt ->
                            if (idx > 0) Divider(color = p.border, thickness = 0.8.dp)
                            RadioOptionRow(title = pt, selected = cfg.iptvPort == pt, onClick = { if (!locked) cfg = cfg.copy(iptvPort = pt); pop() })
                        }
                    }
                }
            }

            "pon_adv" -> {
                UnifiedNavBar(title = "高级光路参数", onBack = { pop() })
                Column(
                    modifier = Modifier.fillMaxSize().verticalScroll(rememberScrollState()).padding(18.dp),
                    verticalArrangement = Arrangement.spacedBy(14.dp)
                ) {
                    GroupedSurface {
                        Column(modifier = Modifier.padding(18.dp)) {
                            ZwrtTextField(label = "设备序列号 (GPON SN)", value = cfg.sn, onValueChange = { if (!locked) cfg = cfg.copy(sn = it) })
                        }
                    }
                    GroupedSurface {
                        SettingNavRow("安全握手模式", secMap.firstOrNull { it.first == cfg.enhSecMode }?.second ?: "自动协商") { push("pick_sec") }
                        Divider(color = p.border, thickness = 0.8.dp)
                        SettingNavRow("组播通道准入", gemMap.firstOrNull { it.first == cfg.mcastGem }?.second ?: "自动识别") { push("pick_gem") }
                    }
                }
            }

            "pick_sec" -> {
                UnifiedNavBar(title = "安全握手模式", onBack = { pop() })
                Column(modifier = Modifier.fillMaxSize().verticalScroll(rememberScrollState()).padding(18.dp)) {
                    GroupedSurface {
                        secMap.forEachIndexed { idx, (k, t) ->
                            if (idx > 0) Divider(color = p.border, thickness = 0.8.dp)
                            RadioOptionRow(title = t, selected = cfg.enhSecMode == k, onClick = { if (!locked) cfg = cfg.copy(enhSecMode = k); pop() })
                        }
                    }
                }
            }

            "pick_gem" -> {
                UnifiedNavBar(title = "组播通道准入", onBack = { pop() })
                Column(modifier = Modifier.fillMaxSize().verticalScroll(rememberScrollState()).padding(18.dp)) {
                    GroupedSurface {
                        gemMap.forEachIndexed { idx, (k, t) ->
                            if (idx > 0) Divider(color = p.border, thickness = 0.8.dp)
                            RadioOptionRow(title = t, selected = cfg.mcastGem == k, onClick = { if (!locked) cfg = cfg.copy(mcastGem = k); pop() })
                        }
                    }
                }
            }

            else -> {
                UnifiedNavBar(
                    title = "光纤接入",
                    onBack = { vm.closeSub() },
                    rightText = if (locked) null else if (saving) "保存中" else "保存",
                    rightEnabled = !saving && !loading && !locked,
                    onRightClick = {
                        saving = true
                        scope.launch {
                            try {
                                val res = ZwrtApiClient.savePon(vm.activeProfile, cfg, vm.safeApplyEnabled)
                                vm.handleMutationResponse(res, "光纤接入配置")
                            } catch (e: Exception) {
                                vm.showToast("保存失败: ${e.message}")
                            } finally {
                                saving = false
                            }
                        }
                    }
                )
                if (loading) {
                    Box(modifier = Modifier.fillMaxSize(), contentAlignment = Alignment.Center) {
                        CircularProgressIndicator(color = p.brand)
                    }
                } else {
                    Column(
                        modifier = Modifier.fillMaxSize().verticalScroll(rememberScrollState()).padding(18.dp),
                        verticalArrangement = Arrangement.spacedBy(16.dp)
                    ) {
                        if (locked) WifiOnlyLockBanner("光纤接入")

                        GroupedSurface {
                            InfoKvRow("认证状态", normPonAuthLabel(cfg.optical))
                            Divider(color = p.border, thickness = 0.8.dp)
                            InfoKvRow("接收光功率", String.format(Locale.US, "%.2f dBm", cfg.optical.rxDbm), mono = true)
                            Divider(color = p.border, thickness = 0.8.dp)
                            InfoKvRow("发射光功率", String.format(Locale.US, "%.2f dBm", cfg.optical.txDbm), mono = true)
                            Divider(color = p.border, thickness = 0.8.dp)
                            InfoKvRow("模块温度", String.format(Locale.US, "%.1f °C", cfg.optical.tempC), mono = true)
                        }

                        GroupedSurface {
                            SettingNavRow("光接入制式", PON_MODE_OPTS.firstOrNull { it.first == cfg.mode }?.second ?: normPonModeName(cfg.mode)) { push("pick_mode") }
                        }

                        GroupedSurface {
                            Column(modifier = Modifier.padding(18.dp), verticalArrangement = Arrangement.spacedBy(14.dp)) {
                                ZwrtTextField(label = "逻辑标识 (LOID)", value = cfg.loid, onValueChange = { if (!locked) cfg = cfg.copy(loid = it) })
                                ZwrtTextField(label = "认证密码 (选填)", value = cfg.loidPass, onValueChange = { if (!locked) cfg = cfg.copy(loidPass = it) })
                            }
                        }

                        GroupedSurface {
                            SettingNavRow("IPTV 专网桥接", if (cfg.iptvEnable) "${cfg.iptvPort} · VLAN ${cfg.iptvVlan}" else "未开启") { push("pon_iptv") }
                            Divider(color = p.border, thickness = 0.8.dp)
                            val snTail = if (cfg.sn.length > 6) "SN ${cfg.sn.takeLast(6)}" else "序列号与协议"
                            SettingNavRow("高级光路参数", snTail) { push("pon_adv") }
                        }
                    }
                }
            }
        }
    }
}

// ======================= 3. 无线网络 (Main Wi-Fi) & 4. 访客网络 (Guest Wi-Fi) =======================

@Composable
fun WifiSubScreen(vm: ZwrtViewModel, initialGuest: Boolean = false) {
    if (initialGuest) {
        GuestWifiSubScreen(vm)
        return
    }
    val p = LocalZwrtPalette.current
    val ctx = LocalContext.current
    val scope = rememberCoroutineScope()
    val locked = !vm.canEditWanAndPon

    var cfg by remember { mutableStateOf(WifiFormConfig()) }
    var loading by remember { mutableStateOf(true) }
    var saving by remember { mutableStateOf(false) }

    var page by remember { mutableStateOf("root") }
    val stack = remember { mutableStateListOf<String>() }
    fun push(n: String) { if (page != n) { stack.add(page); page = n } }
    fun pop() { if (stack.isNotEmpty()) page = stack.removeAt(stack.lastIndex) else vm.closeSub() }
    BackHandler(enabled = page != "root") { pop() }

    LaunchedEffect(Unit) {
        loading = true
        runCatching { ZwrtApiClient.fetchWifi(vm.activeProfile) }.onSuccess { cfg = it }
        loading = false
    }

    Column(modifier = Modifier.fillMaxSize().background(p.bg)) {
        when (page) {
            "pick_enc" -> {
                UnifiedNavBar(title = "安全加密", onBack = { pop() })
                Column(modifier = Modifier.fillMaxSize().verticalScroll(rememberScrollState()).padding(18.dp)) {
                    GroupedSurface {
                        WIFI_ENC_OPTS.forEachIndexed { idx, (k, t) ->
                            if (idx > 0) Divider(color = p.border, thickness = 0.8.dp)
                            RadioOptionRow(title = t, selected = cfg.enc5g == k, onClick = { if (!locked) cfg = cfg.copy(enc5g = k); pop() })
                        }
                    }
                }
            }

            "wifi_radio" -> {
                UnifiedNavBar(title = "射频与信道", onBack = { pop() })
                Column(
                    modifier = Modifier.fillMaxSize().verticalScroll(rememberScrollState()).padding(18.dp),
                    verticalArrangement = Arrangement.spacedBy(14.dp)
                ) {
                    GroupedSurface {
                        SettingNavRow("发射功率", WIFI_PWR_OPTS.firstOrNull { it.first == cfg.pwrMode }?.second ?: "穿墙增强") { push("pick_pwr") }
                        Divider(color = p.border, thickness = 0.8.dp)
                        SettingNavRow("5G 频宽", WIFI_BW5G_OPTS.firstOrNull { it.first == cfg.bw5g }?.second ?: cfg.bw5g) { push("pick_bw5g") }
                        Divider(color = p.border, thickness = 0.8.dp)
                        SettingNavRow("5G 信道", if (cfg.ch5g == "auto") "自动优选" else "信道 ${cfg.ch5g}") { push("pick_ch5g") }
                        Divider(color = p.border, thickness = 0.8.dp)
                        SettingNavRow("2.4G 信道", if (cfg.ch2g == "auto") "自动优选" else "信道 ${cfg.ch2g}") { push("pick_ch2g") }
                    }
                    GroupedSurface {
                        SettingSwitchRow(
                            title = "802.11k/v/r 漫游辅助",
                            subtitle = "多节点组网时提升终端跨房间切换速度",
                            checked = cfg.kvrRoam,
                            enabled = !locked,
                            onCheckedChange = { cfg = cfg.copy(kvrRoam = it) }
                        )
                    }
                }
            }

            "pick_pwr" -> {
                UnifiedNavBar(title = "发射功率", onBack = { pop() })
                Column(modifier = Modifier.fillMaxSize().verticalScroll(rememberScrollState()).padding(18.dp)) {
                    GroupedSurface {
                        WIFI_PWR_OPTS.forEachIndexed { idx, (k, t) ->
                            if (idx > 0) Divider(color = p.border, thickness = 0.8.dp)
                            RadioOptionRow(title = t, selected = cfg.pwrMode == k, onClick = { if (!locked) cfg = cfg.copy(pwrMode = k); pop() })
                        }
                    }
                }
            }

            "pick_bw5g" -> {
                UnifiedNavBar(title = "5G 频宽", onBack = { pop() })
                Column(modifier = Modifier.fillMaxSize().verticalScroll(rememberScrollState()).padding(18.dp)) {
                    GroupedSurface {
                        WIFI_BW5G_OPTS.forEachIndexed { idx, (k, t) ->
                            if (idx > 0) Divider(color = p.border, thickness = 0.8.dp)
                            RadioOptionRow(title = t, selected = cfg.bw5g == k, onClick = { if (!locked) cfg = cfg.copy(bw5g = k); pop() })
                        }
                    }
                }
            }

            "pick_ch5g" -> {
                val chs = listOf("auto" to "自动优选", "36" to "信道 36 (5180 MHz)", "44" to "信道 44 (5220 MHz)", "52" to "信道 52 (5260 MHz)", "149" to "信道 149 (5745 MHz)", "157" to "信道 157 (5785 MHz)")
                UnifiedNavBar(title = "5G 信道", onBack = { pop() })
                Column(modifier = Modifier.fillMaxSize().verticalScroll(rememberScrollState()).padding(18.dp)) {
                    GroupedSurface {
                        chs.forEachIndexed { idx, (k, t) ->
                            if (idx > 0) Divider(color = p.border, thickness = 0.8.dp)
                            RadioOptionRow(title = t, selected = cfg.ch5g == k, onClick = { if (!locked) cfg = cfg.copy(ch5g = k); pop() })
                        }
                    }
                }
            }

            "pick_ch2g" -> {
                val chs = listOf("auto" to "自动优选", "1" to "信道 1 (2412 MHz)", "6" to "信道 6 (2437 MHz)", "11" to "信道 11 (2462 MHz)")
                UnifiedNavBar(title = "2.4G 信道", onBack = { pop() })
                Column(modifier = Modifier.fillMaxSize().verticalScroll(rememberScrollState()).padding(18.dp)) {
                    GroupedSurface {
                        chs.forEachIndexed { idx, (k, t) ->
                            if (idx > 0) Divider(color = p.border, thickness = 0.8.dp)
                            RadioOptionRow(title = t, selected = cfg.ch2g == k, onClick = { if (!locked) cfg = cfg.copy(ch2g = k); pop() })
                        }
                    }
                }
            }

            "wifi_qr" -> {
                val qrBmp = remember(cfg.ssid5g, cfg.pass5g) { QrCodeHelper.generateQrBitmap(QrCodeHelper.buildWifiPayload(cfg.ssid5g, cfg.pass5g), 520) }
                UnifiedNavBar(
                    title = "连网二维码",
                    onBack = { pop() },
                    rightText = "分享",
                    onRightClick = { QrCodeHelper.shareWifiQrCard(ctx, "无线网络二维码", cfg.ssid5g, cfg.pass5g) }
                )
                Column(modifier = Modifier.fillMaxSize().padding(18.dp), horizontalAlignment = Alignment.CenterHorizontally) {
                    GroupedSurface {
                        Column(
                            modifier = Modifier.fillMaxWidth().padding(24.dp),
                            horizontalAlignment = Alignment.CenterHorizontally,
                            verticalArrangement = Arrangement.spacedBy(14.dp)
                        ) {
                            Text(cfg.ssid5g.ifBlank { "主无线网络" }, color = p.text, fontSize = 17.sp, fontWeight = FontWeight.SemiBold)
                            Surface(shape = RoundedCornerShape(16.dp), color = Color.White, border = BorderStroke(1.dp, p.border)) {
                                Image(bitmap = qrBmp.asImageBitmap(), contentDescription = "Wi-Fi 二维码", modifier = Modifier.size(210.dp).padding(12.dp))
                            }
                            Text("手机系统相机扫描即可直接连接无线网络", color = p.sub, fontSize = 12.5.sp)
                        }
                    }
                }
            }

            else -> {
                UnifiedNavBar(
                    title = "无线网络",
                    onBack = { vm.closeSub() },
                    rightText = if (locked) null else if (saving) "保存中" else "保存",
                    rightEnabled = !saving && !loading && !locked,
                    onRightClick = {
                        saving = true
                        scope.launch {
                            try {
                                val res = ZwrtApiClient.saveWifi(vm.activeProfile, cfg, vm.safeApplyEnabled)
                                vm.handleMutationResponse(res, "无线网络配置")
                            } catch (e: Exception) {
                                vm.showToast("保存失败: ${e.message}")
                            } finally {
                                saving = false
                            }
                        }
                    }
                )
                if (loading) {
                    Box(modifier = Modifier.fillMaxSize(), contentAlignment = Alignment.Center) {
                        CircularProgressIndicator(color = p.brand)
                    }
                } else {
                    Column(
                        modifier = Modifier.fillMaxSize().verticalScroll(rememberScrollState()).padding(18.dp),
                        verticalArrangement = Arrangement.spacedBy(16.dp)
                    ) {
                        if (locked) WifiOnlyLockBanner("无线网络")

                        GroupedSurface {
                            SettingSwitchRow(
                                title = "双频合一",
                                subtitle = "合并 2.4G 与 5G 无线名称，由终端自动切换优选频段",
                                checked = cfg.dualBandMerge,
                                enabled = !locked,
                                onCheckedChange = { cfg = cfg.copy(dualBandMerge = it) }
                            )
                        }

                        GroupedSurface {
                            Column(modifier = Modifier.padding(18.dp), verticalArrangement = Arrangement.spacedBy(14.dp)) {
                                Text(if (cfg.dualBandMerge) "主无线网络" else "5G 无线网络", color = p.text, fontSize = 14.sp, fontWeight = FontWeight.SemiBold)
                                ZwrtTextField(label = "无线名称", value = cfg.ssid5g, onValueChange = { if (!locked) cfg = cfg.copy(ssid5g = it) })
                                ZwrtTextField(label = "无线密码", value = cfg.pass5g, onValueChange = { if (!locked) cfg = cfg.copy(pass5g = it) }, isPassword = true)
                            }
                        }

                        if (!cfg.dualBandMerge) {
                            GroupedSurface {
                                Column(modifier = Modifier.padding(18.dp), verticalArrangement = Arrangement.spacedBy(14.dp)) {
                                    Text("2.4G 无线网络", color = p.text, fontSize = 14.sp, fontWeight = FontWeight.SemiBold)
                                    ZwrtTextField(label = "无线名称", value = cfg.ssid2g, onValueChange = { if (!locked) cfg = cfg.copy(ssid2g = it) })
                                    ZwrtTextField(label = "无线密码", value = cfg.pass2g, onValueChange = { if (!locked) cfg = cfg.copy(pass2g = it) }, isPassword = true)
                                }
                            }
                        }

                        GroupedSurface {
                            SettingNavRow("安全加密", WIFI_ENC_OPTS.firstOrNull { it.first == cfg.enc5g }?.second ?: "WPA2 个人版") { push("pick_enc") }
                            Divider(color = p.border, thickness = 0.8.dp)
                            val pwrTxt = WIFI_PWR_OPTS.firstOrNull { it.first == cfg.pwrMode }?.second ?: "穿墙增强"
                            val bwTxt = WIFI_BW5G_OPTS.firstOrNull { it.first == cfg.bw5g }?.second ?: cfg.bw5g
                            SettingNavRow("射频与信道", "$pwrTxt · $bwTxt") { push("wifi_radio") }
                            Divider(color = p.border, thickness = 0.8.dp)
                            SettingNavRow("连网二维码", "查看") { push("wifi_qr") }
                        }
                    }
                }
            }
        }
    }
}

@Composable
fun GuestWifiSubScreen(vm: ZwrtViewModel) {
    val p = LocalZwrtPalette.current
    val ctx = LocalContext.current
    val scope = rememberCoroutineScope()
    val locked = !vm.canEditWanAndPon

    var cfg by remember { mutableStateOf(WifiFormConfig()) }
    var loading by remember { mutableStateOf(true) }
    var saving by remember { mutableStateOf(false) }

    var page by remember { mutableStateOf("root") }
    fun pop() { if (page != "root") page = "root" else vm.closeSub() }
    BackHandler(enabled = page != "root") { pop() }

    LaunchedEffect(Unit) {
        loading = true
        runCatching { ZwrtApiClient.fetchWifi(vm.activeProfile) }.onSuccess { cfg = it }
        loading = false
    }

    Column(modifier = Modifier.fillMaxSize().background(p.bg)) {
        when (page) {
            "pick_band" -> {
                UnifiedNavBar(title = "开放频段", onBack = { pop() })
                Column(modifier = Modifier.fillMaxSize().verticalScroll(rememberScrollState()).padding(18.dp)) {
                    GroupedSurface {
                        GUEST_BAND_OPTS.forEachIndexed { idx, (k, t) ->
                            if (idx > 0) Divider(color = p.border, thickness = 0.8.dp)
                            RadioOptionRow(title = t, selected = cfg.guestBand == k, onClick = { if (!locked) cfg = cfg.copy(guestBand = k); pop() })
                        }
                    }
                }
            }

            "guest_qr" -> {
                val qrBmp = remember(cfg.guestSsid, cfg.guestPass) { QrCodeHelper.generateQrBitmap(QrCodeHelper.buildWifiPayload(cfg.guestSsid, cfg.guestPass), 520) }
                UnifiedNavBar(
                    title = "访客连网二维码",
                    onBack = { pop() },
                    rightText = "分享",
                    onRightClick = { QrCodeHelper.shareWifiQrCard(ctx, "访客网络二维码", cfg.guestSsid, cfg.guestPass) }
                )
                Column(modifier = Modifier.fillMaxSize().padding(18.dp), horizontalAlignment = Alignment.CenterHorizontally) {
                    GroupedSurface {
                        Column(
                            modifier = Modifier.fillMaxWidth().padding(24.dp),
                            horizontalAlignment = Alignment.CenterHorizontally,
                            verticalArrangement = Arrangement.spacedBy(14.dp)
                        ) {
                            Text(cfg.guestSsid.ifBlank { "访客网络" }, color = p.text, fontSize = 17.sp, fontWeight = FontWeight.SemiBold)
                            Surface(shape = RoundedCornerShape(16.dp), color = Color.White, border = BorderStroke(1.dp, p.border)) {
                                Image(bitmap = qrBmp.asImageBitmap(), contentDescription = "访客二维码", modifier = Modifier.size(210.dp).padding(12.dp))
                            }
                            Text("来访亲友使用手机相机扫码即可直接连接", color = p.sub, fontSize = 12.5.sp)
                        }
                    }
                }
            }

            else -> {
                UnifiedNavBar(
                    title = "访客网络",
                    onBack = { vm.closeSub() },
                    rightText = if (locked) null else if (saving) "保存中" else "保存",
                    rightEnabled = !saving && !loading && !locked,
                    onRightClick = {
                        saving = true
                        scope.launch {
                            try {
                                val res = ZwrtApiClient.saveWifi(vm.activeProfile, cfg, vm.safeApplyEnabled)
                                vm.handleMutationResponse(res, "访客网络配置")
                            } catch (e: Exception) {
                                vm.showToast("保存失败: ${e.message}")
                            } finally {
                                saving = false
                            }
                        }
                    }
                )
                if (loading) {
                    Box(modifier = Modifier.fillMaxSize(), contentAlignment = Alignment.Center) {
                        CircularProgressIndicator(color = p.brand)
                    }
                } else {
                    Column(
                        modifier = Modifier.fillMaxSize().verticalScroll(rememberScrollState()).padding(18.dp),
                        verticalArrangement = Arrangement.spacedBy(16.dp)
                    ) {
                        if (locked) WifiOnlyLockBanner("访客网络")

                        GroupedSurface {
                            SettingSwitchRow(
                                title = "启用访客网络",
                                checked = cfg.guestOn,
                                enabled = !locked,
                                onCheckedChange = { cfg = cfg.copy(guestOn = it) }
                            )
                        }

                        GroupedSurface {
                            SettingNavRow(
                                title = "开放频段",
                                valueText = GUEST_BAND_OPTS.firstOrNull { it.first == cfg.guestBand }?.second ?: "2.4G 与 5G 双频",
                                onClick = { page = "pick_band" }
                            )
                        }

                        GroupedSurface {
                            Column(modifier = Modifier.padding(18.dp), verticalArrangement = Arrangement.spacedBy(14.dp)) {
                                ZwrtTextField(label = "访客无线名称", value = cfg.guestSsid, onValueChange = { if (!locked) cfg = cfg.copy(guestSsid = it) })
                                ZwrtTextField(label = "访客无线密码 (留空免密)", value = cfg.guestPass, onValueChange = { if (!locked) cfg = cfg.copy(guestPass = it) }, isPassword = true)
                            }
                        }

                        GroupedSurface {
                            SettingSwitchRow(
                                title = "内网访问隔离",
                                subtitle = "禁止访客终端访问主局域网内的存储与电脑设备",
                                checked = cfg.guestIsolate,
                                enabled = !locked,
                                onCheckedChange = { cfg = cfg.copy(guestIsolate = it) }
                            )
                            Divider(color = p.border, thickness = 0.8.dp)
                            SettingNavRow("访客连网二维码", "查看") { page = "guest_qr" }
                        }
                    }
                }
            }
        }
    }
}

// ======================= 5. 局域网设置 (LAN) — 零内联表单分层架构 =======================

@Composable
fun LanSubScreen(vm: ZwrtViewModel) {
    val p = LocalZwrtPalette.current
    val scope = rememberCoroutineScope()
    val locked = !vm.canEditWanAndPon

    var cfg by remember { mutableStateOf(LanFormConfig()) }
    var loading by remember { mutableStateOf(true) }
    var saving by remember { mutableStateOf(false) }

    var page by remember { mutableStateOf("root") }
    val stack = remember { mutableStateListOf<String>() }
    fun push(n: String) { if (page != n) { stack.add(page); page = n } }
    fun pop() { if (stack.isNotEmpty()) page = stack.removeAt(stack.lastIndex) else vm.closeSub() }
    BackHandler(enabled = page != "root") { pop() }

    var leaseEditIdx by remember { mutableStateOf(-1) }
    var leaseName by remember { mutableStateOf("") }
    var leaseMac by remember { mutableStateOf("") }
    var leaseIp by remember { mutableStateOf("") }

    LaunchedEffect(Unit) {
        loading = true
        runCatching { ZwrtApiClient.fetchLan(vm.activeProfile) }.onSuccess { cfg = it }
        loading = false
    }

    Column(modifier = Modifier.fillMaxSize().background(p.bg)) {
        when (page) {
            "pick_mask" -> {
                UnifiedNavBar(title = "子网掩码", onBack = { pop() })
                Column(modifier = Modifier.fillMaxSize().verticalScroll(rememberScrollState()).padding(18.dp)) {
                    GroupedSurface {
                        listOf("255.255.255.0", "255.255.252.0", "255.255.0.0").forEachIndexed { idx, m ->
                            if (idx > 0) Divider(color = p.border, thickness = 0.8.dp)
                            RadioOptionRow(title = m, selected = cfg.mask == m, onClick = { if (!locked) cfg = cfg.copy(mask = m); pop() })
                        }
                    }
                }
            }

            "lan_dhcp" -> {
                UnifiedNavBar(title = "地址池与租期", onBack = { pop() })
                Column(
                    modifier = Modifier.fillMaxSize().verticalScroll(rememberScrollState()).padding(18.dp),
                    verticalArrangement = Arrangement.spacedBy(14.dp)
                ) {
                    GroupedSurface {
                        Column(modifier = Modifier.padding(18.dp), verticalArrangement = Arrangement.spacedBy(14.dp)) {
                            ZwrtTextField(label = "起始地址主机号", value = cfg.startOffset.toString(), onValueChange = { if (!locked) cfg = cfg.copy(startOffset = it.toIntOrNull() ?: cfg.startOffset) })
                            ZwrtTextField(label = "最大可分配地址数", value = cfg.limitCount.toString(), onValueChange = { if (!locked) cfg = cfg.copy(limitCount = it.toIntOrNull() ?: cfg.limitCount) })
                        }
                    }
                    GroupedSurface {
                        SettingNavRow("地址租期时长", LEASE_TIME_OPTS.firstOrNull { it.first == cfg.leaseTime }?.second ?: cfg.leaseTime) { push("pick_lease") }
                    }
                    GroupedSurface {
                        Column(modifier = Modifier.padding(18.dp), verticalArrangement = Arrangement.spacedBy(14.dp)) {
                            ZwrtTextField(label = "自定义下发网关 (选填)", value = cfg.customGw, onValueChange = { if (!locked) cfg = cfg.copy(customGw = it) })
                            ZwrtTextField(label = "自定义下发 DNS (选填)", value = cfg.customDns, onValueChange = { if (!locked) cfg = cfg.copy(customDns = it) })
                        }
                    }
                }
            }

            "pick_lease" -> {
                UnifiedNavBar(title = "地址租期时长", onBack = { pop() })
                Column(modifier = Modifier.fillMaxSize().verticalScroll(rememberScrollState()).padding(18.dp)) {
                    GroupedSurface {
                        LEASE_TIME_OPTS.forEachIndexed { idx, (k, t) ->
                            if (idx > 0) Divider(color = p.border, thickness = 0.8.dp)
                            RadioOptionRow(title = t, selected = cfg.leaseTime == k, onClick = { if (!locked) cfg = cfg.copy(leaseTime = k); pop() })
                        }
                    }
                }
            }

            "lan_leases" -> {
                UnifiedNavBar(
                    title = "静态地址绑定",
                    onBack = { pop() },
                    rightText = if (locked) null else "新增",
                    onRightClick = {
                        leaseEditIdx = -1; leaseName = ""; leaseMac = ""; leaseIp = ""
                        push("lease_form")
                    }
                )
                Column(modifier = Modifier.fillMaxSize().verticalScroll(rememberScrollState()).padding(18.dp)) {
                    GroupedSurface {
                        if (cfg.staticLeases.isEmpty()) {
                            Text("暂无静态地址绑定记录", color = p.sub, fontSize = 13.sp, textAlign = TextAlign.Center, modifier = Modifier.fillMaxWidth().padding(32.dp))
                        } else {
                            cfg.staticLeases.forEachIndexed { idx, item ->
                                if (idx > 0) Divider(color = p.border, thickness = 0.8.dp)
                                SettingNavRow(
                                    title = item.name.ifBlank { "未命名设备" },
                                    valueText = item.ip,
                                    subtitle = item.mac,
                                    onClick = {
                                        if (!locked) {
                                            leaseEditIdx = idx; leaseName = item.name; leaseMac = item.mac; leaseIp = item.ip
                                            push("lease_form")
                                        }
                                    }
                                )
                            }
                        }
                    }
                }
            }

            "lease_form" -> {
                val isEdit = leaseEditIdx >= 0
                UnifiedNavBar(
                    title = if (isEdit) "编辑静态绑定" else "新增静态绑定",
                    onBack = { pop() },
                    rightText = "完成",
                    onRightClick = {
                        if (leaseMac.isBlank() || leaseIp.isBlank()) {
                            vm.showToast("请填写完整的 MAC 地址与 IPv4 地址")
                        } else {
                            val item = StaticLeaseItem(leaseName.trim().ifBlank { "静态绑定设备" }, leaseMac.trim().uppercase(Locale.US), leaseIp.trim())
                            val next = cfg.staticLeases.toMutableList()
                            if (isEdit && leaseEditIdx < next.size) next[leaseEditIdx] = item else next.add(item)
                            cfg = cfg.copy(staticLeases = next)
                            pop()
                            vm.showToast("已暂存，返回后点右上角「保存」下发生效")
                        }
                    }
                )
                Column(
                    modifier = Modifier.fillMaxSize().verticalScroll(rememberScrollState()).padding(18.dp),
                    verticalArrangement = Arrangement.spacedBy(14.dp)
                ) {
                    GroupedSurface {
                        SettingNavRow("从在线终端填入", "选择设备") { push("pick_client") }
                    }
                    GroupedSurface {
                        Column(modifier = Modifier.padding(18.dp), verticalArrangement = Arrangement.spacedBy(14.dp)) {
                            ZwrtTextField(label = "设备备注名称", value = leaseName, onValueChange = { leaseName = it })
                            ZwrtTextField(label = "MAC 物理地址", value = leaseMac, onValueChange = { leaseMac = it.uppercase(Locale.US) })
                            ZwrtTextField(label = "固定 IPv4 地址", value = leaseIp, onValueChange = { leaseIp = it })
                        }
                    }
                    if (isEdit) {
                        Button(
                            onClick = {
                                val next = cfg.staticLeases.toMutableList()
                                if (leaseEditIdx in next.indices) next.removeAt(leaseEditIdx)
                                cfg = cfg.copy(staticLeases = next)
                                pop()
                            },
                            shape = RoundedCornerShape(16.dp),
                            colors = ButtonDefaults.buttonColors(containerColor = p.errBg),
                            modifier = Modifier.fillMaxWidth().height(48.dp)
                        ) { Text("删除该绑定记录", color = p.err, fontSize = 14.5.sp, fontWeight = FontWeight.Medium) }
                    }
                }
            }

            "pick_client" -> {
                UnifiedNavBar(title = "选择内网终端", onBack = { pop() })
                Column(modifier = Modifier.fillMaxSize().verticalScroll(rememberScrollState()).padding(18.dp)) {
                    GroupedSurface {
                        vm.clients.forEachIndexed { idx, cl ->
                            if (idx > 0) Divider(color = p.border, thickness = 0.8.dp)
                            SettingNavRow(
                                title = cl.name,
                                valueText = cl.ip,
                                subtitle = cl.mac,
                                onClick = {
                                    leaseName = cl.name; leaseMac = cl.mac.uppercase(Locale.US); leaseIp = cl.ip
                                    pop()
                                }
                            )
                        }
                    }
                }
            }

            else -> {
                UnifiedNavBar(
                    title = "局域网设置",
                    onBack = { vm.closeSub() },
                    rightText = if (locked) null else if (saving) "保存中" else "保存",
                    rightEnabled = !saving && !loading && !locked,
                    onRightClick = {
                        saving = true
                        scope.launch {
                            try {
                                val res = ZwrtApiClient.saveLan(vm.activeProfile, cfg, vm.safeApplyEnabled)
                                vm.handleMutationResponse(res, "局域网设置")
                            } catch (e: Exception) {
                                vm.showToast("保存失败: ${e.message}")
                            } finally {
                                saving = false
                            }
                        }
                    }
                )
                if (loading) {
                    Box(modifier = Modifier.fillMaxSize(), contentAlignment = Alignment.Center) {
                        CircularProgressIndicator(color = p.brand)
                    }
                } else {
                    Column(
                        modifier = Modifier.fillMaxSize().verticalScroll(rememberScrollState()).padding(18.dp),
                        verticalArrangement = Arrangement.spacedBy(16.dp)
                    ) {
                        if (locked) WifiOnlyLockBanner("局域网设置")

                        GroupedSurface {
                            Column(modifier = Modifier.padding(18.dp)) {
                                ZwrtTextField(label = "网关 IPv4 地址", value = cfg.ip, onValueChange = { if (!locked) cfg = cfg.copy(ip = it) })
                            }
                        }
                        GroupedSurface {
                            SettingNavRow("子网掩码", cfg.mask) { push("pick_mask") }
                        }
                        GroupedSurface {
                            SettingSwitchRow(
                                title = "启用 DHCP 服务",
                                checked = cfg.dhcpEnable,
                                enabled = !locked,
                                onCheckedChange = { cfg = cfg.copy(dhcpEnable = it) }
                            )
                            if (cfg.dhcpEnable) {
                                Divider(color = p.border, thickness = 0.8.dp)
                                val lt = LEASE_TIME_OPTS.firstOrNull { it.first == cfg.leaseTime }?.second ?: cfg.leaseTime
                                SettingNavRow("地址池与租期", "${cfg.startOffset} 起 (${cfg.limitCount} 个) · $lt") { push("lan_dhcp") }
                            }
                        }
                        GroupedSurface {
                            SettingNavRow("静态地址绑定", "${cfg.staticLeases.size} 台设备") { push("lan_leases") }
                        }
                    }
                }
            }
        }
    }
}

// ======================= 6. 端口转发 (独立一级专页) =======================

@Composable
fun PortForwardsSubScreen(vm: ZwrtViewModel) {
    val p = LocalZwrtPalette.current
    val scope = rememberCoroutineScope()

    var cfg by remember { mutableStateOf(FirewallFormConfig()) }
    var loading by remember { mutableStateOf(true) }
    var saving by remember { mutableStateOf(false) }

    var page by remember { mutableStateOf("root") }
    val stack = remember { mutableStateListOf<String>() }
    fun push(n: String) { if (page != n) { stack.add(page); page = n } }
    fun pop() { if (stack.isNotEmpty()) page = stack.removeAt(stack.lastIndex) else vm.closeSub() }
    BackHandler(enabled = page != "root") { pop() }

    var editIdx by remember { mutableStateOf(-1) }
    var fName by remember { mutableStateOf("") }
    var fProto by remember { mutableStateOf("tcp udp") }
    var fSrcDport by remember { mutableStateOf("") }
    var fDestIp by remember { mutableStateOf("") }
    var fDestPort by remember { mutableStateOf("") }
    var fRefl by remember { mutableStateOf(true) }

    LaunchedEffect(Unit) {
        loading = true
        runCatching { ZwrtApiClient.fetchFirewall(vm.activeProfile) }.onSuccess { cfg = it }
        loading = false
    }

    fun persistFw(nextCfg: FirewallFormConfig, okMsg: String, popAfter: Boolean = false) {
        if (saving) return
        saving = true
        scope.launch {
            try {
                val res = ZwrtApiClient.saveFirewall(vm.activeProfile, nextCfg, false)
                if (res.ok) {
                    cfg = nextCfg
                    if (popAfter) pop()
                    vm.showToast(okMsg)
                    vm.refreshAllImmediate()
                } else {
                    vm.showToast("保存失败: ${res.error}")
                }
            } catch (e: Exception) {
                vm.showToast("保存失败: ${e.message}")
            } finally {
                saving = false
            }
        }
    }

    Column(modifier = Modifier.fillMaxSize().background(p.bg)) {
        when (page) {
            "fwd_form" -> {
                val isEdit = editIdx >= 0
                UnifiedNavBar(
                    title = if (isEdit) "编辑转发规则" else "新增转发规则",
                    onBack = { pop() },
                    rightText = if (saving) "保存中" else "保存",
                    rightEnabled = !saving,
                    onRightClick = {
                        if (fSrcDport.isBlank() || fDestIp.isBlank()) {
                            vm.showToast("请填写外部端口与内网目标地址")
                        } else {
                            val rule = PortForwardRule(
                                name = fName.trim().ifBlank { "端口映射 ${fSrcDport.trim()}" },
                                proto = fProto,
                                srcDport = fSrcDport.trim(),
                                destIp = fDestIp.trim(),
                                destPort = fDestPort.trim().ifBlank { fSrcDport.trim() },
                                reflection = fRefl,
                                enabled = if (isEdit && editIdx in cfg.forwards.indices) cfg.forwards[editIdx].enabled else true
                            )
                            val nextList = cfg.forwards.toMutableList()
                            if (isEdit && editIdx in nextList.indices) nextList[editIdx] = rule else nextList.add(0, rule)
                            persistFw(cfg.copy(forwards = nextList), "端口转发规则已保存", popAfter = true)
                        }
                    }
                )
                Column(
                    modifier = Modifier.fillMaxSize().verticalScroll(rememberScrollState()).padding(18.dp),
                    verticalArrangement = Arrangement.spacedBy(14.dp)
                ) {
                    GroupedSurface {
                        Column(modifier = Modifier.padding(18.dp)) {
                            ZwrtTextField(label = "规则名称", value = fName, onValueChange = { fName = it })
                        }
                    }
                    GroupedSurface {
                        SettingNavRow("转发协议", FWD_PROTO_OPTS.firstOrNull { it.first == fProto }?.second ?: "TCP + UDP") { push("pick_proto") }
                        Divider(color = p.border, thickness = 0.8.dp)
                        SettingNavRow("选择目标终端", fDestIp.ifBlank { "从在线列表选择" }) { push("pick_client") }
                    }
                    GroupedSurface {
                        Column(modifier = Modifier.padding(18.dp), verticalArrangement = Arrangement.spacedBy(14.dp)) {
                            ZwrtTextField(label = "外部访问端口", value = fSrcDport, onValueChange = { fSrcDport = it })
                            ZwrtTextField(label = "内网目标地址", value = fDestIp, onValueChange = { fDestIp = it })
                            ZwrtTextField(label = "内网目标端口", value = fDestPort, onValueChange = { fDestPort = it })
                        }
                    }
                    GroupedSurface {
                        SettingSwitchRow(
                            title = "NAT 环回",
                            subtitle = "允许局域网设备直接使用公网地址访问该映射服务",
                            checked = fRefl,
                            onCheckedChange = { fRefl = it }
                        )
                    }
                    if (isEdit) {
                        Button(
                            onClick = {
                                val nextList = cfg.forwards.toMutableList()
                                if (editIdx in nextList.indices) nextList.removeAt(editIdx)
                                persistFw(cfg.copy(forwards = nextList), "已删除转发规则", popAfter = true)
                            },
                            enabled = !saving,
                            shape = RoundedCornerShape(16.dp),
                            colors = ButtonDefaults.buttonColors(containerColor = p.errBg),
                            modifier = Modifier.fillMaxWidth().height(48.dp)
                        ) { Text("删除该转发规则", color = p.err, fontSize = 14.5.sp, fontWeight = FontWeight.Medium) }
                    }
                }
            }

            "pick_proto" -> {
                UnifiedNavBar(title = "转发协议", onBack = { pop() })
                Column(modifier = Modifier.fillMaxSize().verticalScroll(rememberScrollState()).padding(18.dp)) {
                    GroupedSurface {
                        FWD_PROTO_OPTS.forEachIndexed { idx, (k, t) ->
                            if (idx > 0) Divider(color = p.border, thickness = 0.8.dp)
                            RadioOptionRow(title = t, selected = fProto == k, onClick = { fProto = k; pop() })
                        }
                    }
                }
            }

            "pick_client" -> {
                UnifiedNavBar(title = "选择目标终端", onBack = { pop() })
                Column(modifier = Modifier.fillMaxSize().verticalScroll(rememberScrollState()).padding(18.dp)) {
                    GroupedSurface {
                        vm.clients.forEachIndexed { idx, cl ->
                            if (idx > 0) Divider(color = p.border, thickness = 0.8.dp)
                            SettingNavRow(
                                title = cl.name,
                                valueText = cl.ip,
                                subtitle = cl.mac,
                                onClick = {
                                    fDestIp = cl.ip
                                    if (fName.isBlank()) fName = cl.name
                                    pop()
                                }
                            )
                        }
                    }
                }
            }

            else -> {
                UnifiedNavBar(
                    title = "端口转发",
                    onBack = { vm.closeSub() },
                    rightText = "新增",
                    onRightClick = {
                        editIdx = -1; fName = ""; fProto = "tcp udp"; fSrcDport = ""; fDestIp = ""; fDestPort = ""; fRefl = true
                        push("fwd_form")
                    }
                )
                if (loading) {
                    Box(modifier = Modifier.fillMaxSize(), contentAlignment = Alignment.Center) {
                        CircularProgressIndicator(color = p.brand)
                    }
                } else {
                    Column(modifier = Modifier.fillMaxSize().verticalScroll(rememberScrollState()).padding(18.dp)) {
                        GroupedSurface {
                            if (cfg.forwards.isEmpty()) {
                                Text("暂无端口转发规则，点击右上角新增", color = p.sub, fontSize = 13.sp, textAlign = TextAlign.Center, modifier = Modifier.fillMaxWidth().padding(32.dp))
                            } else {
                                cfg.forwards.forEachIndexed { idx, f ->
                                    if (idx > 0) Divider(color = p.border, thickness = 0.8.dp)
                                    val pLab = if ("tcp" in f.proto.lowercase(Locale.US) && "udp" in f.proto.lowercase(Locale.US)) "TCP/UDP" else f.proto.uppercase(Locale.US)
                                    Row(
                                        modifier = Modifier
                                            .fillMaxWidth()
                                            .clickable {
                                                editIdx = idx
                                                fName = f.name
                                                val pl = f.proto.lowercase(Locale.US)
                                                fProto = if ("tcp" in pl && "udp" in pl) "tcp udp" else if ("udp" in pl) "udp" else "tcp"
                                                fSrcDport = f.srcDport
                                                fDestIp = f.destIp
                                                fDestPort = f.destPort.ifBlank { f.srcDport }
                                                fRefl = f.reflection
                                                push("fwd_form")
                                            }
                                            .padding(horizontal = 18.dp, vertical = 14.dp),
                                        verticalAlignment = Alignment.CenterVertically,
                                        horizontalArrangement = Arrangement.SpaceBetween
                                    ) {
                                        Column(modifier = Modifier.weight(1f).padding(end = 12.dp), verticalArrangement = Arrangement.spacedBy(3.dp)) {
                                            Text(f.name.ifBlank { "端口映射" }, color = p.text, fontSize = 14.5.sp, fontWeight = FontWeight.Medium, maxLines = 1, overflow = TextOverflow.Ellipsis)
                                            Text("$pLab ${f.srcDport} -> ${f.destIp}:${f.destPort.ifBlank { f.srcDport }}", color = p.sub, fontSize = 12.sp, fontFamily = FontFamily.Monospace)
                                        }
                                        Switch(
                                            checked = f.enabled,
                                            enabled = !saving,
                                            onCheckedChange = { nextEn ->
                                                val nextList = cfg.forwards.toMutableList()
                                                nextList[idx] = f.copy(enabled = nextEn)
                                                persistFw(cfg.copy(forwards = nextList), if (nextEn) "已启用转发规则" else "已停用转发规则")
                                            },
                                            colors = SwitchDefaults.colors(checkedThumbColor = Color.White, checkedTrackColor = p.brand)
                                        )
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

// ======================= 7. 防火墙与 NAT — 零按钮堆砌分层架构 =======================

@Composable
fun FirewallSubScreen(vm: ZwrtViewModel, initialTab: String = "zones") {
    if (initialTab == "forwards") {
        PortForwardsSubScreen(vm)
        return
    }
    val p = LocalZwrtPalette.current
    val scope = rememberCoroutineScope()

    var cfg by remember { mutableStateOf(FirewallFormConfig()) }
    var loading by remember { mutableStateOf(true) }
    var saving by remember { mutableStateOf(false) }

    var page by remember { mutableStateOf(if (initialTab == "upnp") "fw_upnp" else "root") }
    val stack = remember { mutableStateListOf<String>() }
    fun push(n: String) { if (page != n) { stack.add(page); page = n } }
    fun pop() { if (stack.isNotEmpty()) page = stack.removeAt(stack.lastIndex) else vm.closeSub() }
    BackHandler(enabled = page != "root") { pop() }

    var snatName by remember { mutableStateOf("") }
    var snatSrcIp by remember { mutableStateOf("") }
    var snatTarget by remember { mutableStateOf("MASQUERADE") }
    var snatIp by remember { mutableStateOf("") }

    LaunchedEffect(Unit) {
        loading = true
        runCatching { ZwrtApiClient.fetchFirewall(vm.activeProfile) }.onSuccess { cfg = it }
        loading = false
    }

    fun persistFw(nextCfg: FirewallFormConfig, okMsg: String, popAfter: Boolean = false) {
        if (saving) return
        saving = true
        scope.launch {
            try {
                val res = ZwrtApiClient.saveFirewall(vm.activeProfile, nextCfg, false)
                if (res.ok) {
                    cfg = nextCfg
                    if (popAfter) pop()
                    vm.showToast(okMsg)
                    vm.refreshAllImmediate()
                } else {
                    vm.showToast("保存失败: ${res.error}")
                }
            } catch (e: Exception) {
                vm.showToast("保存失败: ${e.message}")
            } finally {
                saving = false
            }
        }
    }

    Column(modifier = Modifier.fillMaxSize().background(p.bg)) {
        when (page) {
            "pick_offload" -> {
                val opts = listOf(
                    Triple("2", "NPU 硬件加速", "由硬件网络处理器直接卸载线速转发流量"),
                    Triple("1", "软件流量卸载", "由内核协议栈快速路径加速已建立连接"),
                    Triple("0", "未开启", "全部数据包经标准防火墙链路逐包处理")
                )
                UnifiedNavBar(title = "流量卸载加速", onBack = { pop() })
                Column(modifier = Modifier.fillMaxSize().verticalScroll(rememberScrollState()).padding(18.dp)) {
                    GroupedSurface {
                        opts.forEachIndexed { idx, (k, t, d) ->
                            if (idx > 0) Divider(color = p.border, thickness = 0.8.dp)
                            RadioOptionRow(title = t, subtitle = d, selected = cfg.offloadingType == k, onClick = { cfg = cfg.copy(offloadingType = k); pop() })
                        }
                    }
                }
            }

            "pick_cca" -> {
                val opts = listOf(
                    Triple("cubic", "CUBIC", "系统默认拥塞控制算法，兼容性与硬件卸载表现稳定"),
                    Triple("bbr", "BBR", "高时延或轻度丢包广域网环境下提升单连接吞吐")
                )
                UnifiedNavBar(title = "TCP 拥塞控制算法", onBack = { pop() })
                Column(modifier = Modifier.fillMaxSize().verticalScroll(rememberScrollState()).padding(18.dp)) {
                    GroupedSurface {
                        opts.forEachIndexed { idx, (k, t, d) ->
                            if (idx > 0) Divider(color = p.border, thickness = 0.8.dp)
                            RadioOptionRow(title = t, subtitle = d, selected = cfg.tcpcca.equals(k, ignoreCase = true), onClick = { cfg = cfg.copy(tcpcca = k); pop() })
                        }
                    }
                }
            }

            "fw_upnp" -> {
                UnifiedNavBar(title = "UPnP 自动端口映射", onBack = { pop() })
                Column(
                    modifier = Modifier.fillMaxSize().verticalScroll(rememberScrollState()).padding(18.dp),
                    verticalArrangement = Arrangement.spacedBy(14.dp)
                ) {
                    GroupedSurface {
                        SettingSwitchRow(
                            title = "启用 UPnP 自动映射服务",
                            subtitle = "允许局域网内受信任应用按需自动申请外网端口映射",
                            checked = cfg.upnpOn,
                            enabled = !saving,
                            onCheckedChange = { next -> persistFw(cfg.copy(upnpOn = next), if (next) "UPnP 已开启" else "UPnP 已关闭") }
                        )
                    }
                    Text("当前活跃动态映射 (${cfg.upnpLeases.size} 条)", color = p.sub, fontSize = 12.5.sp, modifier = Modifier.padding(horizontal = 4.dp))
                    GroupedSurface {
                        if (cfg.upnpLeases.isEmpty()) {
                            Text("当前暂无活跃的 UPnP 动态映射记录", color = p.sub, fontSize = 13.sp, textAlign = TextAlign.Center, modifier = Modifier.fillMaxWidth().padding(28.dp))
                        } else {
                            cfg.upnpLeases.forEachIndexed { idx, u ->
                                if (idx > 0) Divider(color = p.border, thickness = 0.8.dp)
                                Row(
                                    modifier = Modifier.fillMaxWidth().padding(horizontal = 18.dp, vertical = 14.dp),
                                    horizontalArrangement = Arrangement.SpaceBetween,
                                    verticalAlignment = Alignment.CenterVertically
                                ) {
                                    Column(modifier = Modifier.weight(1f).padding(end = 10.dp), verticalArrangement = Arrangement.spacedBy(2.dp)) {
                                        Text(u.desc.ifBlank { "动态映射" }, color = p.text, fontSize = 14.sp, fontWeight = FontWeight.Medium, maxLines = 1, overflow = TextOverflow.Ellipsis)
                                        Text(u.dst, color = p.sub, fontSize = 12.sp, fontFamily = FontFamily.Monospace)
                                    }
                                    StatusPill("${u.proto} ${u.extPort}", p.brand, p.cardAlt)
                                }
                            }
                        }
                    }
                }
            }

            "fw_snat" -> {
                UnifiedNavBar(
                    title = "源地址转换 (SNAT)",
                    onBack = { pop() },
                    rightText = "新增",
                    onRightClick = { snatName = ""; snatSrcIp = ""; snatTarget = "MASQUERADE"; snatIp = ""; push("snat_form") }
                )
                Column(modifier = Modifier.fillMaxSize().verticalScroll(rememberScrollState()).padding(18.dp)) {
                    GroupedSurface {
                        if (cfg.snats.isEmpty()) {
                            Text("暂无自定义源地址转换规则", color = p.sub, fontSize = 13.sp, textAlign = TextAlign.Center, modifier = Modifier.fillMaxWidth().padding(32.dp))
                        } else {
                            cfg.snats.forEachIndexed { idx, s ->
                                if (idx > 0) Divider(color = p.border, thickness = 0.8.dp)
                                Row(
                                    modifier = Modifier.fillMaxWidth().padding(horizontal = 18.dp, vertical = 14.dp),
                                    horizontalArrangement = Arrangement.SpaceBetween,
                                    verticalAlignment = Alignment.CenterVertically
                                ) {
                                    Column(modifier = Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(2.dp)) {
                                        Text(s.name.ifBlank { "SNAT 规则" }, color = p.text, fontSize = 14.5.sp, fontWeight = FontWeight.Medium)
                                        Text("${s.srcIp} -> ${if (s.target == "SNAT") s.snatIp else "动态伪装"}", color = p.sub, fontSize = 12.sp, fontFamily = FontFamily.Monospace)
                                    }
                                    TextButton(onClick = {
                                        val next = cfg.snats.toMutableList().apply { removeAt(idx) }
                                        persistFw(cfg.copy(snats = next), "已删除 SNAT 规则")
                                    }) { Text("删除", color = p.err, fontSize = 13.sp) }
                                }
                            }
                        }
                    }
                }
            }

            "snat_form" -> {
                UnifiedNavBar(
                    title = "新增源地址转换",
                    onBack = { pop() },
                    rightText = if (saving) "保存中" else "保存",
                    rightEnabled = !saving,
                    onRightClick = {
                        if (snatSrcIp.isBlank()) {
                            vm.showToast("请填写源网段或地址")
                        } else {
                            val next = cfg.snats + SnatRuleItem(snatName.trim().ifBlank { "源地址转换" }, snatSrcIp.trim(), snatTarget, snatIp.trim())
                            persistFw(cfg.copy(snats = next), "源地址转换规则已保存", popAfter = true)
                        }
                    }
                )
                Column(
                    modifier = Modifier.fillMaxSize().verticalScroll(rememberScrollState()).padding(18.dp),
                    verticalArrangement = Arrangement.spacedBy(14.dp)
                ) {
                    GroupedSurface {
                        Column(modifier = Modifier.padding(18.dp), verticalArrangement = Arrangement.spacedBy(14.dp)) {
                            ZwrtTextField(label = "规则名称", value = snatName, onValueChange = { snatName = it })
                            ZwrtTextField(label = "源网段或地址 (如 10.0.0.0/24)", value = snatSrcIp, onValueChange = { snatSrcIp = it })
                        }
                    }
                    GroupedSurface {
                        RadioOptionRow("动态出口伪装 (MASQUERADE)", selected = snatTarget != "SNAT", onClick = { snatTarget = "MASQUERADE" })
                        Divider(color = p.border, thickness = 0.8.dp)
                        RadioOptionRow("指定出口公网地址 (SNAT)", selected = snatTarget == "SNAT", onClick = { snatTarget = "SNAT" })
                    }
                    if (snatTarget == "SNAT") {
                        GroupedSurface {
                            Column(modifier = Modifier.padding(18.dp)) {
                                ZwrtTextField(label = "指定出口 IPv4 地址", value = snatIp, onValueChange = { snatIp = it })
                            }
                        }
                    }
                }
            }

            else -> {
                UnifiedNavBar(
                    title = "防火墙与 NAT",
                    onBack = { vm.closeSub() },
                    rightText = if (saving) "保存中" else "保存",
                    rightEnabled = !saving && !loading,
                    onRightClick = { persistFw(cfg, "防火墙与 NAT 配置已保存", popAfter = false) }
                )
                if (loading) {
                    Box(modifier = Modifier.fillMaxSize(), contentAlignment = Alignment.Center) {
                        CircularProgressIndicator(color = p.brand)
                    }
                } else {
                    Column(
                        modifier = Modifier.fillMaxSize().verticalScroll(rememberScrollState()).padding(18.dp),
                        verticalArrangement = Arrangement.spacedBy(16.dp)
                    ) {
                        GroupedSurface {
                            SettingNavRow("流量卸载加速", normOffloadLabel(cfg.offloadingType)) { push("pick_offload") }
                            Divider(color = p.border, thickness = 0.8.dp)
                            SettingSwitchRow(
                                title = "IPv4 FullCone NAT",
                                subtitle = "改善主机游戏联机与 P2P 穿透连通率",
                                checked = cfg.fullcone,
                                onCheckedChange = { cfg = cfg.copy(fullcone = it) }
                            )
                            Divider(color = p.border, thickness = 0.8.dp)
                            SettingSwitchRow("IPv6 FullCone NAT", checked = cfg.fullcone6, onCheckedChange = { cfg = cfg.copy(fullcone6 = it) })
                        }

                        GroupedSurface {
                            SettingSwitchRow("SYN 洪水攻击防护", checked = cfg.synfloodProtect, onCheckedChange = { cfg = cfg.copy(synfloodProtect = it) })
                            Divider(color = p.border, thickness = 0.8.dp)
                            SettingSwitchRow("丢弃无效连接数据包", checked = cfg.dropInvalid, onCheckedChange = { cfg = cfg.copy(dropInvalid = it) })
                            Divider(color = p.border, thickness = 0.8.dp)
                            SettingSwitchRow("允许外网 Ping 响应", checked = cfg.allowWanPing, onCheckedChange = { cfg = cfg.copy(allowWanPing = it) })
                            Divider(color = p.border, thickness = 0.8.dp)
                            SettingSwitchRow("TCP MSS 自动钳制", checked = cfg.wanMtuFix, onCheckedChange = { cfg = cfg.copy(wanMtuFix = it) })
                        }

                        GroupedSurface {
                            val upnpTxt = if (cfg.upnpOn) "已开启 (${cfg.upnpLeases.size} 条活跃)" else "已关闭"
                            SettingNavRow("UPnP 自动端口映射", upnpTxt) { push("fw_upnp") }
                            Divider(color = p.border, thickness = 0.8.dp)
                            SettingNavRow("源地址转换 (SNAT)", "${cfg.snats.size} 条规则") { push("fw_snat") }
                            Divider(color = p.border, thickness = 0.8.dp)
                            SettingNavRow("TCP 拥塞控制算法", cfg.tcpcca.uppercase(Locale.US)) { push("pick_cca") }
                        }
                    }
                }
            }
        }
    }
}
