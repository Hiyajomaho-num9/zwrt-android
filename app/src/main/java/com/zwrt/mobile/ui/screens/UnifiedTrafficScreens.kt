package com.zwrt.mobile.ui.screens

import androidx.activity.compose.BackHandler
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.Check
import androidx.compose.material.icons.rounded.ChevronLeft
import androidx.compose.material.icons.rounded.ChevronRight
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.alpha
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.zwrt.mobile.model.*
import com.zwrt.mobile.net.ZwrtApiClient
import com.zwrt.mobile.ui.ZwrtViewModel
import com.zwrt.mobile.ui.theme.LocalZwrtPalette
import com.zwrt.mobile.ui.theme.StatusPill
import com.zwrt.mobile.ui.theme.ZwrtTextField
import kotlinx.coroutines.launch
import org.json.JSONArray
import org.json.JSONObject
import java.util.Locale

// ======================= SHARED STANDARDIZED DEFINITIONS =======================

internal data class QosSceneDef(
    val id: String,
    val title: String,
    val tag: String,
    val desc: String,
    val profile: String,
    val dsBtMode: String,
    val dsBtPct: Int
)

internal val UNIFIED_QOS_SCENES = listOf(
    QosSceneDef("smart", "智能均衡", "推荐", "兼顾实时交互时延与大流量下载吞吐", "smart", "auto", 65),
    QosSceneDef("esports", "游戏优先", "", "最高优先级转发游戏对战与实时语音", "smart", "auto", 50),
    QosSceneDef("meeting", "办公会议", "", "保障视频会议、远程协作与上行稳定", "smart", "auto", 55),
    QosSceneDef("stream", "影音直播", "", "优化 4K 流媒体点播与直播带宽分配", "smart", "auto", 65),
    QosSceneDef("nas_dl", "下载抑制", "", "严格限制后台下载队列抢占前台带宽", "smart", "police", 45),
    QosSceneDef("balanced", "公平共享", "", "不区分业务类型，所有终端均分带宽", "balanced", "off", 85)
)

internal data class GuardCategoryDef(
    val id: Int,
    val title: String,
    val desc: String
)

internal val UNIFIED_GUARD_CATEGORIES = listOf(
    GuardCategoryDef(1, "网络游戏", "手游、端游对战与游戏平台"),
    GuardCategoryDef(4, "影音视频", "短视频、长视频与在线影视"),
    GuardCategoryDef(3, "网络直播", "游戏直播、娱乐秀场与带货"),
    GuardCategoryDef(5, "社交通讯", "即时聊天与社交社区动态"),
    GuardCategoryDef(6, "资讯浏览", "新闻网页、论坛与在线阅读"),
    GuardCategoryDef(11, "文件下载", "P2P 传输、云盘与高速下载")
)

internal val UNIFIED_WEEKDAYS = listOf(
    "1" to "星期一",
    "2" to "星期二",
    "3" to "星期三",
    "4" to "星期四",
    "5" to "星期五",
    "6" to "星期六",
    "0" to "星期日"
)

internal val UNIFIED_CAT_LABELS = mapOf(
    1 to "网络游戏",
    2 to "实时通信",
    3 to "网络直播",
    4 to "影音视频",
    5 to "社交通讯",
    6 to "资讯浏览",
    7 to "办公协作",
    8 to "云盘同步",
    9 to "文件下载",
    10 to "虚拟组网",
    11 to "P2P 传输",
    12 to "系统服务"
)

internal val TRAFFIC_BAR_COLORS = listOf(
    Color(0xFF0F87F7),
    Color(0xFF12B76A),
    Color(0xFFF59E0B),
    Color(0xFF8B5CF6),
    Color(0xFFEC4899),
    Color(0xFF06B6D4)
)

fun sqmSceneTitle(sceneOrProfile: String): String {
    return UNIFIED_QOS_SCENES.firstOrNull { it.id == sceneOrProfile }?.title
        ?: if (sceneOrProfile == "balanced") "公平共享" else "智能均衡"
}

fun formatTrafficBytes(bytes: Long): String {
    val n = bytes.coerceAtLeast(0L)
    return when {
        n >= 1_073_741_824L -> String.format(Locale.US, "%.2f GB", n / 1_073_741_824.0)
        n >= 1_048_576L -> String.format(Locale.US, "%.1f MB", n / 1_048_576.0)
        n >= 1024L -> "${n / 1024L} KB"
        else -> "$n B"
    }
}

internal fun formatActiveDuration(sec: Long): String {
    val s = sec.coerceAtLeast(0L)
    if (s <= 0L) return ""
    if (s < 60L) return "$s 秒"
    val m = s / 60L
    if (m < 60L) return "$m 分钟"
    val h = m / 60L
    val rm = m % 60L
    return if (rm > 0L) "$h 小时 $rm 分" else "$h 小时"
}

internal fun formatRateKbps(kbps: Int): String {
    if (kbps <= 0) return "不限"
    return if (kbps >= 1000) {
        if (kbps % 1000 == 0) "${kbps / 1000} Mbps"
        else String.format(Locale.US, "%.1f Mbps", kbps / 1000.0)
    } else {
        "$kbps Kbps"
    }
}

internal fun cleanCategoryDisplay(catId: Int, fallback: String): String {
    return UNIFIED_CAT_LABELS[catId] ?: fallback.ifBlank { "其他数据" }
}

internal fun summarizeDaysList(days: Set<String>): String {
    if (days.size >= 7) return "每日"
    val sorted = days.sorted().joinToString(",")
    if (sorted == "1,2,3,4,5") return "工作日"
    if (sorted == "0,6") return "周末"
    if (days.isEmpty()) return "未选择"
    val shortMap = mapOf("1" to "周一", "2" to "周二", "3" to "周三", "4" to "周四", "5" to "周五", "6" to "周六", "0" to "周日")
    return UNIFIED_WEEKDAYS.filter { it.first in days }.joinToString("、") { shortMap[it.first] ?: it.first }
}

internal fun parseWeekdaysToSet(wd: String): Set<String> {
    val t = wd.trim().lowercase(Locale.US)
    if (t.isEmpty() || t == "all") return setOf("1", "2", "3", "4", "5", "6", "0")
    return t.split(",").map { it.trim() }.filter { it in setOf("0", "1", "2", "3", "4", "5", "6") }.toSet()
        .ifEmpty { setOf("1", "2", "3", "4", "5", "6", "0") }
}

// ======================= REUSABLE NATIVE HIERARCHICAL UI COMPONENTS =======================

@Composable
internal fun UnifiedNavBar(
    title: String,
    onBack: () -> Unit,
    rightText: String? = null,
    rightEnabled: Boolean = true,
    onRightClick: (() -> Unit)? = null
) {
    val p = LocalZwrtPalette.current
    Surface(
        color = p.card,
        modifier = Modifier.fillMaxWidth()
    ) {
        Column {
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .statusBarsPadding()
                    .padding(horizontal = 12.dp, vertical = 12.dp),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.SpaceBetween
            ) {
                Row(
                    modifier = Modifier
                        .clip(RoundedCornerShape(10.dp))
                        .clickable(onClick = onBack)
                        .padding(horizontal = 4.dp, vertical = 4.dp),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(4.dp)
                ) {
                    Icon(
                        imageVector = Icons.Rounded.ChevronLeft,
                        contentDescription = "返回",
                        tint = p.text,
                        modifier = Modifier.size(24.dp)
                    )
                    Text(
                        text = title,
                        color = p.text,
                        fontSize = 16.sp,
                        fontWeight = FontWeight.SemiBold,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis
                    )
                }

                if (!rightText.isNullOrBlank() && onRightClick != null) {
                    TextButton(
                        onClick = onRightClick,
                        enabled = rightEnabled,
                        contentPadding = PaddingValues(horizontal = 12.dp, vertical = 4.dp)
                    ) {
                        Text(
                            text = rightText,
                            color = if (rightEnabled) p.brand else p.sub,
                            fontSize = 14.sp,
                            fontWeight = FontWeight.SemiBold
                        )
                    }
                }
            }
            Divider(color = p.border, thickness = 0.8.dp)
        }
    }
}

@Composable
internal fun GroupedSurface(
    modifier: Modifier = Modifier,
    content: @Composable ColumnScope.() -> Unit
) {
    val p = LocalZwrtPalette.current
    Surface(
        shape = RoundedCornerShape(18.dp),
        color = p.card,
        border = BorderStroke(1.dp, p.border),
        modifier = modifier.fillMaxWidth()
    ) {
        Column(content = content)
    }
}

@Composable
internal fun SettingNavRow(
    title: String,
    valueText: String,
    subtitle: String? = null,
    titleColor: Color? = null,
    onClick: () -> Unit
) {
    val p = LocalZwrtPalette.current
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .clickable(onClick = onClick)
            .padding(horizontal = 18.dp, vertical = 16.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.SpaceBetween
    ) {
        Column(
            modifier = Modifier.weight(1f).padding(end = 12.dp),
            verticalArrangement = Arrangement.spacedBy(4.dp)
        ) {
            Text(
                text = title,
                color = titleColor ?: p.text,
                fontSize = 14.5.sp,
                fontWeight = FontWeight.Medium,
                lineHeight = 20.sp
            )
            if (!subtitle.isNullOrBlank()) {
                Text(
                    text = subtitle,
                    color = p.sub,
                    fontSize = 12.sp,
                    lineHeight = 17.sp
                )
            }
        }
        Row(
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(4.dp)
        ) {
            if (valueText.isNotBlank()) {
                Text(
                    text = valueText,
                    color = p.sub,
                    fontSize = 13.5.sp,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                    modifier = Modifier.widthIn(max = 170.dp)
                )
            }
            Icon(
                imageVector = Icons.Rounded.ChevronRight,
                contentDescription = null,
                tint = p.sub,
                modifier = Modifier.size(18.dp)
            )
        }
    }
}

@Composable
internal fun SettingSwitchRow(
    title: String,
    subtitle: String? = null,
    checked: Boolean,
    accentColor: Color? = null,
    enabled: Boolean = true,
    onCheckedChange: (Boolean) -> Unit
) {
    val p = LocalZwrtPalette.current
    val activeCol = accentColor ?: p.brand
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .padding(horizontal = 18.dp, vertical = 13.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.SpaceBetween
    ) {
        Column(
            modifier = Modifier.weight(1f).padding(end = 14.dp),
            verticalArrangement = Arrangement.spacedBy(3.dp)
        ) {
            Text(
                text = title,
                color = p.text,
                fontSize = 14.5.sp,
                fontWeight = FontWeight.Medium
            )
            if (!subtitle.isNullOrBlank()) {
                Text(
                    text = subtitle,
                    color = p.sub,
                    fontSize = 12.sp,
                    lineHeight = 17.sp
                )
            }
        }
        Switch(
            checked = checked,
            enabled = enabled,
            onCheckedChange = onCheckedChange,
            colors = SwitchDefaults.colors(
                checkedThumbColor = Color.White,
                checkedTrackColor = activeCol,
                uncheckedThumbColor = Color.White,
                uncheckedTrackColor = p.border,
                uncheckedBorderColor = Color.Transparent
            )
        )
    }
}

