package com.zwrt.mobile.net

import android.content.Context
import android.net.Network
import android.os.SystemClock
import com.zwrt.mobile.model.*
import com.zwrt.mobile.util.StrangerNotifier
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.collectLatest
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import org.json.JSONObject
import java.io.IOException
import java.util.Collections
import java.util.concurrent.atomic.AtomicBoolean
import java.util.concurrent.atomic.AtomicInteger
import java.util.concurrent.atomic.AtomicReference

enum class EngineLifecycle {
    DORMANT,
    ACTIVE
}

data class SessionSnapshot(
    val profileId: String = "",
    val channel: ActiveChannel = ActiveChannel.OFFLINE,
    val latencyMs: Long = 0L,
    val connecting: Boolean = false,
    val statusHint: String = "",
    val authExpired: Boolean = false,
    val hydrated: Boolean = false,
    val descriptor: RouterDescriptor = RouterDescriptor(),
    val capabilities: RouterCapabilities = RouterCapabilities(pon = true, zteSqm = true, syncdial = true),
    val overview: OverviewState = OverviewState(),
    val clients: List<ClientDevice> = emptyList(),
    val plugins: List<PluginServiceInfo> = emptyList()
)

data class ActiveTransport(
    val profileId: String,
    val channel: ActiveChannel,
    val baseUrl: String,
    val http: PersistentHttpChannel,
    val wifiNetwork: Network? = null,
    val wifiHandle: Long = 0L
)

private sealed class VerifyResult {
    data class Verified(
        val transport: ActiveTransport,
        val bootstrap: BootstrapPayload,
        val latencyMs: Long
    ) : VerifyResult()

    data object WrongRouter : VerifyResult()
    data object AuthExpired : VerifyResult()
    data class Unreachable(val reason: String) : VerifyResult()
}

/**
 * Identity-centric, Make-Before-Break Multi-Path Session Engine.
 *
 * Replaces static URL caching & ViewModel-driven probes with a clean process-level transport:
 * 1. Cryptographic Router Identity (`router_id` + `Bearer token`) is the primary key; LAN/ZT/WAN
 *    endpoints are dynamic RouteTable entries automatically learned from `RouterDescriptor` on
 *    every verified bootstrap.
 * 2. Physical Wi-Fi sockets bind directly to Android's non-VPN WLAN [Network], immune to v2rayN/Clash.
 * 3. Persistent HTTP/1.1 Keep-Alive over both LAN and Embedded ZeroTier (1 handshake serves all polls).
 * 4. Cold start & tombstone wakeup use RFC 8305 Happy Eyeballs (+250ms stagger) + single-RTT `/v1/bootstrap`.
 * 5. Returning home while on ZeroTier triggers background Make-Before-Break LAN Promotion (known LAN +
 *    DHCP gateway + physical-Wi-Fi UDP :9089 discovery, verified by `router_id` + `Bearer token`);
 *    foreign same-subnet routers (`401` / mismatched `router_id`) are silently ignored without interrupting ZT.
 * 6. Walking out of Wi-Fi ("ghost Wi-Fi") triggers 650ms Speculative Failover to ZeroTier/WAN with zero UI errors.
 * 7. Clean `DORMANT` (background) / `ACTIVE` (foreground) lifecycle closes idle sockets before OEM tombstone freeze.
 */
object RouterSessionEngine {

    private val initialized = AtomicBoolean(false)
    private val backgroundPollPaused = AtomicBoolean(false)
    private val startedActivities = AtomicInteger(0)
    private val engineScope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
    private val connectMutex = Mutex()
    private val activeTransportRef = AtomicReference<ActiveTransport?>(null)
    private val nonHomeWifiHandles = Collections.synchronizedSet(HashSet<Long>())

    @Volatile
    private var appContext: Context? = null

    @Volatile
    private var storeRef: RouterStore? = null

    @Volatile
    private var lifecycle: EngineLifecycle = EngineLifecycle.DORMANT

    @Volatile
    private var dormantSinceElapsedMs: Long = 0L

    @Volatile
    private var lastObservedWifiHandle: Long = 0L

    @Volatile
    private var lastConnectSuccessEpochMs: Long = 0L

    private var pollJob: Job? = null
    private var lanPromoterJob: Job? = null
    private var netObserverJob: Job? = null
    private var ztObserverJob: Job? = null

    private val _profiles = MutableStateFlow<List<RouterProfile>>(emptyList())
    val profilesFlow: StateFlow<List<RouterProfile>> = _profiles.asStateFlow()

    private val _activeProfile = MutableStateFlow<RouterProfile?>(null)
    val activeProfileFlow: StateFlow<RouterProfile?> = _activeProfile.asStateFlow()

    private val _snapshot = MutableStateFlow(SessionSnapshot())
    val snapshot: StateFlow<SessionSnapshot> = _snapshot.asStateFlow()

    fun init(context: Context) {
        val ctx = context.applicationContext
        appContext = ctx
        if (!initialized.compareAndSet(false, true)) {
            return
        }

        PhysicalNetworkMonitor.init(ctx)
        AppZeroTierEngine.initContext(ctx)

        val st = RouterStore(ctx)
        storeRef = st
        val allProfs = st.getProfiles()
        val active = st.getActiveProfile()
        _profiles.value = allProfs
        _activeProfile.value = active
        lastObservedWifiHandle = PhysicalNetworkMonitor.snapshot.value.wifiHandle

        // Pre-hydrate frame-0 snapshot from disk so UI never flashes blank zeros after process kill
        val cachedOv = if (active.token.isNotBlank()) st.getCachedOverview(active.id) else null
        _snapshot.value = SessionSnapshot(
            profileId = active.id,
            channel = ActiveChannel.OFFLINE,
            connecting = active.token.isNotBlank(),
            statusHint = if (active.token.isNotBlank()) buildConnectHint(active, PhysicalNetworkMonitor.snapshot.value) else "",
            overview = cachedOv ?: OverviewState(model = active.title)
        )

        // Prewarm embedded libzt immediately in Application.onCreate (300-600ms head start!)
        if (active.token.isNotBlank()) {
            syncEmbeddedZeroTier(active)
        }

        observePhysicalNetworkChanges()
        observeEmbeddedZeroTierReady()
    }

    private fun requireStore(): RouterStore {
        val st = storeRef
        if (st != null) return st
        val ctx = appContext ?: throw IllegalStateException("RouterSessionEngine not initialized")
        return RouterStore(ctx).also { storeRef = it }
    }

