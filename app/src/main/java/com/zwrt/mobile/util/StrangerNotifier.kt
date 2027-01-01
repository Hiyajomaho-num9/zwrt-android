package com.zwrt.mobile.util

import android.Manifest
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.os.Build
import androidx.core.app.NotificationCompat
import androidx.core.app.NotificationManagerCompat
import androidx.core.content.ContextCompat
import com.zwrt.mobile.MainActivity
import com.zwrt.mobile.R
import com.zwrt.mobile.model.ClientDevice
import com.zwrt.mobile.net.RouterStore

object StrangerNotifier {
    private const val CHANNEL_ID = "zwrt_stranger_devices"

    fun ensureChannel(context: Context) {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
            val ch = NotificationChannel(
                CHANNEL_ID,
                "陌生新设备连入提醒",
                NotificationManager.IMPORTANCE_HIGH
            ).apply {
                description = "当首次出现未知 MAC 终端接入 ZWRT 路由器时通知提醒"
            }
            val nm = context.getSystemService(Context.NOTIFICATION_SERVICE) as NotificationManager
            nm.createNotificationChannel(ch)
        }
    }

    fun checkAndNotify(context: Context, store: RouterStore, clients: List<ClientDevice>) {
        ensureChannel(context)
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU &&
            ContextCompat.checkSelfPermission(context, Manifest.permission.POST_NOTIFICATIONS) != PackageManager.PERMISSION_GRANTED
        ) {
            return
        }
        val alreadyNotified = store.getNotifiedStrangerMacs()
        for (c in clients) {
            if (c.isNew && !alreadyNotified.contains(c.mac)) {
                store.addNotifiedStrangerMac(c.mac)
                val pi = PendingIntent.getActivity(
                    context,
                    c.mac.hashCode(),
                    Intent(context, MainActivity::class.java).apply {
                        putExtra("open_tab", "devices")
                        flags = Intent.FLAG_ACTIVITY_SINGLE_TOP or Intent.FLAG_ACTIVITY_CLEAR_TOP
                    },
                    PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE
                )
                val notif = NotificationCompat.Builder(context, CHANNEL_ID)
                    .setSmallIcon(R.drawable.ic_tile_wifi)
                    .setContentTitle("发现陌生新终端接入网络")
                    .setContentText("${c.name} (${c.ip} · ${c.mac}) 已连入，点击一键备注或拉黑")
                    .setPriority(NotificationCompat.PRIORITY_HIGH)
                    .setAutoCancel(true)
                    .setContentIntent(pi)
                    .build()
                try {
                    NotificationManagerCompat.from(context).notify(c.mac.hashCode(), notif)
                } catch (_: SecurityException) {
                }
            }
        }
    }
}
