package com.zwrt.mobile.ui

import android.app.Application
import android.content.Intent
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.core.content.FileProvider
import androidx.lifecycle.AndroidViewModel
import androidx.lifecycle.viewModelScope
import com.zwrt.mobile.model.*
import com.zwrt.mobile.net.AiAssistantEngine
import com.zwrt.mobile.net.PhysicalNetworkMonitor
import com.zwrt.mobile.net.RouterSessionEngine
import com.zwrt.mobile.net.RouterStore
import com.zwrt.mobile.net.SaveMutationResult
import com.zwrt.mobile.net.ZwrtApiClient
import com.zwrt.mobile.widget.ZwrtStatusWidgetProvider
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.collectLatest
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import org.json.JSONObject
import java.io.File

enum class PrimaryTab(val label: String) {
    HOME("首页"),
    DEVICES("终端"),
    NETWORK("网络"),
    TOOLBOX("工具箱")
}

sealed class SubRoute {
    data object None : SubRoute()
    data object Wan : SubRoute()
    data object Pon : SubRoute()
    data object Lan : SubRoute()
    data class Wifi(val initialGuest: Boolean = false) : SubRoute()
    data object GuestWifi : SubRoute()
    data object Mesh : SubRoute()
    data object Sqm : SubRoute()
    data object PortForwards : SubRoute()
    data class Firewall(val initialTab: String = "zones") : SubRoute()
    data object HomeWanStatus : SubRoute()
    data object HomeOpticalStatus : SubRoute()
    data object HomeWifiQr : SubRoute()
    data object HomeGuestQuick : SubRoute()
    data class ClientDetail(val mac: String) : SubRoute()
    data object HealthCheck : SubRoute()
    data object SpeedTest : SubRoute()
    data object ChannelAnalyzer : SubRoute()
    data object WifiRoaming : SubRoute()
    data class ExtensionControl(
        val pluginId: String,
        val title: String,
        val luciPath: String = "",
        val webPort: Int = 0
    ) : SubRoute()
    data class LuciWeb(
        val title: String,
        val luciPath: String,
        val webPort: Int = 0,
        val initialStandalone: Boolean = false,
        val standalonePath: String = "/"
    ) : SubRoute()
    data class DevicePairing(val editProfileId: String? = null) : SubRoute()
    data object RouterManager : SubRoute()
    data object MultiDeviceHome : SubRoute()
    data class DeviceLocationEdit(val profileId: String) : SubRoute()
    data object AiAccessPort : SubRoute()
    data object AiWindow : SubRoute()
    data object AiWindowSettings : SubRoute()
}

/**
 * Pure presentation ViewModel subscribing directly to [RouterSessionEngine] & [PhysicalNetworkMonitor].
 * Contains zero transport-selection, URL-caching, or polling boilerplate.
 */
class ZwrtViewModel(app: Application) : AndroidViewModel(app) {
    val store = RouterStore(app)

    var darkTheme by mutableStateOf(store.isDarkTheme())
        private set

    var safeApplyEnabled by mutableStateOf(store.isSafeApplyEnabled())
        private set

    var aiWindowConfig by mutableStateOf(store.getAiWindowConfig())
        private set

    var aiMessages by mutableStateOf<List<AiChatMessage>>(emptyList())
        private set

    var aiBusy by mutableStateOf(false)
        private set

    var profiles by mutableStateOf(store.getProfiles())
        private set

    var activeProfile by mutableStateOf(store.getActiveProfile())
        private set

    var activeChannel by mutableStateOf(ActiveChannel.OFFLINE)
        private set

    var probeLatencyMs by mutableStateOf(0L)
        private set

    var isReconnecting by mutableStateOf(false)
        private set

    var reconnectHint by mutableStateOf("")
        private set

    var phoneOnWifi by mutableStateOf(true)
        private set

    val isOnHomeWifi: Boolean
        get() = phoneOnWifi && activeChannel == ActiveChannel.LAN

    val canEditWanAndPon: Boolean
        get() = phoneOnWifi && activeChannel == ActiveChannel.LAN && overview.clientOnLan

    var currentTab by mutableStateOf(PrimaryTab.HOME)
    var subRoute by mutableStateOf<SubRoute>(SubRoute.None)
    private val subBackStack = ArrayDeque<SubRoute>()

    var capabilities by mutableStateOf(RouterCapabilities(pon = true, zteSqm = true, syncdial = true))
        private set