    fun currentProfile(): RouterProfile {
        return _activeProfile.value ?: requireStore().getActiveProfile().also { _activeProfile.value = it }
    }

    fun currentActiveTransport(): ActiveTransport? = activeTransportRef.get()

    fun syncEmbeddedZeroTier(prof: RouterProfile) {
        if (prof.ztEnabled && prof.ztNetworkId.isNotBlank() && prof.ztRouterIp.isNotBlank()) {
            AppZeroTierEngine.ensureActive(prof.ztNetworkId, prof.ztRouterIp, prof.ztRouterPort)
        } else {
            AppZeroTierEngine.leaveNetwork()
        }
    }

    fun setBackgroundPollPaused(paused: Boolean) {
        backgroundPollPaused.set(paused)
    }

    // ======================= LIFECYCLE: DORMANT <-> ACTIVE =======================

    fun onActivityStarted() {
        val count = startedActivities.incrementAndGet()
        if (count == 1) {
            enterActive()
        }
    }

    fun onActivityStopped() {
        val count = startedActivities.decrementAndGet()
        if (count <= 0) {
            startedActivities.set(0)
            enterDormant()
        }
    }

    private fun enterDormant() {
        lifecycle = EngineLifecycle.DORMANT
        dormantSinceElapsedMs = SystemClock.elapsedRealtime()
        pollJob?.cancel()
        pollJob = null
        lanPromoterJob?.cancel()
        lanPromoterJob = null
        // Gracefully close idle Keep-Alive sockets BEFORE OEM tombstone freezes the process
        LuciLocalBridge.closeIdleProxyChannels()
        closeActiveTransport(resetChannelUi = false)
    }

    private fun enterActive() {
        val awayMs = if (dormantSinceElapsedMs > 0L) {
            (SystemClock.elapsedRealtime() - dormantSinceElapsedMs).coerceAtLeast(0L)
        } else 0L
        lifecycle = EngineLifecycle.ACTIVE
        dormantSinceElapsedMs = 0L

        val netSnap = PhysicalNetworkMonitor.refreshNow()
        lastObservedWifiHandle = netSnap.wifiHandle
        if (awayMs >= 5_000L) {
            nonHomeWifiHandles.clear()
        }

        val prof = currentProfile()
        if (prof.token.isBlank()) {
            _snapshot.value = _snapshot.value.copy(
                profileId = prof.id,
                channel = ActiveChannel.OFFLINE,
                connecting = false,
                statusHint = ""
            )
            return
        }

        // Keep last-known overview & show gentle connecting badge only if currently offline or long away
        val cur = _snapshot.value
        if (cur.channel == ActiveChannel.OFFLINE || awayMs >= 2_500L) {
            _snapshot.value = cur.copy(
                connecting = true,
                statusHint = buildConnectHint(prof, netSnap)
            )
        }
        startForegroundLoop(resumeAwayMs = awayMs)
    }

    // ======================= PROFILE MANAGEMENT =======================

    fun syncProfilesFromStore(context: Context? = null, resetTransport: Boolean = false) {
        if (context != null) {
            val ctx = context.applicationContext
            appContext = ctx
            storeRef = RouterStore(ctx)
        }
        val st = requireStore()
        val list = st.getProfiles()
        val active = st.getActiveProfile()
        _profiles.value = list
        _activeProfile.value = active
        if (resetTransport) {
            nonHomeWifiHandles.clear()
            closeActiveTransport(resetChannelUi = true)
            _snapshot.value = SessionSnapshot(
                profileId = active.id,
                channel = ActiveChannel.OFFLINE,
                overview = OverviewState(model = active.title)
            )
        }
    }

    fun reloadAndSwitchProfile(profile: RouterProfile, caps: RouterCapabilities? = null) {
        val st = requireStore()
        _profiles.value = st.getProfiles()
        _activeProfile.value = profile
        nonHomeWifiHandles.clear()
        closeActiveTransport(resetChannelUi = true)
        syncEmbeddedZeroTier(profile)

        val cachedOv = if (profile.token.isNotBlank()) st.getCachedOverview(profile.id) else null
        _snapshot.value = SessionSnapshot(
            profileId = profile.id,
            channel = ActiveChannel.OFFLINE,
            connecting = profile.token.isNotBlank(),
            statusHint = if (profile.token.isNotBlank()) buildConnectHint(profile, PhysicalNetworkMonitor.snapshot.value) else "",
            capabilities = caps ?: _snapshot.value.capabilities,
            overview = cachedOv ?: OverviewState(model = profile.title)
        )
        if (lifecycle == EngineLifecycle.ACTIVE && profile.token.isNotBlank()) {
            startForegroundLoop(resumeAwayMs = 0L)
        }
    }

    fun onProfileDeleted() {
        val st = requireStore()
        val list = st.getProfiles()
        val active = st.getActiveProfile()
        _profiles.value = list
        _activeProfile.value = active
        nonHomeWifiHandles.clear()
        closeActiveTransport(resetChannelUi = true)
        syncEmbeddedZeroTier(active)
        val cachedOv = if (active.token.isNotBlank()) st.getCachedOverview(active.id) else null
        _snapshot.value = SessionSnapshot(
            profileId = active.id,
            channel = ActiveChannel.OFFLINE,
            connecting = active.token.isNotBlank(),
            overview = cachedOv ?: OverviewState(model = active.title)
        )
        if (lifecycle == EngineLifecycle.ACTIVE && active.token.isNotBlank()) {
            startForegroundLoop(resumeAwayMs = 0L)
        }
    }

    fun forceReconnectNow() {
        val prof = currentProfile()
        if (prof.token.isBlank()) return
        nonHomeWifiHandles.clear()
        closeActiveTransport(resetChannelUi = true)
        val netSnap = PhysicalNetworkMonitor.refreshNow()
        _snapshot.value = _snapshot.value.copy(
            channel = ActiveChannel.OFFLINE,
            connecting = true,
            authExpired = false,
            statusHint = buildConnectHint(prof, netSnap)
        )
        startForegroundLoop(resumeAwayMs = 60_000L)
    }

    fun clearAllNewClientsLocally() {
        val cur = _snapshot.value
        _snapshot.value = cur.copy(
            clients = cur.clients.map { if (it.isNew) it.copy(isNew = false) else it },
            overview = cur.overview.copy(newClients = 0)
        )
    }

