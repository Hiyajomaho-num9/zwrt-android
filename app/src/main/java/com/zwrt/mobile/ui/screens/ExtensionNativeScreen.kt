package com.zwrt.mobile.ui.screens

import androidx.activity.compose.BackHandler
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.rounded.OpenInNew
import androidx.compose.material.icons.rounded.*
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.PasswordVisualTransformation
import androidx.compose.ui.text.input.VisualTransformation
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.zwrt.mobile.model.*
import com.zwrt.mobile.net.ZwrtApiClient
import com.zwrt.mobile.ui.SubRoute
import com.zwrt.mobile.ui.ZwrtViewModel
import com.zwrt.mobile.ui.theme.LocalZwrtPalette
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch

@Composable
fun ExtensionNativeSubScreen(
    vm: ZwrtViewModel,
    pluginId: String,
    initialTitle: String,
    fallbackLuciPath: String = "",
    fallbackWebPort: Int = 0
) {
    val p = LocalZwrtPalette.current
    val scope = rememberCoroutineScope()

    var loading by remember { mutableStateOf(true) }
    var saving by remember { mutableStateOf(false) }
    var acting by remember { mutableStateOf(false) }
    var errorMsg by remember { mutableStateOf("") }
    var detail by remember { mutableStateOf<ExtensionDetailPayload?>(null) }

    // PassWall 2 mutable UCI form state
    var pwEnabled by remember { mutableStateOf(true) }
    var pwNode by remember { mutableStateOf("") }
    var pwLocalhostProxy by remember { mutableStateOf(true) }
    var pwClientProxy by remember { mutableStateOf(true) }
    var pwRemoteDns by remember { mutableStateOf("1.1.1.1") }
    var pwShuntMap by remember { mutableStateOf<Map<String, String>>(emptyMap()) }
    var pwProbing by remember { mutableStateOf(false) }
    var pwProbeRes by remember { mutableStateOf<PasswallConnectivityResult?>(null) }

    // Node picker dialog state: null = closed, "__main__" = main node, else shunt rule key
    var pickerTargetKey by remember { mutableStateOf<String?>(null) }
    var pickerSearch by remember { mutableStateOf("") }

    // Gately mutable UCI form state
    var gatelyUciPort by remember { mutableStateOf("") }
    var gatelyUciSafePath by remember { mutableStateOf("") }

    // Declarative UCI form mutable state
    var formValues by remember { mutableStateOf<Map<String, String>>(emptyMap()) }
    val revealedPasswords = remember { mutableStateMapOf<String, Boolean>() }

    fun hydrateFromDetail(d: ExtensionDetailPayload) {
        detail = d
        d.passwall?.let { pw ->
            pwEnabled = pw.enabled
            pwNode = pw.node
            pwLocalhostProxy = pw.localhostProxy
            pwClientProxy = pw.clientProxy
            pwRemoteDns = pw.remoteDns
            pwShuntMap = pw.shuntRules.associate { it.key to it.value }
        }
        d.gately?.let { gt ->
            gatelyUciPort = gt.uciPort
            gatelyUciSafePath = gt.uciSafePath
        }
        d.uciForm?.let { fm ->
            formValues = fm.fields.associate { it.key to it.value }
        }
    }

    suspend fun reloadDetail(silent: Boolean = false) {
        if (!silent) loading = true
        errorMsg = ""
        runCatching {
            ZwrtApiClient.fetchExtensionDetail(vm.activeProfile, pluginId)
        }.onSuccess { d ->
            hydrateFromDetail(d)
        }.onFailure { e ->
            errorMsg = "读取 UCI 配置失败: ${e.message ?: e.javaClass.simpleName}"
        }
        loading = false
    }

    LaunchedEffect(pluginId, vm.activeProfile.id) {
        reloadDetail(silent = false)
    }

    BackHandler(enabled = true) {
        vm.closeSub()
    }

    val cur = detail
    val resolvedTitle = cur?.name?.ifBlank { initialTitle } ?: initialTitle.ifBlank { pluginId }
    val resolvedLuciPath = cur?.luciPath?.ifBlank { fallbackLuciPath }
        ?: fallbackLuciPath.ifBlank { "/cgi-bin/luci/admin/services/$pluginId" }
    val resolvedWebPort = cur?.webPort?.takeIf { it > 0 } ?: fallbackWebPort

    fun openWebFallback(standalone: Boolean = false) {
        val sp = cur?.webPath?.ifBlank { "/" } ?: "/"
        vm.openSub(
            SubRoute.LuciWeb(
                title = resolvedTitle,
                luciPath = resolvedLuciPath,
                webPort = resolvedWebPort,
                initialStandalone = standalone && resolvedWebPort > 0,
                standalonePath = sp
            )
        )
    }

    fun triggerServiceAction(act: String) {
        scope.launch {
            acting = true
            runCatching {
                ZwrtApiClient.runExtensionAction(vm.activeProfile, pluginId, act)
            }.onSuccess { res ->
                val msg = res.optString("message", "操作已执行")
                vm.showToast(msg)
                delay(900)
                reloadDetail(silent = true)
            }.onFailure { e ->
                vm.showToast("操作失败: ${e.message}")
            }
            acting = false
        }
    }

    fun formatMem(rssKb: Long): String {
        if (rssKb <= 0L) return ""
        return if (rssKb >= 1024L) String.format("%.1f MB", rssKb / 1024.0) else "${rssKb} KB"
    }

    Column(modifier = Modifier.fillMaxSize().background(p.bg)) {
        // Top Header Bar
        Surface(color = p.card, shadowElevation = 1.dp) {
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(horizontal = 6.dp, vertical = 7.dp),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.SpaceBetween
            ) {
                IconButton(onClick = { vm.closeSub() }) {
                    Icon(Icons.Rounded.ChevronLeft, contentDescription = "返回", tint = p.text)
                }

                Column(modifier = Modifier.weight(1f).padding(end = 8.dp)) {
                    Text(
                        text = resolvedTitle,
                        color = p.text,
                        fontSize = 15.sp,
                        fontWeight = FontWeight.Bold,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis
                    )
                    val statusSub = if (cur == null) {
                        "UCI 原生直连 · ${vm.activeChannel.label}"
                    } else {
                        val runTxt = if (cur.running) "运行中" else "已停止"
                        val memTxt = formatMem(cur.rssKb).let { if (it.isNotEmpty()) " · $it" else "" }
                        "UCI 原生直连 · $runTxt$memTxt"
                    }
                    Text(
                        text = statusSub,
                        color = if (cur?.running == true) p.ok else p.sub,
                        fontSize = 11.sp,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis
                    )
                }

                Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(4.dp)) {
                    Surface(
                        shape = RoundedCornerShape(999.dp),
                        color = p.cardAlt,
                        border = BorderStroke(1.dp, p.border),
                        modifier = Modifier
                            .clip(RoundedCornerShape(999.dp))
                            .clickable { openWebFallback(standalone = false) }
                    ) {
                        Row(
                            modifier = Modifier.padding(horizontal = 10.dp, vertical = 5.dp),
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.spacedBy(4.dp)
                        ) {
                            Icon(Icons.Rounded.Language, contentDescription = null, tint = p.brand, modifier = Modifier.size(14.dp))
                            Text(if (resolvedWebPort > 0) "LuCI 页" else "LuCI 后台", color = p.brand, fontSize = 11.5.sp, fontWeight = FontWeight.SemiBold)
                        }
                    }

                    IconButton(
                        onClick = { scope.launch { reloadDetail(silent = false) } },
                        modifier = Modifier.size(34.dp)
                    ) {
                        Icon(Icons.Rounded.Refresh, contentDescription = "刷新", tint = p.text, modifier = Modifier.size(19.dp))
                    }
                }
            }
        }

        if (loading) {
            ExtensionNativeLoadingContent(brandColor = p.brand)
        } else {
            Column(
                modifier = Modifier
                    .fillMaxSize()
                    .verticalScroll(rememberScrollState())
                    .padding(14.dp),
                verticalArrangement = Arrangement.spacedBy(12.dp)
            ) {
            if (errorMsg.isNotBlank()) {
                Surface(
                    color = p.errBg,
                    shape = RoundedCornerShape(14.dp),
                    modifier = Modifier.fillMaxWidth()
                ) {
                    Column(modifier = Modifier.padding(12.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                        Text(errorMsg, color = p.err, fontSize = 12.5.sp)
                        Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                            Button(onClick = { scope.launch { reloadDetail() } }, shape = RoundedCornerShape(10.dp)) {
                                Text("重试读取", color = Color.White, fontSize = 12.sp)
                            }
                            OutlinedButton(onClick = { openWebFallback(false) }, shape = RoundedCornerShape(10.dp)) {
                                Text("进网页后台", fontSize = 12.sp)
                            }
                        }
                    }
                }
            }

            if (cur != null) {
                // 1. Universal Service Lifecycle Card
                if (cur.hasService) {
                    Surface(
                        color = p.card,
                        shape = RoundedCornerShape(16.dp),
                        border = BorderStroke(1.dp, p.border),
                        modifier = Modifier.fillMaxWidth()
                    ) {
                        Column(modifier = Modifier.padding(14.dp), verticalArrangement = Arrangement.spacedBy(10.dp)) {
                            Row(
                                modifier = Modifier.fillMaxWidth(),
                                verticalAlignment = Alignment.CenterVertically,
                                horizontalArrangement = Arrangement.SpaceBetween
                            ) {
                                Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                                    Box(
                                        modifier = Modifier
                                            .size(9.dp)
                                            .clip(CircleShape)
                                            .background(if (cur.running) p.ok else p.sub)
                                    )
                                    Column {
                                        Text(
                                            text = if (cur.running) "进程运行中" else "服务未运行",
                                            color = p.text,
                                            fontSize = 14.sp,
                                            fontWeight = FontWeight.Bold
                                        )
                                        val pidPart = if (cur.pid > 0) "PID ${cur.pid}" else "无活跃守护进程"
                                        val memPart = formatMem(cur.rssKb).let { if (it.isNotEmpty()) " · 内存 $it" else "" }
                                        Text("$pidPart$memPart", color = p.sub, fontSize = 11.5.sp)
                                    }
                                }

                                Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                                    Text("开机自启", color = p.sub, fontSize = 12.sp)
                                    Switch(
                                        checked = cur.bootEnabled,
                                        enabled = !acting,
                                        onCheckedChange = { want ->
                                            triggerServiceAction(if (want) "enable" else "disable")
                                        }
                                    )
                                }
                            }

                            Row(
                                modifier = Modifier.fillMaxWidth(),
                                horizontalArrangement = Arrangement.spacedBy(8.dp)
                            ) {
                                OutlinedButton(
                                    enabled = !acting,
                                    onClick = { triggerServiceAction(if (cur.running) "restart" else "start") },
                                    shape = RoundedCornerShape(10.dp),
                                    modifier = Modifier.weight(1f)
                                ) {
                                    Text(if (cur.running) "重启服务" else "启动服务", fontSize = 12.5.sp)
                                }
                                if (cur.running) {
                                    OutlinedButton(
                                        enabled = !acting,
                                        onClick = { triggerServiceAction("stop") },
                                        shape = RoundedCornerShape(10.dp),
                                        colors = ButtonDefaults.outlinedButtonColors(contentColor = p.err),
                                        modifier = Modifier.weight(1f)
                                    ) {
                                        Text("停止服务", fontSize = 12.5.sp)
                                    }
                                }
                            }
                        }
                    }
                }

                // 2. Specialized / Declarative UCI Panels
                when (cur.kind) {
                    "passwall2" -> cur.passwall?.let { pw ->
                        // Connectivity Probe Card
                        Surface(
                            color = p.card,
                            shape = RoundedCornerShape(16.dp),
                            border = BorderStroke(1.dp, p.border),
                            modifier = Modifier.fillMaxWidth()
                        ) {
                            Column(modifier = Modifier.padding(14.dp), verticalArrangement = Arrangement.spacedBy(10.dp)) {
                                Row(
                                    modifier = Modifier.fillMaxWidth(),
                                    verticalAlignment = Alignment.CenterVertically,
                                    horizontalArrangement = Arrangement.SpaceBetween
                                ) {
                                    Text("代理链路连通性实测", color = p.text, fontSize = 14.sp, fontWeight = FontWeight.Bold)
                                    TextButton(
                                        enabled = !pwProbing,
                                        onClick = {
                                            scope.launch {
                                                pwProbing = true
                                                runCatching {
                                                    val res = ZwrtApiClient.runExtensionAction(vm.activeProfile, "passwall2", "probe_connectivity")
                                                    val pr = res.optJSONObject("probes")
                                                    val b = pr?.optJSONObject("baidu")
                                                    val g = pr?.optJSONObject("google")
                                                    val gh = pr?.optJSONObject("github")
                                                    pwProbeRes = PasswallConnectivityResult(
                                                        baiduOk = b?.optBoolean("ok") == true,
                                                        baiduMs = b?.optLong("latency_ms") ?: 0L,
                                                        googleOk = g?.optBoolean("ok") == true,
                                                        googleMs = g?.optLong("latency_ms") ?: 0L,
                                                        githubOk = gh?.optBoolean("ok") == true,
                                                        githubMs = gh?.optLong("latency_ms") ?: 0L
                                                    )
                                                }.onFailure { e ->
                                                    vm.showToast("检测失败: ${e.message}")
                                                }
                                                pwProbing = false
                                            }
                                        },
                                        contentPadding = PaddingValues(horizontal = 8.dp, vertical = 2.dp)
                                    ) {
                                        Text(if (pwProbing) "路由探测中..." else "一键实测", color = p.brand, fontSize = 12.5.sp, fontWeight = FontWeight.Bold)
                                    }
                                }

                                Row(modifier = Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                                    ProbeChip(Modifier.weight(1f), "百度直连", pwProbeRes?.baiduOk, pwProbeRes?.baiduMs)
                                    ProbeChip(Modifier.weight(1f), "Google", pwProbeRes?.googleOk, pwProbeRes?.googleMs)
                                    ProbeChip(Modifier.weight(1f), "GitHub", pwProbeRes?.githubOk, pwProbeRes?.githubMs)
                                }
                            }
                        }

                        // Core UCI Settings Card
                        Surface(
                            color = p.card,
                            shape = RoundedCornerShape(16.dp),
                            border = BorderStroke(1.dp, p.border),
                            modifier = Modifier.fillMaxWidth()
                        ) {
                            Column(modifier = Modifier.padding(14.dp), verticalArrangement = Arrangement.spacedBy(12.dp)) {
                                Text("核心开关与主节点 (UCI 直连)", color = p.text, fontSize = 14.sp, fontWeight = FontWeight.Bold)

                                SwitchRowItem("PassWall 2 总开关", "对应 passwall2.@global[0].enabled", pwEnabled) { pwEnabled = it }

                                val activeNodeLabel = pw.nodes.firstOrNull { it.id == pwNode }?.label
                                    ?: pwNode.ifBlank { "未选择节点" }

                                Column(verticalArrangement = Arrangement.spacedBy(4.dp)) {
                                    Text("主节点 / 分流总入口", color = p.sub, fontSize = 12.sp)
                                    Surface(
                                        shape = RoundedCornerShape(12.dp),
                                        color = p.mutedBg,
                                        border = BorderStroke(1.dp, p.border),
                                        modifier = Modifier
                                            .fillMaxWidth()
                                            .clip(RoundedCornerShape(12.dp))
                                            .clickable {
                                                pickerSearch = ""
                                                pickerTargetKey = "__main__"
                                            }
                                    ) {
                                        Row(
                                            modifier = Modifier.padding(horizontal = 12.dp, vertical = 12.dp),
                                            verticalAlignment = Alignment.CenterVertically,
                                            horizontalArrangement = Arrangement.SpaceBetween
                                        ) {
                                            Text(
                                                text = activeNodeLabel,
                                                color = p.text,
                                                fontSize = 13.5.sp,
                                                fontWeight = FontWeight.SemiBold,
                                                maxLines = 1,
                                                overflow = TextOverflow.Ellipsis,
                                                modifier = Modifier.weight(1f)
                                            )
                                            Icon(Icons.Rounded.UnfoldMore, contentDescription = null, tint = p.sub, modifier = Modifier.size(18.dp))
                                        }
                                    }
                                }

                                SwitchRowItem("路由器本机代理", "路由器自身流量经代理出站", pwLocalhostProxy) { pwLocalhostProxy = it }
                                SwitchRowItem("局域网客户端透明代理", "LAN 下挂终端流量自动透明分流", pwClientProxy) { pwClientProxy = it }

                                OutlinedTextField(
                                    value = pwRemoteDns,
                                    onValueChange = { pwRemoteDns = it },
                                    label = { Text("远程防污染 DNS (TCP)", fontSize = 12.sp) },
                                    singleLine = true,
                                    shape = RoundedCornerShape(12.dp),
                                    modifier = Modifier.fillMaxWidth()
                                )
                            }
                        }

                        // Shunt Rules Card
                        if (pw.shuntRules.isNotEmpty() && pw.shuntNodeId.isNotBlank()) {
                            Surface(
                                color = p.card,
                                shape = RoundedCornerShape(16.dp),
                                border = BorderStroke(1.dp, p.border),
                                modifier = Modifier.fillMaxWidth()
                            ) {
                                Column(modifier = Modifier.padding(14.dp), verticalArrangement = Arrangement.spacedBy(10.dp)) {
                                    Text(
                                        text = "分流规则选路 (${pw.shuntNodeId})",
                                        color = p.text,
                                        fontSize = 14.sp,
                                        fontWeight = FontWeight.Bold
                                    )
                                    pw.shuntRules.forEach { rule ->
                                        val curVal = pwShuntMap[rule.key] ?: rule.value
                                        val targetLabel = resolveShuntTargetLabel(curVal, pw.nodes)
                                        Surface(
                                            shape = RoundedCornerShape(11.dp),
                                            color = p.mutedBg,
                                            border = BorderStroke(1.dp, p.border),
                                            modifier = Modifier
                                                .fillMaxWidth()
                                                .clip(RoundedCornerShape(11.dp))
                                                .clickable {
                                                    pickerSearch = ""
                                                    pickerTargetKey = rule.key
                                                }
                                        ) {
                                            Row(
                                                modifier = Modifier.padding(horizontal = 12.dp, vertical = 10.dp),
                                                verticalAlignment = Alignment.CenterVertically,
                                                horizontalArrangement = Arrangement.SpaceBetween
                                            ) {
                                                Column(modifier = Modifier.weight(1f).padding(end = 8.dp)) {
                                                    Text(rule.label, color = p.text, fontSize = 12.5.sp, fontWeight = FontWeight.Medium, maxLines = 1, overflow = TextOverflow.Ellipsis)
                                                    Text(targetLabel, color = p.brand, fontSize = 12.sp, fontWeight = FontWeight.SemiBold, maxLines = 1, overflow = TextOverflow.Ellipsis)
                                                }
                                                Icon(Icons.Rounded.ChevronRight, contentDescription = null, tint = p.sub, modifier = Modifier.size(18.dp))
                                            }
                                        }
                                    }
                                }
                            }
                        }

                        // Subscription Sync Card
                        Surface(
                            color = p.card,
                            shape = RoundedCornerShape(16.dp),
                            border = BorderStroke(1.dp, p.border),
                            modifier = Modifier.fillMaxWidth()
                        ) {
                            Row(
                                modifier = Modifier.padding(14.dp).fillMaxWidth(),
                                verticalAlignment = Alignment.CenterVertically,
                                horizontalArrangement = Arrangement.SpaceBetween
                            ) {
                                Column(modifier = Modifier.weight(1f).padding(end = 8.dp)) {
                                    Text("节点订阅同步", color = p.text, fontSize = 13.5.sp, fontWeight = FontWeight.Bold)
                                    val subDesc = if (pw.subscriptions.isEmpty()) {
                                        "当前共 ${pw.nodes.size} 个本地/导入节点"
                                    } else {
                                        "已配置 ${pw.subscriptions.size} 个订阅源 · 共 ${pw.nodes.size} 个节点"
                                    }
                                    Text(subDesc, color = p.sub, fontSize = 11.5.sp)
                                }
                                OutlinedButton(
                                    enabled = !acting,
                                    onClick = { triggerServiceAction("update_subscribe") },
                                    shape = RoundedCornerShape(10.dp)
                                ) {
                                    Text("更新订阅", fontSize = 12.sp)
                                }
                            }
                        }

                        Button(
                            enabled = !saving,
                            onClick = {
                                scope.launch {
                                    saving = true
                                    val vals = mapOf(
                                        "enabled" to if (pwEnabled) "1" else "0",
                                        "node" to pwNode,
                                        "localhost_proxy" to if (pwLocalhostProxy) "1" else "0",
                                        "client_proxy" to if (pwClientProxy) "1" else "0",
                                        "remote_dns" to pwRemoteDns.trim()
                                    )
                                    runCatching {
                                        ZwrtApiClient.saveExtensionUci(
                                            profile = vm.activeProfile,
                                            pluginId = "passwall2",
                                            values = vals,
                                            shuntValues = pwShuntMap,
                                            section = pw.shuntNodeId
                                        )
                                    }.onSuccess { msg ->
                                        vm.showToast(msg)
                                        delay(1000)
                                        reloadDetail(silent = true)
                                    }.onFailure { e ->
                                        vm.showToast("保存失败: ${e.message}")
                                    }
                                    saving = false
                                }
                            },
                            shape = RoundedCornerShape(13.dp),
                            colors = ButtonDefaults.buttonColors(containerColor = p.brand),
                            modifier = Modifier.fillMaxWidth().height(48.dp)
                        ) {
                            Text(if (saving) "正在写入 UCI 并重载 Xray..." else "保存并应用 PassWall 2 配置", color = Color.White, fontSize = 14.sp, fontWeight = FontWeight.Bold)
                        }
                    }

                    "gately" -> cur.gately?.let { gt ->
                        // Direct Standalone Admin Web Button Card
                        Surface(
                            color = p.card,
                            shape = RoundedCornerShape(16.dp),
                            border = BorderStroke(1.dp, p.brand.copy(alpha = 0.45f)),
                            modifier = Modifier.fillMaxWidth()
                        ) {
                            Column(modifier = Modifier.padding(14.dp), verticalArrangement = Arrangement.spacedBy(10.dp)) {
                                Text("Gately 独立网关面板", color = p.text, fontSize = 14.5.sp, fontWeight = FontWeight.Bold)
                                Text(
                                    text = "监听地址 ${gt.listen}${if (gt.httpsListen.isNotBlank()) " / HTTPS ${gt.httpsListen}" else ""} · 安全入口 ${gt.effectivePath}",
                                    color = p.sub,
                                    fontSize = 12.sp
                                )
                                Button(
                                    enabled = cur.running,
                                    onClick = { openWebFallback(standalone = true) },
                                    shape = RoundedCornerShape(12.dp),
                                    colors = ButtonDefaults.buttonColors(containerColor = p.brand),
                                    modifier = Modifier.fillMaxWidth().height(46.dp)
                                ) {
                                    Icon(Icons.AutoMirrored.Rounded.OpenInNew, contentDescription = null, tint = Color.White, modifier = Modifier.size(17.dp))
                                    Spacer(Modifier.width(6.dp))
                                    Text("直达 Gately 管理界面 (:${gt.effectivePort})", color = Color.White, fontSize = 13.5.sp, fontWeight = FontWeight.Bold)
                                }
                            }
                        }

                        // Gately UCI Override Card
                        Surface(
                            color = p.card,
                            shape = RoundedCornerShape(16.dp),
                            border = BorderStroke(1.dp, p.border),
                            modifier = Modifier.fillMaxWidth()
                        ) {
                            Column(modifier = Modifier.padding(14.dp), verticalArrangement = Arrangement.spacedBy(10.dp)) {
                                Text("UCI 启动参数覆盖 (/etc/config/gately)", color = p.text, fontSize = 14.sp, fontWeight = FontWeight.Bold)
                                OutlinedTextField(
                                    value = gatelyUciPort,
                                    onValueChange = { gatelyUciPort = it.filter { ch -> ch.isDigit() } },
                                    label = { Text("覆盖管理端口 (留空默认 ${gt.effectivePort})", fontSize = 12.sp) },
                                    singleLine = true,
                                    shape = RoundedCornerShape(12.dp),
                                    modifier = Modifier.fillMaxWidth()
                                )
                                OutlinedTextField(
                                    value = gatelyUciSafePath,
                                    onValueChange = { gatelyUciSafePath = it.trim() },
                                    label = { Text("覆盖安全入口路径 (留空不限制，例 /mygate)", fontSize = 12.sp) },
                                    singleLine = true,
                                    shape = RoundedCornerShape(12.dp),
                                    modifier = Modifier.fillMaxWidth()
                                )
                                Button(
                                    enabled = !saving,
                                    onClick = {
                                        scope.launch {
                                            saving = true
                                            runCatching {
                                                ZwrtApiClient.saveExtensionUci(
                                                    profile = vm.activeProfile,
                                                    pluginId = "gately",
                                                    values = mapOf(
                                                        "uci_port" to gatelyUciPort.trim(),
                                                        "uci_safe_path" to gatelyUciSafePath.trim()
                                                    )
                                                )
                                            }.onSuccess { msg ->
                                                vm.showToast(msg)
                                                delay(1000)
                                                reloadDetail(silent = true)
                                            }.onFailure { e ->
                                                vm.showToast("保存失败: ${e.message}")
                                            }
                                            saving = false
                                        }
                                    },
                                    shape = RoundedCornerShape(12.dp),
                                    colors = ButtonDefaults.buttonColors(containerColor = p.brand),
                                    modifier = Modifier.fillMaxWidth().height(45.dp)
                                ) {
                                    Text(if (saving) "正在保存重启..." else "保存 UCI 并重启 Gately", color = Color.White, fontSize = 13.5.sp, fontWeight = FontWeight.Bold)
                                }
                            }
                        }
                    }

                    "uci_form" -> cur.uciForm?.let { fm ->
                        if (fm.hint.isNotBlank()) {
                            Surface(
                                color = p.cardAlt,
                                shape = RoundedCornerShape(13.dp),
                                border = BorderStroke(1.dp, p.border),
                                modifier = Modifier.fillMaxWidth()
                            ) {
                                Text(
                                    text = fm.hint,
                                    color = p.sub,
                                    fontSize = 12.sp,
                                    modifier = Modifier.padding(12.dp)
                                )
                            }
                        }

                        Surface(
                            color = p.card,
                            shape = RoundedCornerShape(16.dp),
                            border = BorderStroke(1.dp, p.border),
                            modifier = Modifier.fillMaxWidth()
                        ) {
                            Column(modifier = Modifier.padding(14.dp), verticalArrangement = Arrangement.spacedBy(12.dp)) {
                                Text("参数配置 (UCI 直连)", color = p.text, fontSize = 14.sp, fontWeight = FontWeight.Bold)
                                fm.fields.forEach { field ->
                                    val curVal = formValues[field.key] ?: field.value
                                    when (field.type) {
                                        "switch" -> {
                                            SwitchRowItem(
                                                title = field.label,
                                                subtitle = "UCI 字段: ${field.key}",
                                                checked = curVal == "1" || curVal.equals("true", ignoreCase = true)
                                            ) { on ->
                                                formValues = formValues.toMutableMap().apply { put(field.key, if (on) "1" else "0") }
                                            }
                                        }
                                        "password" -> {
                                            val shown = revealedPasswords[field.key] == true
                                            OutlinedTextField(
                                                value = curVal,
                                                onValueChange = { nv ->
                                                    formValues = formValues.toMutableMap().apply { put(field.key, nv) }
                                                },
                                                label = { Text(field.label, fontSize = 12.sp) },
                                                singleLine = true,
                                                visualTransformation = if (shown) VisualTransformation.None else PasswordVisualTransformation(),
                                                trailingIcon = {
                                                    IconButton(onClick = { revealedPasswords[field.key] = !shown }) {
                                                        Icon(
                                                            if (shown) Icons.Rounded.VisibilityOff else Icons.Rounded.Visibility,
                                                            contentDescription = "显隐",
                                                            tint = p.sub
                                                        )
                                                    }
                                                },
                                                shape = RoundedCornerShape(12.dp),
                                                modifier = Modifier.fillMaxWidth()
                                            )
                                        }
                                        else -> {
                                            OutlinedTextField(
                                                value = curVal,
                                                onValueChange = { nv ->
                                                    formValues = formValues.toMutableMap().apply { put(field.key, nv) }
                                                },
                                                label = { Text(field.label, fontSize = 12.sp) },
                                                singleLine = true,
                                                shape = RoundedCornerShape(12.dp),
                                                modifier = Modifier.fillMaxWidth()
                                            )
                                        }
                                    }
                                }
                            }
                        }

                        if (fm.hasTestPush) {
                            OutlinedButton(
                                enabled = !acting,
                                onClick = { triggerServiceAction("test_push") },
                                shape = RoundedCornerShape(12.dp),
                                modifier = Modifier.fillMaxWidth().height(44.dp)
                            ) {
                                Text("发送测试推送消息", fontSize = 13.sp, fontWeight = FontWeight.SemiBold)
                            }
                        }

                        Button(
                            enabled = !saving,
                            onClick = {
                                scope.launch {
                                    saving = true
                                    runCatching {
                                        ZwrtApiClient.saveExtensionUci(
                                            profile = vm.activeProfile,
                                            pluginId = pluginId,
                                            values = formValues,
                                            section = fm.section
                                        )
                                    }.onSuccess { msg ->
                                        vm.showToast(msg)
                                        delay(900)
                                        reloadDetail(silent = true)
                                    }.onFailure { e ->
                                        vm.showToast("保存失败: ${e.message}")
                                    }
                                    saving = false
                                }
                            },
                            shape = RoundedCornerShape(13.dp),
                            colors = ButtonDefaults.buttonColors(containerColor = p.brand),
                            modifier = Modifier.fillMaxWidth().height(48.dp)
                        ) {
                            Text(if (saving) "正在写入 UCI 并重载服务..." else "保存并应用 UCI 配置", color = Color.White, fontSize = 14.sp, fontWeight = FontWeight.Bold)
                        }
                    }

                    else -> {
                        Surface(
                            color = p.card,
                            shape = RoundedCornerShape(16.dp),
                            border = BorderStroke(1.dp, p.border),
                            modifier = Modifier.fillMaxWidth()
                        ) {
                            Column(modifier = Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(10.dp)) {
                                Text("扩展网页配置入口", color = p.text, fontSize = 14.sp, fontWeight = FontWeight.Bold)
                                Text(
                                    text = "该第三方插件支持上方原生服务启停/开机自启控制；详细业务配置可通过满血免密网页后台直接管理。",
                                    color = p.sub,
                                    fontSize = 12.5.sp
                                )
                                Button(
                                    onClick = { openWebFallback(standalone = resolvedWebPort > 0) },
                                    shape = RoundedCornerShape(12.dp),
                                    colors = ButtonDefaults.buttonColors(containerColor = p.brand),
                                    modifier = Modifier.fillMaxWidth().height(46.dp)
                                ) {
                                    Text(
                                        text = if (resolvedWebPort > 0) "打开独立后台 (:$resolvedWebPort)" else "打开 LuCI 网页配置界面",
                                        color = Color.White,
                                        fontSize = 13.5.sp,
                                        fontWeight = FontWeight.Bold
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

    // Searchable PassWall 2 Node Picker Modal
    val activePickerKey = pickerTargetKey
    val pwData = cur?.passwall
    if (activePickerKey != null && pwData != null) {
        val isShuntRule = activePickerKey != "__main__"
        val specialOptions = if (isShuntRule) {
            buildList {
                add("_direct" to "[内置动作] 直连 (_direct)")
                add("_blackhole" to "[内置动作] 拦截丢弃 (_blackhole)")
                if (activePickerKey != "default_node") {
                    add("_default" to "[内置动作] 跟随默认兜底节点 (_default)")
                    add("nil" to "[内置动作] 不匹配跳过 (nil)")
                }
            }
        } else {
            emptyList()
        }
        val allOptions = remember(pwData.nodes, activePickerKey) {
            val base = specialOptions + pwData.nodes
                .filter { !isShuntRule || it.id != pwData.shuntNodeId }
                .map { it.id to it.label }
            base
        }
        val filtered = remember(allOptions, pickerSearch) {
            val q = pickerSearch.trim().lowercase()
            if (q.isEmpty()) allOptions else allOptions.filter { it.second.lowercase().contains(q) || it.first.lowercase().contains(q) }
        }
        val currentSelected = if (activePickerKey == "__main__") pwNode else (pwShuntMap[activePickerKey] ?: "")

        AlertDialog(
            onDismissRequest = { pickerTargetKey = null },
            title = {
                Text(
                    text = if (activePickerKey == "__main__") "选择主节点 / 分流总组" else "选择分流目标 ($activePickerKey)",
                    fontSize = 15.5.sp,
                    fontWeight = FontWeight.Bold
                )
            },
            text = {
                Column(modifier = Modifier.fillMaxWidth().heightIn(max = 420.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    OutlinedTextField(
                        value = pickerSearch,
                        onValueChange = { pickerSearch = it },
                        placeholder = { Text("搜索节点名称 / 地区 (如 HK, AI, SG...)", fontSize = 12.sp) },
                        singleLine = true,
                        shape = RoundedCornerShape(10.dp),
                        modifier = Modifier.fillMaxWidth()
                    )
                    LazyColumn(modifier = Modifier.fillMaxWidth().weight(1f, fill = false), verticalArrangement = Arrangement.spacedBy(4.dp)) {
                        items(filtered, key = { it.first }) { (id, label) ->
                            val selected = id == currentSelected
                            Surface(
                                shape = RoundedCornerShape(10.dp),
                                color = if (selected) p.brand.copy(alpha = 0.14f) else p.mutedBg,
                                border = BorderStroke(1.dp, if (selected) p.brand else p.border),
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .clip(RoundedCornerShape(10.dp))
                                    .clickable {
                                        if (activePickerKey == "__main__") {
                                            pwNode = id
                                        } else {
                                            pwShuntMap = pwShuntMap.toMutableMap().apply { put(activePickerKey, id) }
                                        }
                                        pickerTargetKey = null
                                    }
                            ) {
                                Row(
                                    modifier = Modifier.padding(horizontal = 11.dp, vertical = 10.dp),
                                    verticalAlignment = Alignment.CenterVertically,
                                    horizontalArrangement = Arrangement.SpaceBetween
                                ) {
                                    Text(
                                        text = label,
                                        color = if (selected) p.brand else p.text,
                                        fontSize = 12.5.sp,
                                        fontWeight = if (selected) FontWeight.Bold else FontWeight.Normal,
                                        maxLines = 2,
                                        overflow = TextOverflow.Ellipsis,
                                        modifier = Modifier.weight(1f)
                                    )
                                    if (selected) {
                                        Icon(Icons.Rounded.Check, contentDescription = null, tint = p.brand, modifier = Modifier.size(17.dp))
                                    }
                                }
                            }
                        }
                    }
                }
            },
            confirmButton = {
                TextButton(onClick = { pickerTargetKey = null }) { Text("关闭") }
            }
        )
    }
}

@Composable
private fun SwitchRowItem(
    title: String,
    subtitle: String,
    checked: Boolean,
    onCheckedChange: (Boolean) -> Unit
) {
    val p = LocalZwrtPalette.current
    Row(
        modifier = Modifier.fillMaxWidth(),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.SpaceBetween
    ) {
        Column(modifier = Modifier.weight(1f).padding(end = 10.dp)) {
            Text(title, color = p.text, fontSize = 13.5.sp, fontWeight = FontWeight.Medium)
            if (subtitle.isNotBlank()) {
                Text(subtitle, color = p.sub, fontSize = 11.sp)
            }
        }
        Switch(checked = checked, onCheckedChange = onCheckedChange)
    }
}

@Composable
private fun ProbeChip(
    modifier: Modifier,
    title: String,
    ok: Boolean?,
    latencyMs: Long?
) {
    val p = LocalZwrtPalette.current
    val statusTxt = when (ok) {
        null -> "未检测"
        true -> "${latencyMs ?: 0L} ms"
        false -> "不可达"
    }
    val statusColor = when (ok) {
        null -> p.sub
        true -> p.ok
        false -> p.err
    }
    Surface(
        modifier = modifier,
        shape = RoundedCornerShape(11.dp),
        color = p.mutedBg,
        border = BorderStroke(1.dp, p.border)
    ) {
        Column(
            modifier = Modifier.padding(vertical = 9.dp, horizontal = 8.dp),
            horizontalAlignment = Alignment.CenterHorizontally,
            verticalArrangement = Arrangement.spacedBy(2.dp)
        ) {
            Text(title, color = p.sub, fontSize = 11.5.sp)
            Text(statusTxt, color = statusColor, fontSize = 12.5.sp, fontWeight = FontWeight.Bold)
        }
    }
}

private fun resolveShuntTargetLabel(rawVal: String, nodes: List<PasswallNodeOption>): String = when (rawVal) {
    "_direct" -> "直连 (_direct)"
    "_blackhole" -> "拦截丢弃 (_blackhole)"
    "_default" -> "跟随默认节点 (_default)"
    "", "nil" -> "跳过不匹配 (nil)"
    else -> nodes.firstOrNull { it.id == rawVal }?.label ?: rawVal
}

@Composable
private fun ExtensionNativeLoadingContent(brandColor: Color) {
    Box(modifier = Modifier.fillMaxSize(), contentAlignment = Alignment.Center) {
        CircularProgressIndicator(color = brandColor, strokeWidth = 2.8.dp)
    }
}
