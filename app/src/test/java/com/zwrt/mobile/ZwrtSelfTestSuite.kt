package com.zwrt.mobile

import android.app.Application
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.assertIsOff
import androidx.compose.ui.test.assertIsOn
import androidx.compose.ui.test.isToggleable
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onAllNodesWithText
import androidx.compose.ui.test.onAllNodesWithContentDescription
import androidx.compose.ui.test.onNodeWithContentDescription
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performTextInput
import androidx.test.core.app.ApplicationProvider
import com.zwrt.mobile.model.AiChannelProfile
import com.zwrt.mobile.model.AiWindowConfig
import com.zwrt.mobile.net.AiAssistantEngine
import com.zwrt.mobile.model.RouterProfile
import com.zwrt.mobile.net.RouterSessionEngine
import com.zwrt.mobile.net.RouterStore
import com.zwrt.mobile.net.ZwrtApiClient
import com.zwrt.mobile.ui.SubRoute
import com.zwrt.mobile.ui.ZwrtViewModel
import com.zwrt.mobile.ui.screens.AiAccessPortSubScreen
import com.zwrt.mobile.ui.screens.AiWindowSettingsSubScreen
import com.zwrt.mobile.ui.screens.AiWindowSubScreen
import com.zwrt.mobile.ui.screens.ClientDetailSubScreen
import com.zwrt.mobile.ui.screens.DevicesScreen
import com.zwrt.mobile.ui.screens.MultiDeviceHomeScreen
import com.zwrt.mobile.ui.theme.ZwrtTheme
import kotlinx.coroutines.runBlocking
import org.json.JSONObject
import org.junit.After
import org.junit.Assert.*
import org.junit.Before
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import java.io.BufferedInputStream
import java.net.InetAddress
import java.net.ServerSocket
import java.util.concurrent.atomic.AtomicBoolean
import java.util.concurrent.atomic.AtomicInteger
import java.util.concurrent.atomic.AtomicReference
import kotlin.concurrent.thread

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [33], qualifiers = "w411dp-h915dp-420dpi")
class ZwrtSelfTestSuite {

    @get:Rule
    val composeRule = createComposeRule()

    private lateinit var app: Application
    private var serverSocket: ServerSocket? = null
    private var serverPort: Int = 0
    private val serverRunning = AtomicBoolean(false)

    private val ackHitCount = AtomicInteger(0)
    private val vipPostCount = AtomicInteger(0)
    private val actionDelayMs = AtomicInteger(0)
    private val forceVipError = AtomicBoolean(false)
    private val serverHasStranger = AtomicBoolean(true)
    private val serverHasVip = AtomicBoolean(false)
    private val aiEnabled = AtomicBoolean(false)
    private val aiScope = AtomicReference("readonly")
    private val aiToken = AtomicReference("zwrt_ai_testtoken1234567890abcdef")
    private val guestQuickHitCount = AtomicInteger(0)
    private val guestQuickEnabled = AtomicBoolean(false)
    private val lanPutHitCount = AtomicInteger(0)
    private val llmChatHitCount = AtomicInteger(0)
    private val modelsFetchHitCount = AtomicInteger(0)

