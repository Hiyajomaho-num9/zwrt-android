package com.zwrt.mobile.ui.screens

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
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.zwrt.mobile.model.MeshNodeInfo
import com.zwrt.mobile.model.MeshOverviewState
import com.zwrt.mobile.net.ZwrtApiClient
import com.zwrt.mobile.ui.SubRoute
import com.zwrt.mobile.ui.ZwrtViewModel
import com.zwrt.mobile.ui.theme.*
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import org.json.JSONObject
import java.util.Locale

private val MESH_ROLE_LABELS = mapOf(
    "controller" to "主路由 (Controller)",
    "agent_wired" to "有线子路由 (Agent)",
    "agent_wireless" to "无线子路由 (Agent)"
)

private val MESH_THRESH_LABELS = mapOf(
    "-65" to "积极漫游 (-65 dBm)",
    "-70" to "标准均衡 (-70 dBm)",
    "-75" to "稳定连接 (-75 dBm)"
)

private fun meshRssiQuality(dbm: Int): String = when {
    dbm >= -62 -> "信号优"
    dbm >= -72 -> "信号良"
    else -> "信号偏弱"
}

@Composable
internal fun InfoKvRow(label: String, value: String, mono: Boolean = false) {
    val p = LocalZwrtPalette.current
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .padding(horizontal = 18.dp, vertical = 15.dp),
        horizontalArrangement = Arrangement.SpaceBetween,
        verticalAlignment = Alignment.CenterVertically
    ) {
        Text(
            text = label,
            color = p.text,
            fontSize = 14.5.sp,
            fontWeight = FontWeight.Medium
        )
        Text(
            text = value,
            color = p.sub,
            fontSize = 13.5.sp,
            fontFamily = if (mono) FontFamily.Monospace else FontFamily.Default,
            maxLines = 1,
            overflow = TextOverflow.Ellipsis,
            modifier = Modifier.widthIn(max = 200.dp)
        )
    }
}

