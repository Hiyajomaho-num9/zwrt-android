package com.zwrt.mobile.net

import com.zwrt.mobile.model.*
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import org.json.JSONArray
import org.json.JSONObject
import java.net.HttpURLConnection
import java.net.URL
import java.util.Locale
import java.util.UUID

object AiAssistantEngine {

    val PROVIDER_PRESETS: List<AiProviderPreset> = listOf(
        AiProviderPreset(
            id = "deepseek",
            name = "DeepSeek",
            baseUrl = "https://api.deepseek.com/v1",
            defaultModel = "deepseek-chat",
            desc = "响应快，中文网络运维指令稳定"
        ),
        AiProviderPreset(
            id = "qwen",
            name = "通义千问 (百炼)",
            baseUrl = "https://dashscope.aliyuncs.com/compatible-mode/v1",
            defaultModel = "qwen-plus",
            desc = "国内直连低延迟，兼容 OpenAI 对话协议"
        ),
        AiProviderPreset(
            id = "gemini",
            name = "Google Gemini",
            baseUrl = "https://generativelanguage.googleapis.com/v1beta/openai",
            defaultModel = "gemini-2.5-flash",
            desc = "长上下文稳定，原生兼容 OpenAI 端点"
        ),
        AiProviderPreset(
            id = "siliconflow",
            name = "硅基流动",
            baseUrl = "https://api.siliconflow.cn/v1",
            defaultModel = "Qwen/Qwen2.5-72B-Instruct",
            desc = "开源大模型聚合接口，高性价比"
        ),
        AiProviderPreset(
            id = "ollama",
            name = "局域网 Ollama",
            baseUrl = "http://192.168.1.100:11434/v1",
            defaultModel = "qwen2.5:14b",
            desc = "纯内网本地推理，免外部密钥"
        ),
        AiProviderPreset(
            id = "custom",
            name = "自定义兼容接口",
            baseUrl = "https://api.openai.com/v1",
            defaultModel = "gpt-4o-mini",
            desc = "任意标准 /v1/chat/completions 端点"
        )
    )

    private val TIER2_LAN_ONLY_PATHS = setOf(
        "/v1/network/lan",
        "/v1/network/wifi",
        "/v1/wifi/optimize-channel",
        "/v1/network/firewall",
        "/v1/network/mesh",
        "/v1/network/mesh/wps",
        "/v1/network/mesh/scan",
        "/v1/network/mesh/node/action",
        "/v1/toolbox/system",
        "/v1/toolbox/health/optimize",
        "/v1/plugins/toggle",
        "/v1/extensions/save",
        "/v1/extensions/action"
    )

    private val ACTION_BLOCK_REGEX = Regex("```zwrt-action\\s*([\\s\\S]*?)```", RegexOption.IGNORE_CASE)

    fun presetById(id: String): AiProviderPreset =
        PROVIDER_PRESETS.firstOrNull { it.id == id } ?: PROVIDER_PRESETS.first()

    fun resolveEffectiveChannel(
        target: RouterProfile,
        activeProfile: RouterProfile,
        activeChannel: ActiveChannel
    ): ActiveChannel {
        if (target.id == activeProfile.id) {
            return if (activeChannel == ActiveChannel.OFFLINE && target.ztEnabled && target.ztRouterIp.isNotBlank()) {
                ActiveChannel.ZEROTIER
            } else {
                activeChannel
            }
        }
        return if (target.ztEnabled && target.ztRouterIp.isNotBlank()) {
            ActiveChannel.ZEROTIER
        } else {
            ActiveChannel.LAN
        }
    }

    fun channelDisplayLabel(ch: ActiveChannel): String = when (ch) {
        ActiveChannel.LAN -> "物理局域网"
        ActiveChannel.ZEROTIER -> "ZeroTier 异地受控"
        ActiveChannel.REMOTE -> "远程异地通道"
        ActiveChannel.OFFLINE -> "离线/未探测"
    }