    private fun startMockRouterServer() {
        val ss = ServerSocket(0, 16, InetAddress.getByName("127.0.0.1"))
        serverSocket = ss
        serverPort = ss.localPort
        serverRunning.set(true)

        thread(isDaemon = true, name = "mock-zwrt-router") {
            while (serverRunning.get()) {
                val sock = try { ss.accept() } catch (_: Exception) { break }
                thread(isDaemon = true) {
                    sock.use { s ->
                        val inp = BufferedInputStream(s.getInputStream())
                        var contentLen = 0
                        var method = "GET"
                        var path = "/"
                        var lineIdx = 0
                        while (true) {
                            val sb = StringBuilder()
                            var prev = -1
                            while (true) {
                                val b = inp.read()
                                if (b == -1) return@use
                                if (b == '\n'.code && prev == '\r'.code) break
                                if (b != '\r'.code) sb.append(b.toChar())
                                prev = b
                            }
                            val line = sb.toString()
                            if (line.isEmpty()) break
                            if (lineIdx == 0) {
                                val parts = line.split(" ")
                                if (parts.size >= 2) {
                                    method = parts[0]
                                    path = parts[1].substringBefore("?")
                                }
                            } else if (line.lowercase().startsWith("content-length:")) {
                                contentLen = line.substringAfter(":").trim().toIntOrNull() ?: 0
                            }
                            lineIdx++
                        }
                        val bodyBytes = ByteArray(contentLen)
                        var read = 0
                        while (read < contentLen) {
                            val n = inp.read(bodyBytes, read, contentLen - read)
                            if (n <= 0) break
                            read += n
                        }
                        val bodyStr = String(bodyBytes, Charsets.UTF_8)

                        val isWriteAction = method.equals("POST", true) || method.equals("PUT", true)
                        val delay = if (isWriteAction) actionDelayMs.get() else 0
                        if (delay > 0) Thread.sleep(delay.toLong())

                        val (code, respBody) = when (path) {
                            "/v1/clients" -> {
                                val isNew = serverHasStranger.get()
                                200 to """{"ok":true,"clients":[
                                    {"mac":"AA:BB:CC:00:01:02","name":"游戏主机","hostname":"console","ip":"10.0.0.50","band":"5GHz","conn_type":"wifi","rssi_dbm":-52,"bitrate_text":"1200M","online":true,"static_ip":false,"is_new":false,"blocked":false,"down_limit_mbps":0,"up_limit_mbps":0,"guard_enabled":false,"guard_time":"22:30-07:00"},
                                    {"mac":"AA:BB:CC:00:01:99","name":"陌生安卓手机","hostname":"android-new","ip":"10.0.0.99","band":"5GHz","conn_type":"wifi","rssi_dbm":-61,"bitrate_text":"866M","online":true,"static_ip":false,"is_new":$isNew,"blocked":false,"down_limit_mbps":0,"up_limit_mbps":0,"guard_enabled":false,"guard_time":"22:30-07:00"}
                                ]}"""
                            }
                            "/v1/clients/action" -> {
                                if (bodyStr.contains("ack_all_new")) {
                                    serverHasStranger.set(false)
                                    ackHitCount.incrementAndGet()
                                }
                                200 to """{"ok":true}"""
                            }
                            "/v1/parental/rule" -> {
                                vipPostCount.incrementAndGet()
                                if (forceVipError.get()) {
                                    500 to """{"ok":false,"error":"simulated 500"}"""
                                } else {
                                    val obj = JSONObject(bodyStr)
                                    when (obj.optString("action")) {
                                        "upsert", "toggle" -> serverHasVip.set(obj.optBoolean("enabled", true))
                                        "delete" -> serverHasVip.set(false)
                                    }
                                    200 to """{"ok":true,"id":"mp_test_01"}"""
                                }
                            }
                            "/v1/parental/overview" -> {
                                val rulesJson = if (serverHasVip.get()) {
                                    """[{"id":"mp_test_01","name":"优先转发","enabled":true,"mac":"AA:BB:CC:00:01:02","mode":"vip","target_queue":1}]"""
                                } else "[]"
                                200 to """{"ok":true,"rules":$rulesJson,"app_limits":[],"client_stats":[],"categories":[]}"""
                            }
                            "/v1/parental/catalog" -> {
                                200 to """{"ok":true,"categories":[],"apps":[]}"""
                            }
                            "/v1/ai/access" -> {
                                if (method.equals("PUT", ignoreCase = true) && bodyStr.isNotBlank()) {
                                    val obj = JSONObject(bodyStr)
                                    if (obj.has("enabled")) aiEnabled.set(obj.optBoolean("enabled"))
                                    if (obj.has("scope")) aiScope.set(obj.optString("scope", "readonly"))
                                }
                                200 to JSONObject().apply {
                                    put("ok", true)
                                    put("enabled", aiEnabled.get())
                                    put("scope", aiScope.get())
                                    put("token", aiToken.get())
                                    put("lan_url", "http://127.0.0.1:$serverPort")
                                    put("zt_url", "https://10.147.20.1:9443")
                                    put("access_channel", "lan")
                                }.toString()
                            }
                            "/v1/ping" -> 200 to """{"ok":true,"version":"1.8.1","router_id":"test_rid"}"""
                            "/v1/overview" -> 200 to """{"ok":true,"router_id":"test_rid","model":"ZXHN G7615","rx_mbps":428.5,"tx_mbps":96.2,"cpu_pct":12,"mem_pct":38,"new_clients":${if (serverHasStranger.get()) 1 else 0},"online_clients":5,"access_channel":"lan"}"""
                            "/v1/wifi/guest-quick" -> {
                                guestQuickHitCount.incrementAndGet()
                                val obj = runCatching { JSONObject(bodyStr) }.getOrNull()
                                guestQuickEnabled.set(obj?.optBoolean("enabled", true) ?: true)
                                200 to """{"ok":true,"guest_on":${guestQuickEnabled.get()}}"""
                            }
                            "/v1/network/lan" -> {
                                lanPutHitCount.incrementAndGet()
                                200 to """{"ok":true}"""
                            }
                            "/v1/models" -> {
                                modelsFetchHitCount.incrementAndGet()
                                200 to """{"object":"list","data":[
                                    {"id":"DeepSeek-V4-Pro","owned_by":"fixture"},
                                    {"id":"Qwen4-Max","owned_by":"fixture"},
                                    {"id":"GLM-5.4","owned_by":"fixture"},
                                    {"id":"Kimi-K3.2-Flash","owned_by":"fixture"},
                                    {"id":"MiniMax-M4","owned_by":"fixture"}
                                ]}"""
                            }
                            "/v1/chat/completions" -> {
                                llmChatHitCount.incrementAndGet()
                                val replyContent = "已识别到你想开启访客热点，请核对下方确认卡后点击确认执行。\n```zwrt-action\n{\"kind\":\"write\",\"router_id\":\"rt_sz\",\"method\":\"POST\",\"path\":\"/v1/wifi/guest-quick\",\"body\":{\"enabled\":true},\"title\":\"开启访客热点\",\"summary\":\"通过模型解析开启主卧主路由访客热点\"}\n```"
                                val respJson = JSONObject().apply {
                                    put("id", "chatcmpl-test")
                                    put("choices", org.json.JSONArray().put(
                                        JSONObject().put("index", 0).put(
                                            "message",
                                            JSONObject().put("role", "assistant").put("content", replyContent)
                                        )
                                    ))
                                }.toString()
                                200 to respJson
                            }
                            else -> 200 to """{"ok":true}"""
                        }

                        val raw = respBody.toByteArray(Charsets.UTF_8)
                        val out = s.getOutputStream()
                        val statusText = if (code == 200) "OK" else "Internal Server Error"
                        val header = "HTTP/1.1 $code $statusText\r\nContent-Type: application/json\r\nContent-Length: ${raw.size}\r\nConnection: close\r\n\r\n"
                        out.write(header.toByteArray(Charsets.US_ASCII))
                        out.write(raw)
                        out.flush()
                    }
                }
            }
        }
    }

