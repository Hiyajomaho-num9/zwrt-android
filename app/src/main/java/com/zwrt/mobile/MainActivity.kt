package com.zwrt.mobile

import android.Manifest
import android.os.Build
import android.os.Bundle
import android.widget.Toast
import androidx.activity.ComponentActivity
import androidx.activity.compose.BackHandler
import androidx.activity.compose.setContent
import androidx.activity.result.contract.ActivityResultContracts
import androidx.activity.viewModels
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
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.zwrt.mobile.model.ActiveChannel
import com.zwrt.mobile.model.HealthCheckResult
import com.zwrt.mobile.net.ZwrtApiClient
import com.zwrt.mobile.ui.PrimaryTab
import com.zwrt.mobile.ui.SubRoute
import com.zwrt.mobile.ui.ZwrtViewModel
import com.zwrt.mobile.ui.screens.*
import com.zwrt.mobile.ui.theme.*
import kotlinx.coroutines.launch
import java.util.UUID

class MainActivity : ComponentActivity() {
    private val vm: ZwrtViewModel by viewModels()

    private val notifPermLauncher = registerForActivityResult(
        ActivityResultContracts.RequestPermission()
    ) { }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
            notifPermLauncher.launch(Manifest.permission.POST_NOTIFICATIONS)
        }
        if (intent?.getStringExtra("open_tab") == "devices") {
            vm.selectTab(PrimaryTab.DEVICES)
        }

        setContent {
            ZwrtTheme(darkTheme = vm.darkTheme) {
                ZwrtAppRoot(vm)
            }
        }
    }
}

