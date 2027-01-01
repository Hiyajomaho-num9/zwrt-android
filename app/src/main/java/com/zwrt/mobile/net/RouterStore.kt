package com.zwrt.mobile.net

import android.content.Context
import com.zwrt.mobile.model.AiChannelProfile
import com.zwrt.mobile.model.AiWindowConfig
import com.zwrt.mobile.model.OverviewState
import com.zwrt.mobile.model.PhysicalPortInfo
import com.zwrt.mobile.model.PonOpticalInfo
import com.zwrt.mobile.model.RouterDescriptor
import com.zwrt.mobile.model.RouterProfile
import com.zwrt.mobile.model.SpeedHistoryEntry
import org.json.JSONArray
import org.json.JSONObject
import java.util.UUID

class RouterStore(context: Context) {
    private val prefs = context.applicationContext.getSharedPreferences("zwrt_mobile_prefs", Context.MODE_PRIVATE)

    fun getProfiles(): List<RouterProfile> {
        val raw = prefs.getString("profiles_json", null)
        if (raw.isNullOrBlank()) {
            val def = RouterProfile(
                id = "default-zwrt",
                title = "ZXHN G7615-XG",
                lanUrl = "http://10.0.0.1:9088",
                remoteUrl = "",
                username = "root",
                token = ""
            )
            saveProfiles(listOf(def))
            setActiveProfileId(def.id)
            return listOf(def)
        }
        return try {
            val arr = JSONArray(raw)
            val list = mutableListOf<RouterProfile>()
            for (i in 0 until arr.length()) {
                val o = arr.getJSONObject(i)
                list.add(
                    RouterProfile(
                        id = o.optString("id", UUID.randomUUID().toString()),
                        title = o.optString("title", "ZWRT 路由器"),
                        routerId = o.optString("routerId", ""),
                        lanUrl = normalizeEndpoint(o.optString("lanUrl", ""), false),
                        remoteUrl = normalizeEndpoint(o.optString("remoteUrl", ""), true),
                        username = o.optString("username", "root"),
                        token = o.optString("token", ""),
                        savedPassword = o.optString("savedPassword", ""),
                        ztEnabled = o.optBoolean("ztEnabled", false),
                        ztNetworkId = o.optString("ztNetworkId", ""),
                        ztRouterIp = o.optString("ztRouterIp", ""),
                        ztRouterPort = o.optInt("ztRouterPort", 9443),
                        ztRouterNodeId = o.optString("ztRouterNodeId", ""),
                        placeName = o.optString("placeName", "我的家").ifBlank { "我的家" },
                        province = o.optString("province", ""),
                        city = o.optString("city", ""),
                        district = o.optString("district", ""),
                        addressDetail = o.optString("addressDetail", "")
                    )
                )
            }
            if (list.isEmpty()) emptyList() else list
        } catch (_: Exception) {
            emptyList()
        }
    }

    fun saveProfiles(list: List<RouterProfile>) {
        val arr = JSONArray()
        list.forEach { p ->
            arr.put(
                JSONObject().apply {
                    put("id", p.id)
                    put("title", p.title)
                    put("routerId", p.routerId)
                    put("lanUrl", normalizeEndpoint(p.lanUrl, false))
                    put("remoteUrl", normalizeEndpoint(p.remoteUrl, true))
                    put("username", p.username)
                    put("token", p.token)
                    put("savedPassword", p.savedPassword)
                    put("ztEnabled", p.ztEnabled)
                    put("ztNetworkId", p.ztNetworkId)
                    put("ztRouterIp", p.ztRouterIp)
                    put("ztRouterPort", p.ztRouterPort)
                    put("ztRouterNodeId", p.ztRouterNodeId)
                    put("placeName", p.placeName)
                    put("province", p.province)
                    put("city", p.city)
                    put("district", p.district)
                    put("addressDetail", p.addressDetail)
                }
            )
        }
        prefs.edit().putString("profiles_json", arr.toString()).apply()
    }

