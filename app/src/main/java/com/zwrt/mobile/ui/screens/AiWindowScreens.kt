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
import java.net.URI
import java.util.UUID

private val QUICK_PROMPTS = listOf(
    "设备状态" to "巡检全部设备状态",
    "在线终端" to "查看在线终端",
    "开启访客网" to "开启访客热点",
    "游戏优先" to "切换智能流控为游戏优先"
)

private fun deriveDefaultChannelName(providerId: String, baseUrl: String): String {
    if (providerId != "custom") {
        return AiAssistantEngine.presetById(providerId).name
    }
    val host = runCatching { URI(baseUrl.trim()).host }.getOrNull().orEmpty()
    return if (host.isNotBlank()) host else "自定义服务"
}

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
        "未添加模型 · 点此配置"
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
        // Minimal Top Bar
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
                        text = "智能助手",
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
                            contentDescription = "切换模型",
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
                            contentDescription = "助手设置",
                            tint = p.text,
                            modifier = Modifier.size(18.dp)
                        )
                    }
                }
            }
        }

        // Message Feed
        LazyColumn(
            state = listState,
            modifier = Modifier
                .weight(1f)
                .fillMaxWidth(),
            contentPadding = PaddingValues(horizontal = 16.dp, vertical = 12.dp),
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
                            modifier = Modifier.padding(18.dp),
                            verticalArrangement = Arrangement.spacedBy(10.dp)
                        ) {
                            Row(
                                modifier = Modifier.fillMaxWidth(),
                                horizontalArrangement = Arrangement.SpaceBetween,
                                verticalAlignment = Alignment.CenterVertically
                            ) {
                                Text(
                                    text = "你好，有什么可以帮你？",
                                    color = p.text,
                                    fontSize = 16.sp,
                                    fontWeight = FontWeight.Bold
                                )
                                Row(
                                    verticalAlignment = Alignment.CenterVertically,
                                    horizontalArrangement = Arrangement.spacedBy(4.dp)
                                ) {
                                    Box(
                                        modifier = Modifier
                                            .size(6.dp)
                                            .clip(CircleShape)
                                            .background(activeChColor)
                                    )
                                    Text(activeChText, color = activeChColor, fontSize = 11.5.sp, fontWeight = FontWeight.Medium)
                                }
                            }
                            Text(
                                text = "可查看 ${vm.activeProfile.title} 状态与在线终端，或快捷调整访客网络。",
                                color = p.sub,
                                fontSize = 13.sp,
                                lineHeight = 19.sp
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
                                        text = "添加 AI 模型",
                                        color = p.brand,
                                        fontSize = 13.sp,
                                        fontWeight = FontWeight.SemiBold
                                    )
                                    Icon(
                                        imageVector = Icons.Rounded.ChevronRight,
                                        contentDescription = null,
                                        tint = p.brand,
                                        modifier = Modifier.size(17.dp)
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
                            Text("正在处理...", color = p.sub, fontSize = 12.5.sp)
                        }
                    }
                }
            }
        }

        // Clean Consumer Quick Chips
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
                        modifier = Modifier.padding(horizontal = 13.dp, vertical = 6.dp)
                    )
                }
            }
        }

        // Single-Line Input Bar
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
                            "输入指令，如：谁在连网、开访客网",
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
                            contentDescription = "发送",
                            tint = if (canSend) Color.White else p.sub,
                            modifier = Modifier.size(20.dp)
                        )
                    }
                }
            }
        }
    }

    // 1-Tap Channel / Model Switcher Bottom Sheet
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
                    Text("切换模型", color = p.text, fontSize = 16.sp, fontWeight = FontWeight.Bold)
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
                                            sheetError = err.message ?: "刷新失败"
                                        }
                                        sheetRefreshing = false
                                    }
                                }
                            ) {
                                Text(if (sheetRefreshing) "获取中..." else "刷新", fontSize = 12.5.sp)
                            }
                        }
                        TextButton(onClick = {
                            showChannelSheet = false
                            vm.openSub(SubRoute.AiWindowSettings)
                        }) {
                            Text("管理", fontSize = 12.5.sp, fontWeight = FontWeight.SemiBold)
                        }
                    }
                }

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
                            text = "暂无缓存模型，点击右上角「刷新」自动获取。",
                            color = p.sub,
                            fontSize = 12.5.sp,
                            modifier = Modifier.padding(vertical = 10.dp)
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
                                            vm.showToast("已切换至 $mid")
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

        // 1. Live Metrics Card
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

        // 2. Clean Consumer Confirmation Card (Zero raw API paths)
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
                        Text(prop.title, color = p.text, fontSize = 14.5.sp, fontWeight = FontWeight.Bold)
                        val statusTag = when (prop.status) {
                            "pending" -> "待确认"
                            "executing" -> "执行中"
                            "done" -> "已执行生效"
                            "cancelled" -> "已取消"
                            else -> "未成功"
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

                    Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween) {
                        Text("${prop.routerTitle} · ${prop.routerRegion}", color = p.sub, fontSize = 12.sp)
                        Text(
                            text = prop.channelLabel,
                            color = if (prop.isLanChannel) p.ok else p.brand,
                            fontSize = 12.sp,
                            fontWeight = FontWeight.Medium
                        )
                    }

                    Text(prop.summary, color = p.text, fontSize = 13.sp, lineHeight = 18.5.sp)

                    if (prop.resultDetail.isNotBlank() && prop.status == "failed") {
                        Text(prop.resultDetail, color = p.err, fontSize = 12.sp)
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

        // 3. Clean Safety Block Card (No scary raw error codes)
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
                    verticalArrangement = Arrangement.spacedBy(5.dp)
                ) {
                    Text(g.title, color = fg, fontSize = 14.sp, fontWeight = FontWeight.Bold)
                    Text(g.reason, color = p.text, fontSize = 12.5.sp, lineHeight = 18.sp)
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

    // Simple 2-step flow: "list" -> "pick_brand" (only for adding new) -> "edit" (-> optional "pick_model")
    var page by remember { mutableStateOf("list") }
    var editId by remember { mutableStateOf("") }
    var editName by remember { mutableStateOf("") }
    var editProviderId by remember { mutableStateOf("custom") }
    var editBaseUrl by remember { mutableStateOf("") }
    var editApiKey by remember { mutableStateOf("") }
    var editModel by remember { mutableStateOf("") }
    var editCachedModels by remember { mutableStateOf<List<String>>(emptyList()) }
    var showKey by remember { mutableStateOf(false) }
    var showAdvanced by remember { mutableStateOf(false) }

    var fetchingModels by remember { mutableStateOf(false) }
    var fetchFeedback by remember { mutableStateOf<Pair<Boolean, String>?>(null) }
    var savingAuto by remember { mutableStateOf(false) }
    var testing by remember { mutableStateOf(false) }
    var testResult by remember { mutableStateOf<Pair<Boolean, String>?>(null) }

    var modelSearch by remember { mutableStateOf("") }
    var modelFamilyFilter by remember { mutableStateOf("全部") }

    fun openNewWithPreset(preset: AiProviderPreset) {
        editId = UUID.randomUUID().toString()
        editProviderId = preset.id
        editName = if (preset.id == "custom") "" else preset.name
        editBaseUrl = if (preset.id == "custom") "" else preset.baseUrl
        editApiKey = ""
        editModel = if (preset.id == "custom") "" else preset.defaultModel
        editCachedModels = if (preset.id == "custom") emptyList() else listOf(preset.defaultModel)
        showKey = false
        showAdvanced = false
        fetchFeedback = null
        testResult = null
        page = "edit"
    }

    fun openEditExisting(existing: AiChannelProfile) {
        editId = existing.id
        editProviderId = existing.providerId
        editName = existing.name
        editBaseUrl = existing.baseUrl
        editApiKey = existing.apiKey
        editModel = existing.model
        editCachedModels = existing.cachedModels
        showKey = false
        showAdvanced = false
        fetchFeedback = null
        testResult = null
        page = "edit"
    }

    fun triggerAutoFetchModels(openPickerIfMany: Boolean = false) {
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
                fetchFeedback = true to "已获取 ${list.size} 个模型"
                if (openPickerIfMany && list.size > 1) {
                    modelSearch = ""
                    modelFamilyFilter = "全部"
                    page = "pick_model"
                }
            }.onFailure { err ->
                fetchFeedback = false to "获取失败：${err.message ?: "请检查地址或密钥"}"
            }
            fetchingModels = false
        }
    }

    BackHandler(enabled = page != "list") {
        page = when (page) {
            "pick_model" -> "edit"
            "edit" -> "list"
            else -> "list"
        }
    }

    // Subview A: 1-Tap Brand Selection
    if (page == "pick_brand") {
        Column(modifier = Modifier.fillMaxSize().background(p.bg)) {
            SubPageTopBar(title = "选择 AI 服务", onBack = { page = "list" })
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
                            Row(
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .clickable { openNewWithPreset(preset) }
                                    .padding(horizontal = 16.dp, vertical = 15.dp),
                                horizontalArrangement = Arrangement.SpaceBetween,
                                verticalAlignment = Alignment.CenterVertically
                            ) {
                                Column(
                                    modifier = Modifier.weight(1f).padding(end = 10.dp),
                                    verticalArrangement = Arrangement.spacedBy(2.dp)
                                ) {
                                    Text(preset.name, color = p.text, fontSize = 15.sp, fontWeight = FontWeight.SemiBold)
                                    Text(preset.desc, color = p.sub, fontSize = 12.sp)
                                }
                                Icon(Icons.Rounded.ChevronRight, contentDescription = null, tint = p.sub, modifier = Modifier.size(18.dp))
                            }
                        }
                    }
                }
            }
        }
        return
    }

    // Subview B: Clean Searchable Model Picker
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
                saveText = if (fetchingModels) "获取中" else "刷新",
                saving = fetchingModels,
                onSave = { triggerAutoFetchModels(openPickerIfMany = false) }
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
                    placeholder = { Text("搜索模型", color = p.sub, fontSize = 13.sp) },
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

                LazyColumn(
                    modifier = Modifier.weight(1f).fillMaxWidth(),
                    verticalArrangement = Arrangement.spacedBy(6.dp)
                ) {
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
            }
        }
        return
    }

    // Subview C: Streamlined Consumer Add / Edit Form
    if (page == "edit") {
        val tpl = AiAssistantEngine.presetById(editProviderId)
        val isCustomOrLocal = editProviderId == "custom" || editProviderId == "ollama"

        Column(modifier = Modifier.fillMaxSize().background(p.bg)) {
            SubPageTopBar(
                title = editName.ifBlank { tpl.name },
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
                    if (isCustomOrLocal) {
                        ZwrtTextField(
                            label = "接口地址",
                            value = editBaseUrl,
                            onValueChange = { editBaseUrl = it; fetchFeedback = null; testResult = null },
                            placeholder = "https://.../v1"
                        )
                    }

                    Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
                        Text(
                            text = if (editProviderId == "ollama") "API Key（选填）" else "API Key",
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

                    // Model Row + 1-Tap Auto-Fetch
                    HorizontalDivider(color = p.border, thickness = 0.8.dp)

                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.SpaceBetween,
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        Column(
                            modifier = Modifier
                                .weight(1f)
                                .clip(RoundedCornerShape(10.dp))
                                .clickable {
                                    if (editCachedModels.size > 1) {
                                        modelSearch = ""
                                        modelFamilyFilter = "全部"
                                        page = "pick_model"
                                    } else {
                                        triggerAutoFetchModels(openPickerIfMany = true)
                                    }
                                }
                                .padding(vertical = 4.dp)
                        ) {
                            Text("当前模型", color = p.sub, fontSize = 11.5.sp)
                            Row(
                                verticalAlignment = Alignment.CenterVertically,
                                horizontalArrangement = Arrangement.spacedBy(4.dp)
                            ) {
                                Text(
                                    text = editModel.ifBlank { "点击右侧自动获取" },
                                    color = if (editModel.isBlank()) p.sub else p.text,
                                    fontSize = 14.sp,
                                    fontWeight = FontWeight.SemiBold,
                                    fontFamily = if (editModel.isBlank()) FontFamily.Default else FontFamily.Monospace,
                                    maxLines = 1,
                                    overflow = TextOverflow.Ellipsis
                                )
                                if (editCachedModels.size > 1) {
                                    Text("(${editCachedModels.size})", color = p.brand, fontSize = 12.sp)
                                }
                            }
                        }

                        OutlinedButton(
                            enabled = !fetchingModels,
                            onClick = { triggerAutoFetchModels(openPickerIfMany = false) },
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

                    // Inline quick model pills when fetched, plus 1-tap "全部 N 个"
                    if (editCachedModels.size > 1) {
                        Row(
                            modifier = Modifier
                                .fillMaxWidth()
                                .horizontalScroll(rememberScrollState()),
                            horizontalArrangement = Arrangement.spacedBy(7.dp)
                        ) {
                            editCachedModels.take(8).forEach { mid ->
                                val picked = editModel == mid
                                Surface(
                                    shape = RoundedCornerShape(999.dp),
                                    color = if (picked) p.brand else p.bg,
                                    border = BorderStroke(1.dp, if (picked) p.brand else p.border),
                                    modifier = Modifier
                                        .clip(RoundedCornerShape(999.dp))
                                        .clickable { editModel = mid; testResult = null }
                                ) {
                                    Text(
                                        text = mid,
                                        color = if (picked) Color.White else p.text,
                                        fontSize = 11.5.sp,
                                        fontFamily = FontFamily.Monospace,
                                        modifier = Modifier.padding(horizontal = 10.dp, vertical = 5.dp)
                                    )
                                }
                            }
                            if (editCachedModels.size > 8) {
                                Surface(
                                    shape = RoundedCornerShape(999.dp),
                                    color = p.cardAlt,
                                    modifier = Modifier
                                        .clip(RoundedCornerShape(999.dp))
                                        .clickable {
                                            modelSearch = ""
                                            modelFamilyFilter = "全部"
                                            page = "pick_model"
                                        }
                                ) {
                                    Text(
                                        text = "全部 ${editCachedModels.size} 个 >",
                                        color = p.brand,
                                        fontSize = 11.5.sp,
                                        fontWeight = FontWeight.SemiBold,
                                        modifier = Modifier.padding(horizontal = 10.dp, vertical = 5.dp)
                                    )
                                }
                            }
                        }
                    }

                    fetchFeedback?.let { (ok, msg) ->
                        Text(msg, color = if (ok) p.ok else p.err, fontSize = 12.sp, fontWeight = FontWeight.Medium)
                    }
                    testResult?.let { (ok, msg) ->
                        Text(msg, color = if (ok) p.ok else p.err, fontSize = 12.sp, fontWeight = FontWeight.Medium)
                    }

                    // Collapsed optional rename / URL tweak
                    Text(
                        text = if (showAdvanced) "收起更多选项" else "自定义名称或地址",
                        color = p.sub,
                        fontSize = 12.sp,
                        modifier = Modifier
                            .clip(RoundedCornerShape(8.dp))
                            .clickable { showAdvanced = !showAdvanced }
                            .padding(vertical = 2.dp)
                    )
                    if (showAdvanced) {
                        ZwrtTextField(
                            label = "显示名称",
                            value = editName,
                            onValueChange = { editName = it },
                            placeholder = deriveDefaultChannelName(editProviderId, editBaseUrl)
                        )
                        if (!isCustomOrLocal) {
                            ZwrtTextField(
                                label = "接口地址",
                                value = editBaseUrl,
                                onValueChange = { editBaseUrl = it },
                                placeholder = tpl.baseUrl
                            )
                        }
                    }

                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.spacedBy(10.dp)
                    ) {
                        OutlinedButton(
                            enabled = !testing && !savingAuto,
                            onClick = {
                                testing = true
                                testResult = null
                                val cleanUrl = editBaseUrl.trim().trimEnd('/')
                                val draftCh = AiChannelProfile(
                                    id = editId,
                                    name = editName.trim().ifBlank { deriveDefaultChannelName(editProviderId, cleanUrl) },
                                    providerId = editProviderId,
                                    baseUrl = cleanUrl,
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
                            Text(if (testing) "测试中..." else "测试连接", fontSize = 13.sp)
                        }
                        Button(
                            enabled = !savingAuto,
                            onClick = {
                                val cleanUrl = editBaseUrl.trim().trimEnd('/')
                                if (!cleanUrl.startsWith("http://") && !cleanUrl.startsWith("https://")) {
                                    vm.showToast("请填写接口地址")
                                    return@Button
                                }
                                if (editProviderId != "ollama" && editApiKey.isBlank()) {
                                    vm.showToast("请填写 API Key")
                                    return@Button
                                }
                                // Smart Save: if user didn't fetch models yet, fetch automatically in one click!
                                if (editModel.isBlank()) {
                                    savingAuto = true
                                    scope.launch {
                                        val res = AiAssistantEngine.fetchAvailableModels(cleanUrl, editApiKey)
                                        res.onSuccess { list ->
                                            val firstModel = list.first()
                                            val saved = AiChannelProfile(
                                                id = editId,
                                                name = editName.trim().ifBlank { deriveDefaultChannelName(editProviderId, cleanUrl) },
                                                providerId = editProviderId,
                                                baseUrl = cleanUrl,
                                                apiKey = editApiKey.trim(),
                                                model = firstModel,
                                                cachedModels = list
                                            )
                                            vm.upsertAiChannel(saved, activate = true)
                                            vm.showToast("已保存并选用 $firstModel")
                                            page = "list"
                                        }.onFailure { err ->
                                            fetchFeedback = false to "自动获取模型失败：${err.message ?: "请检查地址或密钥"}"
                                        }
                                        savingAuto = false
                                    }
                                    return@Button
                                }

                                val saved = AiChannelProfile(
                                    id = editId,
                                    name = editName.trim().ifBlank { deriveDefaultChannelName(editProviderId, cleanUrl) },
                                    providerId = editProviderId,
                                    baseUrl = cleanUrl,
                                    apiKey = editApiKey.trim(),
                                    model = editModel.trim(),
                                    cachedModels = (listOf(editModel.trim()) + editCachedModels).distinct()
                                )
                                vm.upsertAiChannel(saved, activate = true)
                                vm.showToast("已启用 ${saved.name}")
                                page = "list"
                            },
                            modifier = Modifier.weight(1.3f),
                            shape = RoundedCornerShape(12.dp),
                            colors = ButtonDefaults.buttonColors(containerColor = p.brand)
                        ) {
                            Text(if (savingAuto) "正在获取..." else "完成", color = Color.White, fontSize = 13.5.sp, fontWeight = FontWeight.SemiBold)
                        }
                    }
                }
            }
        }
        return
    }

    // Main Settings View: Clean Service List + Entry Switch + External Token Link
    Column(modifier = Modifier.fillMaxSize().background(p.bg)) {
        SubPageTopBar(
            title = "助手设置",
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
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.SpaceBetween,
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    Text("已添加的 AI 服务", color = p.text, fontSize = 15.sp, fontWeight = FontWeight.Bold)
                    Button(
                        onClick = { page = "pick_brand" },
                        shape = RoundedCornerShape(12.dp),
                        contentPadding = PaddingValues(horizontal = 12.dp, vertical = 6.dp),
                        colors = ButtonDefaults.buttonColors(containerColor = p.brand)
                    ) {
                        Text("添加", color = Color.White, fontSize = 12.5.sp, fontWeight = FontWeight.SemiBold)
                    }
                }

                if (cfg.channels.isEmpty()) {
                    HorizontalDivider(color = p.border, thickness = 0.8.dp)
                    // 1-Tap Quick Start Brand Chips right on the empty screen!
                    Row(
                        modifier = Modifier
                            .fillMaxWidth()
                            .horizontalScroll(rememberScrollState()),
                        horizontalArrangement = Arrangement.spacedBy(8.dp)
                    ) {
                        AiAssistantEngine.PROVIDER_PRESETS.forEach { preset ->
                            Surface(
                                shape = RoundedCornerShape(12.dp),
                                color = p.bg,
                                border = BorderStroke(1.dp, p.border),
                                modifier = Modifier
                                    .clip(RoundedCornerShape(12.dp))
                                    .clickable { openNewWithPreset(preset) }
                            ) {
                                Text(
                                    text = preset.name,
                                    color = p.text,
                                    fontSize = 12.5.sp,
                                    fontWeight = FontWeight.Medium,
                                    modifier = Modifier.padding(horizontal = 12.dp, vertical = 8.dp)
                                )
                            }
                        }
                    }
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
                                    vm.showToast("已切换至 ${ch.name}")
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
                                                text = "使用中",
                                                color = p.ok,
                                                fontSize = 10.5.sp,
                                                fontWeight = FontWeight.SemiBold,
                                                modifier = Modifier.padding(horizontal = 7.dp, vertical = 2.dp)
                                            )
                                        }
                                    }
                                }
                                Text(
                                    text = ch.model.ifBlank { "未选模型" },
                                    color = p.sub,
                                    fontSize = 12.sp,
                                    fontFamily = FontFamily.Monospace,
                                    maxLines = 1,
                                    overflow = TextOverflow.Ellipsis
                                )
                            }

                            Row(horizontalArrangement = Arrangement.spacedBy(2.dp)) {
                                IconButton(
                                    onClick = { openEditExisting(ch) },
                                    modifier = Modifier.size(34.dp)
                                ) {
                                    Icon(Icons.Rounded.Edit, contentDescription = "编辑", tint = p.sub, modifier = Modifier.size(17.dp))
                                }
                                IconButton(
                                    onClick = {
                                        vm.deleteAiChannel(ch.id)
                                        vm.showToast("已删除 ${ch.name}")
                                    },
                                    modifier = Modifier.size(34.dp)
                                ) {
                                    Icon(Icons.Rounded.DeleteOutline, contentDescription = "删除", tint = p.err, modifier = Modifier.size(17.dp))
                                }
                            }
                        }
                    }
                }
            }

            ZwrtCard {
                ZwrtSwitchRow(
                    title = "顶栏显示智能助手",
                    subtitle = "关闭后仍可在工具箱打开",
                    checked = cfg.showEntryButton,
                    onCheckedChange = { want ->
                        vm.saveAiWindowConfig(cfg.copy(showEntryButton = want))
                    }
                )
                HorizontalDivider(color = p.border, thickness = 0.8.dp)
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .clip(RoundedCornerShape(10.dp))
                        .clickable { vm.openSub(SubRoute.AiAccessPort) }
                        .padding(vertical = 4.dp),
                    horizontalArrangement = Arrangement.SpaceBetween,
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    Column(modifier = Modifier.weight(1f)) {
                        Text("路由端 AI 访问口", color = p.text, fontSize = 14.sp, fontWeight = FontWeight.Medium)
                        Text("供电脑端 Agent 直连网关", color = p.sub, fontSize = 12.sp)
                    }
                    Icon(Icons.Rounded.ChevronRight, contentDescription = null, tint = p.sub, modifier = Modifier.size(18.dp))
                }
            }
        }
    }
}
