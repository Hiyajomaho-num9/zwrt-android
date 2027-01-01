package com.zwrt.mobile.ui.screens

import androidx.activity.compose.BackHandler
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.KeyboardActions
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.*
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.input.PasswordVisualTransformation
import androidx.compose.ui.text.input.VisualTransformation
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.zwrt.mobile.model.*
import com.zwrt.mobile.net.AiAssistantEngine
import com.zwrt.mobile.ui.SubRoute
import com.zwrt.mobile.ui.ZwrtViewModel
import com.zwrt.mobile.ui.theme.LocalZwrtPalette
import com.zwrt.mobile.ui.theme.SubPageTopBar
import com.zwrt.mobile.ui.theme.ZwrtCard
import com.zwrt.mobile.ui.theme.ZwrtSwitchRow
import com.zwrt.mobile.ui.theme.ZwrtTextField
import kotlinx.coroutines.launch

private val QUICK_PROMPTS = listOf(
    "巡检全屋状态" to "巡检全部设备状态",
    "在线终端" to "查看在线终端",
    "开启访客热点" to "开启访客热点",
    "新终端标为已知" to "将新终端标为已知",
    "切换游戏优先" to "切换智能流控为游戏优先",
    "异地改网段测试" to "修改局域网网段",
    "禁区拦截测试" to "修改宽带 PPPoE 拨号"
)