    fun deleteProfile(id: String) {
        prefs.edit().remove("cached_overview_$id").apply()
        val list = getProfiles().filterNot { it.id == id }
        if (list.isEmpty()) {
            prefs.edit().remove("profiles_json").remove("active_profile_id").apply()
        } else {
            saveProfiles(list)
            if (prefs.getString("active_profile_id", null) == id) {
                setActiveProfileId(list.first().id)
            }
        }
    }

    fun saveCachedOverview(profileId: String, ov: OverviewState) {
        if (profileId.isBlank()) return
        val portsArr = JSONArray()
        ov.ports.forEach { pt ->
            portsArr.put(JSONObject().apply {
                put("id", pt.id)
                put("label", pt.label)
                put("role", pt.role)
                put("up", pt.up)
                put("speedMbps", pt.speedMbps)
                put("statusText", pt.statusText)
                put("degraded", pt.degraded)
            })
        }
        val obj = JSONObject().apply {
            put("model", ov.model)
            put("hostname", ov.hostname)
            put("uptimeText", ov.uptimeText)
            put("cpuPct", ov.cpuPct)
            put("memPct", ov.memPct)
            put("tcpCca", ov.tcpCca)
            put("wanSummary", ov.wanSummary)
            put("primaryWanIp", ov.primaryWanIp)
            put("lanIp", ov.lanIp)
            put("dhcpOn", ov.dhcpOn)
            put("staticLeaseCnt", ov.staticLeaseCnt)
            put("onlineClients", ov.onlineClients)
            put("wifiSsid", ov.wifiSsid)
            put("dualBandMerge", ov.dualBandMerge)
            put("guestOn", ov.guestOn)
            put("guestBandLabel", ov.guestBandLabel)
            put("sqmEnabled", ov.sqmEnabled)
            put("sqmDownMbps", ov.sqmDownMbps)
            put("sqmUpMbps", ov.sqmUpMbps)
            put("sqmProfile", ov.sqmProfile)
            put("offloadingType", ov.offloadingType)
            put("fullcone", ov.fullcone)
            put("forwardCount", ov.forwardCount)
            put("pon", JSONObject().apply {
                put("present", ov.pon.present)
                put("mode", ov.pon.mode)
                put("state", ov.pon.state)
                put("rxDbm", ov.pon.rxDbm)
                put("tempC", ov.pon.tempC)
                put("health", ov.pon.health)
            })
            put("ports", portsArr)
        }
        prefs.edit().putString("cached_overview_$profileId", obj.toString()).apply()
    }