    fun setClientBlockedLocally(mac: String, blocked: Boolean) {
        val target = mac.trim().uppercase()
        if (target.isBlank()) return
        val cur = _snapshot.value
        val nextClients = cur.clients.map {
            if (it.mac.equals(target, ignoreCase = true)) {
                it.copy(blocked = blocked, isNew = false)
            } else it
        }
        _snapshot.value = cur.copy(
            clients = nextClients,
            overview = cur.overview.copy(newClients = nextClients.count { it.isNew })
        )
    }

    fun refreshClientsAndPluginsNow(forceClients: Boolean = false, refreshPlugins: Boolean = false) {
        val prof = currentProfile()
        if (prof.token.isBlank()) return
        engineScope.launch {
            if (forceClients) {
                runCatching {
                    val cl = ZwrtApiClient.fetchClients(prof, forceRefresh = true)
                    val curSnap = _snapshot.value
                    val newCnt = cl.count { it.isNew }
                    _snapshot.value = curSnap.copy(
                        clients = cl,
                        overview = curSnap.overview.copy(newClients = newCnt)
                    )
                    appContext?.let { StrangerNotifier.checkAndNotify(it, requireStore(), cl) }
                }
            }
            if (refreshPlugins) {
                runCatching {
                    val pl = ZwrtApiClient.fetchPlugins(prof)
                    _snapshot.value = _snapshot.value.copy(plugins = pl)
                }
            }
        }
    }

    // ======================= REACTIVE NETWORK & ZEROTIER OBSERVERS =======================

    private fun observePhysicalNetworkChanges() {
        netObserverJob?.cancel()
        netObserverJob = engineScope.launch {
            PhysicalNetworkMonitor.snapshot.collectLatest { netSnap ->
                val prevWifi = lastObservedWifiHandle
                lastObservedWifiHandle = netSnap.wifiHandle
                if (lifecycle != EngineLifecycle.ACTIVE) return@collectLatest
                val prof = currentProfile()
                if (prof.token.isBlank()) return@collectLatest

                val curTr = activeTransportRef.get()
                when {
                    // Case 1: Physical Wi-Fi appeared or switched to a different Wi-Fi AP/network!
                    netSnap.hasWifi && netSnap.wifiHandle != prevWifi -> {
                        if (curTr != null && curTr.channel == ActiveChannel.LAN && curTr.wifiHandle != netSnap.wifiHandle) {
                            // Switched from one Wi-Fi to another -> drop old LAN socket & re-probe cleanly
                            closeActiveTransport(resetChannelUi = false)
                            startForegroundLoop(resumeAwayMs = 0L)
                        } else if (curTr != null && curTr.channel != ActiveChannel.LAN) {
                            // Walking home while connected over ZeroTier / DDNS!
                            // Launch Make-Before-Break LAN Promoter WITHOUT interrupting ZeroTier!
                            launchLanPromoter(prof, netSnap)
                        } else if (curTr == null) {
                            // Currently offline -> immediately reconnect on new Wi-Fi
                            startForegroundLoop(resumeAwayMs = 0L)
                        }
                    }

                    // Case 2: Physical Wi-Fi was lost (walked out the door onto 5G)!
                    !netSnap.hasWifi && prevWifi != 0L -> {
                        lanPromoterJob?.cancel()
                        if (curTr != null && curTr.channel == ActiveChannel.LAN) {
                            // Instant 0ms failover from dead LAN -> ZeroTier/WAN
                            closeActiveTransport(resetChannelUi = false)
                            _snapshot.value = _snapshot.value.copy(
                                connecting = true,
                                statusHint = "已离开局域网，正在无缝切换异地通道..."
                            )
                            startForegroundLoop(resumeAwayMs = 3_000L)
                        } else if (curTr == null && netSnap.hasAnyInternet) {
                            startForegroundLoop(resumeAwayMs = 3_000L)
                        }
                    }

                    // Case 3: Internet returned after total outage (e.g. Airplane mode / elevator)
                    curTr == null && netSnap.hasAnyInternet && !_snapshot.value.connecting -> {
                        startForegroundLoop(resumeAwayMs = 3_000L)
                    }
                }
            }
        }
    }

    private fun observeEmbeddedZeroTierReady() {
        ztObserverJob?.cancel()
        ztObserverJob = engineScope.launch {
            var prevPhase = AppZeroTierEngine.status.value.phase
            AppZeroTierEngine.status.collectLatest { st ->
                val becameReady = (st.phase == "READY" && prevPhase != "READY")
                prevPhase = st.phase
                if (becameReady &&
                    lifecycle == EngineLifecycle.ACTIVE &&
                    activeTransportRef.get() == null &&
                    !_snapshot.value.connecting
                ) {
                    val prof = currentProfile()
                    if (prof.token.isNotBlank() && prof.ztEnabled) {
                        startForegroundLoop(resumeAwayMs = 0L)
                    }
                }
            }
        }
    }

    // ======================= MAKE-BEFORE-BREAK LAN PROMOTER (ZT -> LAN) =======================

    /**
     * Runs silently in the background when the user connects to a physical Wi-Fi while already
     * online via ZeroTier / Remote. Never interrupts the active ZeroTier session!
     * Retries at +200ms, +1200ms, +3000ms to survive home Wi-Fi DHCP/ARP warmup.
     * If verified (HTTP 200 + matching router_id), atomically promotes activeTransport to LAN.
     * If all 3 attempts fail or hit foreign router (401/mismatch), caches wifiHandle as non-home.
     */
    private fun launchLanPromoter(profile: RouterProfile, initialNet: PhysicalNetSnapshot) {
        val wifiHandle = initialNet.wifiHandle
        if (wifiHandle == 0L || wifiHandle in nonHomeWifiHandles) return
        lanPromoterJob?.cancel()
        lanPromoterJob = engineScope.launch {
            val delays = longArrayOf(200L, 1000L, 1800L)
            for (waitMs in delays) {
                delay(waitMs)
                if (!isActive || lifecycle != EngineLifecycle.ACTIVE) return@launch
                if (activeTransportRef.get()?.channel == ActiveChannel.LAN) return@launch
                val latestProf = currentProfile()
                if (latestProf.id != profile.id || latestProf.token.isBlank()) return@launch
                val snap = PhysicalNetworkMonitor.refreshNow()
                val wifiNet = snap.wifiNetwork ?: return@launch
                if (snap.wifiHandle != wifiHandle) return@launch

                val res = probeLanCandidatesOnWifi(latestProf, wifiNet, snap)
                if (res is VerifyResult.Verified) {
                    // Make-Before-Break: new LAN Keep-Alive socket is ALREADY verified & hydrated!
                    promoteActiveTransport(latestProf, res)
                    return@launch
                }
            }
            // Confirmed foreign Wi-Fi (e.g. office / Starbucks): stop probing until Wi-Fi changes
            nonHomeWifiHandles.add(wifiHandle)
        }
    }