    /**
     * Authoritative client-side channel & tier safety gate (mirrors zwrt-agentd src/ai_access.rs).
     * Returns null if allowed, or an AiGuardBlockCard if hard-blocked.
     */
    fun evaluateActionSafety(
        target: RouterProfile,
        channel: ActiveChannel,
        method: String,
        rawPath: String,
        bodyObj: JSONObject?
    ): AiGuardBlockCard? {
        val m = method.trim().uppercase(Locale.US)
        val path = rawPath.trim().substringBefore("?")
        val isWrite = m != "GET" && m != "HEAD"
        val region = target.regionShort().ifBlank { target.placeName.ifBlank { "未标注地区" } }
        val chLabel = channelDisplayLabel(channel)

        val isTier3 = path == "/v1/ai/access" ||
            path == "/v1/toolbox/backup" ||
            path == "/v1/luci/sso" ||
            path.startsWith("/v1/webproxy/") ||
            path.startsWith("/v1/auth/") ||
            (isWrite && path in setOf("/v1/network/wan", "/v1/network/pon", "/v1/zerotier/join")) ||
            (isWrite && path == "/v1/toolbox/system" && bodyObj?.optString("action") == "password")

        if (isTier3) {
            return AiGuardBlockCard(
                code = "ERR_AI_HARD_FORBIDDEN",
                title = "全局安全禁区已拦截",
                routerTitle = target.title.ifBlank { "ZWRT 路由器" },
                routerRegion = region,
                channelLabel = chLabel,
                reason = "宽带拨号、光纤 LOID、ZeroTier 组网、管理员密码、配置备份及 LuCI 代理属于物理封禁区，AI 窗口与路由器底层均永久禁止操作。",
                isZeroTierGuard = false
            )
        }

        if (isWrite && channel != ActiveChannel.LAN && path in TIER2_LAN_ONLY_PATHS) {
            return AiGuardBlockCard(
                code = "ERR_ZT_CHANNEL_FORBIDDEN",
                title = "ZeroTier 异地防失联拦截",
                routerTitle = target.title.ifBlank { "ZWRT 路由器" },
                routerRegion = region,
                channelLabel = chLabel,
                reason = "当前处于异地通道，禁止经 AI 修改局域网网段、主无线射频、防火墙、Mesh 拓扑或整机重启，防止远端断联失控。请回到物理局域网直连后操作。",
                isZeroTierGuard = true
            )
        }

        if (isWrite && channel != ActiveChannel.LAN && path == "/v1/network/sqm" && bodyObj != null) {
            val enabled = bodyObj.optBoolean("enabled", false)
            val dl = bodyObj.optInt("download_mbps", 0)
            val ul = bodyObj.optInt("upload_mbps", 0)
            if (enabled && ((dl in 1..9) || (ul in 1..9))) {
                return AiGuardBlockCard(
                    code = "ERR_ZT_BW_FLOOR",
                    title = "ZeroTier 异地带宽保底拦截",
                    routerTitle = target.title.ifBlank { "ZWRT 路由器" },
                    routerRegion = region,
                    channelLabel = chLabel,
                    reason = "异地通道下 SQM 带宽整形上下行不得低于 10 Mbps，避免把远程控制通道压死。",
                    isZeroTierGuard = true
                )
            }
        }

        return null
    }

    fun resolveTargetProfile(
        prompt: String,
        profiles: List<RouterProfile>,
        activeProfile: RouterProfile
    ): RouterProfile {
        val text = prompt.trim()
        if (text.isBlank() || profiles.size <= 1) return activeProfile
        val matched = profiles.firstOrNull { p ->
            (p.title.isNotBlank() && text.contains(p.title, ignoreCase = true)) ||
                (p.placeName.isNotBlank() && p.placeName != "我的家" && text.contains(p.placeName, ignoreCase = true)) ||
                (p.district.isNotBlank() && text.contains(p.district.removeSuffix("区").removeSuffix("县"), ignoreCase = true)) ||
                (p.city.isNotBlank() && text.contains(p.city.removeSuffix("市"), ignoreCase = true))
        }
        return matched ?: activeProfile
    }

    suspend fun handleUserPrompt(
        prompt: String,
        config: AiWindowConfig,
        profiles: List<RouterProfile>,
        activeProfile: RouterProfile,
        activeChannel: ActiveChannel,
        activeOverview: OverviewState,
        activeClients: List<ClientDevice>,
        history: List<AiChatMessage>
    ): AiChatMessage {
        val target = resolveTargetProfile(prompt, profiles, activeProfile)
        val channel = resolveEffectiveChannel(target, activeProfile, activeChannel)

        // If user has configured a remote OpenAI-compatible API key or local Ollama, call LLM first
        if (config.hasRemoteModelReady()) {
            return runRemoteModelFlow(
                prompt = prompt,
                config = config,
                profiles = profiles,
                activeProfile = activeProfile,
                activeChannel = activeChannel,
                activeOverview = activeOverview,
                activeClients = activeClients,
                history = history
            )
        }

        // Zero-Key Local Fast-Path (real REST reads + real confirmed write proposals + real safety guards)
        return runLocalFastPath(
            prompt = prompt,
            target = target,
            channel = channel,
            profiles = profiles,
            activeProfile = activeProfile,
            activeChannel = activeChannel
        )
    }

