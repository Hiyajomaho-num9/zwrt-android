package com.zwrt.mobile.ui.screens

import android.content.ClipData
import android.content.ClipboardManager
import android.content.Context
import androidx.activity.compose.BackHandler
import androidx.compose.foundation.BorderStroke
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
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.PasswordVisualTransformation
import androidx.compose.ui.text.input.VisualTransformation
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.zwrt.mobile.model.*
import com.zwrt.mobile.net.AppZeroTierEngine
import com.zwrt.mobile.net.LanRouterDiscovery
import com.zwrt.mobile.net.RouterStore
import com.zwrt.mobile.net.ZwrtApiClient
import com.zwrt.mobile.ui.SubRoute
import com.zwrt.mobile.ui.ZwrtViewModel
import com.zwrt.mobile.ui.theme.*
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import java.util.UUID

// ======================= 3-STEP GUIDED ROUTER PAIRING WIZARD =======================

@Composable
fun DevicePairingWizardScreen(vm: ZwrtViewModel, editProfileId: String?) {
    val p = LocalZwrtPalette.current
    val ctx = LocalContext.current
    val scope = rememberCoroutineScope()

    val existing = remember(editProfileId, vm.profiles) {
        if (editProfileId != null) vm.profiles.firstOrNull { it.id == editProfileId } else null
    }
    val canDismiss = vm.activeProfile.token.isNotBlank()

    // Step 1: Discover | Step 2: Authenticate | Step 3: App-Only Embedded ZeroTier Setup
    var step by remember(existing) {
        mutableStateOf(
            when {
                existing != null && existing.token.isNotBlank() -> 3
                else -> 1
            }
        )
    }

    // Step 1 state
    var scanning by remember { mutableStateOf(false) }
    var discovered by remember { mutableStateOf<List<DiscoveredRouter>>(emptyList()) }
    var manualExpanded by remember { mutableStateOf(false) }
    var addMode by remember { mutableStateOf("lan") } // "lan" | "zt_direct"

    // Draft router details across steps
    var routerTitle by remember(existing) { mutableStateOf(existing?.title ?: "") }
    var lanInput by remember(existing) { mutableStateOf(existing?.lanUrl?.ifBlank { "http://10.0.0.1:9088" } ?: "10.0.0.1") }
    var username by remember(existing) { mutableStateOf(existing?.username ?: "root") }
    var password by remember { mutableStateOf("") }
    var showPassword by remember { mutableStateOf(false) }
    var authError by remember { mutableStateOf("") }
    var authBusy by remember { mutableStateOf(false) }

    // Authenticated state carried into Step 3
    var authedToken by remember(existing) { mutableStateOf(existing?.token ?: "") }
    var authedRouterId by remember(existing) { mutableStateOf(existing?.routerId ?: "") }
    var authedCaps by remember { mutableStateOf<RouterCapabilities?>(null) }
    var routerZtInfo by remember { mutableStateOf(RouterZeroTierInfo()) }

    // Step 3 Embedded App-Only ZeroTier state
    var ztEnabled by remember(existing) { mutableStateOf(existing?.ztEnabled ?: false) }
    var ztNetworkId by remember(existing) { mutableStateOf(existing?.ztNetworkId ?: "") }
    var ztRouterIp by remember(existing) { mutableStateOf(existing?.ztRouterIp ?: "") }
    var ztRouterPort by remember(existing) { mutableStateOf((existing?.ztRouterPort ?: 9443).toString()) }
    var ztRouterNodeId by remember(existing) { mutableStateOf(existing?.ztRouterNodeId ?: "") }
    var customRemoteUrl by remember(existing) { mutableStateOf(existing?.remoteUrl ?: "") }
    var customRemoteExpanded by remember { mutableStateOf(!existing?.remoteUrl.isNullOrBlank()) }
    var ztPingTestResult by remember { mutableStateOf<String?>(null) }
    var ztTesting by remember { mutableStateOf(false) }
    var ztDiscovering by remember { mutableStateOf(false) }
    var ztDiscoveredRouters by remember { mutableStateOf<List<DiscoveredRouter>>(emptyList()) }
    var ztAutoScannedNetworkKey by remember { mutableStateOf("") }
    var ztJoiningOnRouter by remember { mutableStateOf(false) }

    val ztStatus by AppZeroTierEngine.status.collectAsState()

    fun applyDiscoveredZtRouter(dev: DiscoveredRouter) {
        ztRouterIp = dev.ip
        ztRouterPort = dev.httpsPort.toString()
        if (dev.routerId.isNotBlank()) authedRouterId = dev.routerId
        if (routerTitle.isBlank()) routerTitle = dev.model
        ztPingTestResult = null
        authError = ""
        AppZeroTierEngine.updateBridgeTarget(dev.ip, dev.httpsPort)
    }

    fun runZtRouterDiscovery(autoFillFirst: Boolean = true, silentIfEmpty: Boolean = false) {
        if (ztDiscovering) return
        ztDiscovering = true
        scope.launch {
            val found = runCatching { AppZeroTierEngine.discoverRoutersOverZeroTier() }.getOrDefault(emptyList())
            ztDiscoveredRouters = found
            if (autoFillFirst && found.isNotEmpty()) {
                val first = found.first()
                applyDiscoveredZtRouter(first)
                vm.showToast("已自动发现路由器 ${first.model} (${first.ip}:${first.httpsPort})")
            } else if (found.isEmpty() && !silentIfEmpty) {
                vm.showToast("未扫描到广播响应，请在上方手动填写路由器 ZeroTier IP（如 10.147.20.1）")
            }
            ztDiscovering = false
        }
    }

    fun runDiscovery() {
        scope.launch {
            scanning = true
            discovered = runCatching { LanRouterDiscovery.scanLanRouters(ctx) }.getOrDefault(emptyList())
            scanning = false
        }
    }

    LaunchedEffect(step) {
        if (step == 1) {
            runDiscovery()
        } else if (step == 3) {
            // Pull fresh router ZeroTier info if we have a token & haven't fetched it yet
            if (authedToken.isNotBlank() && !routerZtInfo.installed) {
                val probeProf = RouterProfile(
                    id = existing?.id ?: "tmp",
                    title = routerTitle,
                    lanUrl = RouterStore.normalizeEndpoint(lanInput, false),
                    remoteUrl = RouterStore.normalizeEndpoint(customRemoteUrl, true),
                    username = username,
                    token = authedToken,
                    ztEnabled = ztEnabled,
                    ztNetworkId = ztNetworkId,
                    ztRouterIp = ztRouterIp,
                    ztRouterPort = ztRouterPort.toIntOrNull() ?: 9443
                )
                runCatching { ZwrtApiClient.fetchRouterZeroTierInfo(probeProf) }.onSuccess { info ->
                    routerZtInfo = info
                    if (ztNetworkId.isBlank() && info.primaryNetwork.isNotBlank()) {
                        ztNetworkId = info.primaryNetwork
                    }
                    if (ztRouterIp.isBlank() && info.primaryIpv4.isNotBlank()) {
                        ztRouterIp = info.primaryIpv4
                    }
                    if (ztRouterNodeId.isBlank() && info.nodeId.isNotBlank()) {
                        ztRouterNodeId = info.nodeId
                    }
                    if (!ztEnabled && info.online && info.primaryNetwork.isNotBlank() && info.primaryIpv4.isNotBlank()) {
                        ztEnabled = true
                    }
                }
            }
        }
    }

    // Live polling loop across ALL steps where embedded ZeroTier is visible (Step 1 zt_direct, Step 2 zt_direct, Step 3)
    LaunchedEffect(step, addMode, ztEnabled, ztNetworkId, ztRouterIp, ztRouterPort) {
        val wantZtOnThisStep = (step == 3 && ztEnabled) || ((step == 1 || step == 2) && addMode == "zt_direct")
        if (wantZtOnThisStep) {
            if (AppZeroTierEngine.isValidNetworkId(ztNetworkId)) {
                AppZeroTierEngine.ensureActive(ztNetworkId, ztRouterIp, ztRouterPort.toIntOrNull() ?: 9443)
            } else {
                // Prewarm node so the 10-char Device ID generates & displays immediately even before entering Network ID!
                AppZeroTierEngine.prewarmNodeOnly()
            }
            while (true) {
                AppZeroTierEngine.refreshStatusAsync()
                delay(1200)
            }
        }
    }

    // Automatically discover router ZeroTier IP as soon as node authorizes & becomes READY!
    LaunchedEffect(step, addMode, ztStatus.phase, ztNetworkId) {
        val inZtDirect = (step == 1 || step == 2) && addMode == "zt_direct"
        val key = "${ztNetworkId.trim().lowercase()}:${ztStatus.assignedIp}"
        if (inZtDirect && ztStatus.phase == "READY" && ztRouterIp.isBlank() && ztAutoScannedNetworkKey != key) {
            ztAutoScannedNetworkKey = key
            runZtRouterDiscovery(autoFillFirst = true, silentIfEmpty = true)
        }
    }

    fun copyToClipboard(label: String, text: String) {
        val cm = ctx.getSystemService(Context.CLIPBOARD_SERVICE) as? ClipboardManager
        cm?.setPrimaryClip(ClipData.newPlainText(label, text))
        vm.showToast("已复制: $text")
    }

    fun finalizePairing() {
        val normalizedLan = if (lanInput.isNotBlank()) {
            RouterStore.normalizeEndpoint(lanInput, false)
        } else ""
        val finalProfile = RouterProfile(
            id = existing?.id ?: UUID.randomUUID().toString(),
            title = routerTitle.ifBlank { "ZWRT 路由器" },
            routerId = authedRouterId,
            lanUrl = normalizedLan,
            remoteUrl = RouterStore.normalizeEndpoint(customRemoteUrl, true),
            username = username.ifBlank { "root" },
            token = authedToken,
            savedPassword = password.ifBlank { existing?.savedPassword.orEmpty() },
            ztEnabled = ztEnabled && AppZeroTierEngine.isValidNetworkId(ztNetworkId) && ztRouterIp.isNotBlank(),
            ztNetworkId = ztNetworkId.trim().lowercase(),
            ztRouterIp = ztRouterIp.trim(),
            ztRouterPort = ztRouterPort.toIntOrNull()?.coerceIn(1, 65535) ?: 9443,
            ztRouterNodeId = ztRouterNodeId.trim().lowercase(),
            placeName = existing?.placeName?.ifBlank { "我的家" } ?: "我的家",
            province = existing?.province.orEmpty(),
            city = existing?.city.orEmpty(),
            district = existing?.district.orEmpty(),
            addressDetail = existing?.addressDetail.orEmpty()
        )
        vm.savePairedProfile(finalProfile, authedCaps)
        vm.showToast("路由器「${finalProfile.title}」配对完成")
    }

    val canGoPrevStep = step > 1 && !(existing != null && existing.token.isNotBlank() && step == 3)
    BackHandler(enabled = canGoPrevStep) {
        step -= 1
    }

    Column(modifier = Modifier.fillMaxSize().background(p.bg)) {
        // Top Header Bar
        Surface(color = p.card, shadowElevation = 1.dp) {
            Row(
                modifier = Modifier.fillMaxWidth().padding(horizontal = 10.dp, vertical = 10.dp),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.SpaceBetween
            ) {
                if (step > 1 && !(existing != null && existing.token.isNotBlank() && step == 3)) {
                    TextButton(onClick = { step -= 1 }) {
                        Icon(Icons.Rounded.ChevronLeft, contentDescription = null, tint = p.text, modifier = Modifier.size(20.dp))
                        Text("上一步", color = p.text, fontSize = 13.sp)
                    }
                } else if (canDismiss) {
                    TextButton(onClick = { vm.closeSub() }) {
                        Icon(Icons.Rounded.ChevronLeft, contentDescription = null, tint = p.text, modifier = Modifier.size(20.dp))
                        Text("返回", color = p.text, fontSize = 13.sp)
                    }
                } else {
                    Spacer(modifier = Modifier.width(64.dp))
                }

                Text(
                    text = if (existing != null && existing.token.isNotBlank()) "异地 ZeroTier 通道配置" else "添加 ZWRT 路由器",
                    color = p.text,
                    fontSize = 15.5.sp,
                    fontWeight = FontWeight.Bold
                )

                if (step == 3 && authedToken.isNotBlank()) {
                    TextButton(onClick = { finalizePairing() }) {
                        Text("完成", color = p.brand, fontSize = 13.5.sp, fontWeight = FontWeight.Bold)
                    }
                } else {
                    Spacer(modifier = Modifier.width(64.dp))
                }
            }
        }

        // 3-Step Visual Stepper Indicator
        Surface(color = p.card, modifier = Modifier.fillMaxWidth()) {
            Row(
                modifier = Modifier.fillMaxWidth().padding(horizontal = 16.dp, vertical = 10.dp),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.SpaceBetween
            ) {
                StepBadge(1, "发现路由", step == 1, step > 1)
                StepConnector(active = step > 1, modifier = Modifier.weight(1f))
                StepBadge(2, "身份认证", step == 2, step > 2)
                StepConnector(active = step > 2, modifier = Modifier.weight(1f))
                StepBadge(3, "内置ZeroTier", step == 3, false)
            }
        }

        Column(
            modifier = Modifier
                .fillMaxSize()
                .verticalScroll(rememberScrollState())
                .padding(horizontal = 14.dp, vertical = 12.dp),
            verticalArrangement = Arrangement.spacedBy(12.dp)
        ) {
            when (step) {
                // ======================= STEP 1: AUTO-DISCOVERY =======================
                1 -> {
                    Surface(
                        shape = RoundedCornerShape(20.dp),
                        color = p.card,
                        border = BorderStroke(1.dp, p.border),
                        modifier = Modifier.fillMaxWidth()
                    ) {
                        Column(
                            modifier = Modifier.padding(16.dp),
                            horizontalAlignment = Alignment.CenterHorizontally,
                            verticalArrangement = Arrangement.spacedBy(10.dp)
                        ) {
                            Box(
                                modifier = Modifier
                                    .size(56.dp)
                                    .clip(CircleShape)
                                    .background(p.cardAlt),
                                contentAlignment = Alignment.Center
                            ) {
                                if (scanning) {
                                    CircularProgressIndicator(
                                        color = p.brand,
                                        strokeWidth = 3.dp,
                                        modifier = Modifier.size(32.dp)
                                    )
                                } else {
                                    Icon(Icons.Rounded.WifiFind, contentDescription = null, tint = p.brand, modifier = Modifier.size(30.dp))
                                }
                            }
                            Text(
                                text = if (scanning) "正在自动发现局域网内的 ZWRT 路由器..." else "已发现 ${discovered.size} 台 ZWRT 路由器",
                                color = p.text,
                                fontSize = 15.sp,
                                fontWeight = FontWeight.Bold,
                                textAlign = TextAlign.Center
                            )
                            Text(
                                text = "请确保手机已连接路由器的 Wi-Fi（或展开下方直接通过内置 ZeroTier 异地绑定）。",
                                color = p.sub,
                                fontSize = 12.sp,
                                textAlign = TextAlign.Center,
                                lineHeight = 17.sp
                            )
                            OutlinedButton(
                                onClick = { runDiscovery() },
                                enabled = !scanning,
                                shape = RoundedCornerShape(999.dp)
                            ) {
                                Icon(Icons.Rounded.Refresh, contentDescription = null, modifier = Modifier.size(16.dp))
                                Spacer(modifier = Modifier.width(5.dp))
                                Text(if (scanning) "扫描中..." else "重新扫描局域网", fontSize = 12.5.sp)
                            }
                        }
                    }

                    // Discovered Router Cards
                    discovered.forEach { dev ->
                        Surface(
                            shape = RoundedCornerShape(18.dp),
                            color = p.card,
                            border = BorderStroke(1.2.dp, p.brand.copy(alpha = 0.45f)),
                            modifier = Modifier
                                .fillMaxWidth()
                                .clip(RoundedCornerShape(18.dp))
                                .clickable {
                                    addMode = "lan"
                                    routerTitle = dev.model
                                    lanInput = "http://${dev.ip}:${dev.httpPort}"
                                    authError = ""
                                    step = 2
                                }
                        ) {
                            Row(
                                modifier = Modifier.padding(14.dp),
                                verticalAlignment = Alignment.CenterVertically,
                                horizontalArrangement = Arrangement.spacedBy(12.dp)
                            ) {
                                Box(
                                    modifier = Modifier
                                        .size(44.dp)
                                        .clip(RoundedCornerShape(13.dp))
                                        .background(p.cardAlt),
                                    contentAlignment = Alignment.Center
                                ) {
                                    Icon(Icons.Rounded.Router, contentDescription = null, tint = p.brand, modifier = Modifier.size(24.dp))
                                }
                                Column(modifier = Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(3.dp)) {
                                    Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                                        Text(dev.model, color = p.text, fontSize = 14.5.sp, fontWeight = FontWeight.Bold)
                                        StatusPill("${dev.latencyMs}ms", p.ok, p.okBg)
                                    }
                                    Text("${dev.ip}:${dev.httpPort} · 主机名 ${dev.hostname}", color = p.sub, fontSize = 12.sp)
                                }
                                StatusPill("去连接", Color.White, p.brand)
                            }
                        }
                    }

                    // Manual / Remote ZeroTier Direct Add Collapsible Card
                    CollapsibleAdvancedCard(
                        title = "未自动发现？手动输入局域网 IP 或异地 ZeroTier 直接添加",
                        expanded = manualExpanded || (!scanning && discovered.isEmpty()),
                        onToggle = { manualExpanded = !manualExpanded }
                    ) {
                        SegmentedRow(
                            options = listOf("lan" to "手动输入局域网 IP", "zt_direct" to "不在家 · ZeroTier 异地添加"),
                            selectedKey = addMode,
                            onSelect = { addMode = it }
                        )
                        if (addMode == "lan") {
                            ZwrtTextField("路由器局域网地址", lanInput, { lanInput = it }, placeholder = "10.0.0.1 或 192.168.1.1")
                            Button(
                                onClick = {
                                    authError = ""
                                    step = 2
                                },
                                shape = RoundedCornerShape(12.dp),
                                modifier = Modifier.fillMaxWidth()
                            ) { Text("下一步：验证路由器密码", color = Color.White) }
                        } else {
                            Text(
                                text = "无需安装 ZeroTier App，本应用内置轻量 ZeroTier 引擎直连家中路由器（仅接管本应用，不开启系统 VPN）。",
                                color = p.sub,
                                fontSize = 12.sp,
                                lineHeight = 17.sp
                            )
                            ZwrtTextField("ZeroTier 16 位网络 ID", ztNetworkId, { ztNetworkId = it.trim() }, placeholder = "例如 a0b1c2d3e4f50001")
                            ZwrtTextField(
                                label = "路由器 ZeroTier 虚拟 IP (留空可在授权后自动扫描发现)",
                                value = ztRouterIp,
                                onValueChange = {
                                    ztRouterIp = it.trim()
                                    AppZeroTierEngine.updateBridgeTarget(ztRouterIp, ztRouterPort.toIntOrNull() ?: 9443)
                                },
                                placeholder = "例如 10.147.20.1"
                            )
                            ZwrtTextField("路由器服务端口 (默认 9443)", ztRouterPort, { ztRouterPort = it.trim() })
                            EmbeddedZtMiniStatusBanner(ztStatus, onCopyNodeId = { copyToClipboard("ZeroTier Node ID", it) })
                            if (ztStatus.phase == "READY") {
                                OutlinedButton(
                                    enabled = !ztDiscovering,
                                    onClick = { runZtRouterDiscovery(autoFillFirst = true) },
                                    shape = RoundedCornerShape(12.dp),
                                    modifier = Modifier.fillMaxWidth()
                                ) {
                                    Icon(Icons.Rounded.WifiFind, contentDescription = null, modifier = Modifier.size(16.dp))
                                    Spacer(modifier = Modifier.width(6.dp))
                                    Text(if (ztDiscovering) "正在通过 ZeroTier 自动寻找路由器..." else "自动扫描 ZeroTier 网络内的 ZWRT 路由器", fontSize = 12.5.sp)
                                }
                            }
                            Button(
                                onClick = {
                                    if (!AppZeroTierEngine.isValidNetworkId(ztNetworkId)) {
                                        vm.showToast("请填写正确的 16 位 ZeroTier 网络 ID")
                                        return@Button
                                    }
                                    ztEnabled = true
                                    AppZeroTierEngine.ensureActive(ztNetworkId, ztRouterIp, ztRouterPort.toIntOrNull() ?: 9443, forceRejoin = true)
                                    authError = ""
                                    step = 2
                                },
                                shape = RoundedCornerShape(12.dp),
                                modifier = Modifier.fillMaxWidth()
                            ) { Text("启动内置 ZeroTier 并继续验证", color = Color.White) }
                        }
                    }
                }

                // ======================= STEP 2: AUTHENTICATE =======================
                2 -> {
                    ZwrtCard {
                        Row(
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.spacedBy(11.dp)
                        ) {
                            Box(
                                modifier = Modifier
                                    .size(42.dp)
                                    .clip(RoundedCornerShape(13.dp))
                                    .background(p.cardAlt),
                                contentAlignment = Alignment.Center
                            ) {
                                Icon(Icons.Rounded.LockOpen, contentDescription = null, tint = p.brand, modifier = Modifier.size(22.dp))
                            }
                            Column(verticalArrangement = Arrangement.spacedBy(2.dp)) {
                                Text(routerTitle.ifBlank { "ZWRT 路由器" }, color = p.text, fontSize = 15.sp, fontWeight = FontWeight.Bold)
                                Text(
                                    text = if (addMode == "zt_direct") {
                                        if (ztRouterIp.isNotBlank()) "内置 ZeroTier 直连: $ztRouterIp:$ztRouterPort"
                                        else "内置 ZeroTier 直连（待自动发现或填写路由器 IP）"
                                    } else {
                                        "局域网直连: ${RouterStore.normalizeEndpoint(lanInput, false)}"
                                    },
                                    color = p.sub,
                                    fontSize = 12.sp
                                )
                            }
                        }

                        if (addMode == "zt_direct") {
                            Row(horizontalArrangement = Arrangement.spacedBy(8.dp), verticalAlignment = Alignment.Bottom) {
                                ZwrtTextField(
                                    label = "目标路由器 ZeroTier IP (必须填路由器本身 IP)",
                                    value = ztRouterIp,
                                    onValueChange = {
                                        ztRouterIp = it.trim()
                                        ztPingTestResult = null
                                        authError = ""
                                        AppZeroTierEngine.updateBridgeTarget(ztRouterIp, ztRouterPort.toIntOrNull() ?: 9443)
                                    },
                                    placeholder = "例如 10.147.20.1",
                                    modifier = Modifier.weight(1.4f)
                                )
                                ZwrtTextField(
                                    label = "端口",
                                    value = ztRouterPort,
                                    onValueChange = {
                                        ztRouterPort = it.trim()
                                        AppZeroTierEngine.updateBridgeTarget(ztRouterIp, ztRouterPort.toIntOrNull() ?: 9443)
                                    },
                                    modifier = Modifier.weight(0.6f)
                                )
                            }
                            if (ztStatus.phase == "READY") {
                                OutlinedButton(
                                    enabled = !ztDiscovering,
                                    onClick = { runZtRouterDiscovery(autoFillFirst = true) },
                                    shape = RoundedCornerShape(11.dp),
                                    modifier = Modifier.fillMaxWidth()
                                ) {
                                    Icon(Icons.Rounded.WifiFind, contentDescription = null, modifier = Modifier.size(16.dp))
                                    Spacer(modifier = Modifier.width(6.dp))
                                    Text(if (ztDiscovering) "正在 ZeroTier 网络内自动扫描路由器..." else "自动扫描并填入路由器 ZeroTier IP", fontSize = 12.sp)
                                }
                            }
                            EmbeddedZtStatusPanel(
                                status = ztStatus,
                                pingResult = ztPingTestResult,
                                testing = ztTesting,
                                onCopyNodeId = { copyToClipboard("ZeroTier Node ID", it) },
                                onStartOrRetry = {
                                    if (AppZeroTierEngine.isValidNetworkId(ztNetworkId)) {
                                        AppZeroTierEngine.ensureActive(ztNetworkId, ztRouterIp, ztRouterPort.toIntOrNull() ?: 9443, forceRejoin = true)
                                    } else {
                                        AppZeroTierEngine.prewarmNodeOnly()
                                    }
                                },
                                onTestPing = {
                                    ztTesting = true
                                    ztPingTestResult = null
                                    scope.launch {
                                        val curSt = kotlinx.coroutines.withContext(kotlinx.coroutines.Dispatchers.IO) {
                                            AppZeroTierEngine.refreshStatus()
                                        }
                                        if (curSt.phase != "READY") {
                                            ztPingTestResult = "内置 ZeroTier 尚未获取到虚拟 IP，请先在控制台授权节点 ${curSt.nodeId.ifBlank { ztStatus.nodeId }}"
                                            ztTesting = false
                                            return@launch
                                        }
                                        if (ztRouterIp.isBlank()) {
                                            ztPingTestResult = "正在 ZeroTier 网络内自动扫描路由器..."
                                            val found = runCatching { AppZeroTierEngine.discoverRoutersOverZeroTier() }.getOrDefault(emptyList())
                                            if (found.isNotEmpty()) {
                                                applyDiscoveredZtRouter(found.first())
                                            } else {
                                                ztPingTestResult = "内置 ZeroTier 已连通 (${curSt.assignedIp})，但自动扫描未发现路由器，请在上方手动填写路由器 ZeroTier IP（如 10.147.20.1）"
                                                ztTesting = false
                                                return@launch
                                            }
                                        }
                                        AppZeroTierEngine.updateBridgeTarget(ztRouterIp, ztRouterPort.toIntOrNull() ?: 9443)
                                        val bridgeUrl = kotlinx.coroutines.withContext(kotlinx.coroutines.Dispatchers.IO) {
                                            AppZeroTierEngine.getReadyBridgeBaseUrl()
                                        }
                                        if (bridgeUrl == null) {
                                            ztPingTestResult = "本地 ZeroTier 代理桥接启动失败，请点击「刷新/重连」重试"
                                        } else {
                                            val (ok, ms) = ZwrtApiClient.probeEndpoint(bridgeUrl, 12000)
                                            ztPingTestResult = if (ok) {
                                                "实测通过：应用级 ZeroTier 隧道已直连 $ztRouterIp:$ztRouterPort (${ms} ms)"
                                            } else {
                                                AppZeroTierEngine.lastBridgeError.ifBlank {
                                                    val extra = listOf(ZwrtApiClient.lastProbeError, AppZeroTierEngine.lastBridgeDiag).filter { it.isNotBlank() }.joinToString(" | ")
                                                    "访问目标 $ztRouterIp:$ztRouterPort 失败${if (extra.isNotBlank()) " ($extra)" else ""}"
                                                }
                                            }
                                        }
                                        ztTesting = false
                                    }
                                }
                            )
                        }

                        ZwrtTextField("设备备注名称 (选填)", routerTitle, { routerTitle = it }, placeholder = "自动识别设备型号")
                        ZwrtTextField("管理员账号", username, { username = it }, placeholder = "root")

                        // Password Field with Eye Toggle
                        Column(verticalArrangement = Arrangement.spacedBy(4.dp)) {
                            Text("路由器管理密码 (与 LuCI / SSH 密码一致)", color = p.sub, fontSize = 12.sp)
                            OutlinedTextField(
                                value = password,
                                onValueChange = { password = it; authError = "" },
                                placeholder = { Text("请输入路由器管理员密码", fontSize = 13.sp, color = p.sub) },
                                singleLine = true,
                                visualTransformation = if (showPassword) VisualTransformation.None else PasswordVisualTransformation(),
                                trailingIcon = {
                                    IconButton(onClick = { showPassword = !showPassword }) {
                                        Icon(
                                            imageVector = if (showPassword) Icons.Rounded.VisibilityOff else Icons.Rounded.Visibility,
                                            contentDescription = "显示密码",
                                            tint = p.sub
                                        )
                                    }
                                },
                                shape = RoundedCornerShape(12.dp),
                                colors = OutlinedTextFieldDefaults.colors(
                                    focusedBorderColor = p.brand,
                                    unfocusedBorderColor = p.border,
                                    focusedContainerColor = p.mutedBg,
                                    unfocusedContainerColor = p.mutedBg
                                ),
                                modifier = Modifier.fillMaxWidth()
                            )
                        }

                        if (authError.isNotBlank()) {
                            Surface(shape = RoundedCornerShape(10.dp), color = p.errBg, modifier = Modifier.fillMaxWidth()) {
                                Text(authError, color = p.err, fontSize = 12.sp, modifier = Modifier.padding(10.dp))
                            }
                        }

                        Button(
                            enabled = !authBusy && password.isNotBlank(),
                            onClick = {
                                authBusy = true
                                authError = ""
                                scope.launch {
                                    try {
                                        val targetUrl = if (addMode == "zt_direct") {
                                            val curSt = kotlinx.coroutines.withContext(kotlinx.coroutines.Dispatchers.IO) {
                                                AppZeroTierEngine.refreshStatus()
                                            }
                                            if (curSt.phase != "READY") {
                                                throw IllegalStateException("内置 ZeroTier 尚未就绪（若为私有网络请先授权本机节点 ID: ${curSt.nodeId.ifBlank { ztStatus.nodeId }}）")
                                            }
                                            if (ztRouterIp.isBlank()) {
                                                val found = runCatching { AppZeroTierEngine.discoverRoutersOverZeroTier() }.getOrDefault(emptyList())
                                                if (found.isNotEmpty()) {
                                                    applyDiscoveredZtRouter(found.first())
                                                } else {
                                                    throw IllegalStateException("内置 ZeroTier 已连通 (${curSt.assignedIp})，但自动扫描未发现路由器，请在上方「目标路由器 ZeroTier IP」中手动填写（例如 10.147.20.1）")
                                                }
                                            }
                                            AppZeroTierEngine.updateBridgeTarget(ztRouterIp, ztRouterPort.toIntOrNull() ?: 9443)
                                            kotlinx.coroutines.withContext(kotlinx.coroutines.Dispatchers.IO) {
                                                AppZeroTierEngine.getReadyBridgeBaseUrl()
                                            } ?: throw IllegalStateException("目标路由器地址未就绪，请核对上方 ZeroTier IP ($ztRouterIp) 后重试")
                                        } else {
                                            RouterStore.normalizeEndpoint(lanInput, false)
                                        }
                                        val res = ZwrtApiClient.loginDirect(targetUrl, username, password)
                                        authedToken = res.token
                                        if (res.routerId.isNotBlank()) authedRouterId = res.routerId
                                        authedCaps = res.capabilities
                                        if (routerTitle.isBlank()) routerTitle = res.model
                                        // Auto-learn the router's true br-lan IP even when pairing exclusively via ZeroTier!
                                        if (res.lanIp.isNotBlank()) {
                                            lanInput = "http://${res.lanIp}:${res.httpPort}"
                                        } else if (addMode == "zt_direct" && existing?.lanUrl.isNullOrBlank()) {
                                            lanInput = ""
                                        }
                                        routerZtInfo = res.zeroTier
                                        if (res.zeroTier.primaryNetwork.isNotBlank()) {
                                            ztNetworkId = res.zeroTier.primaryNetwork
                                            if (res.zeroTier.primaryIpv4.isNotBlank()) ztRouterIp = res.zeroTier.primaryIpv4
                                            ztRouterPort = res.zeroTier.httpsPort.toString()
                                            ztRouterNodeId = res.zeroTier.nodeId
                                            ztEnabled = res.zeroTier.online || addMode == "zt_direct"
                                        }
                                        vm.showToast("身份验证通过，已获取 90 天安全令牌")
                                        step = 3
                                    } catch (e: Exception) {
                                        val baseMsg = e.message ?: "连接或认证失败，请核对地址与密码"
                                        authError = if (addMode == "zt_direct") {
                                            val bridgeErr = AppZeroTierEngine.lastBridgeError
                                            val diag = AppZeroTierEngine.lastBridgeDiag
                                            when {
                                                bridgeErr.isNotBlank() -> bridgeErr
                                                diag.isNotBlank() -> "$baseMsg [$diag]"
                                                else -> baseMsg
                                            }
                                        } else baseMsg
                                    } finally {
                                        authBusy = false
                                    }
                                }
                            },
                            shape = RoundedCornerShape(14.dp),
                            colors = ButtonDefaults.buttonColors(containerColor = p.brand),
                            modifier = Modifier.fillMaxWidth().height(46.dp)
                        ) {
                            Text(if (authBusy) "正在校验密码并读取路由信息..." else "验证并继续配置异地通道", color = Color.White, fontSize = 14.sp, fontWeight = FontWeight.SemiBold)
                        }
                    }
                }

                // ======================= STEP 3: EMBEDDED APP-ONLY ZEROTIER =======================
                3 -> {
                    // Isolation Guarantee Banner
                    Surface(
                        shape = RoundedCornerShape(18.dp),
                        color = p.cardAlt,
                        border = BorderStroke(1.dp, p.brand.copy(alpha = 0.35f)),
                        modifier = Modifier.fillMaxWidth()
                    ) {
                        Row(
                            modifier = Modifier.padding(13.dp),
                            horizontalArrangement = Arrangement.spacedBy(10.dp),
                            verticalAlignment = Alignment.Top
                        ) {
                            Icon(Icons.Rounded.VerifiedUser, contentDescription = null, tint = p.brand, modifier = Modifier.size(22.dp))
                            Column(verticalArrangement = Arrangement.spacedBy(3.dp)) {
                                Text(
                                    text = "内置应用级 ZeroTier（仅接管 ZWRT 智控）",
                                    color = p.brand,
                                    fontSize = 13.5.sp,
                                    fontWeight = FontWeight.Bold
                                )
                                Text(
                                    text = "已将 ZeroTier 用户态协议栈 (libzt) 直接内置于本安装包中：无需另装 ZeroTier APK，不申请系统 VPN 权限，不会顶掉手机已有代理，也不会接管任何其他 App 流量。",
                                    color = p.text,
                                    fontSize = 12.sp,
                                    lineHeight = 17.sp
                                )
                            }
                        }
                    }

                    // Router ZeroTier Auto-Detected Card
                    ZwrtCard {
                        Row(
                            modifier = Modifier.fillMaxWidth(),
                            horizontalArrangement = Arrangement.SpaceBetween,
                            verticalAlignment = Alignment.CenterVertically
                        ) {
                            Text("路由器端 ZeroTier 状态", color = p.text, fontSize = 14.sp, fontWeight = FontWeight.Bold)
                            StatusPill(
                                text = when {
                                    routerZtInfo.online && routerZtInfo.primaryIpv4.isNotBlank() -> "在线 · 自动识别"
                                    routerZtInfo.installed -> "已安装未入网"
                                    else -> "未检测到"
                                },
                                fg = if (routerZtInfo.online) p.ok else p.warn,
                                bg = if (routerZtInfo.online) p.okBg else p.warnBg
                            )
                        }
                        if (routerZtInfo.online && routerZtInfo.primaryNetwork.isNotBlank()) {
                            Text(
                                text = "已自动从路由器同步：网络 ID ${routerZtInfo.primaryNetwork} (${routerZtInfo.primaryNetType}) · 路由虚拟 IP ${routerZtInfo.primaryIpv4}:${routerZtInfo.httpsPort}",
                                color = p.sub,
                                fontSize = 12.sp,
                                lineHeight = 17.sp
                            )
                        } else if (routerZtInfo.installed) {
                            Text(
                                text = "路由器已安装 ZeroTier，但尚未加入网络。可在下方填入 16 位网络 ID 并一键让路由器加入。",
                                color = p.sub,
                                fontSize = 12.sp,
                                lineHeight = 17.sp
                            )
                        }

                        ZwrtSwitchRow(
                            title = "开启内置应用级 ZeroTier 异地管理",
                            subtitle = "出门使用 5G/外网 Wi-Fi 时自动通过内置 ZeroTier 直连家中路由器",
                            checked = ztEnabled
                        ) { on ->
                            ztEnabled = on
                            if (!on) {
                                AppZeroTierEngine.leaveNetwork()
                            } else if (AppZeroTierEngine.isValidNetworkId(ztNetworkId)) {
                                AppZeroTierEngine.ensureActive(ztNetworkId, ztRouterIp, ztRouterPort.toIntOrNull() ?: 9443)
                            }
                        }

                        if (ztEnabled) {
                            Divider(color = p.border)
                            ZwrtTextField(
                                label = "ZeroTier 16 位网络 ID (已自动填入)",
                                value = ztNetworkId,
                                onValueChange = { ztNetworkId = it.trim() },
                                placeholder = "例如 a0b1c2d3e4f50001"
                            )
                            Row(horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                                ZwrtTextField("路由器 ZT IP", ztRouterIp, { ztRouterIp = it.trim() }, modifier = Modifier.weight(1.4f))
                                ZwrtTextField("HTTPS 端口", ztRouterPort, { ztRouterPort = it.trim() }, modifier = Modifier.weight(0.8f))
                            }

                            if (routerZtInfo.installed && routerZtInfo.primaryNetwork.isBlank() && AppZeroTierEngine.isValidNetworkId(ztNetworkId)) {
                                OutlinedButton(
                                    enabled = !ztJoiningOnRouter,
                                    onClick = {
                                        ztJoiningOnRouter = true
                                        scope.launch {
                                            runCatching {
                                                val tmpProf = RouterProfile(
                                                    id = "tmp", title = routerTitle,
                                                    lanUrl = RouterStore.normalizeEndpoint(lanInput, false),
                                                    remoteUrl = "", username = username, token = authedToken
                                                )
                                                val info = ZwrtApiClient.joinRouterZeroTier(tmpProf, ztNetworkId)
                                                routerZtInfo = info
                                                if (info.primaryIpv4.isNotBlank()) ztRouterIp = info.primaryIpv4
                                                vm.showToast("已下发路由器加入 ZeroTier 网络")
                                            }.onFailure { vm.showToast("加入失败: ${it.message}") }
                                            ztJoiningOnRouter = false
                                        }
                                    },
                                    modifier = Modifier.fillMaxWidth()
                                ) {
                                    Text(if (ztJoiningOnRouter) "正在配置路由器加入..." else "一键让路由器加入此 ZeroTier 网络")
                                }
                            }

                            // Live Embedded ZeroTier Node Status & Authorization Guide
                            EmbeddedZtStatusPanel(
                                status = ztStatus,
                                pingResult = ztPingTestResult,
                                testing = ztTesting,
                                onCopyNodeId = { copyToClipboard("ZeroTier Node ID", it) },
                                onStartOrRetry = {
                                    if (!AppZeroTierEngine.isValidNetworkId(ztNetworkId)) {
                                        AppZeroTierEngine.prewarmNodeOnly()
                                        vm.showToast("已刷新本机节点 ID，请填入 16 位网络 ID")
                                    } else {
                                        AppZeroTierEngine.ensureActive(ztNetworkId, ztRouterIp, ztRouterPort.toIntOrNull() ?: 9443, forceRejoin = true)
                                        vm.showToast("正在重新向 ZeroTier 发起入网与状态同步...")
                                    }
                                },
                                onTestPing = {
                                    ztTesting = true
                                    ztPingTestResult = null
                                    scope.launch {
                                        val curSt = kotlinx.coroutines.withContext(kotlinx.coroutines.Dispatchers.IO) {
                                            AppZeroTierEngine.refreshStatus()
                                        }
                                        if (curSt.phase != "READY") {
                                            ztPingTestResult = "内置 ZeroTier 尚未获取到虚拟 IP，请先在 ZeroTier 控制台授权节点 ${curSt.nodeId.ifBlank { ztStatus.nodeId }}"
                                            ztTesting = false
                                            return@launch
                                        }
                                        if (ztRouterIp.isBlank()) {
                                            ztPingTestResult = "请先填写路由器 ZT IP（如 10.147.20.1）"
                                            ztTesting = false
                                            return@launch
                                        }
                                        AppZeroTierEngine.updateBridgeTarget(ztRouterIp, ztRouterPort.toIntOrNull() ?: 9443)
                                        val bridgeUrl = kotlinx.coroutines.withContext(kotlinx.coroutines.Dispatchers.IO) {
                                            AppZeroTierEngine.getReadyBridgeBaseUrl()
                                        }
                                        if (bridgeUrl == null) {
                                            ztPingTestResult = "本地 ZeroTier 代理桥接启动失败，请点击「刷新/重连」重试"
                                        } else {
                                            val (ok, ms) = ZwrtApiClient.probeEndpoint(bridgeUrl, 12000)
                                            ztPingTestResult = if (ok) {
                                                "实测通过：应用级 ZeroTier 隧道已直连路由器 (${ms} ms · 未启用系统 VPN)"
                                            } else {
                                                AppZeroTierEngine.lastBridgeError.ifBlank {
                                                    val extra = listOf(ZwrtApiClient.lastProbeError, AppZeroTierEngine.lastBridgeDiag).filter { it.isNotBlank() }.joinToString(" | ")
                                                    "访问目标 $ztRouterIp:$ztRouterPort 失败${if (extra.isNotBlank()) " ($extra)" else ""}"
                                                }
                                            }
                                        }
                                        ztTesting = false
                                    }
                                }
                            )
                        }
                    }

                    // Optional Fallback Custom DDNS / Public HTTPS
                    CollapsibleAdvancedCard(
                        title = "备选方案：自定义公网 DDNS / Lucky 反向代理地址",
                        expanded = customRemoteExpanded,
                        onToggle = { customRemoteExpanded = !customRemoteExpanded }
                    ) {
                        ZwrtTextField(
                            label = "异地 HTTPS 地址 (选填)",
                            value = customRemoteUrl,
                            onValueChange = { customRemoteUrl = it.trim() },
                            placeholder = "例如 https://home.example.com:9443"
                        )
                    }

                    // Complete Button
                    Button(
                        onClick = { finalizePairing() },
                        shape = RoundedCornerShape(14.dp),
                        colors = ButtonDefaults.buttonColors(containerColor = p.brand),
                        modifier = Modifier.fillMaxWidth().height(48.dp)
                    ) {
                        Text(
                            text = if (ztEnabled) "完成配置，进入路由器控制台" else "暂不开启异地通道，直接进入",
                            color = Color.White,
                            fontSize = 14.5.sp,
                            fontWeight = FontWeight.Bold
                        )
                    }
                }
            }
            Spacer(modifier = Modifier.height(14.dp))
        }
    }
}