    // ======================= FOREGROUND SESSION LOOP =======================

    private fun startForegroundLoop(resumeAwayMs: Long) {
        pollJob?.cancel()
        pollJob = engineScope.launch {
            var pendingResumeMs = resumeAwayMs
            var tick = 0
            var consecutiveOffline = 0

            while (isActive && lifecycle == EngineLifecycle.ACTIVE) {
                val prof = currentProfile()
                if (prof.token.isBlank()) {
                    _snapshot.value = _snapshot.value.copy(
                        channel = ActiveChannel.OFFLINE,
                        connecting = false,
                        statusHint = ""
                    )
                    delay(2000)
                    continue
                }

                val curTr = activeTransportRef.get()
                if (curTr == null || curTr.profileId != prof.id) {
                    val away = pendingResumeMs
                    pendingResumeMs = -1L
                    val netSnap = PhysicalNetworkMonitor.refreshNow()
                    _snapshot.value = _snapshot.value.copy(
                        connecting = true,
                        statusHint = buildConnectHint(prof, netSnap)
                    )
                    val outcome = connectHappyEyeballs(prof, away)
                    when (outcome) {
                        is VerifyResult.Verified -> {
                            consecutiveOffline = 0
                            tick = 1
                            // If we landed on ZT/Remote while on an unverified physical Wi-Fi (e.g. DHCP still settling),
                            // schedule background Make-Before-Break LAN promotion!
                            val postNet = PhysicalNetworkMonitor.snapshot.value
                            if (outcome.transport.channel != ActiveChannel.LAN &&
                                postNet.hasWifi &&
                                postNet.wifiHandle !in nonHomeWifiHandles
                            ) {
                                launchLanPromoter(currentProfile(), postNet)
                            }
                        }
                        is VerifyResult.AuthExpired -> {
                            _snapshot.value = _snapshot.value.copy(
                                channel = ActiveChannel.OFFLINE,
                                connecting = false,
                                authExpired = true,
                                statusHint = "路由器登录凭证已失效，请重新验证密码"
                            )
                            return@launch
                        }
                        else -> {
                            consecutiveOffline++
                            val hasNet = PhysicalNetworkMonitor.refreshNow().hasAnyInternet
                            _snapshot.value = _snapshot.value.copy(
                                channel = ActiveChannel.OFFLINE,
                                connecting = false,
                                statusHint = if (!hasNet) "手机当前无网络连接，恢复后将自动直连" else ""
                            )
                            if (hasNet && prof.ztEnabled && consecutiveOffline % 3 == 0) {
                                pendingResumeMs = 60_000L
                            }
                        }
                    }
                } else {
                    if (backgroundPollPaused.get()) {
                        // LuCI WebView is active — yield 5G/ZeroTier bandwidth & avoid false overview timeout drops
                        delay(1500)
                        continue
                    }
                    // Steady-state Keep-Alive polling over the already-open active channel (0 handshakes!)
                    try {
                        val ovJson = executeJsonInternal(prof, "GET", "/v1/overview", null, timeoutMs = 4500)
                        val ov = ZwrtApiClient.parseOverview(ovJson)
                        val activeNow = activeTransportRef.get()
                        _snapshot.value = _snapshot.value.copy(
                            channel = activeNow?.channel ?: _snapshot.value.channel,
                            connecting = false,
                            authExpired = false,
                            statusHint = "",
                            overview = ov
                        )
                        if (tick % 5 == 0) {
                            requireStore().saveCachedOverview(prof.id, ov)
                        }
                        if (tick % 3 == 0) {
                            runCatching {
                                val cl = ZwrtApiClient.fetchClients(prof, forceRefresh = false)
                                _snapshot.value = _snapshot.value.copy(clients = cl)
                                appContext?.let { StrangerNotifier.checkAndNotify(it, requireStore(), cl) }
                            }
                        }
                        if (tick % 6 == 0) {
                            runCatching {
                                val pl = ZwrtApiClient.fetchPlugins(prof)
                                _snapshot.value = _snapshot.value.copy(plugins = pl)
                            }
                        }
                        tick++
                        consecutiveOffline = 0
                    } catch (ce: CancellationException) {
                        throw ce
                    } catch (_: SecurityException) {
                        closeActiveTransport(resetChannelUi = true)
                        _snapshot.value = _snapshot.value.copy(
                            channel = ActiveChannel.OFFLINE,
                            connecting = false,
                            authExpired = true,
                            statusHint = "路由器登录凭证已失效，请重新验证密码"
                        )
                        return@launch
                    } catch (_: Exception) {
                        // Active transport died -> drop & immediately re-enter Happy Eyeballs next loop!
                        closeActiveTransport(resetChannelUi = true)
                        consecutiveOffline++
                        pendingResumeMs = 3_000L
                    }
                }

                val nextDelayMs = when {
                    activeTransportRef.get() != null -> 2200L
                    consecutiveOffline <= 2 -> 1200L
                    consecutiveOffline <= 5 -> 2500L
                    else -> 4000L
                }
                delay(nextDelayMs)
            }
        }
    }

    // ======================= HAPPY EYEBALLS CONNECT & VERIFY =======================

    /**
     * Ensures an authenticated Keep-Alive transport is open for [profile] (works identically for
     * foreground UI, cold-started Widgets, and Quick Settings Tiles!).
     */
    suspend fun ensureConnected(
        profile: RouterProfile,
        forceReconnect: Boolean = false,
        resumeAwayMs: Long = -1L
    ): ActiveTransport? {
        val existing = activeTransportRef.get()
        if (!forceReconnect && existing != null && existing.profileId == profile.id && existing.http.isWarm()) {
            return existing
        }
        val res = connectHappyEyeballs(profile, resumeAwayMs)
        return (res as? VerifyResult.Verified)?.transport
    }