    private suspend fun runLocalFastPath(
        prompt: String,
        target: RouterProfile,
        channel: ActiveChannel,
        profiles: List<RouterProfile>,
        activeProfile: RouterProfile,
        activeChannel: ActiveChannel
    ): AiChatMessage {
        val lower = prompt.lowercase(Locale.US)
        val region = target.regionShort().ifBlank { target.placeName.ifBlank { "默认网关" } }

        // 1. Tier-3 Hard-Forbidden intents
        if (lower.contains("pppoe") || lower.contains("拨号") || lower.contains("loid") ||
            lower.contains("光猫注册") || lower.contains("管理密码") || lower.contains("改密码") ||
            lower.contains("备份") || lower.contains("zerotier网络")
        ) {
            val blockPath = when {
                lower.contains("loid") || lower.contains("光猫") -> "/v1/network/pon"
                lower.contains("管理密码") || lower.contains("改密码") -> "/v1/toolbox/system"
                lower.contains("备份") -> "/v1/toolbox/backup"
                else -> "/v1/network/wan"
            }
            val blockBody = if (blockPath == "/v1/toolbox/system") JSONObject().put("action", "password") else JSONObject()
            val guard = evaluateActionSafety(target, channel, "PUT", blockPath, blockBody)
            return AiChatMessage(
                id = UUID.randomUUID().toString(),
                isUser = false,
                text = "该请求触及全局高危物理禁区，已被安全沙箱拦截。",
                guardBlock = guard
            )
        }

        // 2. Tier-2 LAN-only mutation intents (LAN IP / main Wi-Fi / firewall / reboot)
        if (lower.contains("网段") || lower.contains("lan") || lower.contains("主wifi") ||
            lower.contains("主无线") || lower.contains("防火墙") || lower.contains("重启")
        ) {
            val (path, method, bodyObj, title, summary) = when {
                lower.contains("重启") -> listOf("/v1/toolbox/system", "POST", JSONObject().put("action", "reboot"), "重启路由器", "执行整机重启（中断约 45 秒）")
                lower.contains("防火墙") -> listOf("/v1/network/firewall", "PUT", JSONObject(), "修改防火墙配置", "调整网关防火墙与 NAT 策略")
                lower.contains("主wifi") || lower.contains("主无线") -> listOf("/v1/network/wifi", "PUT", JSONObject(), "修改主无线配置", "调整 2.4G / 5G 主 Wi-Fi 参数")
                else -> listOf("/v1/network/lan", "PUT", JSONObject().put("ipaddr", "192.168.10.1"), "修改局域网网段", "修改 br-lan 网关 IP 与 DHCP 网段")
            }
            val guard = evaluateActionSafety(target, channel, method as String, path as String, bodyObj as JSONObject)
            if (guard != null) {
                return AiChatMessage(
                    id = UUID.randomUUID().toString(),
                    isUser = false,
                    text = "检测到异地通道下尝试执行局域网现场级变更，已自动拦截以防止失联。",
                    guardBlock = guard
                )
            }
            return AiChatMessage(
                id = UUID.randomUUID().toString(),
                isUser = false,
                text = "当前处于物理局域网直连，已生成操作确认卡，核对无误后点击确认执行。",
                actionProposal = AiActionProposal(
                    routerId = target.id,
                    routerTitle = target.title.ifBlank { "ZWRT 路由器" },
                    routerRegion = region,
                    channelLabel = channelDisplayLabel(channel),
                    isLanChannel = true,
                    method = method,
                    path = path,
                    bodyJson = bodyObj.toString(),
                    title = title as String,
                    summary = summary as String
                )
            )
        }

        // 3. Guest Wi-Fi toggle (Tier 1 allowed on LAN & ZeroTier with confirmation card)
        if (lower.contains("访客")) {
            val enable = !(lower.contains("关") || lower.contains("停") || lower.contains("off"))
            val body = JSONObject().put("enabled", enable)
            return AiChatMessage(
                id = UUID.randomUUID().toString(),
                isUser = false,
                text = "已为「${target.title}」准备好独立访客热点切换指令，确认后立即下发（仅热切独立 VAP，不影响主 Wi-Fi）。",
                actionProposal = AiActionProposal(
                    routerId = target.id,
                    routerTitle = target.title.ifBlank { "ZWRT 路由器" },
                    routerRegion = region,
                    channelLabel = channelDisplayLabel(channel),
                    isLanChannel = channel == ActiveChannel.LAN,
                    method = "POST",
                    path = "/v1/wifi/guest-quick",
                    bodyJson = body.toString(),
                    title = if (enable) "开启访客热点" else "关闭访客热点",
                    summary = if (enable) "启用独立隔离访客无线网络" else "关闭访客无线网络"
                )
            )
        }

        // 4. Ack all new strangers
        if (lower.contains("已知") || lower.contains("陌生") || lower.contains("新终端")) {
            val body = JSONObject().put("action", "ack_all_new")
            return AiChatMessage(
                id = UUID.randomUUID().toString(),
                isUser = false,
                text = "已生成一键标记已知终端确认卡，确认后将清除当前所有新设备提醒。",
                actionProposal = AiActionProposal(
                    routerId = target.id,
                    routerTitle = target.title.ifBlank { "ZWRT 路由器" },
                    routerRegion = region,
                    channelLabel = channelDisplayLabel(channel),
                    isLanChannel = channel == ActiveChannel.LAN,
                    method = "POST",
                    path = "/v1/clients/action",
                    bodyJson = body.toString(),
                    title = "全部新终端标为已知",
                    summary = "将「${target.title}」当前所有首次连入终端标记为已知"
                )
            )
        }

        // 5. SQM Profile quick switch
        if (lower.contains("游戏优先") || lower.contains("办公会议") || lower.contains("智能均衡") || lower.contains("流控")) {
            val (profKey, profLabel) = when {
                lower.contains("游戏") -> "gaming" to "游戏低延迟优先"
                lower.contains("办公") || lower.contains("会议") -> "work" to "办公会议稳定优先"
                else -> "balanced" to "全屋智能均衡"
            }
            val body = JSONObject().apply {
                put("enabled", true)
                put("profile", profKey)
            }
            return AiChatMessage(
                id = UUID.randomUUID().toString(),
                isUser = false,
                text = "已准备切换「${target.title}」智能流控策略为「$profLabel」，确认后生效。",
                actionProposal = AiActionProposal(
                    routerId = target.id,
                    routerTitle = target.title.ifBlank { "ZWRT 路由器" },
                    routerRegion = region,
                    channelLabel = channelDisplayLabel(channel),
                    isLanChannel = channel == ActiveChannel.LAN,
                    method = "POST",
                    path = "/v1/network/sqm",
                    bodyJson = body.toString(),
                    title = "切换智能流控场景",
                    summary = "切换为「$profLabel」队列策略"
                )
            )
        }

        // 6. Read-only live online clients list
        if (lower.contains("终端") || lower.contains("连网") || lower.contains("谁在用")) {
            return runCatching {
                val clients = ZwrtApiClient.fetchClients(target, forceRefresh = false)
                val online = clients.filter { it.online }
                val rows = online.take(8).map { c ->
                    val name = c.name.ifBlank { c.hostname.ifBlank { c.mac } }
                    val tag = buildString {
                        append(c.ip.ifBlank { "-" })
                        if (c.band.isNotBlank()) append(" · ${c.band}")
                        if (c.isNew) append(" · 新接入")
                        if (c.blocked) append(" · 已禁网")
                    }
                    AiMetricRow(name, tag, if (c.blocked) "err" else if (c.isNew) "warn" else "normal")
                }
                val newCnt = clients.count { it.isNew }
                AiChatMessage(
                    id = UUID.randomUUID().toString(),
                    isUser = false,
                    text = "「${target.title}」当前共 ${online.size} 台在线终端（新接入 $newCnt 台）。",
                    metricCard = AiMetricCard(
                        title = "${target.title} · 在线终端清单",
                        subtitle = "$region · ${channelDisplayLabel(channel)}",
                        rows = if (rows.isEmpty()) listOf(AiMetricRow("在线终端", "暂无在线记录", "normal")) else rows
                    )
                )
            }.getOrElse { err ->
                AiChatMessage(
                    id = UUID.randomUUID().toString(),
                    isUser = false,
                    text = "读取「${target.title}」在线终端失败：${err.message ?: "网关未连接"}"
                )
            }
        }

        // 7. Read-only live multi-device / single-device status inspection
        if (lower.contains("巡检") || lower.contains("状态") || lower.contains("概览") ||
            lower.contains("速率") || lower.contains("光衰") || lower.contains("全部")
        ) {
            val targets = if (lower.contains("全部") || lower.contains("全屋") || lower.contains("多设备")) {
                profiles.filter { it.token.isNotBlank() }.ifEmpty { listOf(target) }
            } else {
                listOf(target)
            }
            val rows = mutableListOf<AiMetricRow>()
            var okCount = 0
            for (p in targets) {
                val res = runCatching { ZwrtApiClient.fetchOverview(p) }.getOrNull()
                val loc = p.regionShort().ifBlank { p.placeName }
                if (res != null) {
                    okCount++
                    val rxStr = String.format(Locale.US, "%.1f", res.rxMbps)
                    val txStr = String.format(Locale.US, "%.1f", res.txMbps)
                    val detail = "在线 ${res.onlineClients} 台 · 下行 ${rxStr}M / 上行 ${txStr}M · CPU ${res.cpuPct}%"
                    rows.add(AiMetricRow("${p.title} ($loc)", detail, "ok"))
                    if (res.pon.present) {
                        rows.add(
                            AiMetricRow(
                                "${p.title} · 光模块",
                                "收光 ${String.format(Locale.US, "%.1f", res.pon.rxDbm)} dBm · 温度 ${res.pon.tempC} C",
                                "brand"
                            )
                        )
                    }
                    if (res.newClients > 0) {
                        rows.add(AiMetricRow("${p.title} · 新终端提醒", "${res.newClients} 台首次连入", "warn"))
                    }
                } else {
                    val chLbl = channelDisplayLabel(resolveEffectiveChannel(p, activeProfile, activeChannel))
                    rows.add(AiMetricRow("${p.title} ($loc)", "暂未连上 ($chLbl)", "err"))
                }
            }
            return AiChatMessage(
                id = UUID.randomUUID().toString(),
                isUser = false,
                text = "已完成 ${targets.size} 台网关实时巡检，其中 $okCount 台在线响应正常。",
                metricCard = AiMetricCard(
                    title = "网关实时巡检汇总",
                    subtitle = "物理局域网及内置 ZeroTier 直连实时采集",
                    rows = rows
                )
            )
        }

        // Default zero-key guidance
        return AiChatMessage(
            id = UUID.randomUUID().toString(),
            isUser = false,
            text = "当前为「本地免密钥快捷指令模式」。你可以直接点击下方快捷指令（巡检全屋状态、查看在线终端、开启访客热点、新终端标为已知、切游戏优先），或点击右上角「设置」填入 DeepSeek / 通义千问 / Gemini / 本地 Ollama 密钥以启用自由自然语言对话。"
        )
    }

