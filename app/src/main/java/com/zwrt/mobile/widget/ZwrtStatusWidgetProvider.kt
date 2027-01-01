package com.zwrt.mobile.widget

import android.app.PendingIntent
import android.appwidget.AppWidgetManager
import android.appwidget.AppWidgetProvider
import android.content.ComponentName
import android.content.Context
import android.content.Intent
import android.widget.RemoteViews
import android.widget.Toast
import com.zwrt.mobile.MainActivity
import com.zwrt.mobile.R
import com.zwrt.mobile.net.RouterSessionEngine
import com.zwrt.mobile.net.RouterStore
import com.zwrt.mobile.net.ZwrtApiClient
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import org.json.JSONObject

class ZwrtStatusWidgetProvider : AppWidgetProvider() {

    override fun onUpdate(context: Context, appWidgetManager: AppWidgetManager, appWidgetIds: IntArray) {
        refreshAllWidgets(context)
    }

    override fun onReceive(context: Context, intent: Intent) {
        super.onReceive(context, intent)
        RouterSessionEngine.init(context)
        val pending = goAsync()
        val store = RouterStore(context)
        val profile = store.getActiveProfile()

        when (intent.action) {
            ACTION_REFRESH -> {
                CoroutineScope(Dispatchers.IO).launch {
                    updateRemoteViews(context)
                    pending.finish()
                }
            }
            ACTION_TOGGLE_GUEST -> {
                CoroutineScope(Dispatchers.IO).launch {
                    try {
                        val ov = ZwrtApiClient.fetchOverview(profile)
                        val target = !ov.guestOn
                        ZwrtApiClient.toggleGuestWifiQuick(profile, target)
                        withContext(Dispatchers.Main) {
                            Toast.makeText(context, if (target) "已开启访客 Wi-Fi" else "已关闭访客 Wi-Fi", Toast.LENGTH_SHORT).show()
                        }
                        updateRemoteViews(context)
                    } catch (e: Exception) {
                        withContext(Dispatchers.Main) {
                            Toast.makeText(context, "操作未成功: ${e.message}", Toast.LENGTH_SHORT).show()
                        }
                    } finally {
                        pending.finish()
                    }
                }
            }
            ACTION_SEND_WOL -> {
                CoroutineScope(Dispatchers.IO).launch {
                    try {
                        val (mac, name) = store.getStarredWolDevice()
                        if (mac.isBlank()) {
                            withContext(Dispatchers.Main) {
                                Toast.makeText(context, "请先在 App 终端详情中设为默认唤醒设备", Toast.LENGTH_SHORT).show()
                            }
                            return@launch
                        }
                        ZwrtApiClient.postClientAction(
                            profile,
                            JSONObject().put("action", "wol").put("mac", mac)
                        )
                        withContext(Dispatchers.Main) {
                            Toast.makeText(context, "已向 $name ($mac) 发送唤醒包", Toast.LENGTH_SHORT).show()
                        }
                    } catch (e: Exception) {
                        withContext(Dispatchers.Main) {
                            Toast.makeText(context, "唤醒未成功: ${e.message}", Toast.LENGTH_SHORT).show()
                        }
                    } finally {
                        pending.finish()
                    }
                }
            }
            else -> pending.finish()
        }
    }

    companion object {
        const val ACTION_REFRESH = "com.zwrt.mobile.WIDGET_REFRESH"
        const val ACTION_TOGGLE_GUEST = "com.zwrt.mobile.WIDGET_TOGGLE_GUEST"
        const val ACTION_SEND_WOL = "com.zwrt.mobile.WIDGET_SEND_WOL"

        fun refreshAllWidgets(context: Context) {
            CoroutineScope(Dispatchers.IO).launch {
                updateRemoteViews(context)
            }
        }

        private suspend fun updateRemoteViews(context: Context) {
            RouterSessionEngine.init(context)
            val mgr = AppWidgetManager.getInstance(context)
            val ids = mgr.getAppWidgetIds(ComponentName(context, ZwrtStatusWidgetProvider::class.java))
            if (ids.isEmpty()) return

            val store = RouterStore(context)
            val profile = store.getActiveProfile()
            val views = RemoteViews(context.packageName, R.layout.widget_zwrt_status)

            val openAppPi = PendingIntent.getActivity(
                context, 0,
                Intent(context, MainActivity::class.java),
                PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE
            )
            views.setOnClickPendingIntent(R.id.widget_root, openAppPi)

            fun broadcastPi(act: String, reqCode: Int) = PendingIntent.getBroadcast(
                context, reqCode,
                Intent(context, ZwrtStatusWidgetProvider::class.java).apply { action = act },
                PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE
            )
            views.setOnClickPendingIntent(R.id.btn_widget_refresh, broadcastPi(ACTION_REFRESH, 1))
            views.setOnClickPendingIntent(R.id.btn_widget_guest, broadcastPi(ACTION_TOGGLE_GUEST, 2))
            views.setOnClickPendingIntent(R.id.btn_widget_wol, broadcastPi(ACTION_SEND_WOL, 3))

            if (profile.token.isBlank()) {
                views.setTextViewText(R.id.widget_title, profile.title)
                views.setTextViewText(R.id.widget_channel, "待登录")
                views.setTextViewText(R.id.widget_speed, "点击打开 ZWRT 智控配对路由器")
                views.setTextViewText(R.id.widget_meta, profile.lanUrl)
            } else {
                try {
                    val (_, ch) = ZwrtApiClient.resolveBestChannel(profile, forceProbe = true)
                    val ov = ZwrtApiClient.fetchOverview(profile)
                    views.setTextViewText(R.id.widget_title, ov.model)
                    views.setTextViewText(R.id.widget_channel, ch.label)
                    views.setTextViewText(
                        R.id.widget_speed,
                        String.format("下行 %.1f Mbps  ·  上行 %.1f Mbps", ov.rxMbps, ov.txMbps)
                    )
                    val optTxt = if (ov.pon.present) " · 光口 ${ov.pon.state} (${String.format("%.1f", ov.pon.rxDbm)}dBm)" else ""
                    views.setTextViewText(
                        R.id.widget_meta,
                        "终端 ${ov.onlineClients} 台在线 · CPU ${ov.cpuPct}%$optTxt"
                    )
                    views.setTextViewText(R.id.btn_widget_guest, if (ov.guestOn) "关访客网" else "开访客网")
                } catch (_: Exception) {
                    views.setTextViewText(R.id.widget_title, profile.title)
                    views.setTextViewText(R.id.widget_channel, "离线")
                    views.setTextViewText(R.id.widget_speed, "暂未连通路由器")
                }
            }

            ids.forEach { mgr.updateAppWidget(it, views) }
        }
    }
}