    var overview by mutableStateOf(OverviewState())
        private set

    var clients by mutableStateOf<List<ClientDevice>>(emptyList())
        private set

    var plugins by mutableStateOf<List<PluginServiceInfo>>(emptyList())
        private set

    var devicesTabFilter by mutableStateOf("all")
    var parentalOverview by mutableStateOf(ParentalOverviewPayload())
        private set
    var parentalCatalog by mutableStateOf(ParentalCatalogPayload())
        private set
    var meshState by mutableStateOf(MeshOverviewState())
        private set

    var toastMessage by mutableStateOf<String?>(null)
    var busySaving by mutableStateOf(false)

    // Safe-Apply 30s Anti-Lockout Countdown State
    var activeSafeTx by mutableStateOf<SafeTxStatus?>(null)
    var safeTxReachable by mutableStateOf(false)

    private var txJob: Job? = null

    init {
        RouterSessionEngine.init(app)
        phoneOnWifi = PhysicalNetworkMonitor.snapshot.value.hasWifi
        if (activeProfile.token.isBlank()) {
            closeAllSub(SubRoute.DevicePairing(editProfileId = activeProfile.id))
        } else if (profiles.size >= 2) {
            closeAllSub(SubRoute.MultiDeviceHome)
        }

        viewModelScope.launch {
            RouterSessionEngine.profilesFlow.collectLatest { list ->
                if (list.isNotEmpty()) profiles = list
            }
        }
        viewModelScope.launch {
            RouterSessionEngine.activeProfileFlow.collectLatest { prof ->
                if (prof != null) {
                    activeProfile = prof
                    if (prof.token.isBlank() && subRoute == SubRoute.None) {
                        subRoute = SubRoute.DevicePairing(editProfileId = prof.id)
                    }
                }
            }
        }
        viewModelScope.launch {
            PhysicalNetworkMonitor.snapshot.collectLatest { snap ->
                phoneOnWifi = snap.hasWifi
            }
        }
        viewModelScope.launch {
            RouterSessionEngine.snapshot.collectLatest { snap ->
                activeChannel = snap.channel
                probeLatencyMs = snap.latencyMs
                isReconnecting = snap.connecting
                reconnectHint = snap.statusHint
                capabilities = snap.capabilities
                overview = snap.overview
                clients = snap.clients
                plugins = snap.plugins

                if (snap.overview.safeTx.active && activeSafeTx == null) {
                    activeSafeTx = snap.overview.safeTx
                    safeTxReachable = (snap.channel != ActiveChannel.OFFLINE)
                }
                if (snap.authExpired && activeProfile.token.isNotBlank() && subRoute !is SubRoute.DevicePairing) {
                    closeAllSub(SubRoute.DevicePairing(editProfileId = activeProfile.id))
                }
            }
        }
    }

    fun showToast(msg: String) {
        toastMessage = msg
    }

    fun toggleTheme() {
        darkTheme = !darkTheme
        store.setDarkTheme(darkTheme)
    }

    fun toggleSafeApply(enabled: Boolean) {
        safeApplyEnabled = enabled
        store.setSafeApplyEnabled(enabled)
    }

    fun selectTab(tab: PrimaryTab) {
        currentTab = tab
        subBackStack.clear()
        subRoute = SubRoute.None
        if (tab == PrimaryTab.DEVICES) {
            refreshClientsNow()
            if (overview.meshEnabled) refreshMeshNow()
        } else if (tab == PrimaryTab.NETWORK) {
            if (overview.meshEnabled) refreshMeshNow()
        } else if (tab == PrimaryTab.TOOLBOX) {
            refreshPluginsNow()
        }
    }

    fun refreshWifiTransportState(): Boolean {
        val prev = phoneOnWifi
        val snap = PhysicalNetworkMonitor.refreshNow()
        phoneOnWifi = snap.hasWifi
        return prev != snap.hasWifi
    }

    fun hasSubBackStack(): Boolean = subBackStack.isNotEmpty()

    fun openSub(route: SubRoute) {
        refreshWifiTransportState()
        if (route == subRoute) return
        if (subRoute != SubRoute.None) {
            subBackStack.addLast(subRoute)
        }
        subRoute = route
    }

    fun closeSub() {
        subRoute = if (subBackStack.isNotEmpty()) {
            subBackStack.removeLast()
        } else {
            SubRoute.None
        }
    }