    private suspend fun runRemoteModelFlow(
        prompt: String,
        config: AiWindowConfig,
        profiles: List<RouterProfile>,
        activeProfile: RouterProfile,
        activeChannel: ActiveChannel,
        activeOverview: OverviewState,
        activeClients: List<ClientDevice>,
        history: List<AiChatMessage>
    ): AiChatMessage {
        val systemPrompt = buildCompactSkillSystemPrompt(
            profiles = profiles,
            activeProfile = activeProfile,
            activeChannel = activeChannel,
            activeOverview = activeOverview,
            activeClients = activeClients
        )
        val messages = JSONArray()
        messages.put(JSONObject().put("role", "system").put("content", systemPrompt))
        history.takeLast(8).forEach { m ->
            messages.put(JSONObject().put("role", if (m.isUser) "user" else "assistant").put("content", m.text))
        }
        messages.put(JSONObject().put("role", "user").put("content", prompt))

        val firstReply = try {
            callOpenAiCompatibleChat(config, messages)
        } catch (e: Exception) {
            return AiChatMessage(
                id = UUID.randomUUID().toString(),
                isUser = false,
                text = "模型接口调用失败：${e.message ?: "请检查 Base URL、模型名称与 API Key"}"
            )
        }

        val actionMatch = ACTION_BLOCK_REGEX.find(firstReply)
        val cleanText = firstReply.replace(ACTION_BLOCK_REGEX, "").trim()
        if (actionMatch == null) {
            return AiChatMessage(
                id = UUID.randomUUID().toString(),
                isUser = false,
                text = cleanText.ifBlank { firstReply }
            )
        }

        val actionJson = runCatching { JSONObject(actionMatch.groupValues[1].trim()) }.getOrNull()
            ?: return AiChatMessage(
                id = UUID.randomUUID().toString(),
                isUser = false,
                text = cleanText.ifBlank { firstReply }
            )

        val rid = actionJson.optString("router_id", "").trim()
        val target = profiles.firstOrNull { it.id == rid || it.title == rid }
            ?: resolveTargetProfile(prompt, profiles, activeProfile)
        val channel = resolveEffectiveChannel(target, activeProfile, activeChannel)
        val method = actionJson.optString("method", "GET").trim().uppercase(Locale.US)
        val path = actionJson.optString("path", "").trim()
        val bodyObj = actionJson.optJSONObject("body")
        val kind = actionJson.optString("kind", if (method == "GET") "read" else "write").lowercase(Locale.US)
        val title = actionJson.optString("title", "路由器操作").ifBlank { "路由器操作" }
        val summary = actionJson.optString("summary", "$method $path").ifBlank { "$method $path" }
        val region = target.regionShort().ifBlank { target.placeName.ifBlank { "未标注地区" } }

        // Deterministic safety gate ALWAYS runs before executing or proposing anything!
        val guard = evaluateActionSafety(target, channel, method, path, bodyObj)
        if (guard != null) {
            return AiChatMessage(
                id = UUID.randomUUID().toString(),
                isUser = false,
                text = cleanText.ifBlank { "该操作已触发安全规则硬拦截。" },
                guardBlock = guard
            )
        }

        if (kind == "read" && method == "GET" && path.startsWith("/v1/")) {
            val dataRes = runCatching {
                ZwrtApiClient.executeAiRestAction(target, "GET", path, null)
            }
            return dataRes.fold(
                onSuccess = { jsonResp ->
                    val snippet = jsonResp.toString().take(2800)
                    messages.put(JSONObject().put("role", "assistant").put("content", firstReply))
                    messages.put(
                        JSONObject().put("role", "user").put(
                            "content",
                            "路由器「${target.title}」($path) 返回实时 JSON：$snippet\n请用简洁中文给出结论，不要再输出 zwrt-action 代码块。"
                        )
                    )
                    val finalReply = runCatching { callOpenAiCompatibleChat(config, messages) }
                        .getOrElse { cleanText.ifBlank { "已获取「${target.title}」实时数据。" } }
                        .replace(ACTION_BLOCK_REGEX, "")
                        .trim()
                    val summaryRows = buildMetricRowsFromJson(path, jsonResp)
                    AiChatMessage(
                        id = UUID.randomUUID().toString(),
                        isUser = false,
                        text = finalReply.ifBlank { "已拉取「${target.title}」实时状态。" },
                        metricCard = if (summaryRows.isNotEmpty()) {
                            AiMetricCard(
                                title = "${target.title} · $title",
                                subtitle = "$region · ${channelDisplayLabel(channel)}",
                                rows = summaryRows
                            )
                        } else null
                    )
                },
                onFailure = { err ->
                    AiChatMessage(
                        id = UUID.randomUUID().toString(),
                        isUser = false,
                        text = "尝试读取「${target.title}」($path) 未成功：${err.message}"
                    )
                }
            )
        }

        // Write action -> NEVER auto-execute; always show native confirmation card!
        return AiChatMessage(
            id = UUID.randomUUID().toString(),
            isUser = false,
            text = cleanText.ifBlank { "已生成「${target.title}」操作确认卡，请核对目标网关与通道状态后点击确认执行。" },
            actionProposal = AiActionProposal(
                routerId = target.id,
                routerTitle = target.title.ifBlank { "ZWRT 路由器" },
                routerRegion = region,
                channelLabel = channelDisplayLabel(channel),
                isLanChannel = channel == ActiveChannel.LAN,
                method = method,
                path = path,
                bodyJson = (bodyObj ?: JSONObject()).toString(),
                title = title,
                summary = summary
            )
        )
    }