    private fun seedProfiles(list: List<RouterProfile>, activeId: String) {
        val store = RouterStore(app)
        store.saveProfiles(list)
        store.setActiveProfileId(activeId)
        RouterSessionEngine.init(app)
        RouterSessionEngine.syncProfilesFromStore(app, resetTransport = true)
    }

    @Before
    fun setUp() {
        app = ApplicationProvider.getApplicationContext()
        app.getSharedPreferences("zwrt_mobile_prefs", Application.MODE_PRIVATE).edit().clear().commit()
        ackHitCount.set(0)
        vipPostCount.set(0)
        actionDelayMs.set(0)
        forceVipError.set(false)
        serverHasStranger.set(true)
        serverHasVip.set(false)
        aiEnabled.set(false)
        aiScope.set("readonly")
        guestQuickHitCount.set(0)
        guestQuickEnabled.set(false)
        lanPutHitCount.set(0)
        llmChatHitCount.set(0)
        modelsFetchHitCount.set(0)
        ZwrtApiClient.invalidateCache()
        startMockRouterServer()
    }

    @After
    fun tearDown() {
        serverRunning.set(false)
        try { serverSocket?.close() } catch (_: Exception) {}
        serverSocket = null
    }

    @Test
    fun test01_regionFormattingAndStorePersistence() {
        val p1 = RouterProfile(
            id = "rt_sz",
            title = "主卧主路由",
            lanUrl = "http://127.0.0.1:$serverPort",
            token = "v1.root.9999999999.sig",
            placeName = "我的家",
            province = "广东省",
            city = "深圳市",
            district = "南山区",
            addressDetail = "科技园南区 2 栋"
        )
        val p2 = RouterProfile(
            id = "rt_bj",
            title = "北京工作室",
            lanUrl = "http://127.0.0.1:$serverPort",
            token = "v1.root.9999999999.sig",
            placeName = "工作室",
            province = "北京市",
            city = "北京市",
            district = "海淀区",
            addressDetail = ""
        )
        assertEquals("广东深圳南山区 · 科技园南区 2 栋", p1.regionShort())
        assertEquals("北京海淀区", p2.regionShort())

        seedProfiles(listOf(p1, p2), p1.id)
        val reloaded = RouterStore(app).getProfiles()
        assertEquals(2, reloaded.size)
        assertEquals("广东深圳南山区 · 科技园南区 2 栋", reloaded[0].regionShort())
        assertEquals("北京海淀区", reloaded[1].regionShort())
    }

