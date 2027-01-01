package com.zwrt.mobile.net

import android.content.Context
import com.zerotier.sockets.ZeroTierEventListener
import com.zerotier.sockets.ZeroTierNative
import com.zerotier.sockets.ZeroTierNode
import com.zerotier.sockets.ZeroTierStreamBridge
import com.zerotier.sockets.ZeroTierUdpBeacon
import com.zwrt.mobile.model.DiscoveredRouter
import com.zwrt.mobile.model.EmbeddedZtStatus
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.withContext
import org.json.JSONObject
import java.io.File
import java.net.InetAddress
import java.net.InetSocketAddress
import java.net.ServerSocket
import java.net.Socket
import java.util.concurrent.Executors
import java.util.concurrent.ScheduledFuture
import java.util.concurrent.TimeUnit
import java.util.concurrent.atomic.AtomicBoolean
import java.util.concurrent.atomic.AtomicLong

/**
 * In-process, strictly app-scoped ZeroTier engine backed by libzt (ZeroTier One + userspace lwIP).
 *
 * Design guarantees:
 * 1. Zero Android VpnService — never asks for VPN permission, never creates tun0, never conflicts
 *    with system/third-party VPN apps, and NEVER intercepts traffic from any other app on the phone.
 * 2. Zero external ZeroTier APK required — libzt.so runs directly inside com.zwrt.mobile.
 * 3. Strictly background-threaded lifecycle + deferred post-online zts_net_join so libzt never drops
 *    join() with ZTS_ERR_SERVICE (-2) during async identity generation.
 */
object AppZeroTierEngine {

    private val lock = Any()
    private val _status = MutableStateFlow(EmbeddedZtStatus())
    val status: StateFlow<EmbeddedZtStatus> = _status.asStateFlow()

    @Volatile
    private var appContext: Context? = null

    private var node: ZeroTierNode? = null
    private var nodeStarted = false
    private var nodeUp = false
    private var nodeOnline = false

    // Desired network vs actually-joined network (libzt returns -2 before node is online!)
    private var desiredNetworkHex: String = ""
    private var desiredNetworkLong: Long = 0L
    private var joinedNetworkHex: String = ""
    private var joinedNetworkLong: Long = 0L

    @Volatile
    private var bridgeTargetIp: String = ""

    @Volatile
    private var bridgeTargetPort: Int = 9443

    @Volatile
    var lastBridgeError: String = ""
        private set

    @Volatile
    var lastBridgeDiag: String = ""
        private set

    private var bridgeServer: ServerSocket? = null
    private val bridgeRunning = AtomicBoolean(false)

    // Dedicated single-thread executor for all libzt control & ServerSocket lifecycle (never on Main!)
    private val controlExecutor = Executors.newSingleThreadExecutor()
    private val bridgeExecutor = Executors.newCachedThreadPool()
    private val warmExecutor = Executors.newSingleThreadScheduledExecutor()
    private val lastWarmEpochMs = AtomicLong(0L)
    @Volatile
    private var delayedWarmTask: ScheduledFuture<*>? = null

    fun initContext(context: Context) {
        appContext = context.applicationContext
        // If identity already exists on disk, surface the 10-char nodeId immediately!
        val cachedId = readCachedNodeIdFromDisk(context.applicationContext)
        if (cachedId.isNotEmpty() && _status.value.nodeId.isEmpty()) {
            _status.value = _status.value.copy(nodeId = cachedId)
        }
    }

    fun isValidNetworkId(nwid: String): Boolean {
        val s = nwid.trim()
        return s.length == 16 && s.all { it in '0'..'9' || it in 'a'..'f' || it in 'A'..'F' }
    }

    private fun parseNetworkIdUnsigned(nwidHex: String): Long =
        java.lang.Long.parseUnsignedLong(nwidHex.trim().lowercase(), 16)

    /**
     * A valid ZeroTier node ID is strictly a 40-bit positive integer (1..0xFFFFFFFFFF).
     * Rejects 0L and negative native error codes such as -2L (0xfffffffffffffffe = ZTS_ERR_SERVICE).
     */
    private fun formatNodeId(id: Long): String {
        if (id <= 0L || id > 0xFFFFFFFFFFL) return ""
        return id.toString(16).padStart(10, '0')
    }