    private fun buildMetricRowsFromJson(path: String, o: JSONObject): List<AiMetricRow> {
        val rows = mutableListOf<AiMetricRow>()
        if (path == "/v1/overview") {
            rows.add(AiMetricRow("设备型号", o.optString("model", "ZWRT"), "normal"))
            rows.add(AiMetricRow("在线终端", "${o.optInt("online_clients", 0)} 台", "ok"))
            rows.add(
                AiMetricRow(
                    "实时速率",
                    String.format(Locale.US, "下行 %.1fM / 上行 %.1fM", o.optDouble("rx_mbps", 0.0), o.optDouble("tx_mbps", 0.0)),
                    "brand"
                )
            )
            rows.add(AiMetricRow("系统负载", "CPU ${o.optInt("cpu_pct", 0)}% · 内存 ${o.optInt("mem_pct", 0)}%", "normal"))
        } else if (path == "/v1/clients") {
            val arr = o.optJSONArray("clients") ?: JSONArray()
            var shown = 0
            for (i in 0 until arr.length()) {
                val c = arr.optJSONObject(i) ?: continue
                if (!c.optBoolean("online", false)) continue
                val n = c.optString("name").ifBlank { c.optString("hostname").ifBlank { c.optString("mac") } }
                rows.add(AiMetricRow(n, "${c.optString("ip", "-")} · ${c.optString("band", "")}", "normal"))
                shown++
                if (shown >= 6) break
            }
        }
        return rows
    }