// ======================= ROUTER MANAGER & EMBEDDED ZEROTIER DASHBOARD =======================

@Composable
fun RouterManagerSubScreen(vm: ZwrtViewModel) {
    val p = LocalZwrtPalette.current
    val ctx = LocalContext.current
    val scope = rememberCoroutineScope()
    val ztStatus by AppZeroTierEngine.status.collectAsState()

    var testingZt by remember { mutableStateOf(false) }
    var pingRes by remember { mutableStateOf<String?>(null) }
    var pendingDelete by remember { mutableStateOf<RouterProfile?>(null) }

    LaunchedEffect(vm.activeProfile.ztEnabled) {
        if (vm.activeProfile.ztEnabled) {
            vm.syncEmbeddedZeroTierForActiveProfile()
        }
        while (true) {
            AppZeroTierEngine.refreshStatusAsync()
            delay(1500)
        }
    }

    fun copyText(text: String) {
        val cm = ctx.getSystemService(Context.CLIPBOARD_SERVICE) as? ClipboardManager
        cm?.setPrimaryClip(ClipData.newPlainText("ZWRT", text))
        vm.showToast("已复制: $text")
    }

    Column(modifier = Modifier.fillMaxSize().background(p.bg)) {
        SubPageTopBar(
            title = "我的路由器",
            onBack = { vm.closeSub() }
        )

        Column(
            modifier = Modifier
                .fillMaxSize()
                .verticalScroll(rememberScrollState())
                .padding(horizontal = 14.dp, vertical = 10.dp),
            verticalArrangement = Arrangement.spacedBy(12.dp)
        ) {
            // 1. Saved Routers List
            ZwrtCard {
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.SpaceBetween,
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    Text("已绑定设备 (${vm.profiles.size})", color = p.text, fontSize = 14.sp, fontWeight = FontWeight.Bold)
                    StatusPill(
                        text = "${vm.activeChannel.label}${if (vm.probeLatencyMs > 0 && vm.activeChannel != ActiveChannel.OFFLINE) " ${vm.probeLatencyMs}ms" else ""}",
                        fg = if (vm.activeChannel == ActiveChannel.OFFLINE) p.err else p.ok,
                        bg = if (vm.activeChannel == ActiveChannel.OFFLINE) p.errBg else p.okBg
                    )
                }

                vm.profiles.forEach { prof ->
                    val isCurrent = prof.id == vm.activeProfile.id
                    Surface(
                        shape = RoundedCornerShape(14.dp),
                        color = if (isCurrent) p.cardAlt else p.mutedBg,
                        border = BorderStroke(1.dp, if (isCurrent) p.brand else p.border),
                        modifier = Modifier
                            .fillMaxWidth()
                            .clip(RoundedCornerShape(14.dp))
                            .clickable { if (!isCurrent) vm.switchProfile(prof) }
                    ) {
                        Column(
                            modifier = Modifier.padding(12.dp),
                            verticalArrangement = Arrangement.spacedBy(5.dp)
                        ) {
                            Row(
                                modifier = Modifier.fillMaxWidth(),
                                horizontalArrangement = Arrangement.SpaceBetween,
                                verticalAlignment = Alignment.CenterVertically
                            ) {
                                Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                                    Text(prof.title, color = p.text, fontSize = 14.sp, fontWeight = FontWeight.Bold)
                                    if (isCurrent) StatusPill("当前使用", p.brand, p.card)
                                }
                                Row(horizontalArrangement = Arrangement.spacedBy(2.dp)) {
                                    TextButton(
                                        onClick = { vm.openSub(SubRoute.DevicePairing(editProfileId = prof.id)) },
                                        contentPadding = PaddingValues(horizontal = 8.dp, vertical = 2.dp)
                                    ) {
                                        Text("配置通道", color = p.brand, fontSize = 12.sp)
                                    }
                                    if (vm.profiles.size > 1) {
                                        TextButton(
                                            onClick = { pendingDelete = prof },
                                            contentPadding = PaddingValues(horizontal = 8.dp, vertical = 2.dp)
                                        ) {
                                            Text("移除", color = p.err, fontSize = 12.sp)
                                        }
                                    }
                                }
                            }
                            Text("局域网: ${prof.lanUrl}", color = p.sub, fontSize = 12.sp)
                            Text(
                                text = if (prof.ztEnabled && prof.ztNetworkId.isNotBlank()) {
                                    "内置 ZeroTier: ${prof.ztNetworkId} -> ${prof.ztRouterIp}:${prof.ztRouterPort}"
                                } else if (prof.remoteUrl.isNotBlank()) {
                                    "远程地址: ${prof.remoteUrl}"
                                } else {
                                    "异地通道: 未配置（点右侧「配置通道」开启内置 ZeroTier）"
                                },
                                color = if (prof.ztEnabled) p.brand else p.sub,
                                fontSize = 11.5.sp
                            )
                        }
                    }
                }

                Button(
                    onClick = { vm.openSub(SubRoute.DevicePairing(editProfileId = null)) },
                    shape = RoundedCornerShape(13.dp),
                    colors = ButtonDefaults.buttonColors(containerColor = p.brand),
                    modifier = Modifier.fillMaxWidth().height(44.dp)
                ) {
                    Icon(Icons.Rounded.Add, contentDescription = null, tint = Color.White, modifier = Modifier.size(18.dp))
                    Spacer(modifier = Modifier.width(5.dp))
                    Text("添加新的 ZWRT 路由器（自动发现向导）", color = Color.White, fontSize = 13.5.sp, fontWeight = FontWeight.SemiBold)
                }
            }

            // 2. Embedded App-Only ZeroTier Engine Live Card
            ZwrtCard {
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.SpaceBetween,
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    Column(verticalArrangement = Arrangement.spacedBy(2.dp)) {
                        Text("内置 ZeroTier 引擎状态", color = p.text, fontSize = 14.sp, fontWeight = FontWeight.Bold)
                        Text("应用级用户态隔离 · 不开启系统 VPN · 仅接管本软件", color = p.sub, fontSize = 11.5.sp)
                    }
                    StatusPill(
                        text = when (ztStatus.phase) {
                            "READY" -> "已就绪"
                            "WAITING_AUTH" -> "待授权"
                            "STARTING", "ONLINE_JOINING" -> "连接中"
                            "ERROR", "NOT_FOUND" -> "异常"
                            else -> "未启用"
                        },
                        fg = when (ztStatus.phase) {
                            "READY" -> p.ok
                            "WAITING_AUTH", "STARTING", "ONLINE_JOINING" -> p.warn
                            "ERROR", "NOT_FOUND" -> p.err
                            else -> p.sub
                        },
                        bg = when (ztStatus.phase) {
                            "READY" -> p.okBg
                            "WAITING_AUTH", "STARTING", "ONLINE_JOINING" -> p.warnBg
                            "ERROR", "NOT_FOUND" -> p.errBg
                            else -> p.mutedBg
                        }
                    )
                }

                if (vm.activeProfile.ztEnabled) {
                    EmbeddedZtStatusPanel(
                        status = ztStatus,
                        pingResult = pingRes,
                        testing = testingZt,
                        onCopyNodeId = { copyText(it) },
                        onStartOrRetry = {
                            val prof = vm.activeProfile
                            if (prof.ztEnabled && AppZeroTierEngine.isValidNetworkId(prof.ztNetworkId)) {
                                AppZeroTierEngine.ensureActive(prof.ztNetworkId, prof.ztRouterIp, prof.ztRouterPort, forceRejoin = true)
                                vm.showToast("正在重新同步 ZeroTier 节点与入网状态...")
                            } else {
                                AppZeroTierEngine.prewarmNodeOnly()
                            }
                        },
                        onTestPing = {
                            testingZt = true
                            pingRes = null
                            scope.launch {
                                val prof = vm.activeProfile
                                val curSt = kotlinx.coroutines.withContext(kotlinx.coroutines.Dispatchers.IO) {
                                    AppZeroTierEngine.refreshStatus()
                                }
                                if (curSt.phase != "READY") {
                                    pingRes = "内置 ZeroTier 尚未就绪（状态: ${curSt.phase}）"
                                    testingZt = false
                                    return@launch
                                }
                                if (prof.ztRouterIp.isBlank()) {
                                    pingRes = "尚未填写目标路由器 ZeroTier IP，请点上方「配置通道」补全"
                                    testingZt = false
                                    return@launch
                                }
                                AppZeroTierEngine.updateBridgeTarget(prof.ztRouterIp, prof.ztRouterPort)
                                val u = kotlinx.coroutines.withContext(kotlinx.coroutines.Dispatchers.IO) {
                                    AppZeroTierEngine.getReadyBridgeBaseUrl()
                                }
                                if (u == null) {
                                    pingRes = "本地 ZeroTier 代理桥接未就绪，请点击「刷新/重连」"
                                } else {
                                    val (ok, ms) = ZwrtApiClient.probeEndpoint(u, 12000)
                                    pingRes = if (ok) {
                                        "内置 ZeroTier 异地隧道测试通过 (${ms} ms)"
                                    } else {
                                        AppZeroTierEngine.lastBridgeError.ifBlank {
                                            val extra = listOf(ZwrtApiClient.lastProbeError, AppZeroTierEngine.lastBridgeDiag).filter { it.isNotBlank() }.joinToString(" | ")
                                            "访问目标路由器失败${if (extra.isNotBlank()) " ($extra)" else ""}"
                                        }
                                    }
                                }
                                testingZt = false
                            }
                        }
                    )
                } else {
                    OutlinedButton(
                        onClick = { vm.openSub(SubRoute.DevicePairing(editProfileId = vm.activeProfile.id)) },
                        shape = RoundedCornerShape(12.dp),
                        modifier = Modifier.fillMaxWidth()
                    ) {
                        Text("一键为当前路由器开启内置 ZeroTier 异地直连", fontSize = 12.5.sp)
                    }
                }
            }

            // 3. Global Safety Setting
            ZwrtCard {
                ZwrtSwitchRow(
                    title = "高危网络修改启用 30 秒防失联回滚",
                    subtitle = "修改 WAN / LAN / Wi-Fi 断联超时未确认时，路由器自动还原原配置",
                    checked = vm.safeApplyEnabled
                ) { vm.toggleSafeApply(it) }
            }
        }
    }

    pendingDelete?.let { prof ->
        AlertDialog(
            onDismissRequest = { pendingDelete = null },
            title = { Text("移除路由器「${prof.title}」？", fontSize = 16.sp, fontWeight = FontWeight.Bold) },
            text = { Text("仅从手机本地移除此路由器的连接记录与凭证，不会影响路由器本身运行。", fontSize = 13.sp) },
            confirmButton = {
                Button(
                    colors = ButtonDefaults.buttonColors(containerColor = p.err),
                    onClick = {
                        pendingDelete = null
                        vm.deleteRouterProfile(prof.id)
                    }
                ) { Text("确认移除", color = Color.White) }
            },
            dismissButton = { TextButton(onClick = { pendingDelete = null }) { Text("取消") } }
        )
    }
}

