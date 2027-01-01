package com.zwrt.mobile.tile

import android.service.quicksettings.Tile
import android.service.quicksettings.TileService
import android.widget.Toast
import com.zwrt.mobile.net.RouterSessionEngine
import com.zwrt.mobile.net.RouterStore
import com.zwrt.mobile.net.ZwrtApiClient
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import org.json.JSONObject

class GuestWifiTileService : TileService() {
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)

    override fun onStartListening() {
        super.onStartListening()
        RouterSessionEngine.init(this)
        val store = RouterStore(this)
        val profile = store.getActiveProfile()
        val tile = qsTile ?: return
        if (profile.token.isBlank()) {
            tile.state = Tile.STATE_INACTIVE
            tile.label = "ZWRT 访客网"
            tile.updateTile()
            return
        }
        scope.launch {
            try {
                val ov = ZwrtApiClient.fetchOverview(profile)
                withContext(Dispatchers.Main) {
                    qsTile?.apply {
                        state = if (ov.guestOn) Tile.STATE_ACTIVE else Tile.STATE_INACTIVE
                        label = if (ov.guestOn) "访客网: 已开启" else "访客网: 已关闭"
                        updateTile()
                    }
                }
            } catch (_: Exception) {
            }
        }
    }

    override fun onClick() {
        super.onClick()
        RouterSessionEngine.init(this)
        val store = RouterStore(this)
        val profile = store.getActiveProfile()
        val tile = qsTile ?: return
        if (profile.token.isBlank()) {
            Toast.makeText(this, "请先在 ZWRT 智控中登录路由器", Toast.LENGTH_SHORT).show()
            return
        }
        val nextOn = tile.state != Tile.STATE_ACTIVE
        scope.launch {
            try {
                ZwrtApiClient.toggleGuestWifiQuick(profile, nextOn)
                withContext(Dispatchers.Main) {
                    qsTile?.apply {
                        state = if (nextOn) Tile.STATE_ACTIVE else Tile.STATE_INACTIVE
                        label = if (nextOn) "访客网: 已开启" else "访客网: 已关闭"
                        updateTile()
                    }
                    Toast.makeText(
                        this@GuestWifiTileService,
                        if (nextOn) "ZWRT 访客 Wi-Fi 已开启" else "ZWRT 访客 Wi-Fi 已关闭",
                        Toast.LENGTH_SHORT
                    ).show()
                }
            } catch (e: Exception) {
                withContext(Dispatchers.Main) {
                    Toast.makeText(this@GuestWifiTileService, "切换未成功: ${e.message}", Toast.LENGTH_SHORT).show()
                }
            }
        }
    }

    override fun onDestroy() {
        scope.cancel()
        super.onDestroy()
    }
}

class WolQuickTileService : TileService() {
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)

    override fun onStartListening() {
        super.onStartListening()
        val (_, name) = RouterStore(this).getStarredWolDevice()
        qsTile?.apply {
            state = Tile.STATE_INACTIVE
            label = if (name.isNotBlank()) "唤醒 $name" else "网络唤醒 (未绑定)"
            updateTile()
        }
    }

    override fun onClick() {
        super.onClick()
        RouterSessionEngine.init(this)
        val store = RouterStore(this)
        val profile = store.getActiveProfile()
        if (profile.token.isBlank()) {
            Toast.makeText(this, "请先在 ZWRT 智控中登录路由器", Toast.LENGTH_SHORT).show()
            return
        }
        val (mac, name) = store.getStarredWolDevice()
        if (mac.isBlank()) {
            Toast.makeText(this, "请先在 App 终端详情中设为默认唤醒设备", Toast.LENGTH_SHORT).show()
            return
        }
        scope.launch {
            try {
                ZwrtApiClient.postClientAction(profile, JSONObject().put("action", "wol").put("mac", mac))
                withContext(Dispatchers.Main) {
                    qsTile?.apply {
                        state = Tile.STATE_ACTIVE
                        updateTile()
                    }
                    Toast.makeText(this@WolQuickTileService, "已发送唤醒魔术包至 $name", Toast.LENGTH_SHORT).show()
                }
            } catch (e: Exception) {
                withContext(Dispatchers.Main) {
                    Toast.makeText(this@WolQuickTileService, "唤醒未成功: ${e.message}", Toast.LENGTH_SHORT).show()
                }
            }
        }
    }

    override fun onDestroy() {
        scope.cancel()
        super.onDestroy()
    }
}