    private suspend fun connectHappyEyeballs(profile: RouterProfile, resumeAwayMs: Long): VerifyResult =
        withContext(Dispatchers.IO) {
            connectMutex.withLock {
                val existing = activeTransportRef.get()
                val now = System.currentTimeMillis()
                if (existing != null && existing.profileId == profile.id && (now - lastConnectSuccessEpochMs) < 700L) {
                    return@withLock VerifyResult.Verified(existing, BootstrapPayload(), _snapshot.value.latencyMs)
                }

                val hasZt = profile.ztEnabled && profile.ztNetworkId.isNotBlank() && profile.ztRouterIp.isNotBlank()
                val hasWan = profile.remoteUrl.isNotBlank()

                if (hasZt) {
                    if (resumeAwayMs >= 0L) {
                        AppZeroTierEngine.onAppForegroundResumeSync(
                            pausedDurationMs = resumeAwayMs,
                            networkIdHex = profile.ztNetworkId,
                            routerIp = profile.ztRouterIp,
                            routerPort = profile.ztRouterPort
                        )
                    } else {
                        AppZeroTierEngine.ensureActiveSync(profile.ztNetworkId, profile.ztRouterIp, profile.ztRouterPort)
                    }
                }

                val netSnap = PhysicalNetworkMonitor.refreshNow()
                val canTryLan = netSnap.hasWifi && netSnap.wifiHandle !in nonHomeWifiHandles
                val wifiNet = netSnap.wifiNetwork

                // Fast path: cellular-only or verified foreign Wi-Fi -> skip LAN completely (0ms wasted!)
                if (!canTryLan || wifiNet == null) {
                    if (!hasZt && !hasWan) {
                        // Even if only LAN was configured, try saved lanUrl once as last resort
                        if (profile.lanUrl.isNotBlank()) {
                            val r = verifySingleEndpoint(profile, ActiveChannel.LAN, profile.lanUrl, null, 0L, 900, 1500)
                            if (r is VerifyResult.Verified) {
                                promoteActiveTransport(profile, r)
                            }
                            return@withLock r
                        }
                        return@withLock VerifyResult.Unreachable("no transport available")
                    }
                    val remoteRes = raceRemoteChannels(profile, hasZt, hasWan)
                    if (remoteRes is VerifyResult.Verified) {
                        promoteActiveTransport(profile, remoteRes)
                    }
                    return@withLock remoteRes
                }

                // RFC 8305 Happy Eyeballs:
                // t = 0ms: probe Physical Wi-Fi LAN (takes 5-25ms at home!)
                // t = +250ms: if LAN hasn't won yet AND remote/ZT exists, launch remote race in parallel!
                val winner = CompletableDeferred<VerifyResult>()
                val lanFinishedNoMatch = AtomicBoolean(false)
                val wrongRouterSeen = AtomicBoolean(false)
                val authExpiredSeen = AtomicBoolean(false)
                val remaining = AtomicInteger(1 + if (hasZt || hasWan) 1 else 0)
                val inFlightChannels = Collections.synchronizedList(mutableListOf<PersistentHttpChannel>())

                val lanJob = engineScope.launch {
                    try {
                        val r = probeLanCandidatesOnWifi(profile, wifiNet, netSnap, inFlightChannels)
                        when (r) {
                            is VerifyResult.Verified -> winner.complete(r)
                            is VerifyResult.WrongRouter -> {
                                wrongRouterSeen.set(true)
                                lanFinishedNoMatch.set(true)
                            }
                            is VerifyResult.AuthExpired -> {
                                authExpiredSeen.set(true)
                                lanFinishedNoMatch.set(true)
                            }
                            else -> lanFinishedNoMatch.set(true)
                        }
                    } catch (_: Exception) {
                        lanFinishedNoMatch.set(true)
                    } finally {
                        if (remaining.decrementAndGet() == 0) {
                            winner.complete(
                                if (authExpiredSeen.get()) VerifyResult.AuthExpired
                                else VerifyResult.Unreachable("all channels unreachable")
                            )
                        }
                    }
                }

                val remoteJob = if (hasZt || hasWan) {
                    engineScope.launch {
                        try {
                            // Wait up to 250ms head start for LAN (breaks early if LAN finishes fast!)
                            var waited = 0L
                            while (waited < 250L && !lanFinishedNoMatch.get() && !winner.isCompleted) {
                                delay(25)
                                waited += 25L
                            }
                            if (winner.isCompleted) return@launch
                            val r = raceRemoteChannels(profile, hasZt, hasWan, inFlightChannels)
                            when (r) {
                                is VerifyResult.Verified -> winner.complete(r)
                                is VerifyResult.AuthExpired -> authExpiredSeen.set(true)
                                else -> {}
                            }
                        } catch (_: Exception) {
                        } finally {
                            if (remaining.decrementAndGet() == 0) {
                                winner.complete(
                                    if (authExpiredSeen.get()) VerifyResult.AuthExpired
                                    else VerifyResult.Unreachable("all channels unreachable")
                                )
                            }
                        }
                    }
                } else null

                val chosen = try {
                    winner.await()
                } finally {
                    lanJob.cancel()
                    remoteJob?.cancel()
                }

                val winnerHttp = (chosen as? VerifyResult.Verified)?.transport?.http
                synchronized(inFlightChannels) {
                    for (ch in inFlightChannels) {
                        if (ch !== winnerHttp) {
                            runCatching { ch.abortAndClose() }
                        }
                    }
                    inFlightChannels.clear()
                }

                if (chosen is VerifyResult.Verified) {
                    promoteActiveTransport(profile, chosen)
                    // Only blacklist this Wi-Fi immediately if a foreign router explicitly answered;
                    // otherwise let launchLanPromoter confirm across DHCP/ARP warmup retries.
                    if (chosen.transport.channel != ActiveChannel.LAN && wrongRouterSeen.get()) {
                        nonHomeWifiHandles.add(netSnap.wifiHandle)
                    }
                }
                chosen
            }
        }