@Composable
internal fun RadioOptionRow(
    title: String,
    subtitle: String? = null,
    badge: String? = null,
    selected: Boolean,
    onClick: () -> Unit
) {
    val p = LocalZwrtPalette.current
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .clickable(onClick = onClick)
            .padding(horizontal = 18.dp, vertical = 16.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.SpaceBetween
    ) {
        Column(
            modifier = Modifier.weight(1f).padding(end = 14.dp),
            verticalArrangement = Arrangement.spacedBy(4.dp)
        ) {
            Row(
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(8.dp)
            ) {
                Text(
                    text = title,
                    color = p.text,
                    fontSize = 14.5.sp,
                    fontWeight = if (selected) FontWeight.SemiBold else FontWeight.Medium
                )
                if (!badge.isNullOrBlank()) {
                    StatusPill(text = badge, fg = p.brand, bg = p.cardAlt)
                }
            }
            if (!subtitle.isNullOrBlank()) {
                Text(
                    text = subtitle,
                    color = p.sub,
                    fontSize = 12.5.sp,
                    lineHeight = 18.sp
                )
            }
        }
        if (selected) {
            Icon(
                imageVector = Icons.Rounded.Check,
                contentDescription = "已选",
                tint = p.brand,
                modifier = Modifier.size(20.dp)
            )
        }
    }
}

@Composable
internal fun MultiCheckboxRow(
    title: String,
    subtitle: String? = null,
    checked: Boolean,
    onClick: () -> Unit
) {
    val p = LocalZwrtPalette.current
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .clickable(onClick = onClick)
            .padding(horizontal = 18.dp, vertical = 15.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.SpaceBetween
    ) {
        Column(
            modifier = Modifier.weight(1f).padding(end = 14.dp),
            verticalArrangement = Arrangement.spacedBy(3.dp)
        ) {
            Text(
                text = title,
                color = p.text,
                fontSize = 14.5.sp,
                fontWeight = FontWeight.Medium,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis
            )
            if (!subtitle.isNullOrBlank()) {
                Text(
                    text = subtitle,
                    color = p.sub,
                    fontSize = 12.sp,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis
                )
            }
        }
        Box(
            modifier = Modifier
                .size(22.dp)
                .clip(RoundedCornerShape(6.dp))
                .background(if (checked) p.brand else Color.Transparent)
                .border(
                    width = 1.8.dp,
                    color = if (checked) p.brand else p.sub.copy(alpha = 0.45f),
                    shape = RoundedCornerShape(6.dp)
                ),
            contentAlignment = Alignment.Center
        ) {
            if (checked) {
                Icon(
                    imageVector = Icons.Rounded.Check,
                    contentDescription = null,
                    tint = Color.White,
                    modifier = Modifier.size(15.dp)
                )
            }
        }
    }
}

@Composable
internal fun UnifiedSegmentStrip(
    options: List<Pair<String, String>>,
    selectedKey: String,
    onSelect: (String) -> Unit
) {
    val p = LocalZwrtPalette.current
    Surface(
        shape = RoundedCornerShape(14.dp),
        color = p.card,
        border = BorderStroke(1.dp, p.border),
        modifier = Modifier.fillMaxWidth()
    ) {
        Row(
            modifier = Modifier.fillMaxWidth().padding(4.dp),
            horizontalArrangement = Arrangement.spacedBy(4.dp)
        ) {
            options.forEach { (key, label) ->
                val active = key == selectedKey
                Box(
                    modifier = Modifier
                        .weight(1f)
                        .clip(RoundedCornerShape(10.dp))
                        .background(if (active) p.brand else Color.Transparent)
                        .clickable { onSelect(key) }
                        .padding(vertical = 9.dp),
                    contentAlignment = Alignment.Center
                ) {
                    Text(
                        text = label,
                        color = if (active) Color.White else p.sub,
                        fontSize = 13.sp,
                        fontWeight = if (active) FontWeight.SemiBold else FontWeight.Medium,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis
                    )
                }
            }
        }
    }
}

// ======================= SCREEN 1: 智能流控 (HIERARCHICAL SETTINGS) =======================