    @Test
    fun test02_multiDeviceHomeRendersBothSitesPlaceFilterAndPersistsAcrossVmRecreation() {
        val p1 = RouterProfile(
            id = "rt_sz",
            title = "主卧主路由",
            lanUrl = "http://127.0.0.1:$serverPort",
            token = "v1.root.9999999999.sig",
            placeName = "我的家",
            province = "广东省",
            city = "深圳市",
            district = "南山区",
            addressDetail = "科技园南区"
        )
        val p2 = RouterProfile(
            id = "rt_fs",
            title = "顺德客厅主路由",
            lanUrl = "http://127.0.0.1:$serverPort",
            token = "v1.root.9999999999.sig",
            placeName = "父母家",
            province = "广东省",
            city = "佛山市",
            district = "顺德区",
            addressDetail = "北滘新城花园"
        )
        seedProfiles(listOf(p1, p2), p1.id)

        val vm = ZwrtViewModel(app)
        composeRule.setContent {
            ZwrtTheme(darkTheme = false) {
                MultiDeviceHomeScreen(vm = vm)
            }
        }

        composeRule.onNodeWithText("全部设备").assertIsDisplayed()
        composeRule.onNodeWithText("2 处场所 · 2 台设备").assertIsDisplayed()
        composeRule.onNodeWithText("主卧主路由").assertIsDisplayed()
        composeRule.onNodeWithText("广东深圳南山区 · 科技园南区").assertIsDisplayed()
        composeRule.onNodeWithText("顺德客厅主路由").assertIsDisplayed()
        composeRule.onNodeWithText("广东佛山顺德区 · 北滘新城花园").assertIsDisplayed()

        // Edit router location & verify RouterSessionEngine singleton stays synced across new ViewModel
        vm.updateRouterLocation("rt_fs", "顺德新路由", "父母家", "广东省", "佛山市", "顺德区", "北滘 6 栋")
        val vmRecreated = ZwrtViewModel(app)
        val synced = vmRecreated.profiles.first { it.id == "rt_fs" }
        assertEquals("顺德新路由", synced.title)
        assertEquals("广东佛山顺德区 · 北滘 6 栋", synced.regionShort())
        val engineSynced = RouterSessionEngine.profilesFlow.value.first { it.id == "rt_fs" }
        assertEquals("顺德新路由", engineSynced.title)
    }

    @Test
    fun test03_devicesScreenAckAllStrangersUiClickIsInstantUnderSlowServer() {
        val prof = RouterProfile(
            id = "rt_sz",
            title = "主卧主路由",
            lanUrl = "http://127.0.0.1:$serverPort",
            token = "v1.root.9999999999.sig"
        )
        seedProfiles(listOf(prof), prof.id)
        actionDelayMs.set(350)

        val vm = ZwrtViewModel(app)
        composeRule.setContent {
            ZwrtTheme(darkTheme = false) {
                DevicesScreen(vm = vm)
            }
        }

        composeRule.waitUntil(timeoutMillis = 3000) {
            composeRule.onAllNodesWithText("标为已知").fetchSemanticsNodes().isNotEmpty()
        }
        composeRule.onNodeWithText("发现 1 台首次连入的新终端").assertIsDisplayed()

        val t0 = System.nanoTime()
        composeRule.onNodeWithText("标为已知").performClick()
        composeRule.waitForIdle()
        val elapsedMs = (System.nanoTime() - t0) / 1_000_000L

        assertTrue("Banner must vanish immediately (<200ms) before 350ms server reply, took ${elapsedMs}ms", elapsedMs < 200L)
        assertTrue("Stranger banner must be gone immediately", composeRule.onAllNodesWithText("标为已知").fetchSemanticsNodes().isEmpty())
        assertEquals(0, vm.overview.newClients)

        composeRule.waitUntil(timeoutMillis = 3000) { ackHitCount.get() >= 1 }
        assertEquals(1, ackHitCount.get())
    }