    private fun readCachedNodeIdFromDisk(ctx: Context): String {
        return try {
            val pubFile = File(File(ctx.filesDir, "zt_app_only"), "identity.public")
            if (!pubFile.exists()) return ""
            val first = pubFile.readText().trim().substringBefore(':').lowercase()
            if (first.length == 10 && first.all { it in '0'..'9' || it in 'a'..'f' }) first else ""
        } catch (_: Exception) {
            ""
        }
    }

    /**
     * Starts the libzt node in the background without requiring a Network ID yet, so the phone's
     * 10-char ZeroTier Device/Node ID is generated and displayed immediately in Step 1 / Step 3.
     */
    fun prewarmNodeOnly() {
        val ctx = appContext ?: return
        controlExecutor.execute {
            synchronized(lock) {
                ensureNodeStartedLocked(ctx)
                refreshStatusLocked()
            }
        }
    }

    /**
     * Synchronous variant for IO threads (e.g. ZwrtApiClient.resolveBestChannel) so bridgeTargetIp
     * and bridgeServer are guaranteed initialized BEFORE getReadyBridgeBaseUrl() is called.
     */
    fun ensureActiveSync(networkIdHex: String, routerIp: String, routerPort: Int = 9443, forceRejoin: Boolean = false) {
        val ctx = appContext ?: return
        val cleanNwid = networkIdHex.trim().lowercase()
        val cleanIp = routerIp.trim()
        val safePort = if (routerPort in 1..65535) routerPort else 9443

        if (!isValidNetworkId(cleanNwid)) {
            _status.value = _status.value.copy(
                phase = "ERROR",
                errorMessage = "ZeroTier Network ID 必须为 16 位十六进制字符"
            )
            return
        }

        synchronized(lock) {
            ensureActiveLocked(ctx, cleanNwid, cleanIp, safePort, forceRejoin)
        }
    }

    /**
     * Starts the in-process libzt node (if not already started), schedules/executes join() once
     * the node is online, and opens the strictly app-scoped loopback bridge to (routerIp, routerPort).
     * Always dispatches onto controlExecutor so callers on Dispatchers.Main never block or throw.
     */
    fun ensureActive(networkIdHex: String, routerIp: String, routerPort: Int = 9443, forceRejoin: Boolean = false) {
        val ctx = appContext ?: return
        val cleanNwid = networkIdHex.trim().lowercase()
        val cleanIp = routerIp.trim()
        val safePort = if (routerPort in 1..65535) routerPort else 9443

        if (!isValidNetworkId(cleanNwid)) {
            _status.value = _status.value.copy(
                phase = "ERROR",
                errorMessage = "ZeroTier Network ID 必须为 16 位十六进制字符"
            )
            return
        }

        controlExecutor.execute {
            synchronized(lock) {
                ensureActiveLocked(ctx, cleanNwid, cleanIp, safePort, forceRejoin)
            }
        }
    }

    private fun ensureActiveLocked(
        ctx: Context,
        cleanNwid: String,
        cleanIp: String,
        safePort: Int,
        forceRejoin: Boolean
    ) {
        bridgeTargetIp = cleanIp
        bridgeTargetPort = safePort
        try {
            ensureLoopbackBridgeLocked()
        } catch (e: Exception) {
            _status.value = _status.value.copy(
                phase = "ERROR",
                errorMessage = "本地回环桥接端口初始化失败: ${e.message}"
            )
            return
        }

        desiredNetworkHex = cleanNwid
        desiredNetworkLong = parseNetworkIdUnsigned(cleanNwid)

        if (!ensureNodeStartedLocked(ctx)) {
            return
        }

        if (forceRejoin) {
            ZeroTierAndroidNetBridge.refreshPhysicalNetHandle(ctx, forceRebind = true)
            joinedNetworkHex = ""
            joinedNetworkLong = 0L
        }

        attemptJoinDesiredLocked()
        refreshStatusLocked()
        if (_status.value.phase == "READY" && cleanIp.isNotBlank()) {
            warmPeerAsync(force = forceRejoin)
        }
    }