    private fun buildCompactSkillSystemPrompt(
        profiles: List<RouterProfile>,
        activeProfile: RouterProfile,
        activeChannel: ActiveChannel,
        activeOverview: OverviewState,
        activeClients: List<ClientDevice>
    ): String {
        val routersDesc = profiles.joinToString("\n") { p ->
            val ch = resolveEffectiveChannel(p, activeProfile, activeChannel)
            val loc = p.regionShort().ifBlank { p.placeName }
            "- id=${p.id}, title=${p.title}, region=$loc, channel=${if (ch == ActiveChannel.LAN) "lan" else "zerotier"}"
        }
        val activeCliSnippet = activeClients.filter { it.online }.take(10).joinToString("; ") { c ->
            "${c.name.ifBlank { c.hostname }}(mac=${c.mac},ip=${c.ip},new=${c.isNew},blocked=${c.blocked})"
        }
        return """
你是 ZWRT 路由器管家内置 AI 助手，直接基于纯 REST 接口协助用户巡检与管控路由器，简洁专业，不使用表情符号。

【已绑定路由器】
$routersDesc
当前活跃路由实时状态：${activeProfile.title}，在线终端 ${activeOverview.onlineClients} 台，新接入 ${activeOverview.newClients} 台，下行 ${String.format(Locale.US, "%.1f", activeOverview.rxMbps)} Mbps，上行 ${String.format(Locale.US, "%.1f", activeOverview.txMbps)} Mbps，访客WiFi=${activeOverview.guestOn}。
活跃在线终端摘要：$activeCliSnippet

【铁律安全分级】
1. Tier 3 永禁（无论局域网还是 ZeroTier 绝不允许写）：/v1/network/wan, /v1/network/pon, /v1/zerotier/join, /v1/toolbox/system(action=password), /v1/toolbox/backup, /v1/ai/access, /v1/luci/sso。
2. Tier 2 仅限物理局域网（目标 channel=zerotier 时严禁修改）：/v1/network/lan, /v1/network/wifi, /v1/network/firewall, /v1/network/mesh*, /v1/toolbox/system(reboot), /v1/plugins/toggle。
3. Tier 1 日常管控（局域网与 ZeroTier 均允许，但必须经 App 弹出确认卡由用户点击确认）：
   - 独立访客热点：POST /v1/wifi/guest-quick {"enabled":true|false}
   - 终端操作：POST /v1/clients/action {"action":"ack_all_new"} 或 {"action":"block","mac":"...","blocked":true|false} 或 {"action":"wol","mac":"..."}
   - 优先转发规则：POST /v1/parental/rule {"action":"upsert","id":"","name":"优先转发","enabled":true,"mac":"...","mode":"vip","target_queue":1}
   - 智能流控场景：POST /v1/network/sqm {"enabled":true,"profile":"balanced"|"gaming"|"work"}

【输出格式】
若只需直接回答，输出简洁中文即可。
若需要查询实时数据或发起修改操作，先写一句简短中文说明，再附带唯一一个代码块：
```zwrt-action
{"kind":"read|write","router_id":"目标id","method":"GET|POST|PUT","path":"/v1/...","body":{},"title":"卡片标题","summary":"简明影响描述"}
```
""".trimIndent()
    }