    fun getCachedOverview(profileId: String): OverviewState? {
        if (profileId.isBlank()) return null
        val raw = prefs.getString("cached_overview_$profileId", null) ?: return null
        return try {
            val o = JSONObject(raw)
            val pObj = o.optJSONObject("pon")
            val pon = if (pObj != null) {
                PonOpticalInfo(
                    present = pObj.optBoolean("present", false),
                    mode = pObj.optString("mode", "xgpon"),
                    state = pObj.optString("state", "-"),
                    rxDbm = pObj.optDouble("rx_dbm", pObj.optDouble("rxDbm", 0.0)),
                    tempC = pObj.optDouble("temp_c", pObj.optDouble("tempC", 0.0)),
                    health = pObj.optString("health", "ok")
                )
            } else PonOpticalInfo()
            val pArr = o.optJSONArray("ports") ?: JSONArray()
            val ports = (0 until pArr.length()).map { i ->
                val pt = pArr.getJSONObject(i)
                PhysicalPortInfo(
                    id = pt.optString("id"),
                    label = pt.optString("label"),
                    role = pt.optString("role", "LAN"),
                    up = pt.optBoolean("up", false),
                    speedMbps = pt.optInt("speedMbps", 0),
                    statusText = pt.optString("statusText", "空闲"),
                    degraded = pt.optBoolean("degraded", false)
                )
            }
            OverviewState(
                model = o.optString("model", "ZWRT Router"),
                hostname = o.optString("hostname", "ZWRT"),
                uptimeText = o.optString("uptimeText", "-"),
                cpuPct = o.optInt("cpuPct", 0),
                memPct = o.optInt("memPct", 0),
                tcpCca = o.optString("tcpCca", "CUBIC"),
                rxMbps = 0.0,
                txMbps = 0.0,
                wanSummary = o.optString("wanSummary", "宽带接入"),
                primaryWanIp = o.optString("primaryWanIp"),
                pon = pon,
                ports = ports,
                lanIp = o.optString("lanIp", "10.0.0.1"),
                dhcpOn = o.optBoolean("dhcpOn", true),
                staticLeaseCnt = o.optInt("staticLeaseCnt", 0),
                onlineClients = o.optInt("onlineClients", 0),
                wifiSsid = o.optString("wifiSsid"),
                dualBandMerge = o.optBoolean("dualBandMerge", false),
                guestOn = o.optBoolean("guestOn", false),
                guestBandLabel = o.optString("guestBandLabel", "已关闭"),
                sqmEnabled = o.optBoolean("sqmEnabled", false),
                sqmDownMbps = o.optInt("sqmDownMbps", 1000),
                sqmUpMbps = o.optInt("sqmUpMbps", 100),
                sqmProfile = o.optString("sqmProfile", "smart"),
                offloadingType = o.optString("offloadingType", "2"),
                fullcone = o.optBoolean("fullcone", true),
                forwardCount = o.optInt("forwardCount", 0)
            )
        } catch (_: Exception) {
            null
        }
    }

    fun getActiveProfile(): RouterProfile {
        val list = getProfiles()
        val activeId = prefs.getString("active_profile_id", null)
        return list.firstOrNull { it.id == activeId } ?: list.first()
    }

    fun setActiveProfileId(id: String) {
        prefs.edit().putString("active_profile_id", id).apply()
    }

    fun upsertProfile(profile: RouterProfile) {
        val list = getProfiles().toMutableList()
        val idx = list.indexOfFirst { it.id == profile.id }
        if (idx >= 0) list[idx] = profile else list.add(profile)
        saveProfiles(list)
        setActiveProfileId(profile.id)
    }

    /**
     * Auto-learns & persists dynamic RouteTable fields (routerId, actual br-lan IP, ZeroTier
     * network/IP) from a verified router descriptor or verified LAN promotion without altering
     * the user's active profile selection.
     */
    fun mergeDescriptor(
        profileId: String,
        desc: RouterDescriptor,
        verifiedLanUrl: String = ""
    ): RouterProfile? {
        val list = getProfiles().toMutableList()
        val idx = list.indexOfFirst { it.id == profileId }
        if (idx < 0) return null
        val cur = list[idx]

        val nextRouterId = desc.routerId.ifBlank { cur.routerId }
        val learnedLanUrl = when {
            verifiedLanUrl.isNotBlank() -> normalizeEndpoint(verifiedLanUrl, false)
            desc.lanIp.isNotBlank() -> normalizeEndpoint("http://${desc.lanIp}:${desc.httpPort}", false)
            else -> cur.lanUrl
        }
        val nextZtNwid = if (desc.ztOnline && desc.ztNetworkId.isNotBlank()) desc.ztNetworkId else cur.ztNetworkId
        val nextZtIp = if (desc.ztOnline && desc.ztRouterIp.isNotBlank()) desc.ztRouterIp else cur.ztRouterIp
        val nextZtNode = if (desc.ztNodeId.isNotBlank()) desc.ztNodeId else cur.ztRouterNodeId
        val nextZtPort = if (desc.ztHttpsPort in 1..65535 && desc.ztOnline) desc.ztHttpsPort else cur.ztRouterPort

        val updated = cur.copy(
            routerId = nextRouterId,
            lanUrl = learnedLanUrl,
            ztNetworkId = nextZtNwid,
            ztRouterIp = nextZtIp,
            ztRouterNodeId = nextZtNode,
            ztRouterPort = nextZtPort
        )
        if (updated != cur) {
            list[idx] = updated
            saveProfiles(list)
        }
        return updated
    }