    @Test
    fun test04_clientDetailVipSwitchUiClickIsInstantAndRollsBackOnServerError() {
        val prof = RouterProfile(
            id = "rt_sz",
            title = "主卧主路由",
            lanUrl = "http://127.0.0.1:$serverPort",
            token = "v1.root.9999999999.sig"
        )
        seedProfiles(listOf(prof), prof.id)
        actionDelayMs.set(300)

        val vm = ZwrtViewModel(app)
        composeRule.setContent {
            ZwrtTheme(darkTheme = false) {
                ClientDetailSubScreen(vm = vm, mac = "AA:BB:CC:00:01:02")
            }
        }

        composeRule.waitUntil(timeoutMillis = 3000) {
            composeRule.onAllNodesWithText("优先转发").fetchSemanticsNodes().isNotEmpty()
        }
        composeRule.onAllNodes(isToggleable())[0].assertIsOff()

        // 1. Toggle ON under 300ms slow server -> must flip ON immediately before server responds
        val t0 = System.nanoTime()
        composeRule.onAllNodes(isToggleable())[0].performClick()
        composeRule.waitForIdle()
        val elapsedMs = (System.nanoTime() - t0) / 1_000_000L
        assertTrue("VIP toggle must flip instantly (<200ms), took ${elapsedMs}ms", elapsedMs < 200L)
        composeRule.onAllNodes(isToggleable())[0].assertIsOn()

        composeRule.waitUntil(timeoutMillis = 3000) {
            vipPostCount.get() >= 1 && serverHasVip.get() &&
                vm.parentalOverview.rules.any { it.id == "mp_test_01" && it.enabled }
        }

        // 2. Simulate router HTTP 500 when toggling OFF -> must roll back cleanly to ON
        forceVipError.set(true)
        actionDelayMs.set(30)
        composeRule.onAllNodes(isToggleable())[0].performClick()
        composeRule.waitUntil(timeoutMillis = 3000) { vipPostCount.get() >= 2 }
        composeRule.waitUntil(timeoutMillis = 3000) {
            runCatching {
                composeRule.onAllNodes(isToggleable())[0].assertIsOn()
                true
            }.getOrDefault(false)
        }
    }

    @Test
    fun test05_vipMultiSelectOptimisticApplyMatchesTargetSet() = runBlocking {
        val prof = RouterProfile(
            id = "rt_sz",
            title = "主卧主路由",
            lanUrl = "http://127.0.0.1:$serverPort",
            token = "v1.root.9999999999.sig"
        )
        seedProfiles(listOf(prof), prof.id)

        val vm = ZwrtViewModel(app)
        val macA = "AA:BB:CC:00:01:02"
        val macB = "AA:BB:CC:00:01:03"

        val t0 = System.nanoTime()
        vm.applyOptimisticVipSet(setOf(macA, macB))
        val dtMs = (System.nanoTime() - t0) / 1_000_000L
        assertTrue("Optimistic multi-select VIP must be <20ms, took ${dtMs}ms", dtMs < 20L)
        val vipMacs = vm.parentalOverview.rules.filter { it.mode == "vip" && it.enabled }.map { it.mac }.toSet()
        assertEquals(setOf(macA, macB), vipMacs)
    }

    @Test
    fun test06_aiAccessPortScreenRendersToggleAndEnforcesChannelGuard() {
        val prof = RouterProfile(
            id = "rt_sz",
            title = "主卧主路由",
            lanUrl = "http://127.0.0.1:$serverPort",
            token = "v1.root.9999999999.sig"
        )
        seedProfiles(listOf(prof), prof.id)

        val vm = ZwrtViewModel(app)
        composeRule.setContent {
            ZwrtTheme(darkTheme = false) {
                AiAccessPortSubScreen(vm = vm)
            }
        }

        composeRule.onNodeWithText("AI 访问口").assertIsDisplayed()
        composeRule.waitUntil(timeoutMillis = 3000) {
            composeRule.onAllNodesWithText("允许 AI 令牌访问").fetchSemanticsNodes().isNotEmpty()
        }
        composeRule.onNodeWithText("ZeroTier 异地通道（防失联硬拦截）").assertIsDisplayed()

        // Toggle AI access ON and verify PUT /v1/ai/access activates token display
        composeRule.onAllNodes(isToggleable())[0].assertIsOff()
        composeRule.onAllNodes(isToggleable())[0].performClick()
        composeRule.waitUntil(timeoutMillis = 3000) { aiEnabled.get() }
        composeRule.waitUntil(timeoutMillis = 3000) {
            composeRule.onAllNodesWithText("显示").fetchSemanticsNodes().isNotEmpty()
        }
        composeRule.onNodeWithText("显示").performClick()
        composeRule.waitUntil(timeoutMillis = 3000) {
            composeRule.onAllNodesWithText("zwrt_ai_testtoken1234567890abcdef").fetchSemanticsNodes().isNotEmpty()
        }
    }