    /**
     * Synchronous IO-thread variant of foreground/tombstone recovery so callers (such as
     * ZwrtViewModel.startLiveLoop on Dispatchers.IO) guarantee UDP socket rebind and loopback
     * ServerSocket verification finish BEFORE the first channel probe runs.
     */
    fun onAppForegroundResumeSync(
        pausedDurationMs: Long,
        networkIdHex: String,
        routerIp: String,
        routerPort: Int = 9443
    ) {
        val ctx = appContext ?: return
        val cleanNwid = networkIdHex.trim().lowercase()
        val cleanIp = routerIp.trim()
        val safePort = if (routerPort in 1..65535) routerPort else 9443
        if (!isValidNetworkId(cleanNwid) || cleanIp.isBlank()) return

        synchronized(lock) {
            bridgeTargetIp = cleanIp
            bridgeTargetPort = safePort
            runCatching { ensureLoopbackBridgeLocked() }

            desiredNetworkHex = cleanNwid
            desiredNetworkLong = parseNetworkIdUnsigned(cleanNwid)

            if (!ensureNodeStartedLocked(ctx)) {
                return
            }

            val liveOnline = runCatching { node?.isOnline == true }.getOrDefault(false)
            val needRecovery = pausedDurationMs >= 2_500L ||
                !liveOnline ||
                _status.value.phase != "READY" ||
                lastBridgeError.isNotBlank()

            if (needRecovery) {
                lastBridgeError = ""
                ZeroTierAndroidNetBridge.refreshPhysicalNetHandle(ctx, forceRebind = true)
                nodeOnline = liveOnline
                if (!liveOnline) {
                    // Force deferred re-join once the rebound socket reconnects to roots
                    joinedNetworkHex = ""
                    joinedNetworkLong = 0L
                }
            }

            attemptJoinDesiredLocked()
            refreshStatusLocked()
            if (_status.value.phase == "READY" && cleanIp.isNotBlank()) {
                warmPeerAsync(force = true)
            }
        }
    }

    /**
     * Async wrapper safe to invoke from Main thread; dispatches onto controlExecutor.
     */
    fun onAppForegroundResume(
        pausedDurationMs: Long,
        networkIdHex: String,
        routerIp: String,
        routerPort: Int = 9443
    ) {
        controlExecutor.execute {
            onAppForegroundResumeSync(pausedDurationMs, networkIdHex, routerIp, routerPort)
        }
    }

    /**
     * Leaves the current ZeroTier network and closes the local bridge when user turns off ZeroTier.
     */
    fun leaveNetwork() {
        controlExecutor.execute {
            synchronized(lock) {
                if (nodeStarted && joinedNetworkHex.isNotEmpty()) {
                    runCatching { node?.leave(joinedNetworkLong) }
                }
                desiredNetworkHex = ""
                desiredNetworkLong = 0L
                joinedNetworkHex = ""
                joinedNetworkLong = 0L
                bridgeTargetIp = ""
                stopLoopbackBridgeLocked()
                val curNodeId = readLiveNodeIdLocked()
                _status.value = EmbeddedZtStatus(
                    nativeAvailable = _status.value.nativeAvailable,
                    running = false,
                    phase = "IDLE",
                    nodeId = curNodeId
                )
            }
        }
    }

    /**
     * Triggers an async status poll + deferred join retry (safe to call from Compose LaunchedEffect).
     */
    fun refreshStatusAsync() {
        controlExecutor.execute {
            synchronized(lock) {
                if (nodeStarted) {
                    attemptJoinDesiredLocked()
                    refreshStatusLocked()
                }
            }
        }
    }

    /**
     * Synchronous status snapshot (must only be called from IO/background threads such as ZwrtApiClient).
     */
    fun refreshStatus(): EmbeddedZtStatus {
        synchronized(lock) {
            if (nodeStarted) {
                attemptJoinDesiredLocked()
                refreshStatusLocked()
            }
            return _status.value
        }
    }