    fun isDarkTheme(): Boolean = prefs.getBoolean("dark_theme", false)
    fun setDarkTheme(dark: Boolean) = prefs.edit().putBoolean("dark_theme", dark).apply()

    fun isSafeApplyEnabled(): Boolean = prefs.getBoolean("safe_apply_default", true)
    fun setSafeApplyEnabled(on: Boolean) = prefs.edit().putBoolean("safe_apply_default", on).apply()

    fun getStarredWolDevice(): Pair<String, String> {
        val mac = prefs.getString("wol_mac", "") ?: ""
        val name = prefs.getString("wol_name", "") ?: ""
        return mac to name
    }

    fun setStarredWolDevice(mac: String, name: String) {
        prefs.edit().putString("wol_mac", mac).putString("wol_name", name).apply()
    }

    fun getNotifiedStrangerMacs(): Set<String> =
        prefs.getStringSet("notified_new_macs", emptySet()) ?: emptySet()

    fun addNotifiedStrangerMac(mac: String) {
        val cur = getNotifiedStrangerMacs().toMutableSet()
        cur.add(mac)
        prefs.edit().putStringSet("notified_new_macs", cur).apply()
    }

    fun getSpeedHistory(): List<SpeedHistoryEntry> {
        val raw = prefs.getString("speed_history_json", null) ?: return emptyList()
        return try {
            val arr = JSONArray(raw)
            (0 until arr.length()).map { i ->
                val o = arr.getJSONObject(i)
                SpeedHistoryEntry(
                    timestampText = o.optString("ts"),
                    modeLabel = o.optString("mode"),
                    lanDownMbps = o.optDouble("lanDown", 0.0),
                    lanUpMbps = o.optDouble("lanUp", 0.0),
                    wanDownMbps = o.optDouble("wanDown", 0.0),
                    wanUpMbps = o.optDouble("wanUp", 0.0),
                    latencyMs = o.optDouble("lat", 0.0),
                    jitterMs = o.optDouble("jit", 0.0)
                )
            }
        } catch (_: Exception) {
            emptyList()
        }
    }

    fun prependSpeedHistory(entry: SpeedHistoryEntry) {
        val list = (listOf(entry) + getSpeedHistory()).take(15)
        val arr = JSONArray()
        list.forEach { e ->
            arr.put(JSONObject().apply {
                put("ts", e.timestampText)
                put("mode", e.modeLabel)
                put("lanDown", e.lanDownMbps)
                put("lanUp", e.lanUpMbps)
                put("wanDown", e.wanDownMbps)
                put("wanUp", e.wanUpMbps)
                put("lat", e.latencyMs)
                put("jit", e.jitterMs)
            })
        }
        prefs.edit().putString("speed_history_json", arr.toString()).apply()
    }