    @Test
    fun test07_backStackNavigationPreservesReturnChain() {
        val prof = RouterProfile(
            id = "rt_sz",
            title = "主卧主路由",
            lanUrl = "http://127.0.0.1:$serverPort",
            token = "v1.root.9999999999.sig"
        )
        seedProfiles(listOf(prof), prof.id)

        val vm = ZwrtViewModel(app)
        assertEquals(SubRoute.None, vm.subRoute)
        vm.openSub(SubRoute.Sqm)
        assertEquals(SubRoute.Sqm, vm.subRoute)
        vm.openSub(SubRoute.ClientDetail("AA:BB:CC:00:01:02"))
        assertEquals(SubRoute.ClientDetail("AA:BB:CC:00:01:02"), vm.subRoute)
        assertTrue(vm.hasSubBackStack())

        vm.closeSub()
        assertEquals(SubRoute.Sqm, vm.subRoute)
        vm.closeSub()
        assertEquals(SubRoute.None, vm.subRoute)
        assertFalse(vm.hasSubBackStack())
    }


    @Test
    fun test08_aiWindowZeroKeyLocalInspectionAndGuestWifiConfirmationCard() {
        val prof = RouterProfile(
            id = "rt_sz",
            title = "主卧主路由",
            lanUrl = "http://127.0.0.1:$serverPort",
            token = "v1.root.9999999999.sig",
            placeName = "我的家",
            province = "广东省",
            city = "深圳市",
            district = "南山区"
        )
        seedProfiles(listOf(prof), prof.id)

        val vm = ZwrtViewModel(app)
        composeRule.setContent {
            ZwrtTheme(darkTheme = false) {
                AiWindowSubScreen(vm = vm)
            }
        }

        composeRule.onNodeWithText("AI 窗口").assertIsDisplayed()
        composeRule.onNodeWithText("本地快捷指令 · 免密钥").assertIsDisplayed()

        // 1. Live read-only inspection against mock router
        composeRule.onNodeWithText("巡检全屋状态").performClick()
        composeRule.waitUntil(timeoutMillis = 3000) {
            composeRule.onAllNodesWithText("网关实时巡检汇总").fetchSemanticsNodes().isNotEmpty()
        }
        composeRule.onNodeWithText("网关实时巡检汇总").assertIsDisplayed()

        // 2. Write action must show confirmation card and NEVER execute before clicking confirm
        composeRule.onNodeWithText("开启访客热点").performClick()
        composeRule.waitUntil(timeoutMillis = 3000) {
            composeRule.onAllNodesWithText("确认执行").fetchSemanticsNodes().isNotEmpty()
        }
        assertEquals("Write action must NOT run before user confirms", 0, guestQuickHitCount.get())

        // 3. Click confirm -> hits real mock router REST endpoint and flips card to done
        composeRule.onNodeWithText("确认执行").performClick()
        composeRule.waitUntil(timeoutMillis = 3000) {
            guestQuickHitCount.get() == 1 && guestQuickEnabled.get() &&
                composeRule.onAllNodesWithText("已执行生效").fetchSemanticsNodes().isNotEmpty()
        }
        assertEquals(1, guestQuickHitCount.get())
    }

    @Test
    fun test09_aiWindowEnforcesZeroTierChannelBlockAndTier3HardBlock() {
        val prof = RouterProfile(
            id = "rt_remote",
            title = "父母家路由",
            lanUrl = "http://127.0.0.1:$serverPort",
            token = "v1.root.9999999999.sig",
            ztEnabled = true,
            ztRouterIp = "10.147.20.1",
            placeName = "父母家",
            province = "广东省",
            city = "佛山市",
            district = "顺德区"
        )
        seedProfiles(listOf(prof), prof.id)

        val vm = ZwrtViewModel(app)
        composeRule.setContent {
            ZwrtTheme(darkTheme = false) {
                AiWindowSubScreen(vm = vm)
            }
        }

        // 1. Tier-2 LAN mutation under ZeroTier effective channel -> MUST hard block
        composeRule.onNodeWithText("异地改网段测试").performClick()
        composeRule.waitUntil(timeoutMillis = 3000) {
            composeRule.onAllNodesWithText("ERR_ZT_CHANNEL_FORBIDDEN").fetchSemanticsNodes().isNotEmpty()
        }
        assertEquals("ZeroTier blocked LAN mutation must NEVER send HTTP request", 0, lanPutHitCount.get())
        assertTrue(composeRule.onAllNodesWithText("确认执行").fetchSemanticsNodes().isEmpty())

        // 2. Tier-3 global hard-forbidden endpoint -> MUST hard block
        composeRule.onNodeWithText("禁区拦截测试").performClick()
        composeRule.waitUntil(timeoutMillis = 3000) {
            composeRule.onAllNodesWithText("ERR_AI_HARD_FORBIDDEN").fetchSemanticsNodes().isNotEmpty()
        }
    }