@Composable
fun AiWindowSubScreen(vm: ZwrtViewModel) {
    val p = LocalZwrtPalette.current
    val listState = rememberLazyListState()
    var inputText by remember { mutableStateOf("") }

    val cfg = vm.aiWindowConfig
    val preset = remember(cfg.providerId) { AiAssistantEngine.presetById(cfg.providerId) }
    val modeLabel = if (cfg.hasRemoteModelReady()) {
        "${preset.name} · ${cfg.model}"
    } else {
        "本地快捷指令 · 免密钥"
    }

    val activeChColor = when (vm.activeChannel) {
        ActiveChannel.LAN -> p.ok
        ActiveChannel.ZEROTIER, ActiveChannel.REMOTE -> p.brand
        ActiveChannel.OFFLINE -> p.sub
    }
    val activeChText = AiAssistantEngine.channelDisplayLabel(vm.activeChannel)

    LaunchedEffect(vm.aiMessages.size, vm.aiBusy) {
        val total = vm.aiMessages.size + if (vm.aiBusy) 1 else 0
        if (total > 0) {
            listState.animateScrollToItem(total - 1)
        }
    }

    fun submitInput() {
        val txt = inputText.trim()
        if (txt.isEmpty() || vm.aiBusy) return
        inputText = ""
        vm.sendAiPrompt(txt)
    }

    Column(
        modifier = Modifier
            .fillMaxSize()
            .background(p.bg)
            .statusBarsPadding()
            .imePadding()
            .navigationBarsPadding()
    ) {
        // Clean Top Bar
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .background(p.bg)
                .padding(horizontal = 14.dp, vertical = 10.dp),
            horizontalArrangement = Arrangement.SpaceBetween,
            verticalAlignment = Alignment.CenterVertically
        ) {
            Row(
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(8.dp),
                modifier = Modifier.weight(1f)
            ) {
                Surface(
                    shape = CircleShape,
                    color = p.card,
                    border = BorderStroke(1.dp, p.border),
                    modifier = Modifier
                        .size(36.dp)
                        .clip(CircleShape)
                        .clickable { vm.closeSub() }
                ) {
                    Box(contentAlignment = Alignment.Center) {
                        Icon(
                            imageVector = Icons.Rounded.ArrowBackIosNew,
                            contentDescription = "返回",
                            tint = p.text,
                            modifier = Modifier.size(16.dp)
                        )
                    }
                }
                Column(modifier = Modifier.weight(1f)) {
                    Text(
                        text = "AI 窗口",
                        color = p.text,
                        fontSize = 17.sp,
                        fontWeight = FontWeight.Bold,
                        maxLines = 1
                    )
                    Text(
                        text = modeLabel,
                        color = p.sub,
                        fontSize = 11.5.sp,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis
                    )
                }
            }

            Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                if (vm.aiMessages.isNotEmpty()) {
                    Surface(
                        shape = CircleShape,
                        color = p.card,
                        border = BorderStroke(1.dp, p.border),
                        modifier = Modifier
                            .size(36.dp)
                            .clip(CircleShape)
                            .clickable { vm.clearAiConversation() }
                    ) {
                        Box(contentAlignment = Alignment.Center) {
                            Icon(
                                imageVector = Icons.Rounded.DeleteOutline,
                                contentDescription = "清空对话",
                                tint = p.sub,
                                modifier = Modifier.size(18.dp)
                            )
                        }
                    }
                }
                Surface(
                    shape = CircleShape,
                    color = p.card,
                    border = BorderStroke(1.dp, p.border),
                    modifier = Modifier
                        .size(36.dp)
                        .clip(CircleShape)
                        .clickable { vm.openSub(SubRoute.AiWindowSettings) }
                ) {
                    Box(contentAlignment = Alignment.Center) {
                        Icon(
                            imageVector = Icons.Rounded.Tune,
                            contentDescription = "AI 窗口设置",
                            tint = p.text,
                            modifier = Modifier.size(18.dp)
                        )
                    }
                }
            }
        }

        // Live Channel & Multi-Router Context Strip
        Surface(
            color = p.card,
            border = BorderStroke(1.dp, p.border),
            shape = RoundedCornerShape(14.dp),
            modifier = Modifier
                .fillMaxWidth()
                .padding(horizontal = 14.dp, vertical = 2.dp)
        ) {
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(horizontal = 12.dp, vertical = 8.dp),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically
            ) {
                Text(
                    text = "${vm.activeProfile.title} · 纳管 ${vm.profiles.size} 台",
                    color = p.text,
                    fontSize = 12.sp,
                    fontWeight = FontWeight.Medium,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                    modifier = Modifier.weight(1f).padding(end = 8.dp)
                )
                Row(
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(5.dp)
                ) {
                    Box(
                        modifier = Modifier
                            .size(6.dp)
                            .clip(CircleShape)
                            .background(activeChColor)
                    )
                    Text(
                        text = activeChText,
                        color = activeChColor,
                        fontSize = 11.5.sp,
                        fontWeight = FontWeight.SemiBold
                    )
                }
            }
        }

        // Conversation List
        LazyColumn(
            state = listState,
            modifier = Modifier
                .weight(1f)
                .fillMaxWidth(),
            contentPadding = PaddingValues(horizontal = 14.dp, vertical = 12.dp),
            verticalArrangement = Arrangement.spacedBy(12.dp)
        ) {
            if (vm.aiMessages.isEmpty()) {
                item(key = "welcome") {
                    Surface(
                        shape = RoundedCornerShape(18.dp),
                        color = p.card,
                        border = BorderStroke(1.dp, p.border),
                        modifier = Modifier.fillMaxWidth()
                    ) {
                        Column(
                            modifier = Modifier.padding(16.dp),
                            verticalArrangement = Arrangement.spacedBy(10.dp)
                        ) {
                            Text(
                                text = "多设备智能指令窗口",
                                color = p.text,
                                fontSize = 15.5.sp,
                                fontWeight = FontWeight.Bold
                            )
                            Text(
                                text = "直接复用手机局域网直连及内置 ZeroTier 加密通道，无需在路由器部署额外模型服务。所有配置修改均须经确认卡点击后下发，异地通道自动拦截局域网断联风险操作。",
                                color = p.sub,
                                fontSize = 12.5.sp,
                                lineHeight = 18.sp
                            )
                            if (!cfg.hasRemoteModelReady()) {
                                Row(
                                    modifier = Modifier
                                        .fillMaxWidth()
                                        .clip(RoundedCornerShape(12.dp))
                                        .background(p.cardAlt)
                                        .clickable { vm.openSub(SubRoute.AiWindowSettings) }
                                        .padding(horizontal = 12.dp, vertical = 10.dp),
                                    horizontalArrangement = Arrangement.SpaceBetween,
                                    verticalAlignment = Alignment.CenterVertically
                                ) {
                                    Text(
                                        text = "填入 DeepSeek / 通义千问 / Gemini / Ollama 密钥",
                                        color = p.brand,
                                        fontSize = 12.5.sp,
                                        fontWeight = FontWeight.Medium,
                                        modifier = Modifier.weight(1f)
                                    )
                                    Icon(
                                        imageVector = Icons.Rounded.ChevronRight,
                                        contentDescription = null,
                                        tint = p.brand,
                                        modifier = Modifier.size(16.dp)
                                    )
                                }
                            }
                        }
                    }
                }
            }

            items(vm.aiMessages, key = { it.id }) { msg ->
                AiMessageBubble(
                    msg = msg,
                    onConfirm = { vm.confirmAiAction(msg.id) },
                    onCancel = { vm.cancelAiAction(msg.id) }
                )
            }

            if (vm.aiBusy) {
                item(key = "typing") {
                    Surface(
                        shape = RoundedCornerShape(16.dp),
                        color = p.card,
                        border = BorderStroke(1.dp, p.border)
                    ) {
                        Row(
                            modifier = Modifier.padding(horizontal = 14.dp, vertical = 10.dp),
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.spacedBy(8.dp)
                        ) {
                            CircularProgressIndicator(
                                modifier = Modifier.size(14.dp),
                                strokeWidth = 2.dp,
                                color = p.brand
                            )
                            Text("正在分析并请求路由实时数据...", color = p.sub, fontSize = 12.5.sp)
                        }
                    }
                }
            }
        }

        // Quick-Action Prompt Pills
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .horizontalScroll(rememberScrollState())
                .padding(horizontal = 14.dp, vertical = 6.dp),
            horizontalArrangement = Arrangement.spacedBy(8.dp)
        ) {
            QUICK_PROMPTS.forEach { (label, fullPrompt) ->
                Surface(
                    shape = RoundedCornerShape(999.dp),
                    color = p.card,
                    border = BorderStroke(1.dp, p.border),
                    modifier = Modifier
                        .clip(RoundedCornerShape(999.dp))
                        .clickable(enabled = !vm.aiBusy) { vm.sendAiPrompt(fullPrompt) }
                ) {
                    Text(
                        text = label,
                        color = p.text,
                        fontSize = 12.sp,
                        fontWeight = FontWeight.Medium,
                        modifier = Modifier.padding(horizontal = 12.dp, vertical = 6.dp)
                    )
                }
            }
        }

        // Bottom Single-Line Command Input Bar
        Surface(
            color = p.card,
            border = BorderStroke(1.dp, p.border),
            modifier = Modifier.fillMaxWidth()
        ) {
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(horizontal = 12.dp, vertical = 8.dp),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(8.dp)
            ) {
                OutlinedTextField(
                    value = inputText,
                    onValueChange = { inputText = it },
                    placeholder = {
                        Text(
                            "输入指令，如：巡检全屋状态 / 开启访客热点",
                            color = p.sub,
                            fontSize = 13.sp,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis
                        )
                    },
                    singleLine = true,
                    shape = RoundedCornerShape(22.dp),
                    colors = OutlinedTextFieldDefaults.colors(
                        focusedBorderColor = p.brand,
                        unfocusedBorderColor = p.border,
                        focusedContainerColor = p.bg,
                        unfocusedContainerColor = p.bg,
                        focusedTextColor = p.text,
                        unfocusedTextColor = p.text
                    ),
                    keyboardOptions = KeyboardOptions(imeAction = ImeAction.Send),
                    keyboardActions = KeyboardActions(onSend = { submitInput() }),
                    modifier = Modifier.weight(1f)
                )

                val canSend = inputText.isNotBlank() && !vm.aiBusy
                Surface(
                    shape = CircleShape,
                    color = if (canSend) p.brand else p.mutedBg,
                    modifier = Modifier
                        .size(42.dp)
                        .clip(CircleShape)
                        .clickable(enabled = canSend) { submitInput() }
                ) {
                    Box(contentAlignment = Alignment.Center) {
                        Icon(
                            imageVector = Icons.Rounded.ArrowUpward,
                            contentDescription = "发送指令",
                            tint = if (canSend) Color.White else p.sub,
                            modifier = Modifier.size(20.dp)
                        )
                    }
                }
            }
        }
    }
}