    private suspend fun probeLanCandidatesOnWifi(
        profile: RouterProfile,
        wifiNet: Network,
        netSnap: PhysicalNetSnapshot,
        trackChannels: MutableList<PersistentHttpChannel>? = null
    ): VerifyResult {
        val tried = LinkedHashSet<String>()
        val directCandidates = LinkedHashSet<String>()

        if (profile.lanUrl.isNotBlank()) {
            directCandidates.add(RouterStore.normalizeEndpoint(profile.lanUrl, false))
        }
        if (netSnap.wifiGatewayIp.isNotBlank()) {
            directCandidates.add("http://${netSnap.wifiGatewayIp}:9088")
        }

        var sawAuthExpired = false
        var sawWrongRouter = false

        // Pass 1: Direct known LAN URL & current DHCP gateway on physical Wi-Fi
        for (url in directCandidates) {
            tried.add(url)
            val res = verifySingleEndpoint(profile, ActiveChannel.LAN, url, wifiNet, netSnap.wifiHandle, 700, 1400, trackChannels)
            when (res) {
                is VerifyResult.Verified -> return res
                is VerifyResult.WrongRouter -> sawWrongRouter = true
                is VerifyResult.AuthExpired -> sawAuthExpired = true
                else -> {}
            }
        }

        // Pass 2: Physical-Wi-Fi-bound UDP :9089 subnet broadcast discovery (handles AP / secondary router / changed IP!)
        val discovered = PhysicalNetworkMonitor.discoverUdpOnWifi(
            wifiNet = wifiNet,
            broadcastIp = netSnap.wifiBroadcastIp,
            expectedRouterId = profile.routerId,
            listenMs = 360L
        )
        // Prioritize exact router_id match first
        val sortedDisc = discovered.sortedBy { if (profile.routerId.isNotBlank() && it.routerId == profile.routerId) 0 else 1 }
        for (dev in sortedDisc) {
            if (profile.routerId.isNotBlank() && dev.routerId.isNotBlank() && dev.routerId != profile.routerId) {
                sawWrongRouter = true
                continue
            }
            val url = "http://${dev.ip}:${dev.httpPort}"
            if (!tried.add(url)) continue
            val res = verifySingleEndpoint(profile, ActiveChannel.LAN, url, wifiNet, netSnap.wifiHandle, 700, 1400, trackChannels)
            when (res) {
                is VerifyResult.Verified -> return res
                is VerifyResult.WrongRouter -> sawWrongRouter = true
                is VerifyResult.AuthExpired -> sawAuthExpired = true
                else -> {}
            }
        }

        return when {
            sawAuthExpired && !profile.ztEnabled && profile.remoteUrl.isBlank() -> VerifyResult.AuthExpired
            sawWrongRouter -> VerifyResult.WrongRouter
            else -> VerifyResult.Unreachable("no matching router on wifi")
        }
    }

    private suspend fun raceRemoteChannels(
        profile: RouterProfile,
        hasZt: Boolean,
        hasWan: Boolean,
        parentTrack: MutableList<PersistentHttpChannel>? = null
    ): VerifyResult {
        if (!hasZt && !hasWan) return VerifyResult.Unreachable("no remote channels")
        val winner = CompletableDeferred<VerifyResult>()
        val remaining = AtomicInteger((if (hasZt) 1 else 0) + (if (hasWan) 1 else 0))
        val authExpiredSeen = AtomicBoolean(false)
        val localTrack = Collections.synchronizedList(mutableListOf<PersistentHttpChannel>())

        val ztJob = if (hasZt) {
            engineScope.launch {
                try {
                    val ztUrl = AppZeroTierEngine.awaitReadyBridgeBaseUrl(5500L)
                    if (!ztUrl.isNullOrBlank()) {
                        val r = verifySingleEndpoint(profile, ActiveChannel.ZEROTIER, ztUrl, null, 0L, 10000, 7000, localTrack)
                        when (r) {
                            is VerifyResult.Verified -> winner.complete(r)
                            is VerifyResult.AuthExpired -> authExpiredSeen.set(true)
                            else -> {}
                        }
                    }
                } catch (_: Exception) {
                } finally {
                    if (remaining.decrementAndGet() == 0) {
                        winner.complete(
                            if (authExpiredSeen.get()) VerifyResult.AuthExpired
                            else VerifyResult.Unreachable("remote unreachable")
                        )
                    }
                }
            }
        } else null

        val wanJob = if (hasWan) {
            engineScope.launch {
                try {
                    val r = verifySingleEndpoint(profile, ActiveChannel.REMOTE, profile.remoteUrl, null, 0L, 3000, 4000, localTrack)
                    when (r) {
                        is VerifyResult.Verified -> winner.complete(r)
                        is VerifyResult.AuthExpired -> authExpiredSeen.set(true)
                        else -> {}
                    }
                } catch (_: Exception) {
                } finally {
                    if (remaining.decrementAndGet() == 0) {
                        winner.complete(
                            if (authExpiredSeen.get()) VerifyResult.AuthExpired
                            else VerifyResult.Unreachable("remote unreachable")
                        )
                    }
                }
            }
        } else null

        var resolved: VerifyResult? = null
        val chosen = try {
            winner.await().also { resolved = it }
        } finally {
            ztJob?.cancel()
            wanJob?.cancel()
            val winHttp = (resolved as? VerifyResult.Verified)?.transport?.http
            synchronized(localTrack) {
                for (ch in localTrack) {
                    if (ch !== winHttp) {
                        runCatching { ch.abortAndClose() }
                    } else if (parentTrack != null) {
                        parentTrack.add(ch)
                    }
                }
            }
        }
        return chosen
    }

    private fun verifySingleEndpoint(
        profile: RouterProfile,
        channel: ActiveChannel,
        baseUrl: String,
        wifiNet: Network?,
        wifiHandle: Long,
        connectTimeoutMs: Int,
        readTimeoutMs: Int,
        trackChannels: MutableList<PersistentHttpChannel>? = null
    ): VerifyResult {
        val ep = HttpEndpoint.parse(baseUrl) ?: return VerifyResult.Unreachable("invalid url")
        val http = PersistentHttpChannel(ep, wifiNet, wifiHandle)
        trackChannels?.add(http)
        return try {
            val transportHdr = PhysicalNetworkMonitor.snapshot.value.transportHeader
            val resp = http.execute(
                method = "GET",
                path = "/v1/bootstrap",
                token = profile.token,
                bodyBytes = null,
                connectTimeoutMs = connectTimeoutMs,
                readTimeoutMs = readTimeoutMs,
                transportHeader = transportHdr,
                keepAlive = true
            )
            when (resp.statusCode) {
                200 -> {
                    val json = JSONObject(resp.bodyString())
                    if (!json.optBoolean("ok", false)) {
                        http.abortAndClose()
                        return VerifyResult.Unreachable("bootstrap ok=false")
                    }
                    val boot = ZwrtApiClient.parseBootstrap(json)
                    if (profile.routerId.isNotBlank() && boot.routerId.isNotBlank() && boot.routerId != profile.routerId) {
                        http.abortAndClose()
                        return VerifyResult.WrongRouter
                    }
                    val tr = ActiveTransport(
                        profileId = profile.id,
                        channel = channel,
                        baseUrl = ep.baseUrl,
                        http = http,
                        wifiNetwork = wifiNet,
                        wifiHandle = wifiHandle
                    )
                    VerifyResult.Verified(tr, boot, resp.elapsedMs)
                }
                404 -> {
                    // Backward-compat fallback if talking to an older zwrt-agentd v1.0.0 without /v1/bootstrap
                    val ovResp = http.execute(
                        method = "GET",
                        path = "/v1/overview",
                        token = profile.token,
                        bodyBytes = null,
                        connectTimeoutMs = connectTimeoutMs,
                        readTimeoutMs = readTimeoutMs,
                        transportHeader = transportHdr,
                        keepAlive = true
                    )
                    if (ovResp.statusCode == 200) {
                        val ovJson = JSONObject(ovResp.bodyString())
                        val ov = ZwrtApiClient.parseOverview(ovJson)
                        val boot = BootstrapPayload(
                            routerId = ovJson.optString("router_id"),
                            descriptor = RouterDescriptor(
                                routerId = ovJson.optString("router_id"),
                                model = ov.model,
                                hostname = ov.hostname,
                                lanIp = ov.lanIp
                            ),
                            overview = ov
                        )
                        val tr = ActiveTransport(profile.id, channel, ep.baseUrl, http, wifiNet, wifiHandle)
                        VerifyResult.Verified(tr, boot, ovResp.elapsedMs)
                    } else if (ovResp.statusCode == 401) {
                        http.abortAndClose()
                        classify401(profile, channel, ep.baseUrl)
                    } else {
                        http.abortAndClose()
                        VerifyResult.Unreachable("HTTP ${ovResp.statusCode}")
                    }
                }
                401 -> {
                    http.abortAndClose()
                    classify401(profile, channel, ep.baseUrl)
                }
                else -> {
                    http.abortAndClose()
                    VerifyResult.Unreachable("HTTP ${resp.statusCode}")
                }
            }
        } catch (e: Exception) {
            http.abortAndClose()
            VerifyResult.Unreachable(e.message ?: e.javaClass.simpleName)
        }
    }