    private fun ensureNodeStartedLocked(ctx: Context): Boolean {
        if (nodeStarted) return true
        try {
            val diskId = readCachedNodeIdFromDisk(ctx)
            _status.value = _status.value.copy(
                running = true,
                phase = "STARTING",
                nodeId = diskId.ifBlank { _status.value.nodeId },
                networkId = desiredNetworkHex,
                targetRouterIp = bridgeTargetIp,
                targetRouterPort = bridgeTargetPort,
                localBridgePort = bridgeServer?.localPort ?: 0,
                errorMessage = ""
            )

            val storeDir = File(ctx.filesDir, "zt_app_only").apply { mkdirs() }
            val ztNode = ZeroTierNode()
            // Register Android ConnectivityManager hook AFTER ZeroTierNode loads libzt.so,
            // BEFORE ztNode.start() binds UDP sockets so secondary port receives physical net handle!
            ZeroTierAndroidNetBridge.register(ctx) { onAndroidNetworkChanged() }
            ztNode.initFromStorage(storeDir.absolutePath)
            ztNode.initAllowIdCache(true)
            ztNode.initAllowNetworkCache(true)
            ztNode.initAllowPeerCache(true)
            ztNode.initAllowRootsCache(true)
            ztNode.initSetEventHandler(object : ZeroTierEventListener {
                override fun onZeroTierEvent(id: Long, eventCode: Int) {
                    handleNativeEvent(id, eventCode)
                }
            })
            val rc = ztNode.start()
            if (rc != ZeroTierNative.ZTS_ERR_OK) {
                _status.value = _status.value.copy(
                    running = false,
                    phase = "ERROR",
                    errorMessage = "内置 ZeroTier 启动失败 (code=$rc)"
                )
                return false
            }
            node = ztNode
            nodeStarted = true
            return true
        } catch (t: UnsatisfiedLinkError) {
            _status.value = _status.value.copy(
                nativeAvailable = false,
                running = false,
                phase = "ERROR",
                errorMessage = "当前设备架构未包含内置 libzt 原生库: ${t.message}"
            )
            return false
        } catch (e: Exception) {
            _status.value = _status.value.copy(
                running = false,
                phase = "ERROR",
                errorMessage = "内置 ZeroTier 初始化异常: ${e.message}"
            )
            return false
        }
    }

    /**
     * Joins the desired ZeroTier network as soon as libzt emits ZTS_EVENT_NODE_UP (when _node is
     * created and disk caches in networks.d/ & peers.d/ can be mounted in <150ms WITHOUT waiting
     * 2-5 seconds for overseas Planet root servers to confirm NODE_ONLINE!).
     * If libzt returns ZTS_ERR_SERVICE (-2) during first-ever identity generation, joinedNetworkHex
     * stays blank and retries automatically on NODE_ONLINE.
     */
    private fun attemptJoinDesiredLocked() {
        val ztNode = node ?: return
        if (!nodeStarted || desiredNetworkHex.isEmpty()) return

        val isOnlineNow = runCatching { ztNode.isOnline }.getOrDefault(false)
        if (isOnlineNow) {
            nodeUp = true
            nodeOnline = true
        }

        // Leave old network if switching to a different one
        if (joinedNetworkHex.isNotEmpty() && joinedNetworkHex != desiredNetworkHex) {
            runCatching { ztNode.leave(joinedNetworkLong) }
            joinedNetworkHex = ""
            joinedNetworkLong = 0L
        }

        if (joinedNetworkHex != desiredNetworkHex && (nodeUp || nodeOnline || isOnlineNow)) {
            val jrc = runCatching { ztNode.join(desiredNetworkLong) }.getOrDefault(ZeroTierNative.ZTS_ERR_SERVICE)
            if (jrc == ZeroTierNative.ZTS_ERR_OK) {
                joinedNetworkHex = desiredNetworkHex
                joinedNetworkLong = desiredNetworkLong
            }
        }
    }

    private fun readLiveNodeIdLocked(): String {
        val ztNode = node
        if (nodeStarted && ztNode != null) {
            val raw = runCatching { ztNode.id }.getOrDefault(0L)
            val fmt = formatNodeId(raw)
            if (fmt.isNotEmpty()) return fmt
        }
        val ctx = appContext
        if (ctx != null) {
            val disk = readCachedNodeIdFromDisk(ctx)
            if (disk.isNotEmpty()) return disk
        }
        return _status.value.nodeId
    }