    fun normalizeModelsUrls(rawBaseUrl: String): List<String> {
        val clean = rawBaseUrl.trim().trimEnd('/')
            .removeSuffix("/chat/completions")
            .removeSuffix("/models")
            .trimEnd('/')
        if (clean.isBlank()) return emptyList()
        val urls = linkedSetOf<String>()
        urls.add("$clean/models")
        if (!clean.endsWith("/v1")) {
            urls.add("$clean/v1/models")
        }
        val origin = clean.removeSuffix("/v1").trimEnd('/')
        if (origin.isNotBlank()) {
            urls.add("$origin/api/tags")
        }
        return urls.toList()
    }

    fun extractModelFamily(modelId: String): String {
        val low = modelId.lowercase(Locale.US)
        return when {
            low.contains("deepseek") -> "DeepSeek"
            low.contains("qwen") -> "Qwen"
            low.contains("glm") -> "GLM"
            low.contains("kimi") || low.contains("moonshot") -> "Kimi"
            low.contains("claude") -> "Claude"
            low.contains("gemini") -> "Gemini"
            low.contains("gpt") || low.startsWith("o1") || low.startsWith("o3") || low.startsWith("o4") -> "GPT"
            low.contains("minimax") -> "MiniMax"
            low.contains("llama") -> "Llama"
            else -> "其他"
        }
    }

    suspend fun fetchAvailableModels(
        rawBaseUrl: String,
        apiKey: String
    ): Result<List<String>> = withContext(Dispatchers.IO) {
        val candidates = normalizeModelsUrls(rawBaseUrl)
        if (candidates.isEmpty()) {
            return@withContext Result.failure(IllegalArgumentException("请先填写有效的接口 Base URL"))
        }
        var lastError = "未获取到模型列表"
        for (urlStr in candidates) {
            var conn: HttpURLConnection? = null
            try {
                conn = (URL(urlStr).openConnection() as HttpURLConnection).apply {
                    requestMethod = "GET"
                    connectTimeout = 8_000
                    readTimeout = 15_000
                    setRequestProperty("Accept", "application/json")
                    if (apiKey.isNotBlank()) {
                        setRequestProperty("Authorization", "Bearer ${apiKey.trim()}")
                    }
                }
                val code = conn.responseCode
                val stream = if (code in 200..299) conn.inputStream else (conn.errorStream ?: conn.inputStream)
                val txt = stream?.bufferedReader()?.use { it.readText() } ?: ""
                if (code !in 200..299) {
                    val errMsg = runCatching {
                        JSONObject(txt).optJSONObject("error")?.optString("message").orEmpty()
                    }.getOrDefault("")
                    lastError = errMsg.ifBlank { "HTTP $code ($urlStr)" }
                    continue
                }
                val parsed = parseModelListResponse(txt)
                if (parsed.isNotEmpty()) {
                    return@withContext Result.success(parsed)
                }
                lastError = "接口返回成功但模型列表为空"
            } catch (e: Exception) {
                lastError = e.message ?: e.javaClass.simpleName
            } finally {
                runCatching { conn?.disconnect() }
            }
        }
        Result.failure(IllegalStateException(lastError))
    }