// ======================= REUSABLE PAIRING & ZEROTIER UI COMPONENTS =======================

@Composable
private fun StepBadge(num: Int, label: String, current: Boolean, completed: Boolean) {
    val p = LocalZwrtPalette.current
    Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(5.dp)) {
        Box(
            modifier = Modifier
                .size(22.dp)
                .clip(CircleShape)
                .background(
                    when {
                        completed -> p.ok
                        current -> p.brand
                        else -> p.mutedBg
                    }
                ),
            contentAlignment = Alignment.Center
        ) {
            if (completed) {
                Icon(Icons.Rounded.Check, contentDescription = null, tint = Color.White, modifier = Modifier.size(14.dp))
            } else {
                Text(
                    text = "$num",
                    color = if (current) Color.White else p.sub,
                    fontSize = 11.5.sp,
                    fontWeight = FontWeight.Bold
                )
            }
        }
        Text(
            text = label,
            color = if (current || completed) p.text else p.sub,
            fontSize = 12.sp,
            fontWeight = if (current) FontWeight.Bold else FontWeight.Medium
        )
    }
}

@Composable
private fun StepConnector(active: Boolean, modifier: Modifier = Modifier) {
    val p = LocalZwrtPalette.current
    Box(
        modifier = modifier
            .padding(horizontal = 6.dp)
            .height(2.dp)
            .clip(RoundedCornerShape(1.dp))
            .background(if (active) p.ok else p.border)
    )
}