    private fun refreshStatusLocked() {
        val ztNode = node ?: return
        if (!nodeStarted) return

        val nid = readLiveNodeIdLocked()
        val online = runCatching { ztNode.isOnline }.getOrDefault(false)
        if (online) nodeOnline = true

        var ip4 = ""
        var ready = false
        var netStatusCode = -1
        if (joinedNetworkHex.isNotEmpty()) {
            ready = runCatching { ztNode.isNetworkTransportReady(joinedNetworkLong) }.getOrDefault(false)
            val rawIp = runCatching { ZeroTierNative.zts_addr_get_str(joinedNetworkLong, ZeroTierNative.ZTS_AF_INET) ?: "" }.getOrDefault("")
            ip4 = rawIp.substringBefore('/').trim()
            if (ip4 == "0.0.0.0") ip4 = ""
            netStatusCode = runCatching { ZeroTierNative.zts_net_get_status(joinedNetworkLong) }.getOrDefault(-1)
        }

        val nextPhase = when {
            desiredNetworkHex.isEmpty() -> if (online) "IDLE" else "STARTING"
            ready && ip4.isNotBlank() -> "READY"
            netStatusCode == 2 /* ZTS_NETWORK_STATUS_ACCESS_DENIED */ -> "WAITING_AUTH"
            netStatusCode == 3 /* ZTS_NETWORK_STATUS_NOT_FOUND */ -> "NOT_FOUND"
            online -> if (_status.value.phase == "WAITING_AUTH" && ip4.isBlank()) "WAITING_AUTH" else "ONLINE_JOINING"
            else -> "STARTING"
        }

        val prevPhase = _status.value.phase
        _status.value = _status.value.copy(
            running = desiredNetworkHex.isNotEmpty() || nodeStarted,
            phase = nextPhase,
            nodeId = nid,
            networkId = desiredNetworkHex,
            assignedIp = ip4,
            targetRouterIp = bridgeTargetIp,
            targetRouterPort = bridgeTargetPort,
            localBridgePort = bridgeServer?.localPort ?: 0,
            errorMessage = when (nextPhase) {
                "READY" -> ""
                "WAITING_AUTH" -> "等待在 ZeroTier 控制台勾选授权本机节点"
                "NOT_FOUND" -> "未找到该 ZeroTier 网络 ID，请核对 16 位字符"
                else -> if (online) "" else _status.value.errorMessage
            }
        )
        // Proactively keep ARP & ZeroTier P2P direct path warm once READY (eliminates cold first-click failure!)
        if (nextPhase == "READY" && bridgeTargetIp.isNotBlank()) {
            warmPeerAsync(force = (prevPhase != "READY"))
        }
    }