@Composable
fun SqmSubScreen(vm: ZwrtViewModel) {
    val p = LocalZwrtPalette.current
    val scope = rememberCoroutineScope()

    var page by remember { mutableStateOf("home") }
    var cfg by remember { mutableStateOf(SqmFormConfig()) }
    var busy by remember { mutableStateOf(false) }

    var dlDraft by remember { mutableStateOf("1000") }
    var ulDraft by remember { mutableStateOf("100") }
    var advAutorate by remember { mutableStateOf(false) }
    var advEcn by remember { mutableStateOf(true) }
    var advBtPct by remember { mutableStateOf(65f) }
    var vipDraftMacs by remember { mutableStateOf<Set<String>>(emptySet()) }

    fun refreshSqmState() {
        scope.launch {
            runCatching { ZwrtApiClient.fetchSqm(vm.activeProfile) }.onSuccess { fetched ->
                cfg = fetched
                dlDraft = fetched.downloadMbps.coerceAtLeast(10).toString()
                ulDraft = fetched.uploadMbps.coerceAtLeast(5).toString()
                advAutorate = fetched.autorate
                advEcn = fetched.ecnCeMark
                advBtPct = fetched.dsBtPct.coerceIn(30, 90).toFloat()
            }
            vm.refreshClientsNow()
            vm.refreshParentalNow()
        }
    }

    LaunchedEffect(Unit) {
        refreshSqmState()
    }

    BackHandler(enabled = page != "home") {
        page = "home"
    }

    fun applySqmConfig(nextCfg: SqmFormConfig, successMsg: String, popHome: Boolean = false) {
        if (busy) return
        busy = true
        scope.launch {
            try {
                val res = ZwrtApiClient.saveSqm(vm.activeProfile, nextCfg)
                if (res.ok) {
                    cfg = nextCfg
                    if (popHome) page = "home"
                    vm.showToast(successMsg)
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

    val par = vm.parentalOverview
    val activeScene = UNIFIED_QOS_SCENES.firstOrNull { it.id == cfg.scene } ?: UNIFIED_QOS_SCENES.first()
    val globalP2pLim = par.appLimits.firstOrNull {
        it.catId == 11 && (it.mac.isBlank() || it.mac.equals("any", ignoreCase = true))
    }
    val curP2pMbps = if (globalP2pLim != null && globalP2pLim.downKbps > 0) globalP2pLim.downKbps / 1000 else 0
    val p2pSummary = if (curP2pMbps > 0) "上限 $curP2pMbps Mbps" else "智能动态抑制"

    val vipMacSet = remember(par.rules) {
        par.rules.filter { it.mode == "vip" && it.enabled }.map { it.mac.uppercase(Locale.US) }.toSet()
    }

    Column(modifier = Modifier.fillMaxSize().background(p.bg)) {
        when (page) {
            "mode" -> {
                UnifiedNavBar(title = "流量调度模式", onBack = { page = "home" })
                Column(
                    modifier = Modifier.fillMaxSize().verticalScroll(rememberScrollState()).padding(18.dp),
                    verticalArrangement = Arrangement.spacedBy(14.dp)
                ) {
                    GroupedSurface {
                        UNIFIED_QOS_SCENES.forEachIndexed { idx, sc ->
                            if (idx > 0) Divider(color = p.border, thickness = 0.8.dp)
                            RadioOptionRow(
                                title = sc.title,
                                subtitle = sc.desc,
                                badge = sc.tag.ifBlank { null },
                                selected = cfg.scene == sc.id,
                                onClick = {
                                    applySqmConfig(
                                        cfg.copy(
                                            enabled = true,
                                            scene = sc.id,
                                            profile = sc.profile,
                                            dsBtMode = sc.dsBtMode,
                                            dsBtPct = sc.dsBtPct
                                        ),
                                        "调度模式已切换为：${sc.title}",
                                        popHome = true
                                    )
                                }
                            )
                        }
                    }
                }
            }

            "bw" -> {
                UnifiedNavBar(
                    title = "外网带宽上限",
                    onBack = { page = "home" },
                    rightText = if (busy) "保存中" else "保存",
                    rightEnabled = !busy,
                    onRightClick = {
                        val d = dlDraft.toIntOrNull()?.coerceAtLeast(10) ?: cfg.downloadMbps
                        val u = ulDraft.toIntOrNull()?.coerceAtLeast(5) ?: cfg.uploadMbps
                        applySqmConfig(cfg.copy(downloadMbps = d, uploadMbps = u), "外网带宽上限已更新", popHome = true)
                    }
                )
                Column(
                    modifier = Modifier.fillMaxSize().verticalScroll(rememberScrollState()).padding(18.dp),
                    verticalArrangement = Arrangement.spacedBy(14.dp)
                ) {
                    Text("常用宽带规格", color = p.sub, fontSize = 12.5.sp, modifier = Modifier.padding(horizontal = 4.dp))
                    GroupedSurface {
                        val presets = listOf(
                            Triple("500M 光纤宽带", 480, 30),
                            Triple("1000M 光纤宽带", 940, 50),
                            Triple("2000M 光纤宽带", 1880, 92)
                        )
                        presets.forEachIndexed { idx, (label, d, u) ->
                            if (idx > 0) Divider(color = p.border, thickness = 0.8.dp)
                            RadioOptionRow(
                                title = label,
                                subtitle = "下行 $d Mbps / 上行 $u Mbps",
                                selected = dlDraft.toIntOrNull() == d && ulDraft.toIntOrNull() == u,
                                onClick = {
                                    dlDraft = d.toString()
                                    ulDraft = u.toString()
                                }
                            )
                        }
                    }
                    Text("手动填写实测带宽", color = p.sub, fontSize = 12.5.sp, modifier = Modifier.padding(horizontal = 4.dp))
                    GroupedSurface {
                        Column(
                            modifier = Modifier.padding(18.dp),
                            verticalArrangement = Arrangement.spacedBy(14.dp)
                        ) {
                            ZwrtTextField(label = "下行带宽 (Mbps)", value = dlDraft, onValueChange = { dlDraft = it })
                            ZwrtTextField(label = "上行带宽 (Mbps)", value = ulDraft, onValueChange = { ulDraft = it })
                        }
                    }
                }
            }

            "p2p" -> {
                UnifiedNavBar(title = "P2P 下载限速", onBack = { page = "home" })
                Column(
                    modifier = Modifier.fillMaxSize().verticalScroll(rememberScrollState()).padding(18.dp),
                    verticalArrangement = Arrangement.spacedBy(14.dp)
                ) {
                    GroupedSurface {
                        val opts = listOf(
                            Triple(0, "智能动态抑制", "闲时允许满速传输，链路繁忙时自动降权"),
                            Triple(30, "上限 30 Mbps", "适用于 300M - 500M 宽带环境"),
                            Triple(60, "上限 60 Mbps", "适用于 1000M 宽带环境"),
                            Triple(120, "上限 120 Mbps", "适用于 2000M 宽带环境")
                        )
                        opts.forEachIndexed { idx, (mbps, title, desc) ->
                            if (idx > 0) Divider(color = p.border, thickness = 0.8.dp)
                            RadioOptionRow(
                                title = title,
                                subtitle = desc,
                                selected = curP2pMbps == mbps,
                                onClick = {
                                    if (!busy) {
                                        busy = true
                                        scope.launch {
                                            try {
                                                val body = JSONObject().apply {
                                                    put("action", if (mbps == 0) "delete" else "set")
                                                    put("app_id", 0)
                                                    put("cat_id", 11)
                                                    put("mac", "any")
                                                    if (mbps > 0) {
                                                        put("down_kbps", mbps * 1000)
                                                        put("up_kbps", (mbps * 250).coerceAtLeast(2000))
                                                        put("name", "global_p2p")
                                                    }
                                                }
                                                ZwrtApiClient.postParentalAppLimit(vm.activeProfile, body)
                                                vm.refreshParentalNow()
                                                page = "home"
                                                vm.showToast(if (mbps == 0) "已设为智能动态抑制" else "P2P 下载限速已设为 $mbps Mbps")
                                            } catch (e: Exception) {
                                                vm.showToast("设置失败: ${e.message}")
                                            } finally {
                                                busy = false
                                            }
                                        }
                                    }
                                }
                            )
                        }
                    }
                }
            }

            "vip_multi" -> {
                UnifiedNavBar(
                    title = "高优先级终端",
                    onBack = { page = "home" },
                    rightText = if (busy) "保存中" else "完成",
                    rightEnabled = !busy,
                    onRightClick = {
                        val existingVipByMac = vm.parentalOverview.rules
                            .filter { it.mode == "vip" }
                            .associateBy { it.mac.uppercase(Locale.US) }
                        val targetDraft = vipDraftMacs.toSet()
                        vm.applyOptimisticVipSet(targetDraft)
                        page = "home"
                        busy = true
                        scope.launch {
                            try {

                                for (client in vm.clients) {
                                    val macUp = client.mac.uppercase(Locale.US)
                                    val want = macUp in vipDraftMacs
                                    val curRule = existingVipByMac[macUp]
                                    if (want && (curRule == null || !curRule.enabled)) {
                                        if (curRule != null) {
                                            ZwrtApiClient.postParentalRule(
                                                vm.activeProfile,
                                                JSONObject().apply {
                                                    put("action", "toggle")
                                                    put("id", curRule.id)
                                                    put("enabled", true)
                                                }
                                            )
                                        } else {
                                            ZwrtApiClient.postParentalRule(
                                                vm.activeProfile,
                                                JSONObject().apply {
                                                    put("action", "upsert")
                                                    put("id", "")
                                                    put("name", "优先转发")
                                                    put("enabled", true)
                                                    put("mac", macUp)
                                                    put("mode", "vip")
                                                    put("target_queue", 1)
                                                    put("weekdays", "all")
                                                    put("start_time", "00:00")
                                                    put("end_time", "24:00")
                                                    put("cats", JSONArray())
                                                    put("apps", JSONArray())
                                                    put("quota_min", 0)
                                                    put("quota_mb", 0)
                                                    put("quic_fallback", false)
                                                    put("block_doh", false)
                                                }
                                            )
                                        }
                                    } else if (!want && curRule != null) {
                                        ZwrtApiClient.postParentalRule(
                                            vm.activeProfile,
                                            JSONObject().apply {
                                                put("action", "delete")
                                                put("id", curRule.id)
                                            }
                                        )
                                    }
                                }
                                vm.syncParentalNowSuspended()
                                vm.showToast("高优先级终端已更新")
                            } catch (e: Exception) {
                                vm.refreshParentalNow()
                                vm.showToast("更新失败: ${e.message}")
                            } finally {
                                busy = false
                            }
                        }
                    }
                )
                Column(
                    modifier = Modifier.fillMaxSize().verticalScroll(rememberScrollState()).padding(18.dp),
                    verticalArrangement = Arrangement.spacedBy(12.dp)
                ) {
                    Text(
                        text = "勾选需要优先保障游戏、语音与会议时延的终端设备（可多选）",
                        color = p.sub,
                        fontSize = 12.5.sp,
                        lineHeight = 18.sp,
                        modifier = Modifier.padding(horizontal = 4.dp)
                    )
                    GroupedSurface {
                        if (vm.clients.isEmpty()) {
                            Text(
                                text = "暂无在线终端",
                                color = p.sub,
                                fontSize = 13.5.sp,
                                modifier = Modifier.padding(24.dp)
                            )
                        } else {
                            vm.clients.forEachIndexed { idx, c ->
                                if (idx > 0) Divider(color = p.border, thickness = 0.8.dp)
                                val macUp = c.mac.uppercase(Locale.US)
                                val checked = macUp in vipDraftMacs
                                MultiCheckboxRow(
                                    title = c.name.ifBlank { c.mac },
                                    subtitle = "${c.ip} · ${c.band}",
                                    checked = checked,
                                    onClick = {
                                        vipDraftMacs = if (checked) vipDraftMacs - macUp else vipDraftMacs + macUp
                                    }
                                )
                            }
                        }
                    }
                }
            }

            "adv" -> {
                UnifiedNavBar(
                    title = "高级流控设置",
                    onBack = { page = "home" },
                    rightText = if (busy) "保存中" else "保存",
                    rightEnabled = !busy,
                    onRightClick = {
                        applySqmConfig(
                            cfg.copy(
                                autorate = advAutorate,
                                ecnCeMark = advEcn,
                                dsBtPct = advBtPct.toInt()
                            ),
                            "高级流控设置已保存",
                            popHome = true
                        )
                    }
                )
                Column(
                    modifier = Modifier.fillMaxSize().verticalScroll(rememberScrollState()).padding(18.dp),
                    verticalArrangement = Arrangement.spacedBy(16.dp)
                ) {
                    GroupedSurface {
                        SettingSwitchRow(
                            title = "自动延迟调优 (Autorate)",
                            subtitle = "根据外网时延变化动态微调带宽整形上限",
                            checked = advAutorate,
                            onCheckedChange = { advAutorate = it }
                        )
                        Divider(color = p.border, thickness = 0.8.dp)
                        SettingSwitchRow(
                            title = "低时延拥塞标记 (L4S)",
                            subtitle = "启用 ECN 显式拥塞通知以降低排队丢包",
                            checked = advEcn,
                            onCheckedChange = { advEcn = it }
                        )
                        Divider(color = p.border, thickness = 0.8.dp)
                        Column(
                            modifier = Modifier.padding(horizontal = 18.dp, vertical = 16.dp),
                            verticalArrangement = Arrangement.spacedBy(8.dp)
                        ) {
                            Row(
                                modifier = Modifier.fillMaxWidth(),
                                horizontalArrangement = Arrangement.SpaceBetween,
                                verticalAlignment = Alignment.CenterVertically
                            ) {
                                Text("下载队列带宽上限", color = p.text, fontSize = 14.5.sp, fontWeight = FontWeight.Medium)
                                Text(
                                    "${advBtPct.toInt()}%",
                                    color = p.brand,
                                    fontSize = 14.sp,
                                    fontWeight = FontWeight.SemiBold,
                                    fontFamily = FontFamily.Monospace
                                )
                            }
                            Slider(
                                value = advBtPct,
                                onValueChange = { advBtPct = it },
                                valueRange = 30f..90f,
                                steps = 11,
                                colors = SliderDefaults.colors(
                                    thumbColor = p.brand,
                                    activeTrackColor = p.brand
                                )
                            )
                            Text(
                                text = "链路繁忙时限制后台下载队列的最大带宽占比，空闲时自动满速",
                                color = p.sub,
                                fontSize = 12.sp,
                                lineHeight = 17.sp
                            )
                        }
                    }
                }
            }

            else -> {
                UnifiedNavBar(title = "智能流控", onBack = { vm.closeSub() })
                Column(
                    modifier = Modifier.fillMaxSize().verticalScroll(rememberScrollState()).padding(18.dp),
                    verticalArrangement = Arrangement.spacedBy(16.dp)
                ) {
                    Surface(
                        shape = RoundedCornerShape(20.dp),
                        color = if (cfg.enabled) Color.Transparent else p.card,
                        border = if (cfg.enabled) null else BorderStroke(1.dp, p.border),
                        modifier = Modifier.fillMaxWidth()
                    ) {
                        Box(
                            modifier = Modifier
                                .fillMaxWidth()
                                .then(
                                    if (cfg.enabled) {
                                        Modifier.background(
                                            Brush.linearGradient(listOf(Color(0xFF0F87F7), Color(0xFF0062D1)))
                                        )
                                    } else {
                                        Modifier
                                    }
                                )
                                .padding(horizontal = 20.dp, vertical = 18.dp)
                        ) {
                            Row(
                                modifier = Modifier.fillMaxWidth(),
                                verticalAlignment = Alignment.CenterVertically,
                                horizontalArrangement = Arrangement.SpaceBetween
                            ) {
                                Column(
                                    modifier = Modifier.weight(1f).padding(end = 14.dp),
                                    verticalArrangement = Arrangement.spacedBy(5.dp)
                                ) {
                                    Text(
                                        text = "智能流控服务",
                                        color = if (cfg.enabled) Color.White else p.text,
                                        fontSize = 16.sp,
                                        fontWeight = FontWeight.SemiBold
                                    )
                                    Text(
                                        text = if (cfg.enabled) {
                                            "${activeScene.title} · 下行 ${cfg.downloadMbps}M / 上行 ${cfg.uploadMbps}M"
                                        } else {
                                            "未启用 · 带宽直通转发"
                                        },
                                        color = if (cfg.enabled) Color.White.copy(alpha = 0.88f) else p.sub,
                                        fontSize = 12.5.sp
                                    )
                                }
                                Switch(
                                    checked = cfg.enabled,
                                    onCheckedChange = { nextOn ->
                                        applySqmConfig(
                                            cfg.copy(enabled = nextOn),
                                            if (nextOn) "智能流控服务已启用" else "智能流控服务已关闭"
                                        )
                                    },
                                    colors = SwitchDefaults.colors(
                                        checkedThumbColor = Color.White,
                                        checkedTrackColor = Color(0xFF22C55E),
                                        uncheckedThumbColor = Color.White,
                                        uncheckedTrackColor = p.border,
                                        uncheckedBorderColor = Color.Transparent
                                    )
                                )
                            }
                        }
                    }

                    GroupedSurface(modifier = Modifier.alpha(if (cfg.enabled) 1f else 0.58f)) {
                        SettingNavRow(
                            title = "流量调度模式",
                            valueText = activeScene.title,
                            subtitle = activeScene.desc,
                            onClick = { page = "mode" }
                        )
                        Divider(color = p.border, thickness = 0.8.dp)
                        SettingNavRow(
                            title = "外网带宽上限",
                            valueText = "${cfg.downloadMbps} / ${cfg.uploadMbps} Mbps",
                            onClick = {
                                dlDraft = cfg.downloadMbps.toString()
                                ulDraft = cfg.uploadMbps.toString()
                                page = "bw"
                            }
                        )
                        Divider(color = p.border, thickness = 0.8.dp)
                        SettingNavRow(
                            title = "P2P 下载限速",
                            valueText = p2pSummary,
                            onClick = { page = "p2p" }
                        )
                    }

                    GroupedSurface {
                        SettingNavRow(
                            title = "高优先级终端",
                            valueText = if (vipMacSet.isNotEmpty()) "${vipMacSet.size} 台已启用" else "未设置",
                            subtitle = "独立多选需要优先保障低时延的终端",
                            onClick = {
                                vipDraftMacs = vipMacSet
                                page = "vip_multi"
                            }
                        )
                        Divider(color = p.border, thickness = 0.8.dp)
                        SettingNavRow(
                            title = "高级流控设置",
                            valueText = if (cfg.autorate) "已启用动态调优" else "默认",
                            onClick = {
                                advAutorate = cfg.autorate
                                advEcn = cfg.ecnCeMark
                                advBtPct = cfg.dsBtPct.coerceIn(30, 90).toFloat()
                                page = "adv"
                            }
                        )
                    }
                }
            }
        }
    }
}

// ======================= SCREEN 3: UNIFIED DEVICE DETAIL =======================

private data class UsageRowActionTarget(
    val title: String,
    val bytesText: String,
    val appId: Int,
    val catId: Int
)

@Composable
fun ClientDetailSubScreen(vm: ZwrtViewModel, mac: String) {
    val p = LocalZwrtPalette.current
    val scope = rememberCoroutineScope()
    val macUpper = mac.uppercase(Locale.US)

    var page by remember { mutableStateOf("home") }
    var tab by remember { mutableStateOf("usage") }
    var busy by remember { mutableStateOf(false) }
    var usageSheetTarget by remember { mutableStateOf<UsageRowActionTarget?>(null) }

    var renameDraft by remember { mutableStateOf("") }
    var hostDownDraft by remember { mutableStateOf("0") }
    var hostUpDraft by remember { mutableStateOf("0") }

    var limTargetMode by remember { mutableStateOf("cat") }
    var limCatId by remember { mutableStateOf(11) }
    var limAppId by remember { mutableStateOf(13001) }
    var limAppSearch by remember { mutableStateOf("") }
    var limDownDraft by remember { mutableStateOf("30") }
    var limUpDraft by remember { mutableStateOf("5") }

    var ruleId by remember { mutableStateOf("") }
    var ruleScope by remember { mutableStateOf("apps") }
    var ruleCats by remember { mutableStateOf<Set<Int>>(setOf(1, 4)) }
    var ruleApps by remember { mutableStateOf<Set<Int>>(emptySet()) }
    var pickAppTab by remember { mutableStateOf("cat") }
    var appSearch by remember { mutableStateOf("") }
    var ruleDays by remember { mutableStateOf(setOf("1", "2", "3", "4", "5", "6", "0")) }
    var ruleStart by remember { mutableStateOf("22:30") }
    var ruleEnd by remember { mutableStateOf("07:00") }
    var ruleQuotaMin by remember { mutableStateOf(0) }
    var ruleQuotaMbDraft by remember { mutableStateOf("0") }

    LaunchedEffect(macUpper) {
        vm.refreshClientsNow()
        vm.refreshParentalNow(loadCatalog = true)
    }

    BackHandler(enabled = usageSheetTarget != null || page != "home") {
        when {
            usageSheetTarget != null -> usageSheetTarget = null
            page in setOf("pick_rule_mode", "pick_apps", "pick_days", "pick_time", "pick_quota") -> page = "rule_form"
            page == "pick_lim_target" -> page = "app_speed"
            page == "rename" -> page = "net_cfg"
            else -> page = "home"
        }
    }

    val client = vm.clients.firstOrNull { it.mac.equals(macUpper, ignoreCase = true) }
    val par = vm.parentalOverview
    val catalogApps = vm.parentalCatalog.apps
    val stat = par.clientStats.firstOrNull { it.mac.equals(macUpper, ignoreCase = true) }

    val devName = client?.name?.ifBlank { stat?.displayName ?: macUpper } ?: stat?.displayName ?: macUpper
    val devIp = client?.ip?.ifBlank { stat?.ip ?: "-" } ?: stat?.ip ?: "-"
    val devBand = client?.band?.ifBlank { "局域网连接" } ?: "局域网连接"
    val devBlocked = client?.blocked ?: false
    val devStaticIp = client?.staticIp ?: false
    val devDownLimit = client?.downLimitMbps ?: 0
    val devUpLimit = client?.upLimitMbps ?: 0
    val devGuardOn = client?.guardEnabled ?: false
    val devGuardTime = client?.guardTime?.ifBlank { "22:30-07:00" } ?: "22:30-07:00"
    val totalBytes = (stat?.rxBytes ?: 0L) + (stat?.txBytes ?: 0L)

    val vipRule = par.rules.firstOrNull { it.mode == "vip" && it.mac.equals(macUpper, ignoreCase = true) }
    val isVip = vipRule?.enabled == true
    val blockRules = par.rules.filter { (it.mode.isBlank() || it.mode == "block") && it.mac.equals(macUpper, ignoreCase = true) }
    val devAppLimits = par.appLimits.filter { it.mac.equals(macUpper, ignoreCase = true) }

    fun postClientUpdate(
        name: String = devName,
        downMbps: Int = devDownLimit,
        upMbps: Int = devUpLimit,
        staticIp: Boolean = devStaticIp,
        guardEnabled: Boolean = devGuardOn,
        guardTime: String = devGuardTime,
        blocked: Boolean = devBlocked,
        toastMsg: String,
        targetPage: String? = null
    ) {
        if (busy) return
        busy = true
        scope.launch {
            try {
                val payload = JSONObject().apply {
                    put("action", "update")
                    put("mac", macUpper)
                    put("ip", devIp)
                    put("name", name)
                    put("down_mbps", downMbps)
                    put("up_mbps", upMbps)
                    put("static_ip", staticIp)
                    put("guard_enabled", guardEnabled)
                    put("guard_time", guardTime)
                    put("blocked", blocked)
                }
                ZwrtApiClient.postClientAction(vm.activeProfile, payload)
                vm.refreshClientsNow()
                if (targetPage != null) page = targetPage
                vm.showToast(toastMsg)
            } catch (e: Exception) {
                vm.showToast("操作失败: ${e.message}")
            } finally {
                busy = false
            }
        }
    }

    fun openNewRule(prefillAppId: Int = 0, prefillCatId: Int = 0) {
        usageSheetTarget = null
        tab = "guard"
        ruleId = ""
        ruleScope = "apps"
        ruleCats = if (prefillAppId > 0) emptySet() else if (prefillCatId > 0) setOf(prefillCatId) else setOf(1, 4)
        ruleApps = if (prefillAppId > 0) setOf(prefillAppId) else emptySet()
        pickAppTab = if (prefillAppId > 0) "app" else "cat"
        appSearch = ""
        ruleDays = setOf("1", "2", "3", "4", "5", "6", "0")
        ruleStart = "22:30"
        ruleEnd = "07:00"
        ruleQuotaMin = 0
        ruleQuotaMbDraft = "0"
        page = "rule_form"
    }

    fun openEditRule(r: ParentalRuleItem) {
        ruleId = r.id
        ruleScope = "apps"
        ruleCats = r.cats.toSet()
        ruleApps = r.apps.map { it.id }.filter { it > 0 }.toSet()
        pickAppTab = if (ruleCats.isEmpty() && ruleApps.isNotEmpty()) "app" else "cat"
        appSearch = ""
        ruleDays = parseWeekdaysToSet(r.weekdays)
        ruleStart = r.startTime.ifBlank { "22:30" }
        ruleEnd = r.endTime.ifBlank { "07:00" }
        ruleQuotaMin = r.quotaMin
        ruleQuotaMbDraft = r.quotaMb.toString()
        page = "rule_form"
    }

    fun openNewAppSpeed(prefillAppId: Int = 0, prefillCatId: Int = 11) {
        usageSheetTarget = null
        tab = "speed"
        if (prefillAppId > 0) {
            limTargetMode = "app"
            limAppId = prefillAppId
        } else {
            limTargetMode = "cat"
            limCatId = if (prefillCatId > 0) prefillCatId else 11
        }
        limDownDraft = "30"
        limUpDraft = "5"
        limAppSearch = ""
        page = "app_speed"
    }

    fun summarizeSelectedApps(): String {
        val names = mutableListOf<String>()
        ruleCats.forEach { cid -> UNIFIED_CAT_LABELS[cid]?.let { names.add(it) } }
        ruleApps.forEach { aid ->
            val found = catalogApps.firstOrNull { it.id == aid }
            names.add(found?.name ?: "应用 #$aid")
        }
        return when {
            names.isEmpty() -> "请选择"
            names.size <= 2 -> names.joinToString("、")
            else -> "${names.first()} 等 ${names.size} 项"
        }
    }

    fun summarizeQuotaText(): String {
        val mb = ruleQuotaMbDraft.toIntOrNull() ?: 0
        val parts = mutableListOf<String>()
        if (ruleQuotaMin > 0) parts.add("$ruleQuotaMin 分钟/天")
        if (mb > 0) parts.add("$mb MB/天")
        return if (parts.isEmpty()) "时段内持续限制" else parts.joinToString(" · ")
    }

    Column(modifier = Modifier.fillMaxSize().background(p.bg)) {
        when (page) {
            "net_cfg" -> {
                UnifiedNavBar(title = "终端网络设置", onBack = { page = "home" })
                Column(
                    modifier = Modifier.fillMaxSize().verticalScroll(rememberScrollState()).padding(18.dp),
                    verticalArrangement = Arrangement.spacedBy(16.dp)
                ) {
                    GroupedSurface {
                        SettingNavRow(
                            title = "终端名称",
                            valueText = devName,
                            onClick = {
                                renameDraft = devName
                                page = "rename"
                            }
                        )
                        Divider(color = p.border, thickness = 0.8.dp)
                        SettingSwitchRow(
                            title = "静态 IP 绑定",
                            subtitle = "固定分配 $devIp",
                            checked = devStaticIp,
                            onCheckedChange = { nextStatic ->
                                postClientUpdate(
                                    staticIp = nextStatic,
                                    toastMsg = if (nextStatic) "已启用静态 IP 绑定" else "已解除静态 IP 绑定"
                                )
                            }
                        )
                        Divider(color = p.border, thickness = 0.8.dp)
                        Row(
                            modifier = Modifier.fillMaxWidth().padding(horizontal = 18.dp, vertical = 16.dp),
                            horizontalArrangement = Arrangement.SpaceBetween,
                            verticalAlignment = Alignment.CenterVertically
                        ) {
                            Text("物理地址 (MAC)", color = p.text, fontSize = 14.5.sp, fontWeight = FontWeight.Medium)
                            Text(macUpper, color = p.sub, fontSize = 12.5.sp, fontFamily = FontFamily.Monospace)
                        }
                    }

                    Surface(
                        shape = RoundedCornerShape(16.dp),
                        color = p.card,
                        border = BorderStroke(1.dp, p.border),
                        modifier = Modifier
                            .fillMaxWidth()
                            .clip(RoundedCornerShape(16.dp))
                            .clickable { vm.sendWol(macUpper, devName, starDefault = true) }
                    ) {
                        Text(
                            text = "发送远程唤醒指令 (WoL)",
                            color = p.brand,
                            fontSize = 14.5.sp,
                            fontWeight = FontWeight.Medium,
                            textAlign = TextAlign.Center,
                            modifier = Modifier.fillMaxWidth().padding(vertical = 15.dp)
                        )
                    }
                }
            }

            "rename" -> {
                UnifiedNavBar(
                    title = "终端名称",
                    onBack = { page = "net_cfg" },
                    rightText = if (busy) "保存中" else "保存",
                    rightEnabled = !busy,
                    onRightClick = {
                        val trimmed = renameDraft.trim().ifBlank { devName }
                        postClientUpdate(name = trimmed, toastMsg = "终端名称已保存", targetPage = "net_cfg")
                    }
                )
                Column(modifier = Modifier.fillMaxSize().padding(18.dp)) {
                    GroupedSurface {
                        Box(modifier = Modifier.padding(18.dp)) {
                            ZwrtTextField(
                                label = "终端备注名称",
                                value = renameDraft,
                                onValueChange = { renameDraft = it },
                                placeholder = "请输入终端备注名称"
                            )
                        }
                    }
                }
            }

            "rule_form" -> {
                UnifiedNavBar(
                    title = if (ruleId.isBlank()) "新增访问策略" else "编辑访问策略",
                    onBack = { page = "home" }
                )
                Column(
                    modifier = Modifier.fillMaxSize().verticalScroll(rememberScrollState()).padding(18.dp),
                    verticalArrangement = Arrangement.spacedBy(18.dp)
                ) {
                    GroupedSurface {
                        SettingNavRow(
                            title = "控制模式",
                            valueText = if (ruleScope == "apps") "应用访问限制" else "定时断网",
                            onClick = { page = "pick_rule_mode" }
                        )
                        if (ruleScope == "apps") {
                            Divider(color = p.border, thickness = 0.8.dp)
                            SettingNavRow(
                                title = "受限应用",
                                valueText = summarizeSelectedApps(),
                                onClick = { page = "pick_apps" }
                            )
                            Divider(color = p.border, thickness = 0.8.dp)
                            SettingNavRow(
                                title = "生效周期",
                                valueText = summarizeDaysList(ruleDays),
                                onClick = { page = "pick_days" }
                            )
                        }
                        Divider(color = p.border, thickness = 0.8.dp)
                        SettingNavRow(
                            title = "生效时段",
                            valueText = "$ruleStart - $ruleEnd",
                            onClick = { page = "pick_time" }
                        )
                        if (ruleScope == "apps") {
                            Divider(color = p.border, thickness = 0.8.dp)
                            SettingNavRow(
                                title = "每日配额",
                                valueText = summarizeQuotaText(),
                                onClick = { page = "pick_quota" }
                            )
                        }
                    }

                    Button(
                        onClick = {
                            if (busy) return@Button
                            if (ruleScope == "whole_net") {
                                val endClean = if (ruleEnd == "24:00") "23:59" else ruleEnd
                                postClientUpdate(
                                    guardEnabled = true,
                                    guardTime = "$ruleStart-$endClean",
                                    toastMsg = "定时断网策略已保存",
                                    targetPage = "home"
                                )
                            } else {
                                if (ruleCats.isEmpty() && ruleApps.isEmpty()) {
                                    vm.showToast("请先进入「受限应用」选择至少一项")
                                    return@Button
                                }
                                busy = true
                                scope.launch {
                                    try {
                                        val wStr = if (ruleDays.size >= 7) "all" else ruleDays.sorted().joinToString(",").ifBlank { "all" }
                                        val body = JSONObject().apply {
                                            put("action", "upsert")
                                            put("id", ruleId)
                                            put("name", "访问控制策略")
                                            put("enabled", true)
                                            put("mac", macUpper)
                                            put("mode", "block")
                                            put("target_queue", 0)
                                            put("weekdays", wStr)
                                            put("start_time", ruleStart)
                                            put("end_time", ruleEnd)
                                            put("cats", JSONArray(ruleCats.sorted()))
                                            put("apps", JSONArray(ruleApps.sorted()))
                                            put("quota_min", ruleQuotaMin.coerceAtLeast(0))
                                            put("quota_mb", (ruleQuotaMbDraft.toIntOrNull() ?: 0).coerceAtLeast(0))
                                            put("quic_fallback", true)
                                            put("block_doh", true)
                                        }
                                        ZwrtApiClient.postParentalRule(vm.activeProfile, body)
                                        vm.refreshParentalNow()
                                        page = "home"
                                        vm.showToast("访问控制策略已保存")
                                    } catch (e: Exception) {
                                        vm.showToast("保存失败: ${e.message}")
                                    } finally {
                                        busy = false
                                    }
                                }
                            }
                        },
                        enabled = !busy,
                        shape = RoundedCornerShape(16.dp),
                        colors = ButtonDefaults.buttonColors(containerColor = p.brand),
                        modifier = Modifier.fillMaxWidth().height(48.dp)
                    ) {
                        Text(if (busy) "保存中..." else "保存策略", color = Color.White, fontSize = 15.sp, fontWeight = FontWeight.Medium)
                    }

                    if (ruleId.isNotBlank()) {
                        Surface(
                            shape = RoundedCornerShape(16.dp),
                            color = p.card,
                            border = BorderStroke(1.dp, p.border),
                            modifier = Modifier
                                .fillMaxWidth()
                                .clip(RoundedCornerShape(16.dp))
                                .clickable {
                                    if (!busy) {
                                        busy = true
                                        scope.launch {
                                            try {
                                                ZwrtApiClient.postParentalRule(
                                                    vm.activeProfile,
                                                    JSONObject().apply {
                                                        put("action", "delete")
                                                        put("id", ruleId)
                                                    }
                                                )
                                                vm.refreshParentalNow()
                                                page = "home"
                                                vm.showToast("策略已删除")
                                            } catch (e: Exception) {
                                                vm.showToast("删除失败: ${e.message}")
                                            } finally {
                                                busy = false
                                            }
                                        }
                                    }
                                }
                        ) {
                            Text(
                                text = "删除策略",
                                color = p.err,
                                fontSize = 14.5.sp,
                                fontWeight = FontWeight.Medium,
                                textAlign = TextAlign.Center,
                                modifier = Modifier.fillMaxWidth().padding(vertical = 15.dp)
                            )
                        }
                    }
                }
            }

            "pick_rule_mode" -> {
                UnifiedNavBar(title = "控制模式", onBack = { page = "rule_form" })
                Column(modifier = Modifier.fillMaxSize().padding(18.dp)) {
                    GroupedSurface {
                        RadioOptionRow(
                            title = "应用访问限制",
                            subtitle = "仅拦截选定的应用类别或软件，其余网络访问不受影响",
                            selected = ruleScope == "apps",
                            onClick = {
                                ruleScope = "apps"
                                page = "rule_form"
                            }
                        )
                        Divider(color = p.border, thickness = 0.8.dp)
                        RadioOptionRow(
                            title = "定时断网",
                            subtitle = "在生效时段内阻断该终端全部外网连接",
                            selected = ruleScope == "whole_net",
                            onClick = {
                                ruleScope = "whole_net"
                                page = "rule_form"
                            }
                        )
                    }
                }
            }

            "pick_apps" -> {
                val totalPicked = ruleCats.size + ruleApps.size
                UnifiedNavBar(
                    title = "受限应用 ($totalPicked)",
                    onBack = { page = "rule_form" },
                    rightText = "确定",
                    onRightClick = { page = "rule_form" }
                )
                val kw = appSearch.trim().lowercase(Locale.US)
                val filteredApps = remember(catalogApps, kw) {
                    catalogApps.filter { kw.isEmpty() || it.name.lowercase(Locale.US).contains(kw) }.take(80)
                }
                Column(
                    modifier = Modifier.fillMaxSize().verticalScroll(rememberScrollState()).padding(18.dp),
                    verticalArrangement = Arrangement.spacedBy(14.dp)
                ) {
                    UnifiedSegmentStrip(
                        options = listOf("cat" to "按应用类别 (${ruleCats.size})", "app" to "按指定软件 (${ruleApps.size})"),
                        selectedKey = pickAppTab,
                        onSelect = { pickAppTab = it }
                    )

                    if (pickAppTab == "cat") {
                        GroupedSurface {
                            UNIFIED_GUARD_CATEGORIES.forEachIndexed { idx, g ->
                                if (idx > 0) Divider(color = p.border, thickness = 0.8.dp)
                                val checked = g.id in ruleCats
                                MultiCheckboxRow(
                                    title = g.title,
                                    subtitle = g.desc,
                                    checked = checked,
                                    onClick = {
                                        ruleCats = if (checked) ruleCats - g.id else ruleCats + g.id
                                    }
                                )
                            }
                        }
                    } else {
                        ZwrtTextField(
                            label = "搜索软件名称（共 ${catalogApps.size} 款）",
                            value = appSearch,
                            onValueChange = { appSearch = it },
                            placeholder = "输入应用名称关键词"
                        )
                        GroupedSurface {
                            if (filteredApps.isEmpty()) {
                                Text(
                                    text = "未找到匹配的应用",
                                    color = p.sub,
                                    fontSize = 13.5.sp,
                                    modifier = Modifier.padding(24.dp)
                                )
                            } else {
                                filteredApps.forEachIndexed { idx, a ->
                                    if (idx > 0) Divider(color = p.border, thickness = 0.8.dp)
                                    val checked = a.id in ruleApps
                                    MultiCheckboxRow(
                                        title = a.name,
                                        subtitle = UNIFIED_CAT_LABELS[a.catId] ?: "网络应用",
                                        checked = checked,
                                        onClick = {
                                            ruleApps = if (checked) ruleApps - a.id else ruleApps + a.id
                                        }
                                    )
                                }
                            }
                        }
                    }
                }
            }

            "pick_days" -> {
                UnifiedNavBar(
                    title = "生效周期",
                    onBack = { page = "rule_form" },
                    rightText = "确定",
                    onRightClick = { page = "rule_form" }
                )
                Column(
                    modifier = Modifier.fillMaxSize().verticalScroll(rememberScrollState()).padding(18.dp),
                    verticalArrangement = Arrangement.spacedBy(14.dp)
                ) {
                    GroupedSurface {
                        val quickDays = listOf(
                            "每日" to setOf("1", "2", "3", "4", "5", "6", "0"),
                            "工作日（周一至周五）" to setOf("1", "2", "3", "4", "5"),
                            "周末（周六、周日）" to setOf("6", "0")
                        )
                        quickDays.forEachIndexed { idx, (lbl, setVal) ->
                            if (idx > 0) Divider(color = p.border, thickness = 0.8.dp)
                            RadioOptionRow(
                                title = lbl,
                                selected = ruleDays == setVal,
                                onClick = { ruleDays = setVal }
                            )
                        }
                    }

                    Text("自定义星期（多选）", color = p.sub, fontSize = 12.5.sp, modifier = Modifier.padding(horizontal = 4.dp))
                    GroupedSurface {
                        UNIFIED_WEEKDAYS.forEachIndexed { idx, (code, label) ->
                            if (idx > 0) Divider(color = p.border, thickness = 0.8.dp)
                            val checked = code in ruleDays
                            MultiCheckboxRow(
                                title = label,
                                checked = checked,
                                onClick = {
                                    ruleDays = if (checked) ruleDays - code else ruleDays + code
                                }
                            )
                        }
                    }
                }
            }

            "pick_time" -> {
                UnifiedNavBar(
                    title = "生效时段",
                    onBack = { page = "rule_form" },
                    rightText = "确定",
                    onRightClick = { page = "rule_form" }
                )
                Column(
                    modifier = Modifier.fillMaxSize().verticalScroll(rememberScrollState()).padding(18.dp),
                    verticalArrangement = Arrangement.spacedBy(14.dp)
                ) {
                    GroupedSurface {
                        val timePresets = listOf(
                            Triple("夜间休息时段", "22:30", "07:00"),
                            Triple("晚间学习时段", "18:00", "21:30"),
                            Triple("全天 24 小时", "00:00", "24:00")
                        )
                        timePresets.forEachIndexed { idx, (label, s, e) ->
                            if (idx > 0) Divider(color = p.border, thickness = 0.8.dp)
                            RadioOptionRow(
                                title = label,
                                subtitle = "$s - $e",
                                selected = ruleStart == s && ruleEnd == e,
                                onClick = {
                                    ruleStart = s
                                    ruleEnd = e
                                }
                            )
                        }
                    }
                    Text("自定义起止时间", color = p.sub, fontSize = 12.5.sp, modifier = Modifier.padding(horizontal = 4.dp))
                    GroupedSurface {
                        Column(
                            modifier = Modifier.padding(18.dp),
                            verticalArrangement = Arrangement.spacedBy(14.dp)
                        ) {
                            ZwrtTextField(label = "开始时间 (HH:MM)", value = ruleStart, onValueChange = { ruleStart = it })
                            ZwrtTextField(label = "结束时间 (HH:MM)", value = ruleEnd, onValueChange = { ruleEnd = it })
                        }
                    }
                }
            }

            "pick_quota" -> {
                UnifiedNavBar(
                    title = "每日配额",
                    onBack = { page = "rule_form" },
                    rightText = "确定",
                    onRightClick = { page = "rule_form" }
                )
                Column(
                    modifier = Modifier.fillMaxSize().verticalScroll(rememberScrollState()).padding(18.dp),
                    verticalArrangement = Arrangement.spacedBy(14.dp)
                ) {
                    Text("每日可用时长上限", color = p.sub, fontSize = 12.5.sp, modifier = Modifier.padding(horizontal = 4.dp))
                    GroupedSurface {
                        val durOpts = listOf(
                            0 to "时段内持续限制（无宽限时长）",
                            30 to "每日允许使用 30 分钟",
                            60 to "每日允许使用 60 分钟",
                            120 to "每日允许使用 120 分钟"
                        )
                        durOpts.forEachIndexed { idx, (mins, label) ->
                            if (idx > 0) Divider(color = p.border, thickness = 0.8.dp)
                            RadioOptionRow(
                                title = label,
                                selected = ruleQuotaMin == mins,
                                onClick = { ruleQuotaMin = mins }
                            )
                        }
                    }
                    Text("每日流量配额（可选）", color = p.sub, fontSize = 12.5.sp, modifier = Modifier.padding(horizontal = 4.dp))
                    GroupedSurface {
                        Box(modifier = Modifier.padding(18.dp)) {
                            ZwrtTextField(
                                label = "流量上限 (MB，填 0 为不限制流量)",
                                value = ruleQuotaMbDraft,
                                onValueChange = { ruleQuotaMbDraft = it }
                            )
                        }
                    }
                }
            }

            "host_speed" -> {
                UnifiedNavBar(
                    title = "设备总带宽上限",
                    onBack = { page = "home" },
                    rightText = if (busy) "保存中" else "保存",
                    rightEnabled = !busy,
                    onRightClick = {
                        val dm = hostDownDraft.toIntOrNull()?.coerceAtLeast(0) ?: 0
                        val um = hostUpDraft.toIntOrNull()?.coerceAtLeast(0) ?: 0
                        postClientUpdate(
                            downMbps = dm,
                            upMbps = um,
                            toastMsg = if (dm == 0 && um == 0) "已取消设备总带宽限制" else "设备总带宽限制已保存",
                            targetPage = "home"
                        )
                    }
                )
                Column(
                    modifier = Modifier.fillMaxSize().verticalScroll(rememberScrollState()).padding(18.dp),
                    verticalArrangement = Arrangement.spacedBy(14.dp)
                ) {
                    GroupedSurface {
                        val speedPresets = listOf(
                            Triple("不限制速率", 0, 0),
                            Triple("下行 20 Mbps / 上行 5 Mbps", 20, 5),
                            Triple("下行 50 Mbps / 上行 15 Mbps", 50, 15),
                            Triple("下行 100 Mbps / 上行 30 Mbps", 100, 30)
                        )
                        speedPresets.forEachIndexed { idx, (label, d, u) ->
                            if (idx > 0) Divider(color = p.border, thickness = 0.8.dp)
                            RadioOptionRow(
                                title = label,
                                selected = hostDownDraft.toIntOrNull() == d && hostUpDraft.toIntOrNull() == u,
                                onClick = {
                                    hostDownDraft = d.toString()
                                    hostUpDraft = u.toString()
                                }
                            )
                        }
                    }
                    Text("自定义速率上限", color = p.sub, fontSize = 12.5.sp, modifier = Modifier.padding(horizontal = 4.dp))
                    GroupedSurface {
                        Column(
                            modifier = Modifier.padding(18.dp),
                            verticalArrangement = Arrangement.spacedBy(14.dp)
                        ) {
                            ZwrtTextField(label = "下行上限 (Mbps)", value = hostDownDraft, onValueChange = { hostDownDraft = it })
                            ZwrtTextField(label = "上行上限 (Mbps)", value = hostUpDraft, onValueChange = { hostUpDraft = it })
                        }
                    }
                }
            }

            "app_speed" -> {
                val targetName = if (limTargetMode == "app") {
                    catalogApps.firstOrNull { it.id == limAppId }?.name ?: "应用 #$limAppId"
                } else {
                    UNIFIED_CAT_LABELS[limCatId] ?: "P2P 传输"
                }
                UnifiedNavBar(title = "新增应用限速", onBack = { page = "home" })
                Column(
                    modifier = Modifier.fillMaxSize().verticalScroll(rememberScrollState()).padding(18.dp),
                    verticalArrangement = Arrangement.spacedBy(16.dp)
                ) {
                    GroupedSurface {
                        SettingNavRow(
                            title = "限速对象",
                            valueText = targetName,
                            onClick = { page = "pick_lim_target" }
                        )
                    }
                    GroupedSurface {
                        Column(
                            modifier = Modifier.padding(18.dp),
                            verticalArrangement = Arrangement.spacedBy(14.dp)
                        ) {
                            ZwrtTextField(label = "下行速率上限 (Mbps)", value = limDownDraft, onValueChange = { limDownDraft = it })
                            ZwrtTextField(label = "上行速率上限 (Mbps)", value = limUpDraft, onValueChange = { limUpDraft = it })
                        }
                    }
                    Button(
                        onClick = {
                            if (busy) return@Button
                            val dk = ((limDownDraft.toDoubleOrNull() ?: 0.0) * 1000).toInt().coerceAtLeast(0)
                            val uk = ((limUpDraft.toDoubleOrNull() ?: 0.0) * 1000).toInt().coerceAtLeast(0)
                            if (dk <= 0 && uk <= 0) {
                                vm.showToast("请输入大于 0 的速率上限")
                                return@Button
                            }
                            busy = true
                            scope.launch {
                                try {
                                    ZwrtApiClient.postParentalAppLimit(
                                        vm.activeProfile,
                                        JSONObject().apply {
                                            put("action", "set")
                                            put("app_id", if (limTargetMode == "app") limAppId else 0)
                                            put("cat_id", if (limTargetMode == "cat") limCatId else 0)
                                            put("mac", macUpper)
                                            put("down_kbps", dk)
                                            put("up_kbps", uk)
                                            put("name", "dev_app_lim")
                                        }
                                    )
                                    vm.refreshParentalNow()
                                    page = "home"
                                    vm.showToast("应用独立限速已保存")
                                } catch (e: Exception) {
                                    vm.showToast("保存失败: ${e.message}")
                                } finally {
                                    busy = false
                                }
                            }
                        },
                        enabled = !busy,
                        shape = RoundedCornerShape(16.dp),
                        colors = ButtonDefaults.buttonColors(containerColor = p.brand),
                        modifier = Modifier.fillMaxWidth().height(48.dp)
                    ) {
                        Text(if (busy) "保存中..." else "保存限速", color = Color.White, fontSize = 15.sp, fontWeight = FontWeight.Medium)
                    }
                }
            }

            "pick_lim_target" -> {
                UnifiedNavBar(title = "选择限速对象", onBack = { page = "app_speed" })
                val kw = limAppSearch.trim().lowercase(Locale.US)
                val filteredApps = remember(catalogApps, kw) {
                    catalogApps.filter { kw.isEmpty() || it.name.lowercase(Locale.US).contains(kw) }.take(80)
                }
                Column(
                    modifier = Modifier.fillMaxSize().verticalScroll(rememberScrollState()).padding(18.dp),
                    verticalArrangement = Arrangement.spacedBy(14.dp)
                ) {
                    UnifiedSegmentStrip(
                        options = listOf("cat" to "按应用类别", "app" to "按指定软件"),
                        selectedKey = limTargetMode,
                        onSelect = { limTargetMode = it }
                    )
                    if (limTargetMode == "cat") {
                        GroupedSurface {
                            val entries = UNIFIED_CAT_LABELS.entries.toList()
                            entries.forEachIndexed { idx, (cid, nm) ->
                                if (idx > 0) Divider(color = p.border, thickness = 0.8.dp)
                                RadioOptionRow(
                                    title = nm,
                                    selected = limCatId == cid,
                                    onClick = {
                                        limCatId = cid
                                        page = "app_speed"
                                    }
                                )
                            }
                        }
                    } else {
                        ZwrtTextField(
                            label = "搜索软件名称",
                            value = limAppSearch,
                            onValueChange = { limAppSearch = it },
                            placeholder = "输入应用名称关键词"
                        )
                        GroupedSurface {
                            filteredApps.forEachIndexed { idx, a ->
                                if (idx > 0) Divider(color = p.border, thickness = 0.8.dp)
                                RadioOptionRow(
                                    title = a.name,
                                    subtitle = UNIFIED_CAT_LABELS[a.catId] ?: "网络应用",
                                    selected = limAppId == a.id,
                                    onClick = {
                                        limAppId = a.id
                                        page = "app_speed"
                                    }
                                )
                            }
                        }
                    }
                }
            }

            else -> {
                UnifiedNavBar(title = "设备详情", onBack = { vm.closeSub() })
                Column(
                    modifier = Modifier.fillMaxSize().verticalScroll(rememberScrollState()).padding(18.dp),
                    verticalArrangement = Arrangement.spacedBy(16.dp)
                ) {
                    GroupedSurface {
                        Row(
                            modifier = Modifier.fillMaxWidth().padding(18.dp),
                            verticalAlignment = Alignment.Top,
                            horizontalArrangement = Arrangement.SpaceBetween
                        ) {
                            Column(
                                modifier = Modifier.weight(1f).padding(end = 12.dp),
                                verticalArrangement = Arrangement.spacedBy(6.dp)
                            ) {
                                Row(
                                    verticalAlignment = Alignment.CenterVertically,
                                    horizontalArrangement = Arrangement.spacedBy(8.dp)
                                ) {
                                    Text(
                                        text = devName,
                                        color = p.text,
                                        fontSize = 16.sp,
                                        fontWeight = FontWeight.SemiBold,
                                        maxLines = 1,
                                        overflow = TextOverflow.Ellipsis
                                    )
                                    StatusPill(
                                        text = if (devBlocked) "已禁网" else if (client?.online != false) "在线" else "离线",
                                        fg = if (devBlocked) p.err else if (client?.online != false) p.ok else p.sub,
                                        bg = if (devBlocked) p.errBg else if (client?.online != false) p.okBg else p.mutedBg
                                    )
                                }
                                Text(
                                    text = "$devIp · $devBand",
                                    color = p.sub,
                                    fontSize = 12.5.sp,
                                    fontFamily = FontFamily.Monospace
                                )
                            }
                            Column(horizontalAlignment = Alignment.End, verticalArrangement = Arrangement.spacedBy(4.dp)) {
                                Text("今日流量", color = p.sub, fontSize = 12.sp)
                                Text(
                                    text = formatTrafficBytes(totalBytes),
                                    color = p.text,
                                    fontSize = 15.sp,
                                    fontWeight = FontWeight.SemiBold,
                                    fontFamily = FontFamily.Monospace
                                )
                            }
                        }

                        Divider(color = p.border, thickness = 0.8.dp)
                        SettingSwitchRow(
                            title = "优先转发",
                            subtitle = "优先保障该终端游戏与语音通话",
                            checked = isVip,
                            accentColor = p.ok,
                            onCheckedChange = { nextVip ->
                                if (!busy) {
                                    busy = true
                                    val prevRule = vipRule
                                    vm.applyOptimisticVip(macUpper, nextVip)
                                    scope.launch {
                                        try {
                                            if (nextVip) {
                                                if (prevRule != null && !prevRule.id.startsWith("opt_vip_")) {
                                                    ZwrtApiClient.postParentalRule(
                                                        vm.activeProfile,
                                                        JSONObject().apply {
                                                            put("action", "toggle")
                                                            put("id", prevRule.id)
                                                            put("enabled", true)
                                                        }
                                                    )
                                                } else {
                                                    ZwrtApiClient.postParentalRule(
                                                        vm.activeProfile,
                                                        JSONObject().apply {
                                                            put("action", "upsert")
                                                            put("id", "")
                                                            put("name", "优先转发")
                                                            put("enabled", true)
                                                            put("mac", macUpper)
                                                            put("mode", "vip")
                                                            put("target_queue", 1)
                                                            put("weekdays", "all")
                                                            put("start_time", "00:00")
                                                            put("end_time", "24:00")
                                                            put("cats", JSONArray())
                                                            put("apps", JSONArray())
                                                            put("quota_min", 0)
                                                            put("quota_mb", 0)
                                                            put("quic_fallback", false)
                                                            put("block_doh", false)
                                                        }
                                                    )
                                                }
                                            } else if (prevRule != null && !prevRule.id.startsWith("opt_vip_")) {
                                                ZwrtApiClient.postParentalRule(
                                                    vm.activeProfile,
                                                    JSONObject().apply {
                                                        put("action", "delete")
                                                        put("id", prevRule.id)
                                                    }
                                                )
                                            }
                                            vm.syncParentalNowSuspended()
                                            vm.showToast(if (nextVip) "已开启优先转发" else "已关闭优先转发")
                                        } catch (e: Exception) {
                                            vm.applyOptimisticVip(macUpper, !nextVip)
                                            vm.refreshParentalNow()
                                            vm.showToast("操作失败: ${e.message}")
                                        } finally {
                                            busy = false
                                        }
                                    }
                                }
                            }
                        )

                        Divider(color = p.border, thickness = 0.8.dp)
                        SettingSwitchRow(
                            title = "禁止联网",
                            checked = devBlocked,
                            accentColor = p.err,
                            onCheckedChange = { nextBlocked ->
                                if (!busy) {
                                    busy = true
                                    vm.applyOptimisticClientBlock(macUpper, nextBlocked)
                                    scope.launch {
                                        try {
                                            ZwrtApiClient.postClientAction(
                                                vm.activeProfile,
                                                JSONObject().apply {
                                                    put("action", "block")
                                                    put("mac", macUpper)
                                                    put("blocked", nextBlocked)
                                                }
                                            )
                                            vm.showToast(if (nextBlocked) "已禁止该终端访问外网" else "已恢复外网访问")
                                        } catch (e: Exception) {
                                            vm.applyOptimisticClientBlock(macUpper, !nextBlocked)
                                            vm.refreshClientsNow()
                                            vm.showToast("操作失败: ${e.message}")
                                        } finally {
                                            busy = false
                                        }
                                    }
                                }
                            }
                        )

                        Divider(color = p.border, thickness = 0.8.dp)
                        SettingNavRow(
                            title = "终端网络设置",
                            valueText = if (devStaticIp) "已绑静态 IP" else "重命名 / 唤醒",
                            onClick = { page = "net_cfg" }
                        )
                    }

                    UnifiedSegmentStrip(
                        options = listOf("usage" to "流量统计", "guard" to "访问控制", "speed" to "带宽限速"),
                        selectedKey = tab,
                        onSelect = { tab = it }
                    )

                    when (tab) {
                        "usage" -> {
                            val sortedApps = remember(stat) {
                                (stat?.apps ?: emptyList()).sortedByDescending { it.bytes }
                            }
                            val sumBytes = sortedApps.sumOf { it.bytes }.coerceAtLeast(1L)

                            GroupedSurface {
                                Column(
                                    modifier = Modifier.padding(start = 18.dp, end = 18.dp, top = 18.dp, bottom = 12.dp),
                                    verticalArrangement = Arrangement.spacedBy(12.dp)
                                ) {
                                    Row(
                                        modifier = Modifier.fillMaxWidth(),
                                        horizontalArrangement = Arrangement.SpaceBetween,
                                        verticalAlignment = Alignment.CenterVertically
                                    ) {
                                        Text("应用流量分布", color = p.text, fontSize = 14.5.sp, fontWeight = FontWeight.SemiBold)
                                        Text("点击条目可设策略", color = p.sub, fontSize = 12.sp)
                                    }
                                    Row(
                                        modifier = Modifier
                                            .fillMaxWidth()
                                            .height(10.dp)
                                            .clip(RoundedCornerShape(999.dp))
                                            .background(p.mutedBg),
                                        horizontalArrangement = Arrangement.spacedBy(2.dp)
                                    ) {
                                        if (sortedApps.isEmpty()) {
                                            Box(modifier = Modifier.fillMaxSize().background(p.border))
                                        } else {
                                            sortedApps.take(6).forEachIndexed { idx, app ->
                                                val w = ((app.bytes.toFloat() / sumBytes.toFloat()).coerceAtLeast(0.04f))
                                                Box(
                                                    modifier = Modifier
                                                        .weight(w)
                                                        .fillMaxHeight()
                                                        .background(TRAFFIC_BAR_COLORS[idx % TRAFFIC_BAR_COLORS.size])
                                                )
                                            }
                                        }
                                    }
                                }

                                if (sortedApps.isEmpty()) {
                                    Text(
                                        text = "暂无应用流量数据",
                                        color = p.sub,
                                        fontSize = 13.sp,
                                        textAlign = TextAlign.Center,
                                        modifier = Modifier.fillMaxWidth().padding(vertical = 26.dp)
                                    )
                                } else {
                                    sortedApps.take(8).forEachIndexed { idx, app ->
                                        Divider(color = p.border, thickness = 0.8.dp)
                                        val title = if (app.appId > 0 && app.appName.isNotBlank()) app.appName else cleanCategoryDisplay(app.catId, app.catName)
                                        val bTxt = formatTrafficBytes(app.bytes)
                                        val dur = formatActiveDuration(app.activeSec)
                                        Row(
                                            modifier = Modifier
                                                .fillMaxWidth()
                                                .clickable {
                                                    usageSheetTarget = UsageRowActionTarget(title, bTxt, app.appId, app.catId)
                                                }
                                                .padding(horizontal = 18.dp, vertical = 14.dp),
                                            verticalAlignment = Alignment.CenterVertically,
                                            horizontalArrangement = Arrangement.SpaceBetween
                                        ) {
                                            Row(
                                                modifier = Modifier.weight(1f).padding(end = 10.dp),
                                                verticalAlignment = Alignment.CenterVertically,
                                                horizontalArrangement = Arrangement.spacedBy(10.dp)
                                            ) {
                                                Box(
                                                    modifier = Modifier
                                                        .size(9.dp)
                                                        .clip(CircleShape)
                                                        .background(TRAFFIC_BAR_COLORS[idx % TRAFFIC_BAR_COLORS.size])
                                                )
                                                Column(verticalArrangement = Arrangement.spacedBy(2.dp)) {
                                                    Text(
                                                        text = title,
                                                        color = p.text,
                                                        fontSize = 14.sp,
                                                        fontWeight = FontWeight.Medium,
                                                        maxLines = 1,
                                                        overflow = TextOverflow.Ellipsis
                                                    )
                                                    if (dur.isNotBlank()) {
                                                        Text("活跃 $dur", color = p.sub, fontSize = 12.sp)
                                                    }
                                                }
                                            }
                                            Row(
                                                verticalAlignment = Alignment.CenterVertically,
                                                horizontalArrangement = Arrangement.spacedBy(4.dp)
                                            ) {
                                                Text(bTxt, color = p.sub, fontSize = 13.sp, fontFamily = FontFamily.Monospace)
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

                            val hourly = remember(stat) {
                                val arr = LongArray(24)
                                (stat?.slots ?: emptyList()).forEachIndexed { idx, v ->
                                    val h = idx / 2
                                    if (h in 0..23) arr[h] += v.coerceAtLeast(0L)
                                }
                                arr
                            }
                            val maxHour = hourly.maxOrNull()?.coerceAtLeast(1L) ?: 1L
                            val curHour = (par.curSlot / 2).coerceIn(0, 23)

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
                                        Text("24 小时流量趋势", color = p.text, fontSize = 14.5.sp, fontWeight = FontWeight.SemiBold)
                                        Text(
                                            text = "重置统计",
                                            color = p.sub,
                                            fontSize = 12.sp,
                                            modifier = Modifier
                                                .clip(RoundedCornerShape(6.dp))
                                                .clickable {
                                                    scope.launch {
                                                        runCatching { ZwrtApiClient.postParentalClearStats(vm.activeProfile, macUpper) }
                                                        vm.refreshParentalNow()
                                                        vm.showToast("已重置该终端流量统计")
                                                    }
                                                }
                                                .padding(horizontal = 6.dp, vertical = 2.dp)
                                        )
                                    }
                                    Row(
                                        modifier = Modifier.fillMaxWidth().height(64.dp),
                                        horizontalArrangement = Arrangement.spacedBy(3.dp),
                                        verticalAlignment = Alignment.Bottom
                                    ) {
                                        hourly.forEachIndexed { h, v ->
                                            val frac = if (v <= 0L) 0.08f else (v.toFloat() / maxHour.toFloat()).coerceIn(0.16f, 1f)
                                            val col = when {
                                                h == curHour -> p.warn
                                                v > 0L -> p.brand
                                                else -> p.mutedBg
                                            }
                                            Box(
                                                modifier = Modifier
                                                    .weight(1f)
                                                    .fillMaxHeight(frac)
                                                    .clip(RoundedCornerShape(topStart = 3.dp, topEnd = 3.dp))
                                                    .background(col)
                                            )
                                        }
                                    }
                                    Row(
                                        modifier = Modifier.fillMaxWidth(),
                                        horizontalArrangement = Arrangement.SpaceBetween
                                    ) {
                                        listOf("00:00", "06:00", "12:00", "18:00", "24:00").forEach { lbl ->
                                            Text(lbl, color = p.sub, fontSize = 11.sp, fontFamily = FontFamily.Monospace)
                                        }
                                    }
                                }
                            }
                        }

                        "guard" -> {
                            GroupedSurface {
                                if (devGuardOn) {
                                    SettingSwitchRow(
                                        title = "定时断网",
                                        subtitle = "每日 $devGuardTime 阻断全部外网",
                                        checked = true,
                                        accentColor = p.err,
                                        onCheckedChange = {
                                            postClientUpdate(guardEnabled = false, toastMsg = "已停用定时断网")
                                        }
                                    )
                                    Divider(color = p.border, thickness = 0.8.dp)
                                }

                                blockRules.forEach { r ->
                                    val dayTxt = summarizeDaysList(parseWeekdaysToSet(r.weekdays))
                                    val tTxt = if (r.startTime == "00:00" && (r.endTime == "24:00" || r.endTime == "23:59")) {
                                        "全天"
                                    } else {
                                        "${r.startTime}-${r.endTime}"
                                    }
                                    val names = r.cats.mapNotNull { UNIFIED_CAT_LABELS[it] } + r.apps.map { it.name }
                                    val titleTxt = when {
                                        names.isEmpty() -> r.catNames.joinToString("、").ifBlank { "受限应用" }
                                        names.size <= 2 -> names.joinToString("、")
                                        else -> "${names.first()} 等 ${names.size} 项"
                                    }
                                    val quotaPart = if (r.quotaMin > 0) " · 限时 ${r.quotaMin} 分钟" else ""

                                    Row(
                                        modifier = Modifier
                                            .fillMaxWidth()
                                            .clickable { openEditRule(r) }
                                            .padding(horizontal = 18.dp, vertical = 14.dp),
                                        verticalAlignment = Alignment.CenterVertically,
                                        horizontalArrangement = Arrangement.SpaceBetween
                                    ) {
                                        Column(
                                            modifier = Modifier.weight(1f).padding(end = 10.dp),
                                            verticalArrangement = Arrangement.spacedBy(4.dp)
                                        ) {
                                            Text(
                                                text = titleTxt,
                                                color = p.text,
                                                fontSize = 14.5.sp,
                                                fontWeight = FontWeight.Medium,
                                                maxLines = 1,
                                                overflow = TextOverflow.Ellipsis
                                            )
                                            Text(
                                                text = "$dayTxt $tTxt$quotaPart",
                                                color = p.sub,
                                                fontSize = 12.sp
                                            )
                                        }
                                        Row(
                                            verticalAlignment = Alignment.CenterVertically,
                                            horizontalArrangement = Arrangement.spacedBy(8.dp)
                                        ) {
                                            Switch(
                                                checked = r.enabled,
                                                onCheckedChange = { nextEn ->
                                                    scope.launch {
                                                        runCatching {
                                                            ZwrtApiClient.postParentalRule(
                                                                vm.activeProfile,
                                                                JSONObject().apply {
                                                                    put("action", "toggle")
                                                                    put("id", r.id)
                                                                    put("enabled", nextEn)
                                                                }
                                                            )
                                                            vm.refreshParentalNow()
                                                            vm.showToast(if (nextEn) "策略已启用" else "策略已暂停")
                                                        }
                                                    }
                                                },
                                                colors = SwitchDefaults.colors(
                                                    checkedThumbColor = Color.White,
                                                    checkedTrackColor = p.ok,
                                                    uncheckedThumbColor = Color.White,
                                                    uncheckedTrackColor = p.border,
                                                    uncheckedBorderColor = Color.Transparent
                                                )
                                            )
                                            Icon(
                                                imageVector = Icons.Rounded.ChevronRight,
                                                contentDescription = null,
                                                tint = p.sub,
                                                modifier = Modifier.size(18.dp)
                                            )
                                        }
                                    }
                                    Divider(color = p.border, thickness = 0.8.dp)
                                }

                                SettingNavRow(
                                    title = "新增访问策略",
                                    valueText = "",
                                    titleColor = p.brand,
                                    onClick = { openNewRule() }
                                )
                            }
                        }

                        else -> {
                            val hostTxt = if (devDownLimit > 0 || devUpLimit > 0) {
                                "${if (devDownLimit > 0) devDownLimit.toString() else "不限"} / ${if (devUpLimit > 0) devUpLimit.toString() else "不限"} Mbps"
                            } else {
                                "不限速"
                            }

                            GroupedSurface {
                                SettingNavRow(
                                    title = "设备总带宽上限",
                                    valueText = hostTxt,
                                    subtitle = "限制该终端整体上下行最高速率",
                                    onClick = {
                                        hostDownDraft = devDownLimit.toString()
                                        hostUpDraft = devUpLimit.toString()
                                        page = "host_speed"
                                    }
                                )
                            }

                            GroupedSurface {
                                Text(
                                    text = "应用独立限速",
                                    color = p.sub,
                                    fontSize = 12.sp,
                                    fontWeight = FontWeight.Medium,
                                    modifier = Modifier.padding(start = 18.dp, end = 18.dp, top = 14.dp, bottom = 8.dp)
                                )
                                devAppLimits.forEach { al ->
                                    Divider(color = p.border, thickness = 0.8.dp)
                                    val tName = al.targetName.ifBlank { cleanCategoryDisplay(al.catId, "应用 #${al.appId}") }
                                    Row(
                                        modifier = Modifier.fillMaxWidth().padding(horizontal = 18.dp, vertical = 14.dp),
                                        verticalAlignment = Alignment.CenterVertically,
                                        horizontalArrangement = Arrangement.SpaceBetween
                                    ) {
                                        Column(verticalArrangement = Arrangement.spacedBy(3.dp)) {
                                            Text(tName, color = p.text, fontSize = 14.5.sp, fontWeight = FontWeight.Medium)
                                            Text(
                                                text = "下行 ${formatRateKbps(al.downKbps)} / 上行 ${formatRateKbps(al.upKbps)}",
                                                color = p.sub,
                                                fontSize = 12.sp
                                            )
                                        }
                                        TextButton(
                                            onClick = {
                                                scope.launch {
                                                    runCatching {
                                                        ZwrtApiClient.postParentalAppLimit(
                                                            vm.activeProfile,
                                                            JSONObject().apply {
                                                                put("action", "delete")
                                                                put("app_id", al.appId)
                                                                put("cat_id", al.catId)
                                                                put("mac", macUpper)
                                                            }
                                                        )
                                                        vm.refreshParentalNow()
                                                        vm.showToast("应用限速已移除")
                                                    }
                                                }
                                            }
                                        ) {
                                            Text("移除", color = p.err, fontSize = 13.sp, fontWeight = FontWeight.Medium)
                                        }
                                    }
                                }
                                Divider(color = p.border, thickness = 0.8.dp)
                                SettingNavRow(
                                    title = "新增应用限速",
                                    valueText = "",
                                    titleColor = p.brand,
                                    onClick = { openNewAppSpeed() }
                                )
                            }
                        }
                    }
                }
            }
        }
    }

    usageSheetTarget?.let { target ->
        AlertDialog(
            onDismissRequest = { usageSheetTarget = null },
            containerColor = p.card,
            title = {
                Column(verticalArrangement = Arrangement.spacedBy(4.dp)) {
                    Text(target.title, color = p.text, fontSize = 16.sp, fontWeight = FontWeight.SemiBold)
                    Text("今日已用 ${target.bytesText}", color = p.sub, fontSize = 12.5.sp)
                }
            },
            text = {
                Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
                    Surface(
                        shape = RoundedCornerShape(12.dp),
                        color = p.errBg,
                        modifier = Modifier
                            .fillMaxWidth()
                            .clip(RoundedCornerShape(12.dp))
                            .clickable { openNewRule(prefillAppId = target.appId, prefillCatId = target.catId) }
                    ) {
                        Text(
                            text = "添加访问限制",
                            color = p.err,
                            fontSize = 14.5.sp,
                            fontWeight = FontWeight.Medium,
                            textAlign = TextAlign.Center,
                            modifier = Modifier.fillMaxWidth().padding(vertical = 13.dp)
                        )
                    }
                    Surface(
                        shape = RoundedCornerShape(12.dp),
                        color = p.cardAlt,
                        modifier = Modifier
                            .fillMaxWidth()
                            .clip(RoundedCornerShape(12.dp))
                            .clickable { openNewAppSpeed(prefillAppId = target.appId, prefillCatId = target.catId) }
                    ) {
                        Text(
                            text = "设置应用独立限速",
                            color = p.brand,
                            fontSize = 14.5.sp,
                            fontWeight = FontWeight.Medium,
                            textAlign = TextAlign.Center,
                            modifier = Modifier.fillMaxWidth().padding(vertical = 13.dp)
                        )
                    }
                }
            },
            confirmButton = {
                TextButton(onClick = { usageSheetTarget = null }) {
                    Text("取消", color = p.sub)
                }
            }
        )
    }
}