@Composable
private fun AiMessageBubble(
    msg: AiChatMessage,
    onConfirm: () -> Unit,
    onCancel: () -> Unit
) {
    val p = LocalZwrtPalette.current
    if (msg.isUser) {
        Row(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.End
        ) {
            Surface(
                shape = RoundedCornerShape(18.dp, 18.dp, 4.dp, 18.dp),
                color = p.brand,
                modifier = Modifier.widthIn(max = 300.dp)
            ) {
                Text(
                    text = msg.text,
                    color = Color.White,
                    fontSize = 13.5.sp,
                    lineHeight = 19.sp,
                    modifier = Modifier.padding(horizontal = 14.dp, vertical = 10.dp)
                )
            }
        }
        return
    }

    Column(
        modifier = Modifier.fillMaxWidth(),
        verticalArrangement = Arrangement.spacedBy(8.dp)
    ) {
        if (msg.text.isNotBlank()) {
            Surface(
                shape = RoundedCornerShape(18.dp, 18.dp, 18.dp, 4.dp),
                color = p.card,
                border = BorderStroke(1.dp, p.border),
                modifier = Modifier.fillMaxWidth()
            ) {
                Text(
                    text = msg.text,
                    color = p.text,
                    fontSize = 13.5.sp,
                    lineHeight = 19.5.sp,
                    modifier = Modifier.padding(horizontal = 14.dp, vertical = 11.dp)
                )
            }
        }

        // 1. Read-Only Live Metrics Card
        msg.metricCard?.let { card ->
            Surface(
                shape = RoundedCornerShape(16.dp),
                color = p.card,
                border = BorderStroke(1.dp, p.border),
                modifier = Modifier.fillMaxWidth()
            ) {
                Column(
                    modifier = Modifier.padding(14.dp),
                    verticalArrangement = Arrangement.spacedBy(8.dp)
                ) {
                    Text(card.title, color = p.text, fontSize = 14.sp, fontWeight = FontWeight.Bold)
                    if (card.subtitle.isNotBlank()) {
                        Text(card.subtitle, color = p.sub, fontSize = 11.5.sp)
                    }
                    HorizontalDivider(color = p.border, thickness = 0.8.dp)
                    card.rows.forEach { row ->
                        val valColor = when (row.accent) {
                            "ok" -> p.ok
                            "warn" -> p.warn
                            "err" -> p.err
                            "brand" -> p.brand
                            else -> p.text
                        }
                        Row(
                            modifier = Modifier.fillMaxWidth(),
                            horizontalArrangement = Arrangement.SpaceBetween,
                            verticalAlignment = Alignment.CenterVertically
                        ) {
                            Text(
                                text = row.label,
                                color = p.sub,
                                fontSize = 12.sp,
                                maxLines = 1,
                                overflow = TextOverflow.Ellipsis,
                                modifier = Modifier.weight(1f).padding(end = 8.dp)
                            )
                            Text(
                                text = row.value,
                                color = valColor,
                                fontSize = 12.sp,
                                fontWeight = FontWeight.Medium,
                                fontFamily = FontFamily.Monospace
                            )
                        }
                    }
                }
            }
        }

        // 2. Write Operation Confirmation Card
        msg.actionProposal?.let { prop ->
            val borderColor = when (prop.status) {
                "done" -> p.ok
                "failed" -> p.err
                else -> p.brand
            }
            Surface(
                shape = RoundedCornerShape(16.dp),
                color = p.card,
                border = BorderStroke(1.dp, borderColor),
                modifier = Modifier.fillMaxWidth()
            ) {
                Column(
                    modifier = Modifier.padding(14.dp),
                    verticalArrangement = Arrangement.spacedBy(8.dp)
                ) {
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.SpaceBetween,
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        Text(
                            text = prop.title,
                            color = p.text,
                            fontSize = 14.5.sp,
                            fontWeight = FontWeight.Bold
                        )
                        val statusTag = when (prop.status) {
                            "pending" -> "待确认"
                            "executing" -> "执行中"
                            "done" -> "已执行生效"
                            "cancelled" -> "已取消"
                            else -> "执行未通过"
                        }
                        val statusBg = when (prop.status) {
                            "done" -> p.okBg
                            "failed" -> p.errBg
                            "cancelled" -> p.mutedBg
                            else -> p.cardAlt
                        }
                        val statusFg = when (prop.status) {
                            "done" -> p.ok
                            "failed" -> p.err
                            "cancelled" -> p.sub
                            else -> p.brand
                        }
                        Surface(shape = RoundedCornerShape(999.dp), color = statusBg) {
                            Text(
                                text = statusTag,
                                color = statusFg,
                                fontSize = 11.sp,
                                fontWeight = FontWeight.SemiBold,
                                modifier = Modifier.padding(horizontal = 9.dp, vertical = 3.dp)
                            )
                        }
                    }

                    Surface(
                        shape = RoundedCornerShape(12.dp),
                        color = p.bg,
                        modifier = Modifier.fillMaxWidth()
                    ) {
                        Column(
                            modifier = Modifier.padding(10.dp),
                            verticalArrangement = Arrangement.spacedBy(4.dp)
                        ) {
                            Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween) {
                                Text("目标网关", color = p.sub, fontSize = 11.5.sp)
                                Text("${prop.routerTitle} (${prop.routerRegion})", color = p.text, fontSize = 11.5.sp, fontWeight = FontWeight.Medium)
                            }
                            Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween) {
                                Text("当前通道", color = p.sub, fontSize = 11.5.sp)
                                Text(
                                    text = prop.channelLabel,
                                    color = if (prop.isLanChannel) p.ok else p.brand,
                                    fontSize = 11.5.sp,
                                    fontWeight = FontWeight.SemiBold
                                )
                            }
                            Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween) {
                                Text("接口路径", color = p.sub, fontSize = 11.5.sp)
                                Text(
                                    text = "${prop.method} ${prop.path}",
                                    color = p.sub,
                                    fontSize = 11.sp,
                                    fontFamily = FontFamily.Monospace
                                )
                            }
                        }
                    }

                    Text(prop.summary, color = p.text, fontSize = 12.5.sp, lineHeight = 18.sp)

                    if (prop.resultDetail.isNotBlank()) {
                        Text(
                            text = prop.resultDetail,
                            color = if (prop.status == "done") p.ok else if (prop.status == "failed") p.err else p.sub,
                            fontSize = 12.sp,
                            fontWeight = FontWeight.Medium
                        )
                    }

                    if (prop.status == "pending") {
                        Row(
                            modifier = Modifier.fillMaxWidth(),
                            horizontalArrangement = Arrangement.spacedBy(10.dp)
                        ) {
                            OutlinedButton(
                                onClick = onCancel,
                                modifier = Modifier.weight(1f),
                                shape = RoundedCornerShape(12.dp)
                            ) {
                                Text("取消", color = p.sub, fontSize = 13.sp)
                            }
                            Button(
                                onClick = onConfirm,
                                modifier = Modifier.weight(1.3f),
                                shape = RoundedCornerShape(12.dp),
                                colors = ButtonDefaults.buttonColors(containerColor = p.brand)
                            ) {
                                Text("确认执行", color = Color.White, fontSize = 13.sp, fontWeight = FontWeight.SemiBold)
                            }
                        }
                    }
                }
            }
        }

        // 3. Channel / Tier-3 Hard-Block Guard Card
        msg.guardBlock?.let { g ->
            val fg = if (g.isZeroTierGuard) p.warn else p.err
            val bg = if (g.isZeroTierGuard) p.warnBg else p.errBg
            Surface(
                shape = RoundedCornerShape(16.dp),
                color = bg,
                border = BorderStroke(1.dp, fg),
                modifier = Modifier.fillMaxWidth()
            ) {
                Column(
                    modifier = Modifier.padding(14.dp),
                    verticalArrangement = Arrangement.spacedBy(7.dp)
                ) {
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.SpaceBetween,
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        Text(g.title, color = fg, fontSize = 14.sp, fontWeight = FontWeight.Bold)
                        Text(
                            text = g.code,
                            color = fg,
                            fontSize = 10.5.sp,
                            fontFamily = FontFamily.Monospace,
                            fontWeight = FontWeight.SemiBold
                        )
                    }
                    Surface(
                        shape = RoundedCornerShape(10.dp),
                        color = p.card,
                        modifier = Modifier.fillMaxWidth()
                    ) {
                        Column(
                            modifier = Modifier.padding(10.dp),
                            verticalArrangement = Arrangement.spacedBy(3.dp)
                        ) {
                            Text("目标网关：${g.routerTitle} (${g.routerRegion})", color = p.text, fontSize = 12.sp)
                            Text("当前通道：${g.channelLabel}", color = p.sub, fontSize = 11.5.sp)
                        }
                    }
                    Text(g.reason, color = p.text, fontSize = 12.sp, lineHeight = 17.5.sp)
                }
            }
        }
    }
}