    private fun handleNativeEvent(id: Long, eventCode: Int) {
        // Keep callback thread non-blocking; update lightweight state immediately and dispatch
        // deferred join / full status refresh onto controlExecutor!
        val cur = _status.value
        val eventNodeId = if (eventCode in 200..204) formatNodeId(id) else ""
        val bestNodeId = eventNodeId.ifBlank { cur.nodeId }

        when (eventCode) {
            ZeroTierNative.ZTS_EVENT_NODE_UP -> {
                nodeUp = true
                _status.value = cur.copy(running = true, nodeId = bestNodeId)
                // Immediately mount cached networks.d/ & peers.d/ without waiting for Planet NODE_ONLINE!
                controlExecutor.execute {
                    synchronized(lock) {
                        attemptJoinDesiredLocked()
                        refreshStatusLocked()
                    }
                }
            }
            ZeroTierNative.ZTS_EVENT_NODE_ONLINE -> {
                nodeUp = true
                nodeOnline = true
                _status.value = cur.copy(
                    running = true,
                    nodeId = bestNodeId,
                    phase = if (cur.phase == "READY" || cur.phase == "WAITING_AUTH") cur.phase else "ONLINE_JOINING",
                    errorMessage = ""
                )
                // Critical fix: NOW that node is ONLINE, immediately execute deferred zts_net_join()!
                controlExecutor.execute {
                    synchronized(lock) {
                        attemptJoinDesiredLocked()
                        refreshStatusLocked()
                    }
                }
            }
            ZeroTierNative.ZTS_EVENT_NODE_OFFLINE -> {
                nodeOnline = false
                if (desiredNetworkHex.isNotEmpty()) {
                    _status.value = cur.copy(nodeId = bestNodeId, phase = "STARTING")
                }
            }
            ZeroTierNative.ZTS_EVENT_NETWORK_REQ_CONFIG -> {
                _status.value = cur.copy(nodeId = bestNodeId, phase = "ONLINE_JOINING", errorMessage = "")
            }
            ZeroTierNative.ZTS_EVENT_NETWORK_ACCESS_DENIED -> {
                _status.value = cur.copy(
                    nodeId = bestNodeId,
                    phase = "WAITING_AUTH",
                    errorMessage = "等待在 ZeroTier 控制台勾选授权本机节点"
                )
            }
            ZeroTierNative.ZTS_EVENT_NETWORK_NOT_FOUND -> {
                _status.value = cur.copy(
                    nodeId = bestNodeId,
                    phase = "NOT_FOUND",
                    errorMessage = "未找到该 ZeroTier 网络 ID，请核对 16 位字符"
                )
            }
            ZeroTierNative.ZTS_EVENT_NETWORK_OK,
            ZeroTierNative.ZTS_EVENT_NETWORK_READY_IP4,
            ZeroTierNative.ZTS_EVENT_NETWORK_READY_IP4_IP6,
            ZeroTierNative.ZTS_EVENT_ADDR_ADDED_IP4,
            ZeroTierNative.ZTS_EVENT_NETWORK_UPDATE -> {
                controlExecutor.execute {
                    synchronized(lock) { refreshStatusLocked() }
                }
            }
            ZeroTierNative.ZTS_EVENT_PEER_DIRECT -> {
                _status.value = cur.copy(nodeId = bestNodeId, peerMode = "P2P直连")
            }
            ZeroTierNative.ZTS_EVENT_PEER_RELAY -> {
                if (cur.peerMode != "P2P直连") {
                    _status.value = cur.copy(nodeId = bestNodeId, peerMode = "中继转发")
                }
            }
        }
    }

    private fun onAndroidNetworkChanged() {
        // Triggered immediately when v2rayN/VPN toggles or Wi-Fi <-> 5G switches
        delayedWarmTask?.cancel(false)
        delayedWarmTask = warmExecutor.schedule({
            controlExecutor.execute {
                synchronized(lock) {
                    if (nodeStarted) {
                        attemptJoinDesiredLocked()
                        refreshStatusLocked()
                    }
                }
            }
            if (_status.value.phase == "READY" && bridgeTargetIp.isNotBlank()) {
                warmPeerAsync(force = true)
            }
        }, 700L, TimeUnit.MILLISECONDS)
    }

    /**
     * Proactively sends a lightweight UDP poke to targetRouterIp:9089 in the background so lwIP ARP
     * and ZeroTier P2P hole-punching are already hot BEFORE the user taps any button.
     */
    fun warmPeerAsync(force: Boolean = false) {
        val targetIp = bridgeTargetIp
        if (targetIp.isBlank() || !nodeStarted || joinedNetworkHex.isEmpty()) return
        val now = System.currentTimeMillis()
        val prev = lastWarmEpochMs.get()
        if (!force && (now - prev) < 18_000L) return
        if (!lastWarmEpochMs.compareAndSet(prev, now)) return
        warmExecutor.execute {
            runCatching { ZeroTierUdpBeacon.warmPeer(targetIp, 9089, waitMs = 400L) }
        }
    }

    /**
     * Returns the strictly local-only bridge URL (e.g. "https://127.0.0.1:41289") ONLY when the
     * embedded libzt network is READY and a target router IP is configured.
     * Guarantees the local loopback ServerSocket is bound synchronously (no async startup race).
     */
    fun getReadyBridgeBaseUrl(): String? {
        synchronized(lock) {
            if (bridgeTargetIp.isNotBlank() && (bridgeServer == null || bridgeServer?.isClosed == true)) {
                runCatching { ensureLoopbackBridgeLocked() }
            }
        }
        val st = refreshStatus()
        if (st.phase != "READY" || st.localBridgePort <= 0 || st.targetRouterIp.isBlank()) {
            return null
        }
        val scheme = if (st.targetRouterPort == 9088) "http" else "https"
        return "$scheme://127.0.0.1:${st.localBridgePort}"
    }