    internal fun parseModelListResponse(rawJson: String): List<String> {
        val trimmed = rawJson.trim()
        if (trimmed.isEmpty()) return emptyList()
        val out = LinkedHashSet<String>()
        if (trimmed.startsWith("[")) {
            val arr = JSONArray(trimmed)
            for (i in 0 until arr.length()) {
                val item = arr.opt(i)
                when (item) {
                    is String -> if (item.isNotBlank()) out.add(item.trim())
                    is JSONObject -> {
                        val id = item.optString("id").ifBlank { item.optString("name") }.trim()
                        if (id.isNotBlank()) out.add(id)
                    }
                }
            }
            return out.toList()
        }
        val obj = JSONObject(trimmed)
        val dataArr = obj.optJSONArray("data")
        if (dataArr != null) {
            for (i in 0 until dataArr.length()) {
                val item = dataArr.opt(i)
                when (item) {
                    is String -> if (item.isNotBlank()) out.add(item.trim())
                    is JSONObject -> {
                        val id = item.optString("id").ifBlank { item.optString("name") }.trim()
                        if (id.isNotBlank()) out.add(id)
                    }
                }
            }
        }
        val modelsArr = obj.optJSONArray("models")
        if (modelsArr != null) {
            for (i in 0 until modelsArr.length()) {
                val item = modelsArr.opt(i)
                when (item) {
                    is String -> if (item.isNotBlank()) out.add(item.trim())
                    is JSONObject -> {
                        val id = item.optString("id")
                            .ifBlank { item.optString("name") }
                            .ifBlank { item.optString("model") }
                            .trim()
                        if (id.isNotBlank()) out.add(id)
                    }
                }
            }
        }
        return out.toList()
    }

    suspend fun callOpenAiCompatibleChat(
        config: AiWindowConfig,
        messages: JSONArray
    ): String = withContext(Dispatchers.IO) {
        val base = config.effectiveBaseUrl().trim().trimEnd('/')
        val urlStr = if (base.endsWith("/chat/completions")) base else "$base/chat/completions"
        val key = config.effectiveApiKey().trim()
        val modelName = config.effectiveModel().trim()
        val conn = (URL(urlStr).openConnection() as HttpURLConnection).apply {
            requestMethod = "POST"
            connectTimeout = 10_000
            readTimeout = 28_000
            doOutput = true
            setRequestProperty("Content-Type", "application/json; charset=utf-8")
            setRequestProperty("Accept", "application/json")
            if (key.isNotBlank()) {
                setRequestProperty("Authorization", "Bearer $key")
            }
        }
        try {
            val payload = JSONObject().apply {
                put("model", modelName)
                put("stream", false)
                put("temperature", 0.2)
                put("messages", messages)
            }
            conn.outputStream.use { it.write(payload.toString().toByteArray(Charsets.UTF_8)) }
            val code = conn.responseCode
            val stream = if (code in 200..299) conn.inputStream else (conn.errorStream ?: conn.inputStream)
            val txt = stream?.bufferedReader()?.use { it.readText() } ?: ""
            if (code !in 200..299) {
                val errMsg = runCatching {
                    JSONObject(txt).optJSONObject("error")?.optString("message").orEmpty()
                }.getOrDefault("")
                throw IllegalStateException(errMsg.ifBlank { "HTTP $code" })
            }
            val res = JSONObject(txt)
            val choices = res.optJSONArray("choices")
            val content = choices?.optJSONObject(0)?.optJSONObject("message")?.optString("content") ?: ""
            if (content.isBlank()) throw IllegalStateException("模型返回空内容")
            content.trim()
        } finally {
            runCatching { conn.disconnect() }
        }
    }

    suspend fun testModelConnection(config: AiWindowConfig): Pair<Boolean, String> = withContext(Dispatchers.IO) {
        if (!config.hasRemoteModelReady()) {
            return@withContext false to "请先填写有效的接口地址、模型名称与 API Key"
        }
        val t0 = System.currentTimeMillis()
        try {
            val msgs = JSONArray().put(JSONObject().put("role", "user").put("content", "回复OK"))
            callOpenAiCompatibleChat(config, msgs)
            val ms = System.currentTimeMillis() - t0
            true to "模型连通正常 (${ms}ms)"
        } catch (e: Exception) {
            false to "连通失败：${e.message ?: "请检查网络与密钥"}"
        }
    }
}