    fun closeAllSub(target: SubRoute = SubRoute.None) {
        subBackStack.clear()
        subRoute = target
    }

    fun forceReconnectNow() {
        RouterSessionEngine.forceReconnectNow()
    }

    fun syncEmbeddedZeroTierForActiveProfile() {
        RouterSessionEngine.syncEmbeddedZeroTier(activeProfile)
    }

    fun savePairedProfile(profile: RouterProfile, caps: RouterCapabilities? = null) {
        store.upsertProfile(profile)
        profiles = store.getProfiles()
        activeProfile = profile
        if (caps != null) capabilities = caps
        closeAllSub(SubRoute.None)
        RouterSessionEngine.reloadAndSwitchProfile(profile, caps)
        ZwrtStatusWidgetProvider.refreshAllWidgets(getApplication())
    }

    fun deleteRouterProfile(id: String) {
        store.deleteProfile(id)
        RouterSessionEngine.onProfileDeleted()
        profiles = store.getProfiles()
        activeProfile = store.getActiveProfile()
        if (activeProfile.token.isBlank()) {
            closeAllSub(SubRoute.DevicePairing(editProfileId = activeProfile.id))
        }
    }

    fun updateRouterLocation(
        profileId: String,
        title: String,
        placeName: String,
        province: String,
        city: String,
        district: String,
        addressDetail: String
    ) {
        val cur = store.getProfiles().firstOrNull { it.id == profileId } ?: return
        val updated = cur.copy(
            title = title.trim().ifBlank { cur.title },
            placeName = placeName.trim().ifBlank { "我的家" },
            province = province.trim(),
            city = city.trim(),
            district = district.trim(),
            addressDetail = addressDetail.trim()
        )
        store.upsertProfile(updated)
        RouterSessionEngine.syncProfilesFromStore()
        profiles = store.getProfiles()
        if (activeProfile.id == updated.id) {
            activeProfile = updated
        }
    }

    fun switchProfile(profile: RouterProfile) {
        store.setActiveProfileId(profile.id)
        activeProfile = profile
        currentTab = PrimaryTab.HOME
        RouterSessionEngine.reloadAndSwitchProfile(profile)
        if (profile.token.isBlank()) {
            closeAllSub(SubRoute.DevicePairing(editProfileId = profile.id))
        } else {
            closeAllSub(SubRoute.None)
        }
    }

    fun refreshAllImmediate() {
        RouterSessionEngine.forceReconnectNow()
    }

    fun refreshClientsNow() {
        RouterSessionEngine.refreshClientsAndPluginsNow(forceClients = true)
        refreshParentalNow()
    }

    fun refreshParentalNow(loadCatalog: Boolean = false) {
        if (activeProfile.token.isBlank()) return
        viewModelScope.launch {
            runCatching { ZwrtApiClient.fetchParentalOverview(activeProfile) }.onSuccess {
                parentalOverview = it
            }
            if (loadCatalog && parentalCatalog.apps.isEmpty()) {
                runCatching { ZwrtApiClient.fetchParentalCatalog(activeProfile) }.onSuccess {
                    parentalCatalog = it
                }
            }
        }
    }

    fun refreshPluginsNow() {
        RouterSessionEngine.refreshClientsAndPluginsNow(refreshPlugins = true)
    }

    fun updateMeshState(next: MeshOverviewState) {
        meshState = next
    }

    fun refreshMeshNow() {
        if (activeProfile.token.isBlank()) return
        viewModelScope.launch {
            runCatching { ZwrtApiClient.fetchMesh(activeProfile) }.onSuccess {
                meshState = it
            }
        }
    }

    // Handles Safe-Apply 30s countdown & reconnect probing after saving high-risk network changes
    fun handleMutationResponse(res: SaveMutationResult, successNotice: String) {
        if (!res.ok) {
            showToast("保存失败: ${res.error}")
            return
        }
        if (!res.safeApply || res.txId.isBlank()) {
            showToast(successNotice)
            closeSub()
            refreshAllImmediate()
            return
        }
        closeSub()
        activeSafeTx = SafeTxStatus(
            active = true,
            txId = res.txId,
            description = successNotice,
            remainingSec = res.expiresIn.coerceAtLeast(28)
        )
        safeTxReachable = false
        startSafeTxProbeLoop(res.txId, res.expiresIn.coerceAtLeast(28))
    }