@Composable
fun MeshSubScreen(vm: ZwrtViewModel) {
    val p = LocalZwrtPalette.current
    val scope = rememberCoroutineScope()
    val locked = !vm.canEditWanAndPon

    var state by remember { mutableStateOf(vm.meshState) }
    var loading by remember { mutableStateOf(true) }
    var busy by remember { mutableStateOf(false) }

    // Multi-level clean navigation stack
    var page by remember { mutableStateOf("root") }
    val pageStack = remember { mutableStateListOf<String>() }

    var curNodeMac by remember { mutableStateOf("") }
    var renameDraft by remember { mutableStateOf("") }
    var nightLedDraft by remember { mutableStateOf(false) }
    var nightStartDraft by remember { mutableStateOf("23:00") }
    var nightEndDraft by remember { mutableStateOf("07:00") }
    var zteAuthModeDraft by remember { mutableStateOf("inherit") }
    var ztePassDraft by remember { mutableStateOf("") }
    var wpsLeft by remember { mutableStateOf(0) }
    var scanning by remember { mutableStateOf(false) }
    var confirmAction by remember { mutableStateOf<String?>(null) }

    fun push(next: String) {
        if (page != next) {
            pageStack.add(page)
            page = next
        }
    }

    fun pop() {
        confirmAction = null
        if (pageStack.isNotEmpty()) {
            page = pageStack.removeAt(pageStack.lastIndex)
        } else {
            vm.closeSub()
        }
    }

    BackHandler(enabled = page != "root" || confirmAction != null) {
        pop()
    }

    suspend fun reloadMesh() {
        runCatching { ZwrtApiClient.fetchMesh(vm.activeProfile) }.onSuccess { m ->
            state = m
            vm.updateMeshState(m)
            wpsLeft = m.wpsRemainingSec
        }
    }

    LaunchedEffect(Unit) {
        loading = true
        reloadMesh()
        loading = false
    }

    // Live WPS 120s countdown tick
    LaunchedEffect(wpsLeft) {
        if (wpsLeft > 0) {
            delay(1000)
            wpsLeft = (wpsLeft - 1).coerceAtLeast(0)
            if (wpsLeft % 8 == 0) {
                reloadMesh()
            }
        }
    }

    fun saveMeshConfig(next: MeshOverviewState, msg: String, popAfter: Boolean = false) {
        val roleOrEnableChanged = next.enabled != state.enabled || (next.enabled && next.role != state.role)
        if (roleOrEnableChanged && locked) {
            vm.showToast("切换组网开关或节点角色需连接本路由器局域网 Wi-Fi")
            return
        }
        if (busy) return
        busy = true
        scope.launch {
            try {
                val res = ZwrtApiClient.saveMesh(vm.activeProfile, next)
                if (res.ok) {
                    state = next
                    vm.updateMeshState(next)
                    if (popAfter) pop()
                    vm.showToast(msg)
                    reloadMesh()
                    vm.refreshAllImmediate()
                } else {
                    vm.showToast("保存失败: ${res.error}")
                }
            } catch (e: Exception) {
                vm.showToast("保存失败: ${e.message}")
            } finally {
                busy = false
            }
        }
    }

    fun runNodeAction(
        node: MeshNodeInfo,
        payload: JSONObject,
        okMsg: String,
        popAfter: Boolean = false
    ) {
        if (busy) return
        busy = true
        scope.launch {
            try {
                payload.put("mac", node.mac)
                payload.put("ip", node.ip)
                payload.put("stack", node.stack)
                val res = ZwrtApiClient.postMeshNodeAction(vm.activeProfile, payload)
                if (res.optBoolean("ok", false)) {
                    if (popAfter) pop()
                    vm.showToast(okMsg)
                    reloadMesh()
                } else {
                    vm.showToast("操作失败: ${res.optString("error", "请求异常")}")
                }
            } catch (e: Exception) {
                vm.showToast("操作失败: ${e.message}")
            } finally {
                busy = false
            }
        }
    }

    val curNode = state.nodes.firstOrNull { it.mac.equals(curNodeMac, ignoreCase = true) }

    Column(modifier = Modifier.fillMaxSize().background(p.bg)) {
        when (page) {
            "pick_role" -> {
                UnifiedNavBar(title = "本机组网角色", onBack = { pop() })
                Column(
                    modifier = Modifier.fillMaxSize().verticalScroll(rememberScrollState()).padding(18.dp),
                    verticalArrangement = Arrangement.spacedBy(14.dp)
                ) {
                    val roles = listOf(
                        Triple("controller", "主路由 (Controller)", "负责拨号上网、统一管理全屋无线参数与子路由拓扑"),
                        Triple("agent_wired", "有线子路由 (Agent)", "通过网线连接主路由扩展覆盖，自动关闭本机 DHCP"),
                        Triple("agent_wireless", "无线子路由 (Agent)", "通过 5G 无线回程中继主路由信号，无需布放网线")
                    )
                    GroupedSurface {
                        roles.forEachIndexed { idx, (k, title, desc) ->
                            if (idx > 0) Divider(color = p.border, thickness = 0.8.dp)
                            RadioOptionRow(
                                title = title,
                                subtitle = desc,
                                selected = state.role == k,
                                onClick = {
                                    saveMeshConfig(state.copy(role = k), "已切换为：$title", popAfter = true)
                                }
                            )
                        }
                    }
                }
            }

            "add" -> {
                UnifiedNavBar(title = "添加子路由", onBack = { pop() })
                Column(
                    modifier = Modifier.fillMaxSize().verticalScroll(rememberScrollState()).padding(18.dp),
                    verticalArrangement = Arrangement.spacedBy(14.dp)
                ) {
                    Surface(
                        shape = RoundedCornerShape(16.dp),
                        color = p.cardAlt,
                        modifier = Modifier.fillMaxWidth()
                    ) {
                        Text(
                            text = "同时支持刷入 ZWRT 的路由器与中兴原厂固件路由器（巡天、问天、晴天、星云等支持 zMesh / EasyMesh 机型）混合接入。",
                            color = p.brand,
                            fontSize = 12.5.sp,
                            lineHeight = 19.sp,
                            modifier = Modifier.padding(16.dp)
                        )
                    }
                    GroupedSurface {
                        SettingNavRow(
                            title = "有线直连组网",
                            valueText = "推荐",
                            subtitle = "网线连接主路由 LAN 口与子路由网口，即插即用自动同步",
                            onClick = { push("add_wired") }
                        )
                        Divider(color = p.border, thickness = 0.8.dp)
                        SettingNavRow(
                            title = "无线按键配对",
                            valueText = "免布线",
                            subtitle = "开启主路由配对窗口后，按下子路由机身 Mesh / WPS 键",
                            onClick = { push("add_wps") }
                        )
                    }
                }
            }

            "add_wired" -> {
                UnifiedNavBar(title = "有线直连组网", onBack = { pop() })
                Column(
                    modifier = Modifier.fillMaxSize().verticalScroll(rememberScrollState()).padding(18.dp),
                    verticalArrangement = Arrangement.spacedBy(16.dp)
                ) {
                    GroupedSurface {
                        Column(
                            modifier = Modifier.padding(18.dp),
                            verticalArrangement = Arrangement.spacedBy(14.dp)
                        ) {
                            Column(verticalArrangement = Arrangement.spacedBy(4.dp)) {
                                Text("第一步：准备子路由", color = p.text, fontSize = 14.5.sp, fontWeight = FontWeight.SemiBold)
                                Text(
                                    "将 ZWRT 子路由或中兴原厂子路由通电启动（中兴原厂子路由保持未配置出厂状态或设为从路由模式）。",
                                    color = p.sub, fontSize = 12.5.sp, lineHeight = 18.sp
                                )
                            }
                            Divider(color = p.border, thickness = 0.8.dp)
                            Column(verticalArrangement = Arrangement.spacedBy(4.dp)) {
                                Text("第二步：连接回程网线", color = p.text, fontSize = 14.5.sp, fontWeight = FontWeight.SemiBold)
                                Text(
                                    "使用网线将本主路由的任意 LAN 口连接至子路由的 WAN 口或网口盲插口。",
                                    color = p.sub, fontSize = 12.5.sp, lineHeight = 18.sp
                                )
                            }
                            Divider(color = p.border, thickness = 0.8.dp)
                            Column(verticalArrangement = Arrangement.spacedBy(4.dp)) {
                                Text("第三步：自动同步纳管", color = p.text, fontSize = 14.5.sp, fontWeight = FontWeight.SemiBold)
                                Text(
                                    "主路由检测到 IEEE 1905.1 握手帧后，约 30 秒内自动下发无线名称与密码，子路由指示灯转为常亮即组网完成。",
                                    color = p.sub, fontSize = 12.5.sp, lineHeight = 18.sp
                                )
                            }
                        }
                    }

                    Button(
                        onClick = {
                            if (!scanning) {
                                scanning = true
                                scope.launch {
                                    try {
                                        val res = ZwrtApiClient.postMeshScan(vm.activeProfile)
                                        reloadMesh()
                                        vm.showToast("扫描完成，当前在线子路由 ${res.nodes.size} 台")
                                    } catch (e: Exception) {
                                        vm.showToast("扫描失败: ${e.message}")
                                    } finally {
                                        scanning = false
                                    }
                                }
                            }
                        },
                        enabled = !scanning,
                        shape = RoundedCornerShape(16.dp),
                        colors = ButtonDefaults.buttonColors(containerColor = p.brand),
                        modifier = Modifier.fillMaxWidth().height(48.dp)
                    ) {
                        Text(if (scanning) "正在扫描有线回程链路..." else "立即扫描新接入节点", color = Color.White, fontSize = 14.5.sp, fontWeight = FontWeight.Medium)
                    }
                }
            }

            "add_wps" -> {
                UnifiedNavBar(title = "无线按键配对", onBack = { pop() })
                Column(
                    modifier = Modifier.fillMaxSize().verticalScroll(rememberScrollState()).padding(18.dp),
                    verticalArrangement = Arrangement.spacedBy(16.dp)
                ) {
                    GroupedSurface {
                        Column(
                            modifier = Modifier.fillMaxWidth().padding(24.dp),
                            horizontalAlignment = Alignment.CenterHorizontally,
                            verticalArrangement = Arrangement.spacedBy(16.dp)
                        ) {
                            val active = wpsLeft > 0
                            Box(
                                modifier = Modifier
                                    .size(116.dp)
                                    .clip(CircleShape)
                                    .background(if (active) p.cardAlt else p.mutedBg),
                                contentAlignment = Alignment.Center
                            ) {
                                Column(horizontalAlignment = Alignment.CenterHorizontally) {
                                    Text(
                                        text = if (active) "${wpsLeft}s" else "120s",
                                        color = if (active) p.brand else p.text,
                                        fontSize = 26.sp,
                                        fontWeight = FontWeight.Bold,
                                        fontFamily = FontFamily.Monospace
                                    )
                                    Text(
                                        text = if (active) "正在等待配对" else "配对窗口就绪",
                                        color = p.sub,
                                        fontSize = 11.5.sp
                                    )
                                }
                            }
                            Text(
                                text = if (wpsLeft > 0) {
                                    "请立即长按子路由机身上的「Mesh」或「WPS」实体按键约 2 秒，等待子路由指示灯快闪变为常亮。"
                                } else {
                                    "配对时请将子路由放置在主路由 3 米范围内通电，配对成功后再移至目标房间即可。"
                                },
                                color = p.sub,
                                fontSize = 12.5.sp,
                                lineHeight = 19.sp,
                                textAlign = TextAlign.Center
                            )
                            Button(
                                onClick = {
                                    if (!busy) {
                                        busy = true
                                        scope.launch {
                                            try {
                                                val act = if (wpsLeft > 0) "stop" else "start"
                                                val left = ZwrtApiClient.postMeshWps(vm.activeProfile, act)
                                                wpsLeft = left
                                                vm.showToast(if (act == "start") "已开启 120 秒无线配对窗口" else "已停止无线配对广播")
                                            } catch (e: Exception) {
                                                vm.showToast("操作失败: ${e.message}")
                                            } finally {
                                                busy = false
                                            }
                                        }
                                    }
                                },
                                enabled = !busy,
                                shape = RoundedCornerShape(16.dp),
                                colors = ButtonDefaults.buttonColors(containerColor = if (wpsLeft > 0) p.warn else p.brand),
                                modifier = Modifier.fillMaxWidth().height(48.dp)
                            ) {
                                Text(
                                    text = if (wpsLeft > 0) "停止配对广播" else "开启无线配对窗口",
                                    color = Color.White,
                                    fontSize = 14.5.sp,
                                    fontWeight = FontWeight.Medium
                                )
                            }
                        }
                    }
                }
            }

            "roam_cfg" -> {
                UnifiedNavBar(
                    title = "漫游与频段引导",
                    onBack = { pop() },
                    rightText = if (busy) "保存中" else "保存",
                    rightEnabled = !busy,
                    onRightClick = { saveMeshConfig(state, "漫游策略已更新", popAfter = true) }
                )
                Column(
                    modifier = Modifier.fillMaxSize().verticalScroll(rememberScrollState()).padding(18.dp),
                    verticalArrangement = Arrangement.spacedBy(14.dp)
                ) {
                    GroupedSurface {
                        SettingSwitchRow(
                            title = "802.11k/v/r 快速漫游",
                            subtitle = "向移动终端下发邻区信道表，缩短跨房间漫游切换耗时",
                            checked = state.kvrRoam,
                            onCheckedChange = { state = state.copy(kvrRoam = it) }
                        )
                        Divider(color = p.border, thickness = 0.8.dp)
                        SettingSwitchRow(
                            title = "双频优选引导",
                            subtitle = "优先引导近距离终端连接高速 5G 频段",
                            checked = state.bandSteering,
                            onCheckedChange = { state = state.copy(bandSteering = it) }
                        )
                        Divider(color = p.border, thickness = 0.8.dp)
                        SettingNavRow(
                            title = "漫游切换阈值",
                            valueText = MESH_THRESH_LABELS[state.roamThresh] ?: "标准均衡 (-70 dBm)",
                            onClick = { push("pick_thresh") }
                        )
                    }
                }
            }

            "pick_thresh" -> {
                UnifiedNavBar(title = "漫游切换阈值", onBack = { pop() })
                Column(
                    modifier = Modifier.fillMaxSize().verticalScroll(rememberScrollState()).padding(18.dp),
                    verticalArrangement = Arrangement.spacedBy(14.dp)
                ) {
                    val opts = listOf(
                        Triple("-65", "积极漫游 (-65 dBm)", "节点密集户型推荐，信号轻度衰减即提前切换"),
                        Triple("-70", "标准均衡 (-70 dBm)", "兼顾连接稳定性与漫游及时性"),
                        Triple("-75", "稳定连接 (-75 dBm)", "节点间距较大时推荐，避免临界区域反复切换")
                    )
                    GroupedSurface {
                        opts.forEachIndexed { idx, (k, t, d) ->
                            if (idx > 0) Divider(color = p.border, thickness = 0.8.dp)
                            RadioOptionRow(
                                title = t,
                                subtitle = d,
                                selected = state.roamThresh == k,
                                onClick = {
                                    state = state.copy(roamThresh = k)
                                    pop()
                                }
                            )
                        }
                    }
                }
            }

            "backhaul_cfg" -> {
                UnifiedNavBar(
                    title = "回程链路设置",
                    onBack = { pop() },
                    rightText = if (busy) "保存中" else "保存",
                    rightEnabled = !busy,
                    onRightClick = { saveMeshConfig(state, "回程链路策略已更新", popAfter = true) }
                )
                Column(
                    modifier = Modifier.fillMaxSize().verticalScroll(rememberScrollState()).padding(18.dp),
                    verticalArrangement = Arrangement.spacedBy(14.dp)
                ) {
                    GroupedSurface {
                        SettingSwitchRow(
                            title = "有线子路由即插自动纳管",
                            subtitle = "检测到网口接入新节点时自动完成桥接与无线参数同步",
                            checked = state.autoAdopt,
                            onCheckedChange = { state = state.copy(autoAdopt = it) }
                        )
                        Divider(color = p.border, thickness = 0.8.dp)
                        SettingNavRow(
                            title = "无线回程频段偏好",
                            valueText = if (state.backhaulBand == "5g") "优先 5G 高速频段" else "自动优选频段",
                            onClick = { push("pick_bh_band") }
                        )
                    }
                }
            }

            "pick_bh_band" -> {
                UnifiedNavBar(title = "无线回程频段偏好", onBack = { pop() })
                Column(
                    modifier = Modifier.fillMaxSize().verticalScroll(rememberScrollState()).padding(18.dp)
                ) {
                    GroupedSurface {
                        RadioOptionRow(
                            title = "优先 5G 高速频段",
                            subtitle = "保障子路由无线回程吞吐速率与低时延",
                            selected = state.backhaulBand == "5g",
                            onClick = { state = state.copy(backhaulBand = "5g"); pop() }
                        )
                        Divider(color = p.border, thickness = 0.8.dp)
                        RadioOptionRow(
                            title = "自动优选频段",
                            subtitle = "远距离穿墙时允许自动回退至 2.4G 频段保活",
                            selected = state.backhaulBand != "5g",
                            onClick = { state = state.copy(backhaulBand = "auto"); pop() }
                        )
                    }
                }
            }

            "node_detail" -> {
                val nd = curNode
                if (nd == null) {
                    LaunchedEffect(Unit) { pop() }
                } else {
                    val isZte = nd.stack == "zte_stock"
                    val nodeClients = vm.clients.filter { cl ->
                        cl.online && state.clientNodeMap[cl.mac.uppercase(Locale.US)] == nd.name
                    }
                    val bhModeTxt = if (nd.backhaul == "wired") "有线回程" else "5G 无线回程"
                    val bhQualTxt = if (nd.backhaul == "wired") {
                        "${nd.bhRate.ifBlank { "1 Gbps" }} 全双工"
                    } else {
                        "${nd.rssiDbm} dBm · ${nd.bhRate.ifBlank { "1201 Mbps" }} (${meshRssiQuality(nd.rssiDbm)})"
                    }
                    val nightTxt = if (nd.nightLed) "${nd.nightStart} - ${nd.nightEnd}" else "未开启"
                    val zteAuthTxt = if (nd.authMode == "custom") "独立密码 (已认证)" else "同主路由密码"

                    UnifiedNavBar(title = nd.name, onBack = { pop() })
                    Column(
                        modifier = Modifier.fillMaxSize().verticalScroll(rememberScrollState()).padding(18.dp),
                        verticalArrangement = Arrangement.spacedBy(14.dp)
                    ) {
                        GroupedSurface {
                            Row(
                                modifier = Modifier.fillMaxWidth().padding(horizontal = 18.dp, vertical = 14.dp),
                                horizontalArrangement = Arrangement.SpaceBetween,
                                verticalAlignment = Alignment.CenterVertically
                            ) {
                                Text(
                                    text = nd.model.ifBlank { "Mesh 子路由" },
                                    color = p.text,
                                    fontSize = 15.sp,
                                    fontWeight = FontWeight.SemiBold,
                                    maxLines = 1,
                                    overflow = TextOverflow.Ellipsis,
                                    modifier = Modifier.weight(1f).padding(end = 8.dp)
                                )
                                StatusPill(
                                    text = if (isZte) "中兴原厂协议" else "ZWRT 原生级联",
                                    fg = if (isZte) p.warn else p.brand,
                                    bg = if (isZte) p.warnBg else p.cardAlt
                                )
                            }
                            Divider(color = p.border, thickness = 0.8.dp)
                            InfoKvRow("回程方式", bhModeTxt)
                            Divider(color = p.border, thickness = 0.8.dp)
                            InfoKvRow("链路质量", bhQualTxt, mono = true)
                            Divider(color = p.border, thickness = 0.8.dp)
                            InfoKvRow("节点 IP 地址", nd.ip.ifBlank { "待获取" }, mono = true)
                            Divider(color = p.border, thickness = 0.8.dp)
                            InfoKvRow("物理地址", nd.mac, mono = true)
                            if (nd.fwVer.isNotBlank()) {
                                Divider(color = p.border, thickness = 0.8.dp)
                                InfoKvRow("固件版本", nd.fwVer)
                            }
                        }

                        GroupedSurface {
                            SettingNavRow(
                                title = "下挂连网终端",
                                valueText = "${maxOf(nodeClients.size, nd.attachedClients)} 台在线",
                                onClick = { push("node_clients") }
                            )
                        }

                        GroupedSurface {
                            SettingNavRow(
                                title = "节点位置名称",
                                valueText = nd.name,
                                onClick = {
                                    renameDraft = nd.name
                                    push("node_rename")
                                }
                            )
                            Divider(color = p.border, thickness = 0.8.dp)
                            SettingSwitchRow(
                                title = "面板指示灯",
                                checked = nd.ledOn,
                                onCheckedChange = { nextLed ->
                                    runNodeAction(
                                        nd,
                                        JSONObject().put("action", "led").put("led_on", nextLed),
                                        if (nextLed) "已开启子路由指示灯" else "已关闭子路由指示灯"
                                    )
                                }
                            )
                            Divider(color = p.border, thickness = 0.8.dp)
                            SettingNavRow(
                                title = "夜间自动熄灯",
                                valueText = nightTxt,
                                onClick = {
                                    nightLedDraft = nd.nightLed
                                    nightStartDraft = nd.nightStart.ifBlank { "23:00" }
                                    nightEndDraft = nd.nightEnd.ifBlank { "07:00" }
                                    push("node_night_led")
                                }
                            )
                            if (isZte) {
                                Divider(color = p.border, thickness = 0.8.dp)
                                SettingNavRow(
                                    title = "原厂管理凭证",
                                    valueText = zteAuthTxt,
                                    onClick = {
                                        zteAuthModeDraft = nd.authMode
                                        ztePassDraft = ""
                                        push("node_zte_auth")
                                    }
                                )
                            }
                        }

                        GroupedSurface {
                            SettingNavRow(
                                title = "重启该子路由",
                                valueText = "",
                                titleColor = p.brand,
                                onClick = { confirmAction = "reboot" }
                            )
                            Divider(color = p.border, thickness = 0.8.dp)
                            SettingNavRow(
                                title = "从组网中移除",
                                valueText = "",
                                titleColor = p.err,
                                onClick = { confirmAction = "remove" }
                            )
                        }
                    }

                    if (confirmAction != null) {
                        val isReboot = confirmAction == "reboot"
                        AlertDialog(
                            onDismissRequest = { confirmAction = null },
                            title = { Text(if (isReboot) "重启 ${nd.name}" else "移除 ${nd.name}", fontSize = 16.sp, fontWeight = FontWeight.SemiBold) },
                            text = {
                                Text(
                                    text = if (isReboot) {
                                        "重启期间挂载在该节点的无线终端将自动漫游切换至主网关或其他邻近节点。"
                                    } else {
                                        "移除后该节点将解除组网绑定，如需再次加入请重新配对。"
                                    },
                                    fontSize = 13.5.sp,
                                    color = p.sub,
                                    lineHeight = 20.sp
                                )
                            },
                            confirmButton = {
                                Button(
                                    onClick = {
                                        confirmAction = null
                                        runNodeAction(
                                            nd,
                                            JSONObject().put("action", if (isReboot) "reboot" else "remove"),
                                            if (isReboot) "已下发重启指令" else "已移除该子路由",
                                            popAfter = !isReboot
                                        )
                                    },
                                    colors = ButtonDefaults.buttonColors(containerColor = if (isReboot) p.brand else p.err)
                                ) {
                                    Text(if (isReboot) "确认重启" else "确认移除", color = Color.White)
                                }
                            },
                            dismissButton = {
                                TextButton(onClick = { confirmAction = null }) { Text("取消", color = p.sub) }
                            }
                        )
                    }
                }
            }

            "node_clients" -> {
                val nd = curNode
                val list = if (nd != null) {
                    vm.clients.filter { it.online && state.clientNodeMap[it.mac.uppercase(Locale.US)] == nd.name }
                } else emptyList()
                UnifiedNavBar(title = "${nd?.name ?: "子路由"} · 下挂终端", onBack = { pop() })
                Column(
                    modifier = Modifier.fillMaxSize().verticalScroll(rememberScrollState()).padding(18.dp),
                    verticalArrangement = Arrangement.spacedBy(14.dp)
                ) {
                    GroupedSurface {
                        if (list.isEmpty()) {
                            Text(
                                text = "当前暂无终端挂载在该节点",
                                color = p.sub,
                                fontSize = 13.sp,
                                textAlign = TextAlign.Center,
                                modifier = Modifier.fillMaxWidth().padding(vertical = 32.dp)
                            )
                        } else {
                            list.forEachIndexed { idx, cl ->
                                if (idx > 0) Divider(color = p.border, thickness = 0.8.dp)
                                SettingNavRow(
                                    title = cl.name,
                                    valueText = cl.band,
                                    subtitle = cl.ip,
                                    onClick = { vm.openSub(SubRoute.ClientDetail(cl.mac)) }
                                )
                            }
                        }
                    }
                }
            }

            "node_rename" -> {
                val nd = curNode
                val rooms = listOf("客厅子路由", "主卧子路由", "次卧子路由", "书房子路由", "儿童房子路由", "餐厅子路由")
                UnifiedNavBar(
                    title = "节点位置名称",
                    onBack = { pop() },
                    rightText = if (busy) "保存中" else "保存",
                    rightEnabled = !busy && renameDraft.isNotBlank(),
                    onRightClick = {
                        if (nd != null) {
                            runNodeAction(
                                nd,
                                JSONObject().put("action", "rename").put("name", renameDraft.trim()),
                                "节点名称已更新",
                                popAfter = true
                            )
                        }
                    }
                )
                Column(
                    modifier = Modifier.fillMaxSize().verticalScroll(rememberScrollState()).padding(18.dp),
                    verticalArrangement = Arrangement.spacedBy(14.dp)
                ) {
                    GroupedSurface {
                        Column(modifier = Modifier.padding(18.dp)) {
                            ZwrtTextField(label = "自定义位置名称", value = renameDraft, onValueChange = { renameDraft = it })
                        }
                    }
                    Text("常用位置快捷选择", color = p.sub, fontSize = 12.5.sp, modifier = Modifier.padding(horizontal = 4.dp))
                    GroupedSurface {
                        rooms.forEachIndexed { idx, rm ->
                            if (idx > 0) Divider(color = p.border, thickness = 0.8.dp)
                            RadioOptionRow(title = rm, selected = renameDraft == rm, onClick = { renameDraft = rm })
                        }
                    }
                }
            }

            "node_night_led" -> {
                val nd = curNode
                UnifiedNavBar(
                    title = "夜间自动熄灯",
                    onBack = { pop() },
                    rightText = if (busy) "保存中" else "保存",
                    rightEnabled = !busy,
                    onRightClick = {
                        if (nd != null) {
                            runNodeAction(
                                nd,
                                JSONObject()
                                    .put("action", "night_led")
                                    .put("night_led", nightLedDraft)
                                    .put("night_start", nightStartDraft.trim())
                                    .put("night_end", nightEndDraft.trim()),
                                "夜间熄灯计划已保存",
                                popAfter = true
                            )
                        }
                    }
                )
                Column(
                    modifier = Modifier.fillMaxSize().verticalScroll(rememberScrollState()).padding(18.dp),
                    verticalArrangement = Arrangement.spacedBy(14.dp)
                ) {
                    GroupedSurface {
                        SettingSwitchRow(
                            title = "定时关闭指示灯",
                            subtitle = "夜间睡眠时段自动熄灭子路由面板状态灯",
                            checked = nightLedDraft,
                            onCheckedChange = { nightLedDraft = it }
                        )
                    }
                    if (nightLedDraft) {
                        GroupedSurface {
                            Column(
                                modifier = Modifier.padding(18.dp),
                                verticalArrangement = Arrangement.spacedBy(14.dp)
                            ) {
                                ZwrtTextField(label = "熄灯开始时间 (HH:mm)", value = nightStartDraft, onValueChange = { nightStartDraft = it })
                                ZwrtTextField(label = "恢复亮灯时间 (HH:mm)", value = nightEndDraft, onValueChange = { nightEndDraft = it })
                            }
                        }
                    }
                }
            }

            "node_zte_auth" -> {
                val nd = curNode
                UnifiedNavBar(
                    title = "原厂管理凭证",
                    onBack = { pop() },
                    rightText = if (busy) "验证中" else "验证保存",
                    rightEnabled = !busy,
                    onRightClick = {
                        if (nd != null) {
                            runNodeAction(
                                nd,
                                JSONObject()
                                    .put("action", "zte_auth")
                                    .put("auth_mode", zteAuthModeDraft)
                                    .put("custom_pass", ztePassDraft),
                                "原厂子路由凭证已更新",
                                popAfter = true
                            )
                        }
                    }
                )
                Column(
                    modifier = Modifier.fillMaxSize().verticalScroll(rememberScrollState()).padding(18.dp),
                    verticalArrangement = Arrangement.spacedBy(14.dp)
                ) {
                    Surface(shape = RoundedCornerShape(16.dp), color = p.mutedBg, modifier = Modifier.fillMaxWidth()) {
                        Text(
                            text = "主网关通过局域网直连中兴原厂协议管理该节点的指示灯、改名与重启，无需安装官方应用或登录云端账号。",
                            color = p.sub,
                            fontSize = 12.5.sp,
                            lineHeight = 19.sp,
                            modifier = Modifier.padding(16.dp)
                        )
                    }
                    GroupedSurface {
                        RadioOptionRow(
                            title = "与主路由管理密码一致",
                            subtitle = "组网自动同步密码的原厂子路由默认使用此项",
                            selected = zteAuthModeDraft != "custom",
                            onClick = { zteAuthModeDraft = "inherit" }
                        )
                        Divider(color = p.border, thickness = 0.8.dp)
                        RadioOptionRow(
                            title = "使用独立管理密码",
                            subtitle = "子路由单独设置过后台管理密码时选择此项",
                            selected = zteAuthModeDraft == "custom",
                            onClick = { zteAuthModeDraft = "custom" }
                        )
                    }
                    if (zteAuthModeDraft == "custom") {
                        GroupedSurface {
                            Column(modifier = Modifier.padding(18.dp)) {
                                ZwrtTextField(
                                    label = "子路由后台管理密码",
                                    value = ztePassDraft,
                                    onValueChange = { ztePassDraft = it },
                                    isPassword = true
                                )
                            }
                        }
                    }
                }
            }

            else -> {
                // Root: Mesh 组网主页
                val ov = vm.overview
                val roamSummary = if (state.kvrRoam) "802.11k/v · ${state.roamThresh} dBm" else "标准切换"
                val bhSummary = "${if (state.autoAdopt) "有线自动纳管" else "手动纳管"} · ${if (state.backhaulBand == "5g") "5G 优先" else "自动频段"}"
                val mainClientCount = vm.clients.count { cl ->
                    cl.online && !state.clientNodeMap.containsKey(cl.mac.uppercase(Locale.US))
                }

                UnifiedNavBar(
                    title = "Mesh 组网",
                    onBack = { vm.closeSub() },
                    rightText = if (state.enabled && state.role == "controller") "添加节点" else null,
                    onRightClick = { push("add") }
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
                        if (locked) {
                            WifiOnlyLockBanner("Mesh 组网开关与角色切换")
                        }

                        GroupedSurface {
                            SettingSwitchRow(
                                title = "启用 Mesh 组网",
                                subtitle = "基于 IEEE 1905.1 标准，兼容 ZWRT 与中兴原厂 zMesh 子路由",
                                checked = state.enabled,
                                enabled = !busy && !locked,
                                onCheckedChange = { nextEn ->
                                    saveMeshConfig(
                                        state.copy(enabled = nextEn),
                                        if (nextEn) "Mesh 组网已开启" else "Mesh 组网已关闭"
                                    )
                                }
                            )
                            if (state.enabled) {
                                Divider(color = p.border, thickness = 0.8.dp)
                                SettingNavRow(
                                    title = "本机组网角色",
                                    valueText = MESH_ROLE_LABELS[state.role] ?: "主路由 (Controller)",
                                    onClick = { push("pick_role") }
                                )
                            }
                        }

                        if (state.enabled && state.role == "controller") {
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
                                        Text("组网拓扑", color = p.text, fontSize = 14.5.sp, fontWeight = FontWeight.SemiBold)
                                        StatusPill("${state.nodes.size + 1} 台节点在线", p.ok, p.okBg)
                                    }

                                    // Controller Root Node
                                    Surface(
                                        shape = RoundedCornerShape(14.dp),
                                        color = p.cardAlt,
                                        border = BorderStroke(1.dp, p.brand.copy(alpha = 0.25f)),
                                        modifier = Modifier.fillMaxWidth()
                                    ) {
                                        Row(
                                            modifier = Modifier.padding(14.dp),
                                            verticalAlignment = Alignment.CenterVertically,
                                            horizontalArrangement = Arrangement.spacedBy(12.dp)
                                        ) {
                                            Box(
                                                modifier = Modifier
                                                    .size(40.dp)
                                                    .clip(RoundedCornerShape(12.dp))
                                                    .background(Brush.linearGradient(listOf(p.brandDark, p.brand))),
                                                contentAlignment = Alignment.Center
                                            ) {
                                                Icon(Icons.Rounded.Router, contentDescription = null, tint = Color.White, modifier = Modifier.size(20.dp))
                                            }
                                            Column(modifier = Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(3.dp)) {
                                                Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                                                    Text(
                                                        text = ov.model.ifBlank { "ZWRT 主网关" },
                                                        color = p.text,
                                                        fontSize = 14.5.sp,
                                                        fontWeight = FontWeight.SemiBold,
                                                        maxLines = 1,
                                                        overflow = TextOverflow.Ellipsis,
                                                        modifier = Modifier.weight(1f, fill = false)
                                                    )
                                                    StatusPill("主网关", Color.White, p.brand)
                                                }
                                                Text(
                                                    text = "${ov.lanIp} · 挂载 $mainClientCount 台终端",
                                                    color = p.sub,
                                                    fontSize = 12.sp,
                                                    fontFamily = FontFamily.Monospace
                                                )
                                            }
                                        }
                                    }

                                    // Child Nodes Tree
                                    if (state.nodes.isEmpty()) {
                                        Surface(
                                            shape = RoundedCornerShape(14.dp),
                                            color = p.mutedBg,
                                            modifier = Modifier.fillMaxWidth()
                                        ) {
                                            Text(
                                                text = "暂未发现已接入子路由，可点击右上角「添加节点」通过有线直连或按键配对加入。",
                                                color = p.sub,
                                                fontSize = 12.5.sp,
                                                lineHeight = 19.sp,
                                                modifier = Modifier.padding(16.dp)
                                            )
                                        }
                                    } else {
                                        Column(
                                            modifier = Modifier.padding(start = 12.dp),
                                            verticalArrangement = Arrangement.spacedBy(10.dp)
                                        ) {
                                            state.nodes.forEach { nd ->
                                                val isZte = nd.stack == "zte_stock"
                                                val bhTxt = if (nd.backhaul == "wired") {
                                                    "有线回程 · ${nd.bhRate.ifBlank { "1 Gbps" }}"
                                                } else {
                                                    "5G 无线回程 · ${nd.rssiDbm} dBm (${meshRssiQuality(nd.rssiDbm)})"
                                                }
                                                Surface(
                                                    shape = RoundedCornerShape(14.dp),
                                                    color = p.mutedBg,
                                                    modifier = Modifier
                                                        .fillMaxWidth()
                                                        .clip(RoundedCornerShape(14.dp))
                                                        .clickable {
                                                            curNodeMac = nd.mac
                                                            push("node_detail")
                                                        }
                                                ) {
                                                    Row(
                                                        modifier = Modifier.padding(14.dp),
                                                        verticalAlignment = Alignment.CenterVertically,
                                                        horizontalArrangement = Arrangement.SpaceBetween
                                                    ) {
                                                        Column(
                                                            modifier = Modifier.weight(1f).padding(end = 8.dp),
                                                            verticalArrangement = Arrangement.spacedBy(3.dp)
                                                        ) {
                                                            Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                                                                Text(nd.name, color = p.text, fontSize = 14.sp, fontWeight = FontWeight.SemiBold)
                                                                StatusPill(
                                                                    text = if (isZte) "中兴原厂" else "ZWRT",
                                                                    fg = if (isZte) p.warn else p.brand,
                                                                    bg = if (isZte) p.warnBg else p.cardAlt
                                                                )
                                                            }
                                                            Text(bhTxt, color = p.sub, fontSize = 12.sp)
                                                            Text(
                                                                text = "${nd.ip.ifBlank { nd.mac }} · 挂载 ${nd.attachedClients} 台终端",
                                                                color = p.sub,
                                                                fontSize = 11.5.sp,
                                                                fontFamily = FontFamily.Monospace
                                                            )
                                                        }
                                                        Icon(Icons.Rounded.ChevronRight, contentDescription = null, tint = p.sub, modifier = Modifier.size(18.dp))
                                                    }
                                                }
                                            }
                                        }
                                    }
                                }
                            }

                            GroupedSurface {
                                SettingNavRow(
                                    title = "漫游与频段引导",
                                    valueText = roamSummary,
                                    onClick = { push("roam_cfg") }
                                )
                                Divider(color = p.border, thickness = 0.8.dp)
                                SettingNavRow(
                                    title = "回程链路设置",
                                    valueText = bhSummary,
                                    onClick = { push("backhaul_cfg") }
                                )
                            }
                        } else if (state.enabled) {
                            GroupedSurface {
                                Column(modifier = Modifier.padding(18.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
                                    Text("当前处于子路由从属模式", color = p.text, fontSize = 14.5.sp, fontWeight = FontWeight.SemiBold)
                                    Text(
                                        "本机将自动关闭本地 DHCP 服务并同步上级主网关下发的无线配置与漫游策略。",
                                        color = p.sub,
                                        fontSize = 12.5.sp,
                                        lineHeight = 19.sp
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