    fun getAiWindowConfig(): AiWindowConfig {
        val raw = prefs.getString("ai_window_config_json", null)
        if (raw.isNullOrBlank()) return AiWindowConfig()
        return try {
            val o = JSONObject(raw)
            val showBtn = o.optBoolean("showEntryButton", true)
            val legacyProvider = o.optString("providerId", "deepseek").ifBlank { "deepseek" }
            val legacyUrl = o.optString("baseUrl", "https://api.deepseek.com/v1")
            val legacyModel = o.optString("model", "deepseek-chat")
            val legacyKey = o.optString("apiKey", "")

            val parsedChannels = mutableListOf<AiChannelProfile>()
            val chArr = o.optJSONArray("channels")
            if (chArr != null) {
                for (i in 0 until chArr.length()) {
                    val c = chArr.optJSONObject(i) ?: continue
                    val mArr = c.optJSONArray("cachedModels")
                    val models = mutableListOf<String>()
                    if (mArr != null) {
                        for (j in 0 until mArr.length()) {
                            val mid = mArr.optString(j).trim()
                            if (mid.isNotEmpty()) models.add(mid)
                        }
                    }
                    parsedChannels.add(
                        AiChannelProfile(
                            id = c.optString("id").ifBlank { UUID.randomUUID().toString() },
                            name = c.optString("name", "自定义渠道").ifBlank { "自定义渠道" },
                            providerId = c.optString("providerId", "custom").ifBlank { "custom" },
                            baseUrl = c.optString("baseUrl", "").trim().trimEnd('/'),
                            apiKey = c.optString("apiKey", "").trim(),
                            model = c.optString("model", "").trim(),
                            cachedModels = models.distinct()
                        )
                    )
                }
            } else if (legacyKey.isNotBlank() || legacyProvider == "ollama") {
                // Seamless migration from v1.2.0 single-provider config
                val migId = "ch_migrated"
                parsedChannels.add(
                    AiChannelProfile(
                        id = migId,
                        name = AiAssistantEngine.presetById(legacyProvider).name,
                        providerId = legacyProvider,
                        baseUrl = legacyUrl.trim().trimEnd('/'),
                        apiKey = legacyKey.trim(),
                        model = legacyModel.trim(),
                        cachedModels = if (legacyModel.isNotBlank()) listOf(legacyModel.trim()) else emptyList()
                    )
                )
            }

            val storedActive = o.optString("activeChannelId", "")
            val effectiveActive = when {
                parsedChannels.any { it.id == storedActive } -> storedActive
                parsedChannels.isNotEmpty() -> parsedChannels.first().id
                else -> ""
            }
            AiWindowConfig(
                showEntryButton = showBtn,
                activeChannelId = effectiveActive,
                channels = parsedChannels,
                providerId = legacyProvider,
                baseUrl = legacyUrl,
                model = legacyModel,
                apiKey = legacyKey
            )
        } catch (_: Exception) {
            AiWindowConfig()
        }
    }

    fun saveAiWindowConfig(cfg: AiWindowConfig) {
        val chArr = JSONArray()
        cfg.channels.forEach { c ->
            val mArr = JSONArray()
            c.cachedModels.distinct().forEach { mArr.put(it) }
            chArr.put(
                JSONObject().apply {
                    put("id", c.id)
                    put("name", c.name.trim().ifBlank { "自定义渠道" })
                    put("providerId", c.providerId)
                    put("baseUrl", c.baseUrl.trim().trimEnd('/'))
                    put("apiKey", c.apiKey.trim())
                    put("model", c.model.trim())
                    put("cachedModels", mArr)
                }
            )
        }
        val active = cfg.activeChannel()
        val o = JSONObject().apply {
            put("showEntryButton", cfg.showEntryButton)
            put("activeChannelId", active?.id ?: cfg.activeChannelId)
            put("channels", chArr)
            put("providerId", active?.providerId ?: cfg.providerId)
            put("baseUrl", (active?.baseUrl ?: cfg.baseUrl).trim().trimEnd('/'))
            put("model", (active?.model ?: cfg.model).trim())
            put("apiKey", (active?.apiKey ?: cfg.apiKey).trim())
        }
        prefs.edit().putString("ai_window_config_json", o.toString()).apply()
    }

    fun clearSpeedHistory() {
        prefs.edit().remove("speed_history_json").apply()
    }

    companion object {
        fun normalizeEndpoint(input: String, preferHttps: Boolean): String {
            val s = input.trim().trimEnd('/')
            if (s.isEmpty()) return ""
            val withScheme = if (s.startsWith("http://") || s.startsWith("https://")) {
                s
            } else {
                (if (preferHttps) "https://" else "http://") + s
            }
            // Append default port if omitted
            val afterScheme = withScheme.substringAfter("://")
            val hostOnly = afterScheme.substringBefore("/")
            return if (!hostOnly.contains(":")) {
                val defPort = if (withScheme.startsWith("https://")) "9443" else "9088"
                "$withScheme:$defPort"
            } else {
                withScheme
            }
        }
    }
}