    /**
     * Suspends briefly during cold start (e.g. after process kill on 5G) until libzt finishes
     * root handshake + network join and reaches READY, or exits early on terminal auth/config errors.
     */
    suspend fun awaitReadyBridgeBaseUrl(waitMs: Long = 6500L): String? = withContext(Dispatchers.IO) {
        getReadyBridgeBaseUrl()?.let { return@withContext it }
        if (waitMs <= 0L || desiredNetworkHex.isEmpty() || bridgeTargetIp.isBlank()) {
            return@withContext null
        }
        val deadline = System.currentTimeMillis() + waitMs
        while (System.currentTimeMillis() < deadline) {
            delay(250)
            getReadyBridgeBaseUrl()?.let { return@withContext it }
            when (_status.value.phase) {
                "WAITING_AUTH", "NOT_FOUND", "ERROR", "IDLE" -> return@withContext null
            }
        }
        getReadyBridgeBaseUrl()
    }

    /**
     * Updates target router IP/port in-place without rejoining ZeroTier.
     */
    fun updateBridgeTarget(routerIp: String, routerPort: Int = 9443) {
        val cleanIp = routerIp.trim()
        val safePort = if (routerPort in 1..65535) routerPort else 9443
        val ipChanged = (cleanIp != bridgeTargetIp)
        bridgeTargetIp = cleanIp
        bridgeTargetPort = safePort
        lastBridgeError = ""
        _status.value = _status.value.copy(
            targetRouterIp = cleanIp,
            targetRouterPort = safePort
        )
        if (cleanIp.isNotBlank() && _status.value.phase == "READY") {
            warmPeerAsync(force = ipChanged)
        }
    }

    /**
     * Broadcasts ZWRT_DISCOVER_V1 over the active ZeroTier network (UDP :9089) so remote users
     * never need to remember or manually type the router's ZeroTier IP (e.g. 10.147.20.1).
     */
    suspend fun discoverRoutersOverZeroTier(): List<DiscoveredRouter> = withContext(Dispatchers.IO) {
        val st = refreshStatus()
        if (st.phase != "READY" || st.assignedIp.isBlank()) return@withContext emptyList()
        val found = LinkedHashMap<String, DiscoveredRouter>()
        val rawReplies = ZeroTierUdpBeacon.broadcastDiscover(st.assignedIp, 9089, 3800L)
        for ((srcIp, body) in rawReplies) {
            runCatching {
                val o = JSONObject(body)
                if (o.optBoolean("ok", false) && o.optString("agent") == "zwrt-agentd") {
                    val ztIp = o.optString("zt_ip").ifBlank { srcIp }
                    if (ztIp.isNotBlank()) {
                        found[ztIp] = DiscoveredRouter(
                            ip = ztIp,
                            routerId = o.optString("router_id"),
                            httpPort = o.optInt("http_port", 9088),
                            httpsPort = o.optInt("https_port", 9443),
                            model = o.optString("model", "ZWRT 路由器"),
                            hostname = o.optString("hostname", "ZWRT"),
                            latencyMs = 0L,
                            source = "zerotier"
                        )
                    }
                }
            }
        }
        found.values.toList()
    }

    private fun ensureLoopbackBridgeLocked() {
        if (bridgeRunning.get() && bridgeServer != null && bridgeServer?.isClosed == false) {
            return
        }
        // Explicitly bind IPv4 127.0.0.1 (avoid IPv6 ::1 ambiguity on Android)
        val srv = ServerSocket()
        srv.reuseAddress = true
        srv.bind(InetSocketAddress(InetAddress.getByAddress(byteArrayOf(127, 0, 0, 1)), 0), 24)
        bridgeServer = srv
        bridgeRunning.set(true)

        bridgeExecutor.execute {
            while (bridgeRunning.get() && !srv.isClosed) {
                val localSock = try {
                    srv.accept()
                } catch (_: Exception) {
                    break
                }
                bridgeExecutor.execute {
                    handleBridgeConnection(localSock)
                }
            }
        }
    }

    private fun stopLoopbackBridgeLocked() {
        bridgeRunning.set(false)
        runCatching { bridgeServer?.close() }
        bridgeServer = null
    }