    /**
     * Critical anti-false-logout rule:
     * A 401 received while probing a LAN IP on an unknown Wi-Fi (when ZT/WAN is configured or the
     * IP differs from a known verified LAN) means "different router on same subnet", NOT expired login!
     */
    private fun classify401(profile: RouterProfile, channel: ActiveChannel, probedBaseUrl: String): VerifyResult {
        if (channel == ActiveChannel.LAN) {
            val hasOtherPath = profile.ztEnabled || profile.remoteUrl.isNotBlank()
            val isUnknownLan = profile.lanUrl.isBlank() ||
                RouterStore.normalizeEndpoint(profile.lanUrl, false) != probedBaseUrl
            if (hasOtherPath || isUnknownLan) {
                return VerifyResult.WrongRouter
            }
        }
        return VerifyResult.AuthExpired
    }

    private fun promoteActiveTransport(profile: RouterProfile, verified: VerifyResult.Verified) {
        val prev = activeTransportRef.getAndSet(verified.transport)
        lastConnectSuccessEpochMs = System.currentTimeMillis()
        if (prev != null && prev.http !== verified.transport.http) {
            // Make-Before-Break: close old transport ONLY AFTER new verified transport is live!
            engineScope.launch {
                runCatching { prev.http.abortAndClose() }
            }
        }

        // Auto-learn & persist RouterDescriptor (routerId, actual br-lan IP, ZeroTier info!)
        val st = requireStore()
        val verifiedLan = if (verified.transport.channel == ActiveChannel.LAN) verified.transport.baseUrl else ""
        val merged = st.mergeDescriptor(profile.id, verified.bootstrap.descriptor, verifiedLan)
        if (merged != null) {
            _profiles.value = st.getProfiles()
            if (_activeProfile.value?.id == merged.id) {
                _activeProfile.value = merged
            }
        }
        if (verified.bootstrap.overview.model.isNotBlank()) {
            st.saveCachedOverview(profile.id, verified.bootstrap.overview)
        }

        val cur = _snapshot.value
        val boot = verified.bootstrap
        _snapshot.value = cur.copy(
            profileId = profile.id,
            channel = verified.transport.channel,
            latencyMs = verified.latencyMs,
            connecting = false,
            statusHint = "",
            authExpired = false,
            hydrated = true,
            descriptor = if (boot.descriptor.routerId.isNotBlank() || boot.descriptor.lanIp.isNotBlank()) boot.descriptor else cur.descriptor,
            capabilities = if (boot.routerId.isNotBlank() || boot.overview.uptimeText != "-") boot.capabilities else cur.capabilities,
            overview = if (boot.overview.uptimeText != "-" || boot.overview.model != "ZWRT Router") boot.overview else cur.overview,
            clients = if (boot.clients.isNotEmpty() || cur.profileId != profile.id) boot.clients else cur.clients,
            plugins = if (boot.plugins.isNotEmpty() || cur.profileId != profile.id) boot.plugins else cur.plugins
        )

        if (boot.clients.isNotEmpty()) {
            appContext?.let { StrangerNotifier.checkAndNotify(it, st, boot.clients) }
        }
        ZwrtApiClient.lastProbeMs = verified.latencyMs
        ZwrtApiClient.cachedChannel = verified.transport.channel
        ZwrtApiClient.cachedBaseUrl = verified.transport.baseUrl
    }

    private fun closeActiveTransport(resetChannelUi: Boolean) {
        val prev = activeTransportRef.getAndSet(null)
        if (prev != null) {
            runCatching { prev.http.abortAndClose() }
        }
        if (resetChannelUi) {
            _snapshot.value = _snapshot.value.copy(channel = ActiveChannel.OFFLINE)
            ZwrtApiClient.cachedChannel = ActiveChannel.OFFLINE
            ZwrtApiClient.cachedBaseUrl = ""
        }
    }

    // ======================= UNIFIED REQUEST EXECUTION WITH SPECULATIVE FAILOVER =======================

    suspend fun requestJson(
        profile: RouterProfile,
        path: String,
        method: String = "GET",
        bodyObj: JSONObject? = null,
        timeoutMs: Int = 6000
    ): JSONObject = withContext(Dispatchers.IO) {
        executeJsonInternal(profile, method, path, bodyObj, timeoutMs)
    }