@Composable
private fun EmbeddedZtMiniStatusBanner(status: EmbeddedZtStatus, onCopyNodeId: (String) -> Unit) {
    val p = LocalZwrtPalette.current
    Surface(
        shape = RoundedCornerShape(12.dp),
        color = if (status.phase == "READY") p.okBg else p.warnBg,
        modifier = Modifier.fillMaxWidth()
    ) {
        Column(modifier = Modifier.padding(10.dp), verticalArrangement = Arrangement.spacedBy(4.dp)) {
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically
            ) {
                Text(
                    text = when (status.phase) {
                        "READY" -> "内置 ZeroTier 已就绪 (${status.assignedIp})"
                        "WAITING_AUTH" -> "等待控制台授权节点: ${status.nodeId}"
                        "ERROR" -> status.errorMessage.ifBlank { "内置 ZeroTier 启动异常" }
                        else -> "正在启动内置 ZeroTier 节点..."
                    },
                    color = if (status.phase == "READY") p.ok else p.warn,
                    fontSize = 12.sp,
                    fontWeight = FontWeight.SemiBold,
                    modifier = Modifier.weight(1f)
                )
                if (status.nodeId.isNotBlank()) {
                    Text(
                        text = "复制ID",
                        color = p.brand,
                        fontSize = 12.sp,
                        fontWeight = FontWeight.Bold,
                        modifier = Modifier.clickable { onCopyNodeId(status.nodeId) }
                    )
                }
            }
        }
    }
}