    private fun startSafeTxProbeLoop(txId: String, initialSec: Int) {
        txJob?.cancel()
        txJob = viewModelScope.launch {
            var rem = initialSec
            delay(1200) // Give router reload 1.2s head start
            while (isActive && rem > 0 && activeSafeTx?.txId == txId) {
                val ok = runCatching {
                    val (_, ch) = ZwrtApiClient.resolveBestChannel(activeProfile, forceProbe = true)
                    if (ch != ActiveChannel.OFFLINE) {
                        val ov = ZwrtApiClient.fetchOverview(activeProfile)
                        overview = ov
                        true
                    } else false
                }.getOrDefault(false)
                safeTxReachable = ok
                rem--
                activeSafeTx = activeSafeTx?.copy(remainingSec = rem)
                delay(1000)
            }
            if (activeSafeTx?.txId == txId) {
                activeSafeTx = null
                showToast("未在 30 秒内确认，路由器已自动回滚原配置保障连接")
                delay(2000)
                refreshAllImmediate()
            }
        }
    }

    fun confirmSafeApplyNow() {
        val tx = activeSafeTx ?: return
        viewModelScope.launch {
            try {
                ZwrtApiClient.confirmSafeTx(activeProfile, tx.txId)
                txJob?.cancel()
                activeSafeTx = null
                showToast("已确认生效，新网络配置永久保留")
                refreshAllImmediate()
            } catch (e: Exception) {
                showToast("尚未重连到路由器 (${e.message})，请稍候或等待自动回滚")
            }
        }
    }

    fun rollbackSafeApplyNow() {
        val tx = activeSafeTx ?: return
        viewModelScope.launch {
            runCatching { ZwrtApiClient.rollbackSafeTx(activeProfile, tx.txId) }
            txJob?.cancel()
            activeSafeTx = null
            showToast("正在回滚至修改前的网络配置...")
            delay(2000)
            refreshAllImmediate()
        }
    }

    fun applyOptimisticVip(mac: String, enabled: Boolean) {
        val macUp = mac.trim().uppercase(java.util.Locale.US)
        if (macUp.isBlank()) return
        val cur = parentalOverview
        val nextRules = cur.rules.toMutableList()
        val idx = nextRules.indexOfFirst { it.mode == "vip" && it.mac.equals(macUp, ignoreCase = true) }
        if (enabled) {
            if (idx >= 0) {
                nextRules[idx] = nextRules[idx].copy(enabled = true)
            } else {
                val dev = clients.firstOrNull { it.mac.equals(macUp, ignoreCase = true) }
                nextRules.add(
                    ParentalRuleItem(
                        id = "opt_vip_$macUp",
                        name = "优先转发",
                        enabled = true,
                        mac = macUp,
                        clientName = dev?.name.orEmpty(),
                        clientIp = dev?.ip.orEmpty(),
                        clientOnline = dev?.online ?: true,
                        mode = "vip",
                        targetQueue = 1
                    )
                )
            }
        } else {
            nextRules.removeAll { it.mode == "vip" && it.mac.equals(macUp, ignoreCase = true) }
        }
        parentalOverview = cur.copy(rules = nextRules)
    }

    fun applyOptimisticVipSet(targetVipMacs: Set<String>) {
        val wantUpper = targetVipMacs.map { it.trim().uppercase(java.util.Locale.US) }.toSet()
        val cur = parentalOverview
        val kept = cur.rules.filterNot { it.mode == "vip" }.toMutableList()
        val existingByMac = cur.rules
            .filter { it.mode == "vip" }
            .associateBy { it.mac.uppercase(java.util.Locale.US) }
        wantUpper.forEach { macUp ->
            val ex = existingByMac[macUp]
            if (ex != null) {
                kept.add(ex.copy(enabled = true))
            } else {
                val dev = clients.firstOrNull { it.mac.equals(macUp, ignoreCase = true) }
                kept.add(
                    ParentalRuleItem(
                        id = "opt_vip_$macUp",
                        name = "优先转发",
                        enabled = true,
                        mac = macUp,
                        clientName = dev?.name.orEmpty(),
                        clientIp = dev?.ip.orEmpty(),
                        clientOnline = dev?.online ?: true,
                        mode = "vip",
                        targetQueue = 1
                    )
                )
            }
        }
        parentalOverview = cur.copy(rules = kept)
    }