@Composable
fun ZwrtAppRoot(vm: ZwrtViewModel) {
    val p = LocalZwrtPalette.current
    val ctx = androidx.compose.ui.platform.LocalContext.current

    // Toast listener
    LaunchedEffect(vm.toastMessage) {
        vm.toastMessage?.let {
            Toast.makeText(ctx, it, Toast.LENGTH_SHORT).show()
            vm.toastMessage = null
        }
    }

    val activity = ctx as? ComponentActivity
    var lastExitBackMs by remember { mutableStateOf(0L) }

    // Standardized global back navigation:
    // 1. Inside any sub-page (paired or stacked) -> pop one level from subBackStack
    // 2. On DEVICES / NETWORK / TOOLBOX root tab -> return to HOME tab
    // 3. On HOME tab (or unpaired initial pairing) -> double-press within 2s to exit
    BackHandler(enabled = true) {
        when {
            vm.subRoute == SubRoute.MultiDeviceHome -> {
                val now = android.os.SystemClock.elapsedRealtime()
                if (now - lastExitBackMs <= 2000L) {
                    activity?.finish()
                } else {
                    lastExitBackMs = now
                    Toast.makeText(ctx, "再按一次退出程序", Toast.LENGTH_SHORT).show()
                }
            }
            vm.subRoute != SubRoute.None && (vm.activeProfile.token.isNotBlank() || vm.hasSubBackStack()) -> {
                vm.closeSub()
            }
            vm.subRoute == SubRoute.None && vm.currentTab != PrimaryTab.HOME -> {
                lastExitBackMs = 0L
                vm.selectTab(PrimaryTab.HOME)
            }
            vm.subRoute == SubRoute.None && vm.currentTab == PrimaryTab.HOME && vm.profiles.size >= 2 -> {
                lastExitBackMs = 0L
                vm.closeAllSub(SubRoute.MultiDeviceHome)
            }
            else -> {
                val now = android.os.SystemClock.elapsedRealtime()
                if (now - lastExitBackMs <= 2000L) {
                    activity?.finish()
                } else {
                    lastExitBackMs = now
                    Toast.makeText(ctx, "再按一次退出程序", Toast.LENGTH_SHORT).show()
                }
            }
        }
    }

    val openHealthAction: () -> Unit = {
        vm.openSub(SubRoute.HealthCheck)
    }

    Scaffold(
        containerColor = p.bg,
        topBar = {
            if (vm.subRoute == SubRoute.None) {
                PrimaryTopAppBar(vm = vm, onOpenHealth = openHealthAction)
            }
        },
        bottomBar = {
            if (vm.subRoute == SubRoute.None) {
                PrimaryBottomNavBar(vm = vm)
            }
        }
    ) { innerPadding ->
        Box(
            modifier = Modifier
                .fillMaxSize()
                .padding(innerPadding)
        ) {
            when (val sub = vm.subRoute) {
                SubRoute.None -> when (vm.currentTab) {
                    PrimaryTab.HOME -> HomeScreen(vm = vm, onOpenHealth = openHealthAction)
                    PrimaryTab.DEVICES -> DevicesScreen(vm = vm)
                    PrimaryTab.NETWORK -> NetworkScreen(vm = vm)
                    PrimaryTab.TOOLBOX -> ToolboxScreen(vm = vm, onOpenHealth = openHealthAction)
                }
                SubRoute.Wan -> WanSubScreen(vm)
                SubRoute.Pon -> PonSubScreen(vm)
                SubRoute.Lan -> LanSubScreen(vm)
                is SubRoute.Wifi -> WifiSubScreen(vm, sub.initialGuest)
                SubRoute.GuestWifi -> GuestWifiSubScreen(vm)
                SubRoute.Mesh -> MeshSubScreen(vm)
                SubRoute.Sqm -> SqmSubScreen(vm)
                SubRoute.PortForwards -> PortForwardsSubScreen(vm)
                is SubRoute.Firewall -> FirewallSubScreen(vm, sub.initialTab)
                SubRoute.HomeWanStatus -> HomeWanStatusSubScreen(vm)
                SubRoute.HomeOpticalStatus -> HomeOpticalStatusSubScreen(vm)
                SubRoute.HomeWifiQr -> HomeWifiQrSubScreen(vm)
                SubRoute.HomeGuestQuick -> HomeGuestQuickSubScreen(vm)
                is SubRoute.ClientDetail -> ClientDetailSubScreen(vm, sub.mac)
                SubRoute.HealthCheck -> HealthCheckSubScreen(vm)
                SubRoute.SpeedTest -> SpeedTestSubScreen(vm)
                SubRoute.ChannelAnalyzer -> ChannelAnalyzerSubScreen(vm)
                SubRoute.WifiRoaming -> WifiRoamingSubScreen(vm)
                is SubRoute.ExtensionControl -> ExtensionNativeSubScreen(vm, sub.pluginId, sub.title, sub.luciPath, sub.webPort)
                is SubRoute.LuciWeb -> LuciWebViewSubScreen(vm, sub.title, sub.luciPath, sub.webPort, sub.initialStandalone, sub.standalonePath)
                is SubRoute.DevicePairing -> DevicePairingWizardScreen(vm, sub.editProfileId)
                SubRoute.RouterManager -> RouterManagerSubScreen(vm)
                SubRoute.MultiDeviceHome -> MultiDeviceHomeScreen(vm)
                is SubRoute.DeviceLocationEdit -> DeviceLocationEditSubScreen(vm, sub.profileId)
                SubRoute.AiAccessPort -> AiAccessPortSubScreen(vm)
                SubRoute.AiWindow -> AiWindowSubScreen(vm)
                SubRoute.AiWindowSettings -> AiWindowSettingsSubScreen(vm)
            }
        }
    }

    // Feature #1: Safe-Apply 30s Anti-Lockout Countdown Modal
    vm.activeSafeTx?.let { tx ->
        AlertDialog(
            onDismissRequest = { },
            title = { Text("30 秒防失联确认 (${tx.remainingSec}s)", fontSize = 16.sp, fontWeight = FontWeight.Bold) },
            text = {
                Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
                    Text(
                        text = "${tx.description} 已下发至路由器。若手机断联且未在倒计时结束前确认，路由器将自动回滚原配置，防止失联锁死。",
                        fontSize = 13.sp,
                        color = p.text,
                        lineHeight = 18.sp
                    )
                    Surface(
                        shape = RoundedCornerShape(12.dp),
                        color = if (vm.safeTxReachable) p.okBg else p.warnBg,
                        modifier = Modifier.fillMaxWidth()
                    ) {
                        Text(
                            text = if (vm.safeTxReachable) "路由器通信已恢复 (${vm.activeChannel.label})，请点击确认保留" else "正在等待路由器网络重载并重新探测连接...",
                            color = if (vm.safeTxReachable) p.ok else p.warn,
                            fontSize = 12.5.sp,
                            fontWeight = FontWeight.SemiBold,
                            modifier = Modifier.padding(11.dp)
                        )
                    }
                }
            },
            confirmButton = {
                Button(
                    onClick = { vm.confirmSafeApplyNow() },
                    colors = ButtonDefaults.buttonColors(containerColor = p.ok)
                ) {
                    Text("确认保留配置 (${tx.remainingSec}s)", color = Color.White)
                }
            },
            dismissButton = {
                TextButton(onClick = { vm.rollbackSafeApplyNow() }) {
                    Text("立即回滚", color = p.err, fontWeight = FontWeight.Bold)
                }
            }
        )
    }
}