@Composable
private fun EmbeddedZtStatusPanel(
    status: EmbeddedZtStatus,
    pingResult: String?,
    testing: Boolean,
    onCopyNodeId: (String) -> Unit,
    onStartOrRetry: () -> Unit,
    onTestPing: () -> Unit
) {
    val p = LocalZwrtPalette.current
    Surface(
        shape = RoundedCornerShape(14.dp),
        color = p.mutedBg,
        border = BorderStroke(1.dp, p.border),
        modifier = Modifier.fillMaxWidth()
    ) {
        Column(
            modifier = Modifier.padding(12.dp),
            verticalArrangement = Arrangement.spacedBy(8.dp)
        ) {
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically
            ) {
                Column(modifier = Modifier.weight(1f)) {
                    Text("本机内置 ZeroTier 节点 ID", color = p.sub, fontSize = 11.sp)
                    Text(
                        text = status.nodeId.ifBlank { "正在生成/加载..." },
                        color = p.text,
                        fontSize = 15.sp,
                        fontWeight = FontWeight.Bold
                    )
                }
                if (status.nodeId.isNotBlank()) {
                    OutlinedButton(
                        onClick = { onCopyNodeId(status.nodeId) },
                        shape = RoundedCornerShape(999.dp),
                        contentPadding = PaddingValues(horizontal = 11.dp, vertical = 4.dp)
                    ) {
                        Icon(Icons.Rounded.ContentCopy, contentDescription = null, modifier = Modifier.size(14.dp))
                        Spacer(modifier = Modifier.width(4.dp))
                        Text("复制节点 ID", fontSize = 11.5.sp)
                    }
                }
            }

            val (stateTitle, stateSub, stateFg, stateBg) = when (status.phase) {
                "READY" -> Quad(
                    "已授权连通 · 本机虚拟 IP: ${status.assignedIp}",
                    if (status.targetRouterIp.isNotBlank()) {
                        "仅接管本应用至 ${status.targetRouterIp}:${status.targetRouterPort} 的加密连接${if (status.peerMode.isNotBlank()) " (${status.peerMode})" else ""}。"
                    } else {
                        "本机已入网，待自动发现或填写路由器 ZeroTier IP（目标端口 ${status.targetRouterPort}）。"
                    },
                    p.ok, p.okBg
                )
                "WAITING_AUTH" -> Quad(
                    "等待在 ZeroTier 控制台勾选授权",
                    "请登录 my.zerotier.com 或自建控制器，找到节点 ID「${status.nodeId}」勾选 Auth 授权；勾选后此处约 3 秒内自动变绿。",
                    p.warn, p.warnBg
                )
                "NOT_FOUND" -> Quad(
                    "未找到该 ZeroTier 网络",
                    "请核对 16 位 Network ID 是否填写准确。",
                    p.err, p.errBg
                )
                "ERROR" -> Quad(
                    "内置 ZeroTier 引擎异常",
                    status.errorMessage.ifBlank { "启动失败，请点击重试" },
                    p.err, p.errBg
                )
                else -> Quad(
                    "正在连接 ZeroTier 根服务器并拉取网络配置...",
                    "纯用户态 UDP 穿透，不弹出系统 VPN 授权框。",
                    p.brand, p.cardAlt
                )
            }

            Surface(shape = RoundedCornerShape(10.dp), color = stateBg, modifier = Modifier.fillMaxWidth()) {
                Column(modifier = Modifier.padding(10.dp), verticalArrangement = Arrangement.spacedBy(3.dp)) {
                    Text(stateTitle, color = stateFg, fontSize = 12.5.sp, fontWeight = FontWeight.Bold)
                    Text(stateSub, color = p.text, fontSize = 11.5.sp, lineHeight = 16.sp)
                }
            }

            if (!pingResult.isNullOrBlank()) {
                val ok = pingResult.contains("通过")
                Surface(shape = RoundedCornerShape(10.dp), color = if (ok) p.okBg else p.warnBg, modifier = Modifier.fillMaxWidth()) {
                    Text(pingResult, color = if (ok) p.ok else p.warn, fontSize = 12.sp, fontWeight = FontWeight.Medium, modifier = Modifier.padding(10.dp))
                }
            }

            Row(horizontalArrangement = Arrangement.spacedBy(8.dp), modifier = Modifier.fillMaxWidth()) {
                OutlinedButton(
                    onClick = onStartOrRetry,
                    shape = RoundedCornerShape(11.dp),
                    modifier = Modifier.weight(1f)
                ) {
                    Text("刷新/重连", fontSize = 12.sp)
                }
                Button(
                    enabled = status.phase == "READY" && !testing,
                    onClick = onTestPing,
                    shape = RoundedCornerShape(11.dp),
                    colors = ButtonDefaults.buttonColors(containerColor = p.brand),
                    modifier = Modifier.weight(1.3f)
                ) {
                    Text(if (testing) "测速连通中..." else "实测异地 ZeroTier 连通", color = Color.White, fontSize = 12.sp)
                }
            }
        }
    }
}

private data class Quad<A, B, C, D>(val first: A, val second: B, val third: C, val fourth: D)