    private fun describeConnectErr(err: Int): String = when (err) {
        -ZeroTierNative.ZTS_ETIMEDOUT -> "连接超时(ETIMEDOUT)"
        -111 -> "端口拒绝连接(ECONNREFUSED)"
        -113 -> "目标主机不可达(EHOSTUNREACH)"
        -101 -> "网络不可达(ENETUNREACH)"
        -ZeroTierNative.ZTS_ECONNRESET -> "连接被重置(ECONNRESET)"
        else -> "code=$err"
    }

    private fun connectSingleZtSocket(targetIp: String, targetPort: Int, timeoutMs: Int): Pair<Int, Int> {
        val zfd = ZeroTierNative.zts_bsd_socket(
            ZeroTierNative.ZTS_AF_INET,
            ZeroTierNative.ZTS_SOCK_STREAM,
            0
        )
        if (zfd < 0) return -1 to zfd
        ZeroTierNative.zts_set_no_delay(zfd, 1)
        val err = ZeroTierNative.zts_connect(zfd, targetIp, targetPort, timeoutMs)
        if (err < 0) {
            runCatching { ZeroTierNative.zts_bsd_close(zfd) }
            return -1 to err
        }
        return zfd to 0
    }

    private fun handleBridgeConnection(localSock: Socket) {
        val targetIp = bridgeTargetIp
        val targetPort = bridgeTargetPort
        if (targetIp.isBlank() || !nodeStarted || joinedNetworkHex.isEmpty()) {
            lastBridgeError = "目标路由器 ZeroTier IP 为空或引擎未入网"
            runCatching { localSock.close() }
            return
        }

        var zfd = -1
        try {
            val t0 = System.currentTimeMillis()
            // Attempt 1 (3.8s): connects in 30-150ms on a warm peer.
            // If cold ARP / ZeroTier P2P punch caused initial SYN RTO stall, immediately send a UDP ARP poke
            // and retry on a fresh socket (Attempt 2, 5.8s) so the user's VERY FIRST tap succeeds!
            val (fd1, err1) = connectSingleZtSocket(targetIp, targetPort, 5500)
            var finalErr = err1
            if (fd1 >= 0) {
                zfd = fd1
            } else if (err1 == -ZeroTierNative.ZTS_ETIMEDOUT || err1 == -113 || err1 == -101 || err1 == -ZeroTierNative.ZTS_ECONNRESET) {
                // Self-heal stale UDP socket after silent OEM tombstone/NAT expiry before Attempt 2
                appContext?.let { ZeroTierAndroidNetBridge.forceRebindThrottled(it, minIntervalMs = 3000L) }
                runCatching { ZeroTierUdpBeacon.warmPeer(targetIp, 9089, waitMs = 320L) }
                val (fd2, err2) = connectSingleZtSocket(targetIp, targetPort, 9000)
                if (fd2 >= 0) {
                    zfd = fd2
                    finalErr = 0
                } else {
                    finalErr = err2
                }
            }

            val connectMs = System.currentTimeMillis() - t0
            if (zfd < 0) {
                val reason = describeConnectErr(finalErr)
                lastBridgeError = "无法经 ZeroTier 连接 $targetIp:$targetPort ($reason, 耗时${connectMs}ms)"
                lastBridgeDiag = "connect=fail($finalErr,${connectMs}ms)"
                runCatching { localSock.close() }
                return
            }
            lastBridgeError = ""
            lastBridgeDiag = "connect=ok(${connectMs}ms)"

            // Single-thread owner non-blocking pump (transfers ownership & closes both zfd and localSock)
            val fdOwned = zfd
            zfd = -1
            val stats = ZeroTierStreamBridge.pumpBidirectional(fdOwned, localSock, bridgeExecutor)
            lastBridgeDiag = "connect=${connectMs}ms tx=${stats.txBytes}B rx=${stats.rxBytes}B (${stats.reason})"
        } catch (e: Exception) {
            lastBridgeError = "ZeroTier 桥接异常: ${e.message ?: e.javaClass.simpleName}"
            runCatching { localSock.close() }
            if (zfd >= 0) {
                runCatching { ZeroTierNative.zts_bsd_close(zfd) }
            }
        }
    }
}