@Composable
private fun PrimaryTopAppBar(vm: ZwrtViewModel, onOpenHealth: () -> Unit) {
    val p = LocalZwrtPalette.current
    val chColor = when {
        vm.activeChannel == ActiveChannel.OFFLINE && vm.isReconnecting -> p.warn
        vm.activeChannel == ActiveChannel.LAN -> p.ok
        vm.activeChannel == ActiveChannel.ZEROTIER -> Color(0xFF0EA5E9)
        vm.activeChannel == ActiveChannel.REMOTE -> p.brand
        else -> p.err
    }
    val chText = when {
        vm.activeChannel == ActiveChannel.OFFLINE && vm.isReconnecting -> "正在重连"
        vm.activeChannel == ActiveChannel.LAN -> "局域网在线"
        vm.activeChannel == ActiveChannel.ZEROTIER -> "远程在线"
        vm.activeChannel == ActiveChannel.REMOTE -> "远程在线"
        else -> "设备离线"
    }

    Row(
        modifier = Modifier
            .fillMaxWidth()
            .background(p.bg)
            .padding(horizontal = 14.dp, vertical = 10.dp),
        horizontalArrangement = Arrangement.SpaceBetween,
        verticalAlignment = Alignment.CenterVertically
    ) {
        // Router Switcher & Dual-Channel Badge Pill
        Surface(
            shape = RoundedCornerShape(999.dp),
            color = p.card,
            border = BorderStroke(1.dp, p.border),
            modifier = Modifier
                .weight(1f, fill = false)
                .padding(end = 10.dp)
                .clip(RoundedCornerShape(999.dp))
                .clickable { vm.openSub(SubRoute.MultiDeviceHome) }
        ) {
            Row(
                modifier = Modifier.padding(start = 5.dp, end = 11.dp, top = 5.dp, bottom = 5.dp),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(7.dp)
            ) {
                ZwrtBrandLogo(modifier = Modifier.size(28.dp))
                Column(modifier = Modifier.widthIn(max = 210.dp)) {
                    Text(
                        text = vm.activeProfile.title.ifBlank { vm.overview.model.ifBlank { "ZWRT 路由器" } },
                        color = p.text,
                        fontSize = 13.sp,
                        fontWeight = FontWeight.Bold,
                        lineHeight = 16.sp,
                        maxLines = 1,
                        overflow = androidx.compose.ui.text.style.TextOverflow.Ellipsis
                    )
                    val regionTxt = vm.activeProfile.regionShort()
                    Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(4.dp)) {
                        Box(modifier = Modifier.size(6.dp).clip(CircleShape).background(chColor))
                        Text(
                            text = if (regionTxt.isNotBlank()) "$chText · $regionTxt" else chText,
                            color = p.sub,
                            fontSize = 10.5.sp,
                            lineHeight = 13.sp,
                            maxLines = 1,
                            overflow = androidx.compose.ui.text.style.TextOverflow.Ellipsis
                        )
                    }
                }
            }
        }

        // Clean 10.dp separation with exact 36.dp bordered circular Surfaces (eliminates IconButton 48.dp touch-bleed overlap!)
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
            // Theme Toggle Circle (Exact 36.dp bordered circle, no overlap!)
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

            // Router / Dual-Channel Settings Circle (Exact 36.dp bordered circle, no overlap!)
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
                    Icon(Icons.Rounded.Add, contentDescription = "绑定路由", tint = p.text, modifier = Modifier.size(19.dp))
                }
            }
        }
    }
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
private fun PrimaryBottomNavBar(vm: ZwrtViewModel) {
    val p = LocalZwrtPalette.current
    NavigationBar(
        containerColor = p.card,
        tonalElevation = 2.dp
    ) {
        val items = listOf(
            Triple(PrimaryTab.HOME, "首页", Icons.Rounded.Home),
            Triple(PrimaryTab.DEVICES, "终端", Icons.Rounded.Devices),
            Triple(PrimaryTab.NETWORK, "网络", Icons.Rounded.Wifi),
            Triple(PrimaryTab.TOOLBOX, "工具箱", Icons.Rounded.GridView)
        )
        items.forEach { (tab, label, icon) ->
            val selected = vm.currentTab == tab
            NavigationBarItem(
                selected = selected,
                onClick = { vm.selectTab(tab) },
                icon = {
                    if (tab == PrimaryTab.DEVICES && vm.overview.newClients > 0) {
                        BadgedBox(badge = { Badge { Text("${vm.overview.newClients}") } }) {
                            Icon(icon, contentDescription = label)
                        }
                    } else {
                        Icon(icon, contentDescription = label)
                    }
                },
                label = { Text(label, fontSize = 11.5.sp, fontWeight = if (selected) FontWeight.SemiBold else FontWeight.Normal) },
                colors = NavigationBarItemDefaults.colors(
                    selectedIconColor = p.brand,
                    selectedTextColor = p.brand,
                    unselectedIconColor = p.sub,
                    unselectedTextColor = p.sub,
                    indicatorColor = p.cardAlt
                )
            )
        }
    }
}