    @Test
    fun test10_aiWindowOpenAiCompatibleLlmFlowExecutesAndProposesConfirmedWrite() {
        val prof = RouterProfile(
            id = "rt_sz",
            title = "主卧主路由",
            lanUrl = "http://127.0.0.1:$serverPort",
            token = "v1.root.9999999999.sig",
            placeName = "我的家",
            province = "广东省",
            city = "深圳市",
            district = "南山区"
        )
        seedProfiles(listOf(prof), prof.id)

        val vm = ZwrtViewModel(app)
        vm.saveAiWindowConfig(
            AiWindowConfig(
                showEntryButton = true,
                providerId = "custom",
                baseUrl = "http://127.0.0.1:$serverPort/v1",
                model = "test-llm",
                apiKey = "sk-fixture-key"
            )
        )

        composeRule.setContent {
            ZwrtTheme(darkTheme = false) {
                AiWindowSubScreen(vm = vm)
            }
        }

        composeRule.onNodeWithText("自定义兼容接口 · test-llm").assertIsDisplayed()
        vm.sendAiPrompt("帮我把访客热点打开")

        composeRule.waitUntil(timeoutMillis = 3000) {
            llmChatHitCount.get() == 1 &&
                composeRule.onAllNodesWithText("确认执行").fetchSemanticsNodes().isNotEmpty()
        }
        assertEquals(0, guestQuickHitCount.get())

        composeRule.onNodeWithText("确认执行").performClick()
        composeRule.waitUntil(timeoutMillis = 3000) {
            guestQuickHitCount.get() == 1 &&
                composeRule.onAllNodesWithText("已执行生效").fetchSemanticsNodes().isNotEmpty()
        }
    }

    @Test
    fun test11_aiEntryButtonVisibilityToggleWorksInMultiDeviceHome() {
        val prof = RouterProfile(
            id = "rt_sz",
            title = "主卧主路由",
            lanUrl = "http://127.0.0.1:$serverPort",
            token = "v1.root.9999999999.sig"
        )
        seedProfiles(listOf(prof), prof.id)

        val vm = ZwrtViewModel(app)
        composeRule.setContent {
            ZwrtTheme(darkTheme = false) {
                MultiDeviceHomeScreen(vm = vm)
            }
        }

        composeRule.onNodeWithContentDescription("AI 窗口").assertIsDisplayed()

        vm.saveAiWindowConfig(vm.aiWindowConfig.copy(showEntryButton = false))
        composeRule.waitForIdle()
        assertTrue(composeRule.onAllNodesWithContentDescription("AI 窗口").fetchSemanticsNodes().isEmpty())
    }


    @Test
    fun test12_aiAutoFetchModelsParsesOpenAiAndOllamaAndUiPicksModel() {
        val prof = RouterProfile(
            id = "rt_sz",
            title = "主卧主路由",
            lanUrl = "http://127.0.0.1:$serverPort",
            token = "v1.root.9999999999.sig"
        )
        seedProfiles(listOf(prof), prof.id)

        // 1. Direct engine verification for OpenAI /v1/models + Ollama parser
        val fetched = runBlocking {
            AiAssistantEngine.fetchAvailableModels("http://127.0.0.1:$serverPort/v1", "sk-fixture")
        }
        assertTrue("fetchAvailableModels should succeed", fetched.isSuccess)
        assertEquals(listOf("DeepSeek-V4-Pro", "Qwen4-Max", "GLM-5.4", "Kimi-K3.2-Flash", "MiniMax-M4"), fetched.getOrNull())
        val ollamaParsed = AiAssistantEngine.parseModelListResponse("""{"models":[{"name":"qwen2.5:14b"},{"name":"deepseek-r1:8b"}]}""")
        assertEquals(listOf("qwen2.5:14b", "deepseek-r1:8b"), ollamaParsed)

        // 2. Real Compose UI test: add channel -> auto-fetch models -> filter & pick GLM-5.4 -> save
        val vm = ZwrtViewModel(app)
        composeRule.setContent {
            ZwrtTheme(darkTheme = false) {
                AiWindowSettingsSubScreen(vm = vm)
            }
        }

        composeRule.onNodeWithText("新增渠道").performClick()
        composeRule.onNodeWithText("https://api.openai.com/v1").performTextInput("http://127.0.0.1:$serverPort/v1")
        composeRule.onNodeWithText("sk-...").performTextInput("sk-fixture-key")
        composeRule.onNodeWithText("自动获取模型").performClick()

        composeRule.waitUntil(timeoutMillis = 3000) {
            composeRule.onAllNodesWithText("已自动获取 5 个模型").fetchSemanticsNodes().isNotEmpty()
        }
        composeRule.onNodeWithText("共 5 个").performClick()
        composeRule.waitUntil(timeoutMillis = 3000) {
            composeRule.onAllNodesWithText("GLM-5.4").fetchSemanticsNodes().isNotEmpty()
        }
        composeRule.onNodeWithText("GLM").performClick()
        composeRule.onNodeWithText("GLM-5.4").performClick()
        composeRule.onNodeWithText("保存渠道").performClick()

        val persisted = RouterStore(app).getAiWindowConfig()
        assertEquals(1, persisted.channels.size)
        assertEquals("GLM-5.4", persisted.effectiveModel())
        assertEquals(5, persisted.activeChannel()?.cachedModels?.size)
    }