    private suspend fun executeJsonInternal(
        profile: RouterProfile,
        method: String,
        path: String,
        bodyObj: JSONObject?,
        timeoutMs: Int
    ): JSONObject {
        val bodyBytes = bodyObj?.toString()?.toByteArray(Charsets.UTF_8)
        val transportHdr = PhysicalNetworkMonitor.snapshot.value.transportHeader

        // Ensure we have a live verified transport (also works seamlessly for cold Widgets/QuickTiles!)
        var tr = activeTransportRef.get()
        if (tr == null || tr.profileId != profile.id) {
            tr = ensureConnected(profile, forceReconnect = false, resumeAwayMs = 0L)
                ?: throw IOException("暂未连接到路由器")
        }

        // Speculative Failover for GET on LAN (handles elevator / ghost Wi-Fi with 0ms error UI!):
        val canSpeculate = method == "GET" &&
            tr.channel == ActiveChannel.LAN &&
            (profile.ztEnabled || profile.remoteUrl.isNotBlank())

        if (canSpeculate) {
            return executeGetWithSpeculativeFailover(profile, tr, path, timeoutMs, transportHdr)
        }

        // Standard Keep-Alive execution with transparent 1x reconnect retry on broken transport
        return try {
            val resp = tr.http.execute(
                method = method,
                path = path,
                token = profile.token,
                bodyBytes = bodyBytes,
                connectTimeoutMs = if (tr.channel == ActiveChannel.LAN) 1000 else 8000,
                readTimeoutMs = timeoutMs,
                transportHeader = transportHdr,
                keepAlive = true
            )
            parseCheckedJsonResponse(resp)
        } catch (e: SecurityException) {
            throw e
        } catch (e: Exception) {
            // Transport died mid-session -> re-establish via Happy Eyeballs and retry once
            if (activeTransportRef.compareAndSet(tr, null)) {
                runCatching { tr.http.abortAndClose() }
            }
            val fresh = ensureConnected(profile, forceReconnect = true, resumeAwayMs = 5_000L)
                ?: throw e
            val resp = fresh.http.execute(
                method = method,
                path = path,
                token = profile.token,
                bodyBytes = bodyBytes,
                connectTimeoutMs = if (fresh.channel == ActiveChannel.LAN) 1000 else 8000,
                readTimeoutMs = timeoutMs,
                transportHeader = transportHdr,
                keepAlive = true
            )
            parseCheckedJsonResponse(resp)
        }
    }

    private suspend fun executeGetWithSpeculativeFailover(
        profile: RouterProfile,
        lanTr: ActiveTransport,
        path: String,
        timeoutMs: Int,
        transportHdr: String
    ): JSONObject {
        val result = CompletableDeferred<Result<JSONObject>>()
        val lanDone = AtomicBoolean(false)
        val remaining = AtomicInteger(2)

        val lanJob = engineScope.launch {
            var lanErr: Exception? = null
            try {
                val resp = lanTr.http.execute(
                    method = "GET",
                    path = path,
                    token = profile.token,
                    bodyBytes = null,
                    connectTimeoutMs = 900,
                    readTimeoutMs = timeoutMs,
                    transportHeader = transportHdr,
                    keepAlive = true
                )
                val json = parseCheckedJsonResponse(resp)
                result.complete(Result.success(json))
            } catch (e: Exception) {
                lanErr = e
                lanDone.set(true)
                if (e is SecurityException) {
                    result.complete(Result.failure(e))
                }
            } finally {
                if (remaining.decrementAndGet() == 0 && !result.isCompleted) {
                    result.complete(Result.failure(lanErr ?: IOException("局域网与异地通道均不可达")))
                }
            }
        }

        val hedgeJob = engineScope.launch {
            var hedgeErr: Exception? = null
            try {
                // Wait up to 650ms for LAN (normal home LAN answers in 2-25ms); break early if LAN threw!
                var waited = 0L
                while (waited < 650L && !lanDone.get() && !result.isCompleted) {
                    delay(25)
                    waited += 25L
                }
                if (result.isCompleted) return@launch

                // LAN stalled (>650ms) or errored -> speculatively failover onto ZT/WAN right now!
                val hasZt = profile.ztEnabled && profile.ztNetworkId.isNotBlank() && profile.ztRouterIp.isNotBlank()
                val hasWan = profile.remoteUrl.isNotBlank()
                if (hasZt) {
                    AppZeroTierEngine.ensureActiveSync(profile.ztNetworkId, profile.ztRouterIp, profile.ztRouterPort)
                }
                val remRes = raceRemoteChannels(profile, hasZt, hasWan)
                if (result.isCompleted) {
                    (remRes as? VerifyResult.Verified)?.transport?.http?.abortAndClose()
                    return@launch
                }
                when (remRes) {
                    is VerifyResult.Verified -> {
                        promoteActiveTransport(profile, remRes)
                        try {
                            val resp = remRes.transport.http.execute(
                                method = "GET",
                                path = path,
                                token = profile.token,
                                bodyBytes = null,
                                connectTimeoutMs = 8000,
                                readTimeoutMs = timeoutMs,
                                transportHeader = PhysicalNetworkMonitor.snapshot.value.transportHeader,
                                keepAlive = true
                            )
                            result.complete(Result.success(parseCheckedJsonResponse(resp)))
                        } catch (e: Exception) {
                            hedgeErr = e
                            result.complete(Result.failure(e))
                        }
                    }
                    is VerifyResult.AuthExpired -> result.complete(Result.failure(SecurityException("登录凭证已失效或未认证")))
                    else -> {
                        hedgeErr = IOException("局域网与异地通道均不可达")
                    }
                }
            } catch (e: Exception) {
                hedgeErr = e
            } finally {
                if (remaining.decrementAndGet() == 0 && !result.isCompleted) {
                    result.complete(Result.failure(hedgeErr ?: IOException("局域网与异地通道均不可达")))
                }
            }
        }

        return try {
            result.await().getOrThrow()
        } finally {
            lanJob.cancel()
            hedgeJob.cancel()
        }
    }

    private fun parseCheckedJsonResponse(resp: RawHttpResponse): JSONObject {
        if (resp.statusCode == 401) {
            throw SecurityException("登录凭证已失效或未认证")
        }
        val txt = resp.bodyString()
        val json = JSONObject(txt)
        if (resp.statusCode !in 200..299 && !json.optBoolean("ok", false)) {
            throw IllegalStateException(json.optString("error", "HTTP ${resp.statusCode}"))
        }
        return json
    }

    private fun buildConnectHint(prof: RouterProfile, netSnap: PhysicalNetSnapshot): String = when {
        netSnap.hasWifi && netSnap.wifiHandle !in nonHomeWifiHandles -> "正在优先尝试局域网直连..."
        prof.ztEnabled && prof.ztNetworkId.isNotBlank() -> "正在通过内置 ZeroTier 自动直连..."
        prof.remoteUrl.isNotBlank() -> "正在自动连接异地通道..."
        else -> "正在自动连接路由器..."
    }
}
