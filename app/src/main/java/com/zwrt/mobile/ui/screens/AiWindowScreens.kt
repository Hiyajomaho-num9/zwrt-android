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
import java.util.UUID

private val QUICK_PROMPTS = listOf(
    "巡检全屋状态" to "巡检全部设备状态",
    "在线终端" to "查看在线终端",
    "开启访客热点" to "开启访客热点",
    "新终端标为已知" to "将新终端标为已知",
    "切换游戏优先" to "切换智能流控为游戏优先",
    "异地改网段测试" to "修改局域网网段",
    "禁区拦截测试" to "修改宽带 PPPoE 拨号"
)

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun AiWindowSubScreen(vm: ZwrtViewModel) {
    val p = LocalZwrtPalette.current
    val listState = rememberLazyListState()
    val scope = rememberCoroutineScope()
    var inputText by remember { mutableStateOf("") }
    var showChannelSheet by remember { mutableStateOf(false) }
    var sheetChannelId by remember { mutableStateOf("") }
    var sheetRefreshing by remember { mutableStateOf(false) }
    var sheetError by remember { mutableStateOf<String?>(null) }

    val cfg = vm.aiWindowConfig
    val activeCh = cfg.activeChannel()
    val preset = remember(cfg.effectiveProviderId()) { AiAssistantEngine.presetById(cfg.effectiveProviderId()) }
    val channelTitle = cfg.effectiveChannelName().ifBlank { preset.name }
    val modeLabel = if (cfg.hasRemoteModelReady()) {
        "$channelTitle · ${cfg.effectiveModel()}"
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
        // Clean Top Bar with 1-tap Channel/Model Switcher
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
                Column(
                    modifier = Modifier
                        .weight(1f)
                        .clip(RoundedCornerShape(10.dp))
                        .clickable {
                            if (cfg.channels.isNotEmpty()) {
                                sheetChannelId = activeCh?.id ?: cfg.channels.first().id
                                sheetError = null
                                showChannelSheet = true
                            } else {
                                vm.openSub(SubRoute.AiWindowSettings)
                            }
                        }
                        .padding(horizontal = 4.dp, vertical = 2.dp)
                ) {
                    Text(
                        text = "AI 窗口",
                        color = p.text,
                        fontSize = 17.sp,
                        fontWeight = FontWeight.Bold,
                        maxLines = 1
                    )
                    Row(
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(2.dp)
                    ) {
                        Text(
                            text = modeLabel,
                            color = if (cfg.hasRemoteModelReady()) p.brand else p.sub,
                            fontSize = 11.5.sp,
                            fontWeight = if (cfg.hasRemoteModelReady()) FontWeight.Medium else FontWeight.Normal,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis
                        )
                        Icon(
                            imageVector = Icons.Rounded.KeyboardArrowDown,
                            contentDescription = "切换渠道模型",
                            tint = p.sub,
                            modifier = Modifier.size(14.dp)
                        )
                    }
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
                                text = "直接复用手机局域网直连及内置 ZeroTier 加密通道，无需在路由器部署额外模型服务。支持配置多个模型渠道并自动拉取模型列表，所有写操作均须点击确认卡后下发。",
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
                                        text = "添加模型渠道并自动获取可用模型列表",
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

    // 1-Tap Multi-Channel & Model Switcher Bottom Sheet
    if (showChannelSheet) {
        val currentSheetCh = cfg.channels.firstOrNull { it.id == sheetChannelId } ?: cfg.channels.firstOrNull()
        ModalBottomSheet(
            onDismissRequest = { showChannelSheet = false },
            containerColor = p.card
        ) {
            Column(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(horizontal = 18.dp, vertical = 6.dp)
                    .navigationBarsPadding(),
                verticalArrangement = Arrangement.spacedBy(12.dp)
            ) {
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.SpaceBetween,
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    Text("切换模型渠道", color = p.text, fontSize = 16.sp, fontWeight = FontWeight.Bold)
                    Row(horizontalArrangement = Arrangement.spacedBy(4.dp)) {
                        if (currentSheetCh != null) {
                            TextButton(
                                enabled = !sheetRefreshing,
                                onClick = {
                                    sheetRefreshing = true
                                    sheetError = null
                                    scope.launch {
                                        val res = AiAssistantEngine.fetchAvailableModels(
                                            currentSheetCh.baseUrl,
                                            currentSheetCh.apiKey
                                        )
                                        res.onSuccess { list ->
                                            val updated = currentSheetCh.copy(
                                                cachedModels = list,
                                                model = currentSheetCh.model.ifBlank { list.firstOrNull().orEmpty() }
                                            )
                                            vm.upsertAiChannel(updated, activate = (currentSheetCh.id == cfg.activeChannelId))
                                            vm.showToast("已刷新 ${list.size} 个模型")
                                        }.onFailure { err ->
                                            sheetError = err.message ?: "刷新模型失败"
                                        }
                                        sheetRefreshing = false
                                    }
                                }
                            ) {
                                Text(if (sheetRefreshing) "拉取中..." else "刷新模型", fontSize = 12.5.sp)
                            }
                        }
                        TextButton(onClick = {
                            showChannelSheet = false
                            vm.openSub(SubRoute.AiWindowSettings)
                        }) {
                            Text("管理渠道", fontSize = 12.5.sp, fontWeight = FontWeight.SemiBold)
                        }
                    }
                }

                // Multi-Channel Selector Chips
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .horizontalScroll(rememberScrollState()),
                    horizontalArrangement = Arrangement.spacedBy(8.dp)
                ) {
                    cfg.channels.forEach { ch ->
                        val selected = ch.id == currentSheetCh?.id
                        Surface(
                            shape = RoundedCornerShape(999.dp),
                            color = if (selected) p.brand else p.bg,
                            border = BorderStroke(1.dp, if (selected) p.brand else p.border),
                            modifier = Modifier
                                .clip(RoundedCornerShape(999.dp))
                                .clickable {
                                    sheetChannelId = ch.id
                                    sheetError = null
                                }
                        ) {
                            Text(
                                text = ch.name,
                                color = if (selected) Color.White else p.text,
                                fontSize = 12.5.sp,
                                fontWeight = if (selected) FontWeight.SemiBold else FontWeight.Medium,
                                modifier = Modifier.padding(horizontal = 13.dp, vertical = 7.dp)
                            )
                        }
                    }
                }

                sheetError?.let { err ->
                    Text(err, color = p.err, fontSize = 12.sp)
                }

                if (currentSheetCh != null) {
                    val modelsList = currentSheetCh.cachedModels.ifEmpty {
                        if (currentSheetCh.model.isNotBlank()) listOf(currentSheetCh.model) else emptyList()
                    }
                    if (modelsList.isEmpty()) {
                        Text(
                            text = "该渠道尚未拉取模型列表，点击右上角「刷新模型」自动获取。",
                            color = p.sub,
                            fontSize = 12.5.sp,
                            modifier = Modifier.padding(vertical = 12.dp)
                        )
                    } else {
                        Column(
                            modifier = Modifier
                                .fillMaxWidth()
                                .heightIn(max = 320.dp)
                                .verticalScroll(rememberScrollState()),
                            verticalArrangement = Arrangement.spacedBy(4.dp)
                        ) {
                            modelsList.forEach { mid ->
                                val isActiveModel = currentSheetCh.id == cfg.activeChannelId && currentSheetCh.model == mid
                                Row(
                                    modifier = Modifier
                                        .fillMaxWidth()
                                        .clip(RoundedCornerShape(12.dp))
                                        .background(if (isActiveModel) p.cardAlt else Color.Transparent)
                                        .clickable {
                                            vm.selectAiChannelAndModel(currentSheetCh.id, mid)
                                            showChannelSheet = false
                                            vm.showToast("已切换至 ${currentSheetCh.name} · $mid")
                                        }
                                        .padding(horizontal = 12.dp, vertical = 11.dp),
                                    horizontalArrangement = Arrangement.SpaceBetween,
                                    verticalAlignment = Alignment.CenterVertically
                                ) {
                                    Text(
                                        text = mid,
                                        color = if (isActiveModel) p.brand else p.text,
                                        fontSize = 13.5.sp,
                                        fontWeight = if (isActiveModel) FontWeight.SemiBold else FontWeight.Normal,
                                        fontFamily = FontFamily.Monospace,
                                        maxLines = 1,
                                        overflow = TextOverflow.Ellipsis,
                                        modifier = Modifier.weight(1f).padding(end = 8.dp)
                                    )
                                    if (isActiveModel) {
                                        Icon(Icons.Rounded.Check, contentDescription = null, tint = p.brand, modifier = Modifier.size(18.dp))
                                    }
                                }
                            }
                        }
                    }
                }
                Spacer(modifier = Modifier.height(8.dp))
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
    val cfg = vm.aiWindowConfig

    // Subview stack inside settings: "list" -> "edit" -> "pick_template" | "pick_model"
    var page by remember { mutableStateOf("list") }
    var editId by remember { mutableStateOf("") }
    var editName by remember { mutableStateOf("") }
    var editProviderId by remember { mutableStateOf("custom") }
    var editBaseUrl by remember { mutableStateOf("") }
    var editApiKey by remember { mutableStateOf("") }
    var editModel by remember { mutableStateOf("") }
    var editCachedModels by remember { mutableStateOf<List<String>>(emptyList()) }
    var showKey by remember { mutableStateOf(false) }

    var fetchingModels by remember { mutableStateOf(false) }
    var fetchFeedback by remember { mutableStateOf<Pair<Boolean, String>?>(null) }
    var testing by remember { mutableStateOf(false) }
    var testResult by remember { mutableStateOf<Pair<Boolean, String>?>(null) }

    var modelSearch by remember { mutableStateOf("") }
    var modelFamilyFilter by remember { mutableStateOf("全部") }
    var showManualModelInput by remember { mutableStateOf(false) }
    var manualModelDraft by remember { mutableStateOf("") }

    fun openEditor(existing: AiChannelProfile?) {
        if (existing != null) {
            editId = existing.id
            editName = existing.name
            editProviderId = existing.providerId
            editBaseUrl = existing.baseUrl
            editApiKey = existing.apiKey
            editModel = existing.model
            editCachedModels = existing.cachedModels
        } else {
            editId = UUID.randomUUID().toString()
            editName = "自定义渠道"
            editProviderId = "custom"
            editBaseUrl = ""
            editApiKey = ""
            editModel = ""
            editCachedModels = emptyList()
        }
        showKey = false
        fetchFeedback = null
        testResult = null
        page = "edit"
    }

    fun triggerAutoFetchModels(openPickerOnSuccess: Boolean = false) {
        if (fetchingModels) return
        fetchingModels = true
        fetchFeedback = null
        scope.launch {
            val res = AiAssistantEngine.fetchAvailableModels(editBaseUrl, editApiKey)
            res.onSuccess { list ->
                editCachedModels = list
                if (editModel.isBlank() || editModel !in list) {
                    editModel = list.firstOrNull().orEmpty()
                }
                fetchFeedback = true to "已自动获取 ${list.size} 个模型"
                if (openPickerOnSuccess) {
                    modelSearch = ""
                    modelFamilyFilter = "全部"
                    showManualModelInput = false
                    page = "pick_model"
                }
            }.onFailure { err ->
                fetchFeedback = false to "拉取模型失败：${err.message ?: "请检查接口地址及密钥"}"
            }
            fetchingModels = false
        }
    }

    BackHandler(enabled = page != "list") {
        page = when (page) {
            "pick_template", "pick_model" -> "edit"
            else -> "list"
        }
    }

    // Subview 1: Dedicated Template Picker
    if (page == "pick_template") {
        Column(modifier = Modifier.fillMaxSize().background(p.bg)) {
            SubPageTopBar(title = "选择渠道预设模板", onBack = { page = "edit" })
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
                            val active = editProviderId == preset.id
                            Row(
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .clickable {
                                        editProviderId = preset.id
                                        editName = preset.name
                                        editBaseUrl = preset.baseUrl
                                        if (editModel.isBlank()) editModel = preset.defaultModel
                                        fetchFeedback = null
                                        testResult = null
                                        page = "edit"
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
                                    Text(preset.desc, color = p.sub, fontSize = 12.sp)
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

    // Subview 2: Dedicated Auto-Fetched Model Picker (Search + Vendor Group + 1-Tap Select)
    if (page == "pick_model") {
        val families = remember(editCachedModels) {
            listOf("全部") + editCachedModels.map { AiAssistantEngine.extractModelFamily(it) }.distinct()
        }
        val filteredModels = remember(editCachedModels, modelSearch, modelFamilyFilter) {
            editCachedModels.filter { mid ->
                val famOk = modelFamilyFilter == "全部" || AiAssistantEngine.extractModelFamily(mid) == modelFamilyFilter
                val qOk = modelSearch.isBlank() || mid.contains(modelSearch.trim(), ignoreCase = true)
                famOk && qOk
            }
        }

        Column(modifier = Modifier.fillMaxSize().background(p.bg)) {
            SubPageTopBar(
                title = "选择模型 (${editCachedModels.size})",
                onBack = { page = "edit" },
                saveText = if (fetchingModels) "拉取中" else "重新获取",
                saving = fetchingModels,
                onSave = { triggerAutoFetchModels(openPickerOnSuccess = false) }
            )

            Column(
                modifier = Modifier
                    .fillMaxSize()
                    .padding(horizontal = 16.dp, vertical = 10.dp),
                verticalArrangement = Arrangement.spacedBy(10.dp)
            ) {
                OutlinedTextField(
                    value = modelSearch,
                    onValueChange = { modelSearch = it },
                    placeholder = { Text("搜索模型名称，如 DeepSeek / Qwen / GLM", color = p.sub, fontSize = 13.sp) },
                    singleLine = true,
                    leadingIcon = { Icon(Icons.Rounded.Search, contentDescription = null, tint = p.sub, modifier = Modifier.size(18.dp)) },
                    shape = RoundedCornerShape(14.dp),
                    colors = OutlinedTextFieldDefaults.colors(
                        focusedBorderColor = p.brand,
                        unfocusedBorderColor = p.border,
                        focusedContainerColor = p.card,
                        unfocusedContainerColor = p.card,
                        focusedTextColor = p.text,
                        unfocusedTextColor = p.text
                    ),
                    modifier = Modifier.fillMaxWidth()
                )

                if (families.size > 2) {
                    Row(
                        modifier = Modifier
                            .fillMaxWidth()
                            .horizontalScroll(rememberScrollState()),
                        horizontalArrangement = Arrangement.spacedBy(8.dp)
                    ) {
                        families.forEach { fam ->
                            val selected = modelFamilyFilter == fam
                            Surface(
                                shape = RoundedCornerShape(999.dp),
                                color = if (selected) p.brand else p.card,
                                border = BorderStroke(1.dp, if (selected) p.brand else p.border),
                                modifier = Modifier
                                    .clip(RoundedCornerShape(999.dp))
                                    .clickable { modelFamilyFilter = fam }
                            ) {
                                Text(
                                    text = fam,
                                    color = if (selected) Color.White else p.text,
                                    fontSize = 12.sp,
                                    fontWeight = if (selected) FontWeight.SemiBold else FontWeight.Normal,
                                    modifier = Modifier.padding(horizontal = 12.dp, vertical = 6.dp)
                                )
                            }
                        }
                    }
                }

                fetchFeedback?.let { (ok, msg) ->
                    if (!ok) Text(msg, color = p.err, fontSize = 12.sp)
                }

                LazyColumn(
                    modifier = Modifier.weight(1f).fillMaxWidth(),
                    verticalArrangement = Arrangement.spacedBy(6.dp)
                ) {
                    if (filteredModels.isEmpty()) {
                        item {
                            ZwrtCard {
                                Text(
                                    text = if (editCachedModels.isEmpty()) "尚未获取到模型，请点击右上角「重新获取」" else "没有匹配当前筛选的模型",
                                    color = p.sub,
                                    fontSize = 13.sp
                                )
                            }
                        }
                    } else {
                        items(filteredModels, key = { it }) { mid ->
                            val selected = editModel == mid
                            Surface(
                                shape = RoundedCornerShape(14.dp),
                                color = p.card,
                                border = BorderStroke(1.dp, if (selected) p.brand else p.border),
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .clip(RoundedCornerShape(14.dp))
                                    .clickable {
                                        editModel = mid
                                        testResult = null
                                        page = "edit"
                                    }
                            ) {
                                Row(
                                    modifier = Modifier
                                        .fillMaxWidth()
                                        .padding(horizontal = 14.dp, vertical = 13.dp),
                                    horizontalArrangement = Arrangement.SpaceBetween,
                                    verticalAlignment = Alignment.CenterVertically
                                ) {
                                    Text(
                                        text = mid,
                                        color = if (selected) p.brand else p.text,
                                        fontSize = 13.5.sp,
                                        fontWeight = if (selected) FontWeight.SemiBold else FontWeight.Medium,
                                        fontFamily = FontFamily.Monospace,
                                        modifier = Modifier.weight(1f).padding(end = 8.dp)
                                    )
                                    if (selected) {
                                        Icon(Icons.Rounded.Check, contentDescription = null, tint = p.brand, modifier = Modifier.size(18.dp))
                                    }
                                }
                            }
                        }
                    }

                    item {
                        Spacer(modifier = Modifier.height(6.dp))
                        if (!showManualModelInput) {
                            TextButton(
                                onClick = {
                                    manualModelDraft = editModel
                                    showManualModelInput = true
                                }
                            ) {
                                Text("接口未开放 /models？手动输入模型名称", color = p.sub, fontSize = 12.sp)
                            }
                        } else {
                            ZwrtCard {
                                ZwrtTextField(
                                    label = "手动模型 ID（备用）",
                                    value = manualModelDraft,
                                    onValueChange = { manualModelDraft = it },
                                    placeholder = "例如 deepseek-chat"
                                )
                                Button(
                                    onClick = {
                                        if (manualModelDraft.isNotBlank()) {
                                            editModel = manualModelDraft.trim()
                                            editCachedModels = (listOf(editModel) + editCachedModels).distinct()
                                            page = "edit"
                                        }
                                    },
                                    modifier = Modifier.fillMaxWidth(),
                                    shape = RoundedCornerShape(12.dp),
                                    colors = ButtonDefaults.buttonColors(containerColor = p.brand)
                                ) {
                                    Text("使用该模型", color = Color.White, fontSize = 13.sp)
                                }
                            }
                        }
                    }
                }
            }
        }
        return
    }

    // Subview 3: Dedicated Add / Edit Channel Form
    if (page == "edit") {
        val tpl = AiAssistantEngine.presetById(editProviderId)
        Column(modifier = Modifier.fillMaxSize().background(p.bg)) {
            SubPageTopBar(
                title = if (cfg.channels.any { it.id == editId }) "编辑模型渠道" else "新增模型渠道",
                onBack = { page = "list" }
            )

            Column(
                modifier = Modifier
                    .fillMaxSize()
                    .verticalScroll(rememberScrollState())
                    .padding(horizontal = 16.dp, vertical = 14.dp),
                verticalArrangement = Arrangement.spacedBy(14.dp)
            ) {
                ZwrtCard {
                    Row(
                        modifier = Modifier
                            .fillMaxWidth()
                            .clip(RoundedCornerShape(10.dp))
                            .clickable { page = "pick_template" }
                            .padding(vertical = 4.dp),
                        horizontalArrangement = Arrangement.SpaceBetween,
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        Column {
                            Text("预设模板", color = p.text, fontSize = 14.sp, fontWeight = FontWeight.Medium)
                            Text("可快速填充主流服务商或选用自定义中转", color = p.sub, fontSize = 11.5.sp)
                        }
                        Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(4.dp)) {
                            Text(tpl.name, color = p.brand, fontSize = 13.sp, fontWeight = FontWeight.SemiBold)
                            Icon(Icons.Rounded.ChevronRight, contentDescription = null, tint = p.sub, modifier = Modifier.size(18.dp))
                        }
                    }

                    HorizontalDivider(color = p.border, thickness = 0.8.dp)

                    ZwrtTextField(
                        label = "渠道名称",
                        value = editName,
                        onValueChange = { editName = it },
                        placeholder = "例如 自建中转 / DeepSeek"
                    )

                    ZwrtTextField(
                        label = "接口 Base URL",
                        value = editBaseUrl,
                        onValueChange = { editBaseUrl = it; fetchFeedback = null; testResult = null },
                        placeholder = "https://api.openai.com/v1"
                    )

                    Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
                        Text(
                            text = if (editProviderId == "ollama") "API Key（局域网 Ollama 可留空）" else "API Key（仅保存在本机）",
                            color = p.sub,
                            fontSize = 12.sp,
                            fontWeight = FontWeight.Medium
                        )
                        OutlinedTextField(
                            value = editApiKey,
                            onValueChange = { editApiKey = it; fetchFeedback = null; testResult = null },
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
                }

                // Auto-Fetch Models & Visual Model Picker Card
                ZwrtCard {
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.SpaceBetween,
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        Column(modifier = Modifier.weight(1f)) {
                            Text("模型选择", color = p.text, fontSize = 14.5.sp, fontWeight = FontWeight.SemiBold)
                            Text("自动拉取接口全部可用模型，无需手填", color = p.sub, fontSize = 11.5.sp)
                        }
                        OutlinedButton(
                            enabled = !fetchingModels,
                            onClick = { triggerAutoFetchModels(openPickerOnSuccess = false) },
                            shape = RoundedCornerShape(12.dp),
                            contentPadding = PaddingValues(horizontal = 12.dp, vertical = 6.dp)
                        ) {
                            Text(
                                text = if (fetchingModels) "获取中..." else "自动获取模型",
                                fontSize = 12.5.sp,
                                fontWeight = FontWeight.SemiBold,
                                color = p.brand
                            )
                        }
                    }

                    HorizontalDivider(color = p.border, thickness = 0.8.dp)

                    Row(
                        modifier = Modifier
                            .fillMaxWidth()
                            .clip(RoundedCornerShape(12.dp))
                            .background(p.bg)
                            .clickable {
                                if (editCachedModels.isEmpty() && editBaseUrl.isNotBlank()) {
                                    triggerAutoFetchModels(openPickerOnSuccess = true)
                                } else {
                                    modelSearch = ""
                                    modelFamilyFilter = "全部"
                                    showManualModelInput = false
                                    page = "pick_model"
                                }
                            }
                            .padding(horizontal = 12.dp, vertical = 12.dp),
                        horizontalArrangement = Arrangement.SpaceBetween,
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        Column(modifier = Modifier.weight(1f).padding(end = 8.dp)) {
                            Text("当前选用模型", color = p.sub, fontSize = 11.sp)
                            Text(
                                text = editModel.ifBlank { "点击自动获取并选择模型" },
                                color = if (editModel.isBlank()) p.sub else p.text,
                                fontSize = 13.5.sp,
                                fontWeight = FontWeight.SemiBold,
                                fontFamily = if (editModel.isBlank()) FontFamily.Default else FontFamily.Monospace,
                                maxLines = 1,
                                overflow = TextOverflow.Ellipsis,
                                modifier = Modifier.padding(top = 2.dp)
                            )
                        }
                        Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(4.dp)) {
                            if (editCachedModels.isNotEmpty()) {
                                Text("共 ${editCachedModels.size} 个", color = p.brand, fontSize = 12.sp, fontWeight = FontWeight.Medium)
                            }
                            Icon(Icons.Rounded.ChevronRight, contentDescription = null, tint = p.sub, modifier = Modifier.size(18.dp))
                        }
                    }

                    fetchFeedback?.let { (ok, msg) ->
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
                                modifier = Modifier.padding(horizontal = 12.dp, vertical = 8.dp)
                            )
                        }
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
                                modifier = Modifier.padding(horizontal = 12.dp, vertical = 8.dp)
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
                                val draftCh = AiChannelProfile(
                                    id = editId,
                                    name = editName.trim().ifBlank { tpl.name },
                                    providerId = editProviderId,
                                    baseUrl = editBaseUrl.trim().trimEnd('/'),
                                    apiKey = editApiKey.trim(),
                                    model = editModel.trim(),
                                    cachedModels = editCachedModels
                                )
                                val draftCfg = AiWindowConfig(
                                    showEntryButton = cfg.showEntryButton,
                                    activeChannelId = draftCh.id,
                                    channels = listOf(draftCh)
                                )
                                scope.launch {
                                    testResult = AiAssistantEngine.testModelConnection(draftCfg)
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
                                val cleanUrl = editBaseUrl.trim().trimEnd('/')
                                if (!cleanUrl.startsWith("http://") && !cleanUrl.startsWith("https://")) {
                                    vm.showToast("请填写有效的 Base URL（http:// 或 https://）")
                                    return@Button
                                }
                                if (editModel.isBlank()) {
                                    vm.showToast("请先点击「自动获取模型」并选用一个模型")
                                    return@Button
                                }
                                val saved = AiChannelProfile(
                                    id = editId,
                                    name = editName.trim().ifBlank { tpl.name },
                                    providerId = editProviderId,
                                    baseUrl = cleanUrl,
                                    apiKey = editApiKey.trim(),
                                    model = editModel.trim(),
                                    cachedModels = (listOf(editModel.trim()) + editCachedModels).distinct()
                                )
                                vm.upsertAiChannel(saved, activate = true)
                                vm.showToast("渠道「${saved.name}」已保存并设为当前使用")
                                page = "list"
                            },
                            modifier = Modifier.weight(1.25f),
                            shape = RoundedCornerShape(12.dp),
                            colors = ButtonDefaults.buttonColors(containerColor = p.brand)
                        ) {
                            Text("保存渠道", color = Color.White, fontSize = 13.sp, fontWeight = FontWeight.SemiBold)
                        }
                    }
                }
            }
        }
        return
    }

    // Main Settings View: Entry Toggle + Multi-Channel List + Router Token Link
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
                    checked = cfg.showEntryButton,
                    onCheckedChange = { want ->
                        vm.saveAiWindowConfig(cfg.copy(showEntryButton = want))
                    }
                )
            }

            // Multi-Channel Management Section
            ZwrtCard {
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.SpaceBetween,
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    Column(modifier = Modifier.weight(1f)) {
                        Text("模型渠道管理 (${cfg.channels.size})", color = p.text, fontSize = 15.sp, fontWeight = FontWeight.Bold)
                        Text("支持多渠道切换、自动获取模型列表，密钥仅存本机", color = p.sub, fontSize = 11.5.sp)
                    }
                    Button(
                        onClick = { openEditor(null) },
                        shape = RoundedCornerShape(12.dp),
                        contentPadding = PaddingValues(horizontal = 12.dp, vertical = 6.dp),
                        colors = ButtonDefaults.buttonColors(containerColor = p.brand)
                    ) {
                        Text("新增渠道", color = Color.White, fontSize = 12.5.sp, fontWeight = FontWeight.SemiBold)
                    }
                }

                if (cfg.channels.isEmpty()) {
                    HorizontalDivider(color = p.border, thickness = 0.8.dp)
                    Text(
                        text = "尚未添加模型渠道。当前使用免密钥本地快捷指令；点击「新增渠道」填入任意 OpenAI 兼容地址即可自动拉取模型列表。",
                        color = p.sub,
                        fontSize = 12.5.sp,
                        lineHeight = 18.sp
                    )
                } else {
                    cfg.channels.forEach { ch ->
                        HorizontalDivider(color = p.border, thickness = 0.8.dp)
                        val isActive = ch.id == cfg.activeChannelId
                        Row(
                            modifier = Modifier
                                .fillMaxWidth()
                                .clip(RoundedCornerShape(12.dp))
                                .background(if (isActive) p.cardAlt else Color.Transparent)
                                .clickable {
                                    vm.selectAiChannelAndModel(ch.id)
                                    vm.showToast("已切换至渠道「${ch.name}」")
                                }
                                .padding(horizontal = 10.dp, vertical = 10.dp),
                            horizontalArrangement = Arrangement.SpaceBetween,
                            verticalAlignment = Alignment.CenterVertically
                        ) {
                            Column(
                                modifier = Modifier.weight(1f).padding(end = 8.dp),
                                verticalArrangement = Arrangement.spacedBy(3.dp)
                            ) {
                                Row(
                                    verticalAlignment = Alignment.CenterVertically,
                                    horizontalArrangement = Arrangement.spacedBy(6.dp)
                                ) {
                                    Text(
                                        text = ch.name,
                                        color = if (isActive) p.brand else p.text,
                                        fontSize = 14.sp,
                                        fontWeight = FontWeight.SemiBold,
                                        maxLines = 1,
                                        overflow = TextOverflow.Ellipsis
                                    )
                                    if (isActive) {
                                        Surface(shape = RoundedCornerShape(999.dp), color = p.okBg) {
                                            Text(
                                                text = "当前",
                                                color = p.ok,
                                                fontSize = 10.5.sp,
                                                fontWeight = FontWeight.SemiBold,
                                                modifier = Modifier.padding(horizontal = 7.dp, vertical = 2.dp)
                                            )
                                        }
                                    }
                                }
                                Text(
                                    text = "${ch.model.ifBlank { "未选模型" }} · 已缓存 ${ch.cachedModels.size} 个模型",
                                    color = p.text,
                                    fontSize = 12.sp,
                                    fontFamily = FontFamily.Monospace,
                                    maxLines = 1,
                                    overflow = TextOverflow.Ellipsis
                                )
                                Text(
                                    text = ch.baseUrl.removePrefix("https://").removePrefix("http://"),
                                    color = p.sub,
                                    fontSize = 11.sp,
                                    maxLines = 1,
                                    overflow = TextOverflow.Ellipsis
                                )
                            }

                            Row(horizontalArrangement = Arrangement.spacedBy(2.dp)) {
                                IconButton(
                                    onClick = { openEditor(ch) },
                                    modifier = Modifier.size(34.dp)
                                ) {
                                    Icon(Icons.Rounded.Edit, contentDescription = "编辑渠道", tint = p.sub, modifier = Modifier.size(17.dp))
                                }
                                IconButton(
                                    onClick = {
                                        vm.deleteAiChannel(ch.id)
                                        vm.showToast("已删除渠道「${ch.name}」")
                                    },
                                    modifier = Modifier.size(34.dp)
                                ) {
                                    Icon(Icons.Rounded.DeleteOutline, contentDescription = "删除渠道", tint = p.err, modifier = Modifier.size(17.dp))
                                }
                            }
                        }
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