    @Test
    fun test13_aiMultiChannelManagementAndInChatQuickSwitcher() {
        val prof = RouterProfile(
            id = "rt_sz",
            title = "主卧主路由",
            lanUrl = "http://127.0.0.1:$serverPort",
            token = "v1.root.9999999999.sig"
        )
        seedProfiles(listOf(prof), prof.id)

        val chA = AiChannelProfile(
            id = "ch_a",
            name = "聚合网关A",
            providerId = "custom",
            baseUrl = "http://127.0.0.1:$serverPort/v1",
            apiKey = "sk-fixture-a",
            model = "DeepSeek-V4-Pro",
            cachedModels = listOf("DeepSeek-V4-Pro", "Qwen4-Max")
        )
        val chB = AiChannelProfile(
            id = "ch_b",
            name = "官方通道B",
            providerId = "custom",
            baseUrl = "http://127.0.0.1:$serverPort/v1",
            apiKey = "sk-fixture-b",
            model = "GLM-5.4",
            cachedModels = listOf("GLM-5.4", "Kimi-K3.2-Flash")
        )

        val vm = ZwrtViewModel(app)
        vm.upsertAiChannel(chA, activate = true)
        vm.upsertAiChannel(chB, activate = false)

        composeRule.setContent {
            ZwrtTheme(darkTheme = false) {
                AiWindowSubScreen(vm = vm)
            }
        }

        composeRule.onNodeWithText("聚合网关A · DeepSeek-V4-Pro").assertIsDisplayed()
        composeRule.onNodeWithText("聚合网关A · DeepSeek-V4-Pro").performClick()

        composeRule.waitUntil(timeoutMillis = 3000) {
            composeRule.onAllNodesWithText("切换模型渠道").fetchSemanticsNodes().isNotEmpty()
        }
        composeRule.onNodeWithText("官方通道B").performClick()
        composeRule.onNodeWithText("Kimi-K3.2-Flash").performClick()

        composeRule.waitUntil(timeoutMillis = 3000) {
            composeRule.onAllNodesWithText("官方通道B · Kimi-K3.2-Flash").fetchSemanticsNodes().isNotEmpty()
        }
        assertEquals("ch_b", vm.aiWindowConfig.activeChannelId)
        assertEquals("Kimi-K3.2-Flash", vm.aiWindowConfig.effectiveModel())
    }

    @Test
    fun test14_aiChannelDeletionFallsBackToRemainingChannelCleanly() {
        val prof = RouterProfile(
            id = "rt_sz",
            title = "主卧主路由",
            lanUrl = "http://127.0.0.1:$serverPort",
            token = "v1.root.9999999999.sig"
        )
        seedProfiles(listOf(prof), prof.id)

        val vm = ZwrtViewModel(app)
        vm.upsertAiChannel(
            AiChannelProfile("ch_1", "主渠道", "custom", "http://127.0.0.1:$serverPort/v1", "sk-1", "DeepSeek-V4-Pro", listOf("DeepSeek-V4-Pro")),
            activate = true
        )
        vm.upsertAiChannel(
            AiChannelProfile("ch_2", "备用渠道", "custom", "http://127.0.0.1:$serverPort/v1", "sk-2", "GLM-5.4", listOf("GLM-5.4")),
            activate = false
        )
        assertEquals("ch_1", vm.aiWindowConfig.activeChannelId)
        vm.deleteAiChannel("ch_1")
        assertEquals("ch_2", vm.aiWindowConfig.activeChannelId)
        assertEquals("GLM-5.4", vm.aiWindowConfig.effectiveModel())
    }
}