    fun applyOptimisticClientBlock(mac: String, blocked: Boolean) {
        RouterSessionEngine.setClientBlockedLocally(mac, blocked)
        clients = clients.map {
            if (it.mac.equals(mac, ignoreCase = true)) it.copy(blocked = blocked, isNew = false) else it
        }
    }

    suspend fun syncParentalNowSuspended() {
        if (activeProfile.token.isBlank()) return
        runCatching { ZwrtApiClient.fetchParentalOverview(activeProfile) }.onSuccess {
            parentalOverview = it
        }
    }

    fun ackAllStrangers() {
        // 0ms optimistic clear on banner, client list, and bottom tab badge
        RouterSessionEngine.clearAllNewClientsLocally()
        clients = clients.map { if (it.isNew) it.copy(isNew = false) else it }
        overview = overview.copy(newClients = 0)
        viewModelScope.launch {
            runCatching {
                ZwrtApiClient.postClientAction(activeProfile, JSONObject().put("action", "ack_all_new"))
            }.onSuccess {
                showToast("已将当前新设备全部标记为已知终端")
            }.onFailure { err ->
                refreshClientsNow()
                showToast("操作失败: ${err.message}")
            }
        }
    }

    fun sendWol(mac: String, name: String, starDefault: Boolean = true) {
        viewModelScope.launch {
            try {
                if (starDefault) {
                    store.setStarredWolDevice(mac, name)
                }
                ZwrtApiClient.postClientAction(
                    activeProfile,
                    JSONObject().put("action", "wol").put("mac", mac)
                )
                showToast("已向 $name ($mac) 发送魔术唤醒包")
            } catch (e: Exception) {
                showToast("发送唤醒包未成功: ${e.message}")
            }
        }
    }

    fun togglePluginService(plugin: PluginServiceInfo) {
        viewModelScope.launch {
            val target = !plugin.running
            try {
                ZwrtApiClient.togglePlugin(activeProfile, plugin.id, target)
                showToast("${plugin.name} 已${if (target) "启动" else "停止"}")
                delay(1000)
                refreshPluginsNow()
            } catch (e: Exception) {
                showToast("操作失败: ${e.message}")
            }
        }
    }

