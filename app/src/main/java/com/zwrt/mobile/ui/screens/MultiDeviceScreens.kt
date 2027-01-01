package com.zwrt.mobile.ui.screens

import android.content.ClipData
import android.content.ClipboardManager
import android.content.Context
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
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.zwrt.mobile.model.ActiveChannel
import com.zwrt.mobile.model.AiAccessState
import com.zwrt.mobile.net.ZwrtApiClient
import com.zwrt.mobile.ui.SubRoute
import com.zwrt.mobile.ui.ZwrtViewModel
import com.zwrt.mobile.ui.theme.LocalZwrtPalette
import com.zwrt.mobile.ui.theme.SubPageTopBar
import com.zwrt.mobile.ui.theme.ZwrtCard
import com.zwrt.mobile.ui.theme.ZwrtSwitchRow
import com.zwrt.mobile.ui.theme.ZwrtTextField
import kotlinx.coroutines.launch
import java.util.Locale

private val CHINA_REGIONS: Map<String, Map<String, List<String>>> = linkedMapOf(
    "广东省" to linkedMapOf(
        "深圳市" to listOf("南山区", "福田区", "宝安区", "龙岗区", "龙华区", "罗湖区", "光明区", "坪山区", "盐田区"),
        "广州市" to listOf("天河区", "海珠区", "越秀区", "番禺区", "黄埔区", "白云区", "荔湾区", "南沙区", "花都区"),
        "佛山市" to listOf("顺德区", "南海区", "禅城区", "三水区", "高明区"),
        "东莞市" to listOf("南城街道", "松山湖", "东城街道", "长安镇", "虎门镇", "厚街镇", "塘厦镇"),
        "珠海市" to listOf("香洲区", "斗门区", "金湾区"),
        "中山市" to listOf("石岐街道", "东区街道", "火炬开发区", "小榄镇"),
        "惠州市" to listOf("惠城区", "惠阳区", "大亚湾", "仲恺高新区")
    ),
    "北京市" to linkedMapOf(
        "北京市" to listOf("海淀区", "朝阳区", "西城区", "东城区", "丰台区", "昌平区", "通州区", "大兴区", "顺义区")
    ),
    "上海市" to linkedMapOf(
        "上海市" to listOf("浦东新区", "徐汇区", "静安区", "闵行区", "长宁区", "杨浦区", "黄浦区", "虹口区", "松江区")
    ),
    "浙江省" to linkedMapOf(
        "杭州市" to listOf("西湖区", "滨江区", "余杭区", "拱墅区", "萧山区", "上城区", "钱塘区"),
        "宁波市" to listOf("鄞州区", "海曙区", "江北区", "镇海区", "北仑区"),
        "温州市" to listOf("鹿城区", "龙湾区", "瓯海区", "乐清市")
    ),
    "江苏省" to linkedMapOf(
        "南京市" to listOf("鼓楼区", "建邺区", "玄武区", "江宁区", "栖霞区", "浦口区"),
        "苏州市" to listOf("工业园区", "姑苏区", "高新区", "吴中区", "昆山市"),
        "无锡市" to listOf("梁溪区", "滨湖区", "新吴区", "锡山区")
    ),
    "四川省" to linkedMapOf(
        "成都市" to listOf("高新区", "锦江区", "武侯区", "成华区", "青羊区", "天府新区", "双流区")
    ),
    "湖北省" to linkedMapOf(
        "武汉市" to listOf("洪山区", "武昌区", "江汉区", "江岸区", "东湖高新区", "汉阳区")
    ),
    "福建省" to linkedMapOf(
        "福州市" to listOf("鼓楼区", "台江区", "仓山区", "晋安区", "闽侯县"),
        "厦门市" to listOf("思明区", "湖里区", "集美区", "海沧区")
    ),
    "重庆市" to linkedMapOf(
        "重庆市" to listOf("渝北区", "渝中区", "南岸区", "江北区", "九龙坡区", "沙坪坝区")
    ),
    "山东省" to linkedMapOf(
        "济南市" to listOf("历下区", "市中区", "历城区", "高新区"),
        "青岛市" to listOf("市南区", "市北区", "崂山区", "黄岛区")
    ),
    "陕西省" to linkedMapOf(
        "西安市" to listOf("雁塔区", "高新区", "碑林区", "未央区", "曲江新区")
    ),
    "湖南省" to linkedMapOf(
        "长沙市" to listOf("岳麓区", "芙蓉区", "天心区", "开福区", "雨花区")
    )
)

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun MultiDeviceHomeScreen(vm: ZwrtViewModel) {
    val p = LocalZwrtPalette.current
    var selectedPlace by remember { mutableStateOf("ALL") }
    var showPlaceSheet by remember { mutableStateOf(false) }

    val places = remember(vm.profiles) {
        vm.profiles.map { it.placeName.ifBlank { "我的家" } }.distinct()
    }
    val visibleProfiles = remember(vm.profiles, selectedPlace) {
        if (selectedPlace == "ALL" || selectedPlace !in places) {
            vm.profiles
        } else {
            vm.profiles.filter { it.placeName.ifBlank { "我的家" } == selectedPlace }
        }
    }

    val activeTitle = if (selectedPlace == "ALL" || selectedPlace !in places) "全部设备" else selectedPlace
    val activeSub = if (selectedPlace == "ALL" || selectedPlace !in places) {
        "${places.size} 处场所 · ${vm.profiles.size} 台设备"
    } else {
        visibleProfiles.firstNotNullOfOrNull { it.regionShort().takeIf { s -> s.isNotBlank() } }
            ?: "${visibleProfiles.size} 台已绑定设备"
    }

    Column(
        modifier = Modifier
            .fillMaxSize()
            .background(p.bg)
            .statusBarsPadding()
    ) {
        // Minimalist ZTE-SmartLife-Inspired Top Header (Zero AI Chat / Zero Floating Ball)
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .padding(horizontal = 20.dp, vertical = 14.dp),
            horizontalArrangement = Arrangement.SpaceBetween,
            verticalAlignment = Alignment.Top
        ) {
            Column(
                modifier = Modifier
                    .weight(1f)
                    .padding(end = 12.dp)
                    .clip(RoundedCornerShape(12.dp))
                    .clickable { showPlaceSheet = true }
            ) {
                Row(
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(4.dp)
                ) {
                    Text(
                        text = activeTitle,
                        color = p.text,
                        fontSize = 21.sp,
                        fontWeight = FontWeight.Bold,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis
                    )
                    Icon(
                        imageVector = Icons.Rounded.KeyboardArrowDown,
                        contentDescription = "切换场所",
                        tint = p.sub,
                        modifier = Modifier.size(20.dp)
                    )
                }
                Row(
                    modifier = Modifier.padding(top = 4.dp),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(4.dp)
                ) {
                    if (selectedPlace != "ALL") {
                        Icon(
                            imageVector = Icons.Rounded.LocationOn,
                            contentDescription = null,
                            tint = p.sub,
                            modifier = Modifier.size(13.dp)
                        )
                    }
                    Text(
                        text = activeSub,
                        color = p.sub,
                        fontSize = 12.sp,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis
                    )
                }
            }

            Row(
                horizontalArrangement = Arrangement.spacedBy(10.dp),
                verticalAlignment = Alignment.CenterVertically
            ) {
                if (vm.aiWindowConfig.showEntryButton) {
                    Surface(
                        shape = CircleShape,
                        color = p.card,
                        border = BorderStroke(1.dp, p.border),
                        modifier = Modifier
                            .size(36.dp)
                            .clip(CircleShape)
                            .clickable { vm.openSub(SubRoute.AiWindow) }
                    ) {
                        Box(contentAlignment = Alignment.Center) {
                            Icon(
                                imageVector = Icons.Rounded.AutoAwesome,
                                contentDescription = "AI 窗口",
                                tint = p.brand,
                                modifier = Modifier.size(17.dp)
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
                        .clickable { vm.toggleTheme() }
                ) {
                    Box(contentAlignment = Alignment.Center) {
                        Icon(
                            imageVector = if (vm.darkTheme) Icons.Rounded.LightMode else Icons.Rounded.DarkMode,
                            contentDescription = "主题",
                            tint = p.text,
                            modifier = Modifier.size(17.dp)
                        )
                    }
                }

                Surface(
                    shape = CircleShape,
                    color = p.card,
                    border = BorderStroke(1.dp, p.border),
                    modifier = Modifier
                        .size(36.dp)
                        .clip(CircleShape)
                        .clickable { vm.openSub(SubRoute.DevicePairing(editProfileId = null)) }
                ) {
                    Box(contentAlignment = Alignment.Center) {
                        Icon(
                            imageVector = Icons.Rounded.Add,
                            contentDescription = "添加设备",
                            tint = p.text,
                            modifier = Modifier.size(20.dp)
                        )
                    }
                }
            }
        }

        // Crisp Router Cards List
        Column(
            modifier = Modifier
                .fillMaxSize()
                .verticalScroll(rememberScrollState())
                .padding(horizontal = 16.dp, vertical = 4.dp),
            verticalArrangement = Arrangement.spacedBy(13.dp)
        ) {
            visibleProfiles.forEach { prof ->
                val isCurrent = prof.id == vm.activeProfile.id
                val ov = if (isCurrent) vm.overview else vm.store.getCachedOverview(prof.id)
                val isOnline = if (isCurrent) vm.activeChannel != ActiveChannel.OFFLINE else false
                val isLan = isCurrent && vm.activeChannel == ActiveChannel.LAN
                val hasToken = prof.token.isNotBlank()

                val badgeLabel = when {
                    isCurrent && vm.activeChannel == ActiveChannel.LAN -> "局域网在线"
                    isCurrent && vm.activeChannel != ActiveChannel.OFFLINE -> "远程在线"
                    isCurrent && vm.isReconnecting -> "正在重连"
                    !hasToken -> "待认证"
                    prof.ztEnabled -> "远程就绪"
                    else -> "待连接"
                }
                val badgeFg = when {
                    isLan -> p.ok
                    isOnline -> p.brand
                    isCurrent && vm.isReconnecting -> p.warn
                    prof.ztEnabled && hasToken -> p.brand
                    else -> p.sub
                }
                val badgeBg = when {
                    isLan -> p.okBg
                    isOnline -> p.cardAlt
                    isCurrent && vm.isReconnecting -> p.warnBg
                    prof.ztEnabled && hasToken -> p.cardAlt
                    else -> p.mutedBg
                }

                val regionText = prof.regionShort().ifBlank { "未标注地区地址" }
                val modelText = ov?.model?.ifBlank { "" } ?: ""
                val displaySubModel = modelText.ifBlank {
                    if (prof.ztEnabled && prof.ztRouterIp.isNotBlank()) "ZeroTier · ${prof.ztRouterIp}"
                    else prof.lanUrl.removePrefix("http://").removePrefix("https://").substringBefore(":")
                }

                Surface(
                    shape = RoundedCornerShape(20.dp),
                    color = p.card,
                    border = BorderStroke(1.dp, if (isCurrent && isOnline) p.brand else p.border),
                    modifier = Modifier
                        .fillMaxWidth()
                        .clip(RoundedCornerShape(20.dp))
                        .clickable { vm.switchProfile(prof) }
                ) {
                    Column(
                        modifier = Modifier.padding(16.dp),
                        verticalArrangement = Arrangement.spacedBy(11.dp)
                    ) {
                        Row(
                            modifier = Modifier.fillMaxWidth(),
                            horizontalArrangement = Arrangement.SpaceBetween,
                            verticalAlignment = Alignment.CenterVertically
                        ) {
                            Row(
                                modifier = Modifier.weight(1f).padding(end = 8.dp),
                                verticalAlignment = Alignment.CenterVertically,
                                horizontalArrangement = Arrangement.spacedBy(12.dp)
                            ) {
                                Box(
                                    modifier = Modifier
                                        .size(40.dp)
                                        .clip(RoundedCornerShape(14.dp))
                                        .background(if (isOnline || hasToken) p.cardAlt else p.mutedBg),
                                    contentAlignment = Alignment.Center
                                ) {
                                    Icon(
                                        imageVector = Icons.Rounded.Router,
                                        contentDescription = null,
                                        tint = if (isOnline || hasToken) p.brand else p.sub,
                                        modifier = Modifier.size(21.dp)
                                    )
                                }
                                Column(modifier = Modifier.weight(1f)) {
                                    Text(
                                        text = prof.title.ifBlank { "ZWRT 路由器" },
                                        color = p.text,
                                        fontSize = 15.5.sp,
                                        fontWeight = FontWeight.SemiBold,
                                        maxLines = 1,
                                        overflow = TextOverflow.Ellipsis
                                    )
                                    Text(
                                        text = displaySubModel,
                                        color = p.sub,
                                        fontSize = 11.5.sp,
                                        fontFamily = FontFamily.Monospace,
                                        maxLines = 1,
                                        overflow = TextOverflow.Ellipsis,
                                        modifier = Modifier.padding(top = 1.dp)
                                    )
                                }
                            }

                            Row(
                                verticalAlignment = Alignment.CenterVertically,
                                horizontalArrangement = Arrangement.spacedBy(4.dp)
                            ) {
                                Surface(
                                    shape = RoundedCornerShape(999.dp),
                                    color = badgeBg
                                ) {
                                    Row(
                                        modifier = Modifier.padding(horizontal = 9.dp, vertical = 4.dp),
                                        verticalAlignment = Alignment.CenterVertically,
                                        horizontalArrangement = Arrangement.spacedBy(5.dp)
                                    ) {
                                        Box(
                                            modifier = Modifier
                                                .size(6.dp)
                                                .clip(CircleShape)
                                                .background(badgeFg)
                                        )
                                        Text(
                                            text = badgeLabel,
                                            color = badgeFg,
                                            fontSize = 11.sp,
                                            fontWeight = FontWeight.Medium
                                        )
                                    }
                                }

                                Box(
                                    modifier = Modifier
                                        .size(30.dp)
                                        .clip(CircleShape)
                                        .clickable { vm.openSub(SubRoute.DeviceLocationEdit(prof.id)) },
                                    contentAlignment = Alignment.Center
                                ) {
                                    Icon(
                                        imageVector = Icons.Rounded.MoreHoriz,
                                        contentDescription = "编辑设备信息",
                                        tint = p.sub,
                                        modifier = Modifier.size(18.dp)
                                    )
                                }
                            }
                        }

                        Row(
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.spacedBy(5.dp)
                        ) {
                            Icon(
                                imageVector = Icons.Rounded.LocationOn,
                                contentDescription = null,
                                tint = p.sub,
                                modifier = Modifier.size(14.dp)
                            )
                            Text(
                                text = regionText,
                                color = p.sub,
                                fontSize = 12.5.sp,
                                maxLines = 1,
                                overflow = TextOverflow.Ellipsis
                            )
                        }

                        HorizontalDivider(color = p.border, thickness = 0.8.dp)

                        if (ov != null && (isOnline || ov.onlineClients > 0 || ov.uptimeText.isNotBlank())) {
                            Row(
                                modifier = Modifier.fillMaxWidth(),
                                horizontalArrangement = Arrangement.SpaceBetween
                            ) {
                                Column(modifier = Modifier.weight(1f)) {
                                    Text("下行速率", color = p.sub, fontSize = 11.sp)
                                    Text(
                                        text = String.format(Locale.US, "%.1f Mbps", ov.rxMbps),
                                        color = p.text,
                                        fontSize = 13.5.sp,
                                        fontWeight = FontWeight.SemiBold,
                                        fontFamily = FontFamily.Monospace,
                                        modifier = Modifier.padding(top = 2.dp)
                                    )
                                }
                                Column(modifier = Modifier.weight(1f)) {
                                    Text("上行速率", color = p.sub, fontSize = 11.sp)
                                    Text(
                                        text = String.format(Locale.US, "%.1f Mbps", ov.txMbps),
                                        color = p.text,
                                        fontSize = 13.5.sp,
                                        fontWeight = FontWeight.SemiBold,
                                        fontFamily = FontFamily.Monospace,
                                        modifier = Modifier.padding(top = 2.dp)
                                    )
                                }
                                Column(
                                    modifier = Modifier.weight(1f),
                                    horizontalAlignment = Alignment.End
                                ) {
                                    Text("在线终端", color = p.sub, fontSize = 11.sp)
                                    val meshSuffix = if (ov.meshEnabled && ov.meshNodeCount > 0) " · Mesh ${ov.meshNodeCount + 1}" else ""
                                    Text(
                                        text = "${ov.onlineClients} 台$meshSuffix",
                                        color = p.text,
                                        fontSize = 13.5.sp,
                                        fontWeight = FontWeight.SemiBold,
                                        maxLines = 1,
                                        modifier = Modifier.padding(top = 2.dp)
                                    )
                                }
                            }
                        } else {
                            Row(
                                modifier = Modifier.fillMaxWidth(),
                                horizontalArrangement = Arrangement.SpaceBetween,
                                verticalAlignment = Alignment.CenterVertically
                            ) {
                                Text(
                                    text = if (hasToken) "点击连接并进入网关控制页" else "点击完成身份认证绑定",
                                    color = p.sub,
                                    fontSize = 12.sp
                                )
                                Icon(
                                    imageVector = Icons.Rounded.ChevronRight,
                                    contentDescription = null,
                                    tint = p.sub,
                                    modifier = Modifier.size(16.dp)
                                )
                            }
                        }
                    }
                }
            }

            Spacer(modifier = Modifier.height(20.dp))
        }
    }

    if (showPlaceSheet) {
        ModalBottomSheet(
            onDismissRequest = { showPlaceSheet = false },
            containerColor = p.card
        ) {
            Column(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(horizontal = 20.dp, vertical = 8.dp),
                verticalArrangement = Arrangement.spacedBy(10.dp)
            ) {
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.SpaceBetween,
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    Text("切换场所", color = p.text, fontSize = 16.sp, fontWeight = FontWeight.Bold)
                    TextButton(onClick = {
                        showPlaceSheet = false
                        vm.openSub(SubRoute.RouterManager)
                    }) {
                        Text("连接通道详情", color = p.brand, fontSize = 13.sp)
                    }
                }

                Surface(
                    shape = RoundedCornerShape(16.dp),
                    color = p.bg,
                    border = BorderStroke(1.dp, p.border),
                    modifier = Modifier.fillMaxWidth()
                ) {
                    Column {
                        Row(
                            modifier = Modifier
                                .fillMaxWidth()
                                .clickable {
                                    selectedPlace = "ALL"
                                    showPlaceSheet = false
                                }
                                .padding(horizontal = 16.dp, vertical = 14.dp),
                            horizontalArrangement = Arrangement.SpaceBetween,
                            verticalAlignment = Alignment.CenterVertically
                        ) {
                            Column {
                                Text(
                                    text = "全部设备",
                                    color = if (selectedPlace == "ALL") p.brand else p.text,
                                    fontSize = 14.5.sp,
                                    fontWeight = FontWeight.SemiBold
                                )
                                Text("汇总展示所有地区已绑定的网关", color = p.sub, fontSize = 12.sp)
                            }
                            Text("${vm.profiles.size} 台", color = p.sub, fontSize = 12.5.sp)
                        }

                        places.forEach { pl ->
                            HorizontalDivider(color = p.border, thickness = 0.8.dp)
                            val groupList = vm.profiles.filter { it.placeName.ifBlank { "我的家" } == pl }
                            val firstAddr = groupList.firstNotNullOfOrNull { it.regionShort().takeIf { s -> s.isNotBlank() } }
                            Row(
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .clickable {
                                        selectedPlace = pl
                                        showPlaceSheet = false
                                    }
                                    .padding(horizontal = 16.dp, vertical = 14.dp),
                                horizontalArrangement = Arrangement.SpaceBetween,
                                verticalAlignment = Alignment.CenterVertically
                            ) {
                                Column(modifier = Modifier.weight(1f).padding(end = 8.dp)) {
                                    Text(
                                        text = pl,
                                        color = if (selectedPlace == pl) p.brand else p.text,
                                        fontSize = 14.5.sp,
                                        fontWeight = FontWeight.SemiBold
                                    )
                                    if (!firstAddr.isNullOrBlank()) {
                                        Text(
                                            text = firstAddr,
                                            color = p.sub,
                                            fontSize = 12.sp,
                                            maxLines = 1,
                                            overflow = TextOverflow.Ellipsis
                                        )
                                    }
                                }
                                Text("${groupList.size} 台", color = p.sub, fontSize = 12.5.sp)
                            }
                        }
                    }
                }
                Spacer(modifier = Modifier.height(22.dp))
            }
        }
    }
}

@Composable
fun DeviceLocationEditSubScreen(vm: ZwrtViewModel, profileId: String) {
    val p = LocalZwrtPalette.current
    val prof = vm.profiles.firstOrNull { it.id == profileId } ?: vm.activeProfile

    var title by remember(prof.id) { mutableStateOf(prof.title) }
    var placeName by remember(prof.id) { mutableStateOf(prof.placeName.ifBlank { "我的家" }) }
    var province by remember(prof.id) { mutableStateOf(prof.province) }
    var city by remember(prof.id) { mutableStateOf(prof.city) }
    var district by remember(prof.id) { mutableStateOf(prof.district) }
    var addressDetail by remember(prof.id) { mutableStateOf(prof.addressDetail) }

    var pickingRegion by remember { mutableStateOf(false) }
    var regionStep by remember { mutableStateOf(0) }
    var confirmDelete by remember { mutableStateOf(false) }

    if (pickingRegion) {
        val provList = CHINA_REGIONS.keys.toList()
        val activeProv = province.ifBlank { provList.first() }
        val cityMap = CHINA_REGIONS[activeProv] ?: emptyMap()
        val cityList = cityMap.keys.toList()
        val activeCity = city.takeIf { it in cityList } ?: cityList.firstOrNull().orEmpty()
        val distList = cityMap[activeCity] ?: emptyList()

        val items = when (regionStep) {
            0 -> provList
            1 -> cityList
            else -> distList
        }

        Column(modifier = Modifier.fillMaxSize().background(p.bg)) {
            SubPageTopBar(
                title = "选择所在地区",
                onBack = { pickingRegion = false }
            )

            Column(
                modifier = Modifier
                    .fillMaxSize()
                    .verticalScroll(rememberScrollState())
                    .padding(horizontal = 16.dp, vertical = 14.dp),
                verticalArrangement = Arrangement.spacedBy(12.dp)
            ) {
                Surface(
                    shape = RoundedCornerShape(14.dp),
                    color = p.mutedBg,
                    modifier = Modifier.fillMaxWidth()
                ) {
                    Row(
                        modifier = Modifier.padding(4.dp),
                        horizontalArrangement = Arrangement.spacedBy(4.dp)
                    ) {
                        val tabs = listOf(
                            province.ifBlank { "省份" },
                            city.ifBlank { "城市" },
                            district.ifBlank { "区县" }
                        )
                        tabs.forEachIndexed { idx, lbl ->
                            val sel = regionStep == idx
                            Surface(
                                shape = RoundedCornerShape(10.dp),
                                color = if (sel) p.card else Color.Transparent,
                                modifier = Modifier
                                    .weight(1f)
                                    .clip(RoundedCornerShape(10.dp))
                                    .clickable { regionStep = idx }
                            ) {
                                Text(
                                    text = lbl,
                                    color = if (sel) p.brand else p.sub,
                                    fontSize = 13.sp,
                                    fontWeight = if (sel) FontWeight.SemiBold else FontWeight.Normal,
                                    maxLines = 1,
                                    overflow = TextOverflow.Ellipsis,
                                    modifier = Modifier.padding(vertical = 8.dp, horizontal = 6.dp)
                                )
                            }
                        }
                    }
                }

                Surface(
                    shape = RoundedCornerShape(18.dp),
                    color = p.card,
                    border = BorderStroke(1.dp, p.border),
                    modifier = Modifier.fillMaxWidth()
                ) {
                    Column {
                        items.forEachIndexed { idx, item ->
                            if (idx > 0) HorizontalDivider(color = p.border, thickness = 0.8.dp)
                            val selected = when (regionStep) {
                                0 -> item == province
                                1 -> item == city
                                else -> item == district
                            }
                            Row(
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .clickable {
                                        when (regionStep) {
                                            0 -> {
                                                province = item
                                                val firstC = CHINA_REGIONS[item]?.keys?.firstOrNull().orEmpty()
                                                city = firstC
                                                district = CHINA_REGIONS[item]?.get(firstC)?.firstOrNull().orEmpty()
                                                regionStep = 1
                                            }
                                            1 -> {
                                                city = item
                                                district = CHINA_REGIONS[province]?.get(item)?.firstOrNull().orEmpty()
                                                regionStep = 2
                                            }
                                            else -> {
                                                district = item
                                                pickingRegion = false
                                            }
                                        }
                                    }
                                    .padding(horizontal = 18.dp, vertical = 14.dp),
                                horizontalArrangement = Arrangement.SpaceBetween,
                                verticalAlignment = Alignment.CenterVertically
                            ) {
                                Text(
                                    text = item,
                                    color = if (selected) p.brand else p.text,
                                    fontSize = 14.5.sp,
                                    fontWeight = if (selected) FontWeight.SemiBold else FontWeight.Normal
                                )
                                if (selected) {
                                    Icon(
                                        imageVector = Icons.Rounded.Check,
                                        contentDescription = null,
                                        tint = p.brand,
                                        modifier = Modifier.size(18.dp)
                                    )
                                }
                            }
                        }
                    }
                }
            }
        }
        return
    }

    Column(modifier = Modifier.fillMaxSize().background(p.bg)) {
        SubPageTopBar(
            title = "设备信息",
            onBack = { vm.closeSub() },
            saveText = "保存",
            onSave = {
                vm.updateRouterLocation(
                    profileId = prof.id,
                    title = title,
                    placeName = placeName,
                    province = province,
                    city = city,
                    district = district,
                    addressDetail = addressDetail
                )
                vm.showToast("设备信息及地区地址已保存")
                vm.closeSub()
            }
        )

        Column(
            modifier = Modifier
                .fillMaxSize()
                .verticalScroll(rememberScrollState())
                .padding(horizontal = 16.dp, vertical = 14.dp),
            verticalArrangement = Arrangement.spacedBy(14.dp)
        ) {
            ZwrtCard {
                ZwrtTextField(
                    label = "设备名称",
                    value = title,
                    onValueChange = { title = it },
                    placeholder = "例如：主卧主路由"
                )
                ZwrtTextField(
                    label = "所属场所",
                    value = placeName,
                    onValueChange = { placeName = it },
                    placeholder = "例如：我的家 / 父母家 / 工作室"
                )
                Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    listOf("我的家", "父母家", "工作室").forEach { preset ->
                        val active = placeName == preset
                        Surface(
                            shape = RoundedCornerShape(999.dp),
                            color = if (active) p.cardAlt else p.mutedBg,
                            border = BorderStroke(1.dp, if (active) p.brand else p.border),
                            modifier = Modifier
                                .clip(RoundedCornerShape(999.dp))
                                .clickable { placeName = preset }
                        ) {
                            Text(
                                text = preset,
                                color = if (active) p.brand else p.sub,
                                fontSize = 12.sp,
                                modifier = Modifier.padding(horizontal = 12.dp, vertical = 6.dp)
                            )
                        }
                    }
                }
            }

            Text("地区地址标注", color = p.sub, fontSize = 12.sp, modifier = Modifier.padding(start = 4.dp))
            ZwrtCard {
                val regionLabel = if (province.isBlank() && city.isBlank() && district.isBlank()) {
                    "点击选择省市区"
                } else {
                    if (province == city) "$city $district" else "$province $city $district"
                }
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .clip(RoundedCornerShape(10.dp))
                        .clickable {
                            regionStep = 0
                            pickingRegion = true
                        }
                        .padding(vertical = 4.dp),
                    horizontalArrangement = Arrangement.SpaceBetween,
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    Text("所在地区", color = p.text, fontSize = 14.5.sp, fontWeight = FontWeight.Medium)
                    Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(4.dp)) {
                        Text(regionLabel, color = p.sub, fontSize = 13.5.sp)
                        Icon(Icons.Rounded.ChevronRight, contentDescription = null, tint = p.sub, modifier = Modifier.size(18.dp))
                    }
                }
                HorizontalDivider(color = p.border, thickness = 0.8.dp)
                ZwrtTextField(
                    label = "详细地址备注（选填）",
                    value = addressDetail,
                    onValueChange = { addressDetail = it },
                    placeholder = "例如：科技园南区 2 栋弱电箱"
                )
            }

            Text("连接通道参数", color = p.sub, fontSize = 12.sp, modifier = Modifier.padding(start = 4.dp))
            ZwrtCard {
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .clip(RoundedCornerShape(10.dp))
                        .clickable { vm.openSub(SubRoute.DevicePairing(editProfileId = prof.id)) }
                        .padding(vertical = 4.dp),
                    horizontalArrangement = Arrangement.SpaceBetween,
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    Column {
                        Text("修改连接参数", color = p.text, fontSize = 14.5.sp, fontWeight = FontWeight.Medium)
                        Text(
                            text = if (prof.ztEnabled) "局域网 + 内置 ZeroTier (${prof.ztRouterIp})" else prof.lanUrl,
                            color = p.sub,
                            fontSize = 12.sp,
                            fontFamily = FontFamily.Monospace
                        )
                    }
                    Icon(Icons.Rounded.ChevronRight, contentDescription = null, tint = p.sub, modifier = Modifier.size(18.dp))
                }
            }

            if (vm.profiles.size > 1) {
                Surface(
                    shape = RoundedCornerShape(16.dp),
                    color = p.card,
                    border = BorderStroke(1.dp, p.border),
                    modifier = Modifier
                        .fillMaxWidth()
                        .clip(RoundedCornerShape(16.dp))
                        .clickable { confirmDelete = true }
                ) {
                    Box(
                        modifier = Modifier.fillMaxWidth().padding(vertical = 14.dp),
                        contentAlignment = Alignment.Center
                    ) {
                        Text("移除该设备", color = p.err, fontSize = 14.5.sp, fontWeight = FontWeight.Medium)
                    }
                }
            }
        }
    }

    if (confirmDelete) {
        AlertDialog(
            onDismissRequest = { confirmDelete = false },
            title = { Text("确认移除设备？", fontSize = 16.sp, fontWeight = FontWeight.Bold) },
            text = { Text("将从本机移除「${prof.title}」的绑定记录，不会影响路由器本身运行。", fontSize = 13.sp) },
            confirmButton = {
                Button(
                    colors = ButtonDefaults.buttonColors(containerColor = p.err),
                    onClick = {
                        confirmDelete = false
                        vm.deleteRouterProfile(prof.id)
                        vm.closeSub()
                    }
                ) { Text("确认移除", color = Color.White) }
            },
            dismissButton = {
                TextButton(onClick = { confirmDelete = false }) { Text("取消") }
            }
        )
    }
}