@Composable
fun AiWindowSettingsSubScreen(vm: ZwrtViewModel) {
    val p = LocalZwrtPalette.current
    val scope = rememberCoroutineScope()

    var showEntry by remember(vm.aiWindowConfig) { mutableStateOf(vm.aiWindowConfig.showEntryButton) }
    var providerId by remember(vm.aiWindowConfig) { mutableStateOf(vm.aiWindowConfig.providerId) }
    var baseUrl by remember(vm.aiWindowConfig) { mutableStateOf(vm.aiWindowConfig.baseUrl) }
    var model by remember(vm.aiWindowConfig) { mutableStateOf(vm.aiWindowConfig.model) }
    var apiKey by remember(vm.aiWindowConfig) { mutableStateOf(vm.aiWindowConfig.apiKey) }
    var showKey by remember { mutableStateOf(false) }
    var pickingProvider by remember { mutableStateOf(false) }
    var testing by remember { mutableStateOf(false) }
    var testResult by remember { mutableStateOf<Pair<Boolean, String>?>(null) }

    BackHandler(enabled = pickingProvider) {
        pickingProvider = false
    }

    if (pickingProvider) {
        Column(modifier = Modifier.fillMaxSize().background(p.bg)) {
            SubPageTopBar(
                title = "选择模型服务商",
                onBack = { pickingProvider = false }
            )
            Column(
                modifier = Modifier
                    .fillMaxSize()
                    .verticalScroll(rememberScrollState())
                    .padding(horizontal = 16.dp, vertical = 14.dp)
            ) {
                Surface(
                    shape = RoundedCornerShape(18.dp),
                    color = p.card,
                    border = BorderStroke(1.dp, p.border),
                    modifier = Modifier.fillMaxWidth()
                ) {
                    Column {
                        AiAssistantEngine.PROVIDER_PRESETS.forEachIndexed { idx, preset ->
                            if (idx > 0) HorizontalDivider(color = p.border, thickness = 0.8.dp)
                            val active = providerId == preset.id
                            Row(
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .clickable {
                                        providerId = preset.id
                                        baseUrl = preset.baseUrl
                                        model = preset.defaultModel
                                        testResult = null
                                        pickingProvider = false
                                    }
                                    .padding(horizontal = 16.dp, vertical = 14.dp),
                                horizontalArrangement = Arrangement.SpaceBetween,
                                verticalAlignment = Alignment.CenterVertically
                            ) {
                                Column(
                                    modifier = Modifier.weight(1f).padding(end = 10.dp),
                                    verticalArrangement = Arrangement.spacedBy(3.dp)
                                ) {
                                    Text(
                                        text = preset.name,
                                        color = if (active) p.brand else p.text,
                                        fontSize = 14.5.sp,
                                        fontWeight = FontWeight.SemiBold
                                    )
                                    Text(
                                        text = preset.desc,
                                        color = p.sub,
                                        fontSize = 12.sp
                                    )
                                }
                                if (active) {
                                    Icon(Icons.Rounded.Check, contentDescription = null, tint = p.brand, modifier = Modifier.size(19.dp))
                                }
                            }
                        }
                    }
                }
            }
        }
        return
    }

    val currentPreset = AiAssistantEngine.presetById(providerId)

    Column(modifier = Modifier.fillMaxSize().background(p.bg)) {
        SubPageTopBar(
            title = "AI 窗口设置",
            onBack = { vm.closeSub() }
        )

        Column(
            modifier = Modifier
                .fillMaxSize()
                .verticalScroll(rememberScrollState())
                .padding(horizontal = 16.dp, vertical = 14.dp),
            verticalArrangement = Arrangement.spacedBy(14.dp)
        ) {
            ZwrtCard {
                ZwrtSwitchRow(
                    title = "顶栏显示 AI 窗口入口",
                    subtitle = "关闭后可隐藏主页顶栏按钮，仍可在工具箱打开",
                    checked = showEntry,
                    onCheckedChange = { want ->
                        showEntry = want
                        vm.saveAiWindowConfig(
                            AiWindowConfig(
                                showEntryButton = want,
                                providerId = providerId,
                                baseUrl = baseUrl,
                                model = model,
                                apiKey = apiKey
                            )
                        )
                    }
                )
            }

            ZwrtCard {
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .clip(RoundedCornerShape(10.dp))
                        .clickable { pickingProvider = true }
                        .padding(vertical = 4.dp),
                    horizontalArrangement = Arrangement.SpaceBetween,
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    Column {
                        Text("模型服务商", color = p.text, fontSize = 14.5.sp, fontWeight = FontWeight.Medium)
                        Text("兼容任意 OpenAI /chat/completions 接口", color = p.sub, fontSize = 11.5.sp)
                    }
                    Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(4.dp)) {
                        Text(currentPreset.name, color = p.brand, fontSize = 13.5.sp, fontWeight = FontWeight.SemiBold)
                        Icon(Icons.Rounded.ChevronRight, contentDescription = null, tint = p.sub, modifier = Modifier.size(18.dp))
                    }
                }

                HorizontalDivider(color = p.border, thickness = 0.8.dp)

                ZwrtTextField(
                    label = "接口 Base URL",
                    value = baseUrl,
                    onValueChange = { baseUrl = it; testResult = null },
                    placeholder = "https://api.deepseek.com/v1"
                )

                ZwrtTextField(
                    label = "模型名称",
                    value = model,
                    onValueChange = { model = it; testResult = null },
                    placeholder = "deepseek-chat"
                )

                Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
                    Text(
                        text = if (providerId == "ollama") "API Key（局域网 Ollama 可留空）" else "API Key（仅保存在本机）",
                        color = p.sub,
                        fontSize = 12.sp,
                        fontWeight = FontWeight.Medium
                    )
                    OutlinedTextField(
                        value = apiKey,
                        onValueChange = { apiKey = it; testResult = null },
                        singleLine = true,
                        placeholder = { Text("sk-...", color = p.sub, fontSize = 13.sp) },
                        visualTransformation = if (showKey) VisualTransformation.None else PasswordVisualTransformation(),
                        trailingIcon = {
                            IconButton(onClick = { showKey = !showKey }) {
                                Icon(
                                    imageVector = if (showKey) Icons.Rounded.VisibilityOff else Icons.Rounded.Visibility,
                                    contentDescription = "显示密钥",
                                    tint = p.sub
                                )
                            }
                        },
                        shape = RoundedCornerShape(12.dp),
                        colors = OutlinedTextFieldDefaults.colors(
                            focusedBorderColor = p.brand,
                            unfocusedBorderColor = p.border,
                            focusedTextColor = p.text,
                            unfocusedTextColor = p.text
                        ),
                        modifier = Modifier.fillMaxWidth()
                    )
                }

                testResult?.let { (ok, msg) ->
                    Surface(
                        shape = RoundedCornerShape(10.dp),
                        color = if (ok) p.okBg else p.errBg,
                        modifier = Modifier.fillMaxWidth()
                    ) {
                        Text(
                            text = msg,
                            color = if (ok) p.ok else p.err,
                            fontSize = 12.sp,
                            fontWeight = FontWeight.Medium,
                            modifier = Modifier.padding(horizontal = 12.dp, vertical = 9.dp)
                        )
                    }
                }

                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.spacedBy(10.dp)
                ) {
                    OutlinedButton(
                        enabled = !testing,
                        onClick = {
                            testing = true
                            testResult = null
                            val candidate = AiWindowConfig(showEntry, providerId, baseUrl, model, apiKey)
                            scope.launch {
                                testResult = AiAssistantEngine.testModelConnection(candidate)
                                testing = false
                            }
                        },
                        modifier = Modifier.weight(1f),
                        shape = RoundedCornerShape(12.dp)
                    ) {
                        Text(if (testing) "测试中..." else "测试连通", fontSize = 13.sp)
                    }
                    Button(
                        onClick = {
                            vm.saveAiWindowConfig(
                                AiWindowConfig(
                                    showEntryButton = showEntry,
                                    providerId = providerId,
                                    baseUrl = baseUrl,
                                    model = model,
                                    apiKey = apiKey
                                )
                            )
                            vm.showToast("AI 窗口配置已保存")
                            vm.closeSub()
                        },
                        modifier = Modifier.weight(1.2f),
                        shape = RoundedCornerShape(12.dp),
                        colors = ButtonDefaults.buttonColors(containerColor = p.brand)
                    ) {
                        Text("保存配置", color = Color.White, fontSize = 13.sp, fontWeight = FontWeight.SemiBold)
                    }
                }
            }

            // Link to Router-side external AI token settings
            Surface(
                shape = RoundedCornerShape(16.dp),
                color = p.card,
                border = BorderStroke(1.dp, p.border),
                modifier = Modifier
                    .fillMaxWidth()
                    .clip(RoundedCornerShape(16.dp))
                    .clickable { vm.openSub(SubRoute.AiAccessPort) }
            ) {
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(horizontal = 16.dp, vertical = 14.dp),
                    horizontalArrangement = Arrangement.SpaceBetween,
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    Column(modifier = Modifier.weight(1f)) {
                        Text("路由端 AI 访问口令牌", color = p.text, fontSize = 14.sp, fontWeight = FontWeight.SemiBold)
                        Text("供电脑端 Agent 直连当前网关 /v1/* 接口", color = p.sub, fontSize = 12.sp)
                    }
                    Icon(Icons.Rounded.ChevronRight, contentDescription = null, tint = p.sub, modifier = Modifier.size(18.dp))
                }
            }
        }
    }
}