    fun exportAndShareBackup() {
        viewModelScope.launch {
            try {
                showToast("正在从路由器打包配置备份...")
                val bytes = ZwrtApiClient.downloadBackupBytes(activeProfile)
                val app = getApplication<Application>()
                val dir = File(app.cacheDir, "backups").apply { mkdirs() }
                val outFile = File(dir, "zwrt-backup-${activeProfile.title.replace(" ", "_")}.tar.gz")
                outFile.writeBytes(bytes)
                val uri = FileProvider.getUriForFile(app, "${app.packageName}.fileprovider", outFile)
                val intent = Intent(Intent.ACTION_SEND).apply {
                    type = "application/gzip"
                    putExtra(Intent.EXTRA_STREAM, uri)
                    addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION or Intent.FLAG_ACTIVITY_NEW_TASK)
                }
                app.startActivity(Intent.createChooser(intent, "保存或分享路由器备份包").apply {
                    addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
                })
            } catch (e: Exception) {
                showToast("导出备份失败: ${e.message}")
            }
        }
    }

    fun saveAiWindowConfig(cfg: AiWindowConfig) {
        store.saveAiWindowConfig(cfg)
        aiWindowConfig = store.getAiWindowConfig()
    }

    fun upsertAiChannel(channel: AiChannelProfile, activate: Boolean = true) {
        val cur = aiWindowConfig
        val nextList = cur.channels.toMutableList()
        val idx = nextList.indexOfFirst { it.id == channel.id }
        if (idx >= 0) nextList[idx] = channel else nextList.add(channel)
        val nextActive = if (activate || cur.activeChannelId.isBlank()) channel.id else cur.activeChannelId
        saveAiWindowConfig(cur.copy(activeChannelId = nextActive, channels = nextList))
    }

    fun deleteAiChannel(channelId: String) {
        val cur = aiWindowConfig
        val nextList = cur.channels.filterNot { it.id == channelId }
        val nextActive = if (cur.activeChannelId == channelId) {
            nextList.firstOrNull()?.id ?: ""
        } else cur.activeChannelId
        saveAiWindowConfig(cur.copy(activeChannelId = nextActive, channels = nextList))
    }

    fun selectAiChannelAndModel(channelId: String, modelId: String? = null) {
        val cur = aiWindowConfig
        val nextList = cur.channels.map { c ->
            if (c.id == channelId && !modelId.isNullOrBlank()) {
                val mergedModels = (listOf(modelId.trim()) + c.cachedModels).distinct()
                c.copy(model = modelId.trim(), cachedModels = mergedModels)
            } else c
        }
        saveAiWindowConfig(cur.copy(activeChannelId = channelId, channels = nextList))
    }

    fun clearAiConversation() {
        aiMessages = emptyList()
    }

    fun sendAiPrompt(rawPrompt: String) {
        val text = rawPrompt.trim()
        if (text.isBlank() || aiBusy) return
        val userMsg = AiChatMessage(
            id = java.util.UUID.randomUUID().toString(),
            isUser = true,
            text = text
        )
        val snapshotHistory = aiMessages
        aiMessages = aiMessages + userMsg
        aiBusy = true
        viewModelScope.launch {
            try {
                val reply = AiAssistantEngine.handleUserPrompt(
                    prompt = text,
                    config = aiWindowConfig,
                    profiles = profiles,
                    activeProfile = activeProfile,
                    activeChannel = activeChannel,
                    activeOverview = overview,
                    activeClients = clients,
                    history = snapshotHistory
                )
                aiMessages = aiMessages + reply
            } catch (e: Exception) {
                aiMessages = aiMessages + AiChatMessage(
                    id = java.util.UUID.randomUUID().toString(),
                    isUser = false,
                    text = "指令处理异常：${e.message ?: "未知错误"}"
                )
            } finally {
                aiBusy = false
            }
        }
    }

    fun cancelAiAction(messageId: String) {
        aiMessages = aiMessages.map { msg ->
            if (msg.id == messageId && msg.actionProposal != null && msg.actionProposal.status == "pending") {
                msg.copy(actionProposal = msg.actionProposal.copy(status = "cancelled", resultDetail = "用户已取消"))
            } else msg
        }
    }

    fun confirmAiAction(messageId: String) {
        val targetMsg = aiMessages.firstOrNull { it.id == messageId } ?: return
        val prop = targetMsg.actionProposal ?: return
        if (prop.status != "pending") return

        val prof = profiles.firstOrNull { it.id == prop.routerId } ?: activeProfile
        val ch = AiAssistantEngine.resolveEffectiveChannel(prof, activeProfile, activeChannel)
        val bodyObj = runCatching {
            if (prop.bodyJson.isBlank()) null else JSONObject(prop.bodyJson)
        }.getOrNull()

        // Re-verify safety right before sending (channel might have changed from LAN to ZeroTier!)
        val guard = AiAssistantEngine.evaluateActionSafety(prof, ch, prop.method, prop.path, bodyObj)
        if (guard != null) {
            aiMessages = aiMessages.map { m ->
                if (m.id == messageId) {
                    m.copy(
                        actionProposal = prop.copy(status = "failed", resultDetail = guard.code),
                        guardBlock = guard
                    )
                } else m
            }
            showToast(guard.title)
            return
        }

        aiMessages = aiMessages.map { m ->
            if (m.id == messageId) m.copy(actionProposal = prop.copy(status = "executing")) else m
        }

        viewModelScope.launch {
            runCatching {
                ZwrtApiClient.executeAiRestAction(prof, prop.method, prop.path, bodyObj)
            }.onSuccess {
                aiMessages = aiMessages.map { m ->
                    if (m.id == messageId) {
                        m.copy(
                            actionProposal = prop.copy(
                                status = "done",
                                resultDetail = "已成功下发至 ${prof.title}"
                            )
                        )
                    } else m
                }
                if (prop.path == "/v1/clients/action" && prop.bodyJson.contains("ack_all_new")) {
                    RouterSessionEngine.clearAllNewClientsLocally()
                    clients = clients.map { if (it.isNew) it.copy(isNew = false) else it }
                    overview = overview.copy(newClients = 0)
                } else if (prof.id == activeProfile.id) {
                    refreshClientsNow()
                }
                showToast("${prop.title} 已执行生效")
            }.onFailure { err ->
                aiMessages = aiMessages.map { m ->
                    if (m.id == messageId) {
                        m.copy(
                            actionProposal = prop.copy(
                                status = "failed",
                                resultDetail = err.message ?: "执行未成功"
                            )
                        )
                    } else m
                }
                showToast("执行失败: ${err.message}")
            }
        }
    }
}