@Composable
fun AiAccessPortSubScreen(vm: ZwrtViewModel) {
    val p = LocalZwrtPalette.current
    val ctx = LocalContext.current
    val scope = rememberCoroutineScope()

    var state by remember { mutableStateOf(AiAccessState()) }
    var loading by remember { mutableStateOf(true) }
    var saving by remember { mutableStateOf(false) }
    var showToken by remember { mutableStateOf(false) }
    var pickingScope by remember { mutableStateOf(false) }

    fun copyText(label: String, value: String) {
        if (value.isBlank()) return
        val cm = ctx.getSystemService(Context.CLIPBOARD_SERVICE) as? ClipboardManager
        cm?.setPrimaryClip(ClipData.newPlainText(label, value))
        vm.showToast("已复制$label")
    }

    fun updateRemote(enabled: Boolean, sc: String, regenerate: Boolean = false, okMsg: String) {
        if (saving) return
        saving = true
        scope.launch {
            runCatching {
                ZwrtApiClient.saveAiAccess(vm.activeProfile, enabled, sc, regenerate)
            }.onSuccess { next ->
                state = next
                vm.showToast(okMsg)
            }.onFailure { err ->
                vm.showToast("操作失败: ${err.message}")
            }
            saving = false
        }
    }

    LaunchedEffect(vm.activeProfile.id) {
        loading = true
        runCatching { ZwrtApiClient.fetchAiAccess(vm.activeProfile) }
            .onSuccess { state = it }
            .onFailure { vm.showToast("读取 AI 访问口失败: ${it.message}") }
        loading = false
    }

    if (pickingScope) {
        val options = listOf(
            Triple(
                "readonly",
                "仅只读诊断（推荐）",
                "允许 AI 读取速率、光衰、终端流量及运行健康体检，拒绝所有写请求（ERR_READONLY_TOKEN）"
            ),
            Triple(
                "ops",
                "受控运维",
                "额外允许终端限速、应用管控、流控及访客热点；ZeroTier 通道仍硬拦截改网段/主无线/防火墙/重启"
            )
        )
        Column(modifier = Modifier.fillMaxSize().background(p.bg)) {
            SubPageTopBar(
                title = "令牌权限范围",
                onBack = { pickingScope = false }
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
                        options.forEachIndexed { idx, (key, titleTxt, descTxt) ->
                            if (idx > 0) HorizontalDivider(color = p.border, thickness = 0.8.dp)
                            val active = state.scope == key
                            Row(
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .clickable {
                                        pickingScope = false
                                        updateRemote(state.enabled, key, false, "令牌权限已切换为$titleTxt")
                                    }
                                    .padding(horizontal = 18.dp, vertical = 15.dp),
                                horizontalArrangement = Arrangement.SpaceBetween,
                                verticalAlignment = Alignment.Top
                            ) {
                                Column(
                                    modifier = Modifier.weight(1f).padding(end = 10.dp),
                                    verticalArrangement = Arrangement.spacedBy(4.dp)
                                ) {
                                    Text(
                                        text = titleTxt,
                                        color = if (active) p.brand else p.text,
                                        fontSize = 14.5.sp,
                                        fontWeight = FontWeight.SemiBold
                                    )
                                    Text(
                                        text = descTxt,
                                        color = p.sub,
                                        fontSize = 12.sp,
                                        lineHeight = 17.sp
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

    Column(modifier = Modifier.fillMaxSize().background(p.bg)) {
        SubPageTopBar(
            title = "AI 访问口",
            onBack = { vm.closeSub() }
        )

        Column(
            modifier = Modifier
                .fillMaxSize()
                .verticalScroll(rememberScrollState())
                .padding(horizontal = 16.dp, vertical = 14.dp),
            verticalArrangement = Arrangement.spacedBy(14.dp)
        ) {
            Surface(
                shape = RoundedCornerShape(16.dp),
                color = p.card,
                border = BorderStroke(1.dp, p.border),
                modifier = Modifier
                    .fillMaxWidth()
                    .clip(RoundedCornerShape(16.dp))
                    .clickable { vm.openSub(SubRoute.AiWindowSettings) }
            ) {
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(horizontal = 16.dp, vertical = 14.dp),
                    horizontalArrangement = Arrangement.SpaceBetween,
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    Column(modifier = Modifier.weight(1f)) {
                        Text("应用内 AI 窗口设置", color = p.text, fontSize = 14.sp, fontWeight = FontWeight.SemiBold)
                        Text("配置模型服务商、API Key 及顶栏入口按钮", color = p.sub, fontSize = 12.sp)
                    }
                    Icon(Icons.Rounded.ChevronRight, contentDescription = null, tint = p.sub, modifier = Modifier.size(18.dp))
                }
            }

            if (loading) {
                ZwrtCard {
                    Text("正在读取网关 AI 访问口配置...", color = p.sub, fontSize = 13.sp)
                }
            } else {
                ZwrtCard {
                    ZwrtSwitchRow(
                        title = "允许 AI 令牌访问",
                        subtitle = "直接复用网关 /v1/* REST 接口，不额外占用常驻内存",
                        checked = state.enabled,
                        onCheckedChange = { wantOn ->
                            updateRemote(
                                enabled = wantOn,
                                sc = state.scope,
                                regenerate = wantOn && state.token.isBlank(),
                                okMsg = if (wantOn) "AI 访问口已启用" else "AI 访问口已关闭"
                            )
                        }
                    )
                    HorizontalDivider(color = p.border, thickness = 0.8.dp)
                    Row(
                        modifier = Modifier
                            .fillMaxWidth()
                            .clip(RoundedCornerShape(10.dp))
                            .clickable { pickingScope = true }
                            .padding(vertical = 4.dp),
                        horizontalArrangement = Arrangement.SpaceBetween,
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        Text("令牌权限范围", color = p.text, fontSize = 14.5.sp, fontWeight = FontWeight.Medium)
                        Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(4.dp)) {
                            Text(
                                text = if (state.scope == "ops") "受控运维" else "仅只读诊断",
                                color = p.sub,
                                fontSize = 13.5.sp
                            )
                            Icon(Icons.Rounded.ChevronRight, contentDescription = null, tint = p.sub, modifier = Modifier.size(18.dp))
                        }
                    }
                }

                if (state.enabled && state.token.isNotBlank()) {
                    Text("接入凭据", color = p.sub, fontSize = 12.sp, modifier = Modifier.padding(start = 4.dp))
                    ZwrtCard {
                        Row(
                            modifier = Modifier.fillMaxWidth(),
                            horizontalArrangement = Arrangement.SpaceBetween,
                            verticalAlignment = Alignment.CenterVertically
                        ) {
                            Column(modifier = Modifier.weight(1f).padding(end = 8.dp)) {
                                Text("专用访问令牌", color = p.sub, fontSize = 12.sp)
                                Text(
                                    text = if (showToken) state.token else "${state.token.take(12)}••••••••${state.token.takeLast(4)}",
                                    color = p.text,
                                    fontSize = 13.sp,
                                    fontFamily = FontFamily.Monospace,
                                    fontWeight = FontWeight.SemiBold,
                                    modifier = Modifier.padding(top = 2.dp)
                                )
                            }
                            Row(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                                TextButton(onClick = { showToken = !showToken }) {
                                    Text(if (showToken) "隐藏" else "显示", fontSize = 12.sp)
                                }
                                TextButton(onClick = { copyText("访问令牌", state.token) }) {
                                    Text("复制", fontSize = 12.sp, fontWeight = FontWeight.SemiBold)
                                }
                            }
                        }

                        HorizontalDivider(color = p.border, thickness = 0.8.dp)

                        val lanUrl = state.lanUrl.ifBlank { vm.activeProfile.lanUrl }
                        Row(
                            modifier = Modifier.fillMaxWidth(),
                            horizontalArrangement = Arrangement.SpaceBetween,
                            verticalAlignment = Alignment.CenterVertically
                        ) {
                            Column(modifier = Modifier.weight(1f)) {
                                Text("局域网接口地址", color = p.sub, fontSize = 12.sp)
                                Text(lanUrl, color = p.text, fontSize = 13.sp, fontFamily = FontFamily.Monospace)
                            }
                            TextButton(onClick = { copyText("局域网地址", lanUrl) }) {
                                Text("复制", fontSize = 12.sp)
                            }
                        }

                        if (state.ztUrl.isNotBlank()) {
                            HorizontalDivider(color = p.border, thickness = 0.8.dp)
                            Row(
                                modifier = Modifier.fillMaxWidth(),
                                horizontalArrangement = Arrangement.SpaceBetween,
                                verticalAlignment = Alignment.CenterVertically
                            ) {
                                Column(modifier = Modifier.weight(1f)) {
                                    Text("ZeroTier 异地接口地址", color = p.sub, fontSize = 12.sp)
                                    Text(state.ztUrl, color = p.text, fontSize = 13.sp, fontFamily = FontFamily.Monospace)
                                }
                                TextButton(onClick = { copyText("ZeroTier 地址", state.ztUrl) }) {
                                    Text("复制", fontSize = 12.sp)
                                }
                            }
                        }

                        HorizontalDivider(color = p.border, thickness = 0.8.dp)

                        Row(
                            modifier = Modifier.fillMaxWidth(),
                            horizontalArrangement = Arrangement.spacedBy(10.dp)
                        ) {
                            OutlinedButton(
                                enabled = !saving,
                                onClick = { updateRemote(true, state.scope, true, "访问令牌已重新签发") },
                                modifier = Modifier.weight(1f),
                                shape = RoundedCornerShape(12.dp)
                            ) {
                                Text("重置令牌", fontSize = 13.sp)
                            }
                            Button(
                                onClick = {
                                    val cmd = "curl -s -H \"Authorization: Bearer ${state.token}\" \"$lanUrl/v1/overview\""
                                    copyText("探测命令", cmd)
                                },
                                modifier = Modifier.weight(1.3f),
                                shape = RoundedCornerShape(12.dp),
                                colors = ButtonDefaults.buttonColors(containerColor = p.brand)
                            ) {
                                Text("复制 curl 探测命令", color = Color.White, fontSize = 13.sp)
                            }
                        }
                    }
                }

                Text("通道隔离机制", color = p.sub, fontSize = 12.sp, modifier = Modifier.padding(start = 4.dp))
                ZwrtCard {
                    Column(verticalArrangement = Arrangement.spacedBy(4.dp)) {
                        Text("局域网直连（br-lan ARP 二层核验）", color = p.text, fontSize = 13.5.sp, fontWeight = FontWeight.SemiBold)
                        Text(
                            text = "按令牌权限放行只读诊断及受控变更；WAN 拨号凭据、光纤 LOID、管理密码及 AI 令牌管理接口永久物理封禁（ERR_AI_HARD_FORBIDDEN）。",
                            color = p.sub,
                            fontSize = 12.sp,
                            lineHeight = 17.sp
                        )
                    }
                    HorizontalDivider(color = p.border, thickness = 0.8.dp)
                    Column(verticalArrangement = Arrangement.spacedBy(4.dp)) {
                        Text("ZeroTier 异地通道（防失联硬拦截）", color = p.warn, fontSize = 13.5.sp, fontWeight = FontWeight.SemiBold)
                        Text(
                            text = "服务端硬拦截修改局域网网段、主无线配置、防火墙、Mesh 拓扑及重启网关（ERR_ZT_CHANNEL_FORBIDDEN），并锁定本机防自锁及 10 Mbps 流控保底。",
                            color = p.sub,
                            fontSize = 12.sp,
                            lineHeight = 17.sp
                        )
                    }
                }
            }
        }
    }
}
