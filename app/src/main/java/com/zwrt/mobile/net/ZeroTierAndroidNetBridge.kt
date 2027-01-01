package com.zwrt.mobile.net

import android.content.Context
import android.net.ConnectivityManager
import android.net.Network
import android.net.NetworkCapabilities
import android.net.NetworkRequest
import java.util.concurrent.Executors
import java.util.concurrent.ScheduledFuture
import java.util.concurrent.TimeUnit
import java.util.concurrent.atomic.AtomicBoolean
import java.util.concurrent.atomic.AtomicLong

/**
 * Bridges Android ConnectivityManager network/VPN state changes into libzt's Binder.
 *
 * Responsibilities:
 * 1. Supplies the active non-VPN physical Network handle (5G/Wi-Fi) to libzt so its secondary
 *    UDP socket can attempt android_setsocknetwork() VPN bypass when the active VPN allows bypass,
 *    while the primary wildcard socket remains on default routing (compatible with v2rayN tun0).
 * 2. Listens for BOTH physical (Wi-Fi <-> 5G) and VPN (v2rayN ON/OFF) transitions and triggers
 *    immediate libzt socket rebind instead of waiting for the periodic Binder refresh interval.
 * 3. Supports explicit forced rebind when returning from OEM background freeze / tombstone where
 *    netd may have torn down existing UDP sockets without changing the NetworkHandle.
 */
object ZeroTierAndroidNetBridge {

    private val registered = AtomicBoolean(false)
    private val scheduler = Executors.newSingleThreadScheduledExecutor()
    private val lastForceRebindEpochMs = AtomicLong(0L)

    @Volatile
    private var pendingNotify: ScheduledFuture<*>? = null

    @Volatile
    private var lastReportedHandle: Long = -1L

    @JvmStatic
    private external fun nativeSetPhysicalNetHandle(physNetHandle: Long, forceRebind: Boolean): Int

    fun register(context: Context, onNetworkChanged: () -> Unit) {
        val appCtx = context.applicationContext
        // Push initial physical network handle synchronously BEFORE libzt binds its UDP sockets
        refreshPhysicalNetHandle(appCtx, forceRebind = false)

        if (!registered.compareAndSet(false, true)) return

        val cm = appCtx.getSystemService(Context.CONNECTIVITY_SERVICE) as? ConnectivityManager ?: return
        try {
            // Remove NOT_VPN capability so Android notifies us on BOTH Wi-Fi/5G AND v2rayN VPN toggles!
            val req = NetworkRequest.Builder()
                .addCapability(NetworkCapabilities.NET_CAPABILITY_INTERNET)
                .removeCapability(NetworkCapabilities.NET_CAPABILITY_NOT_VPN)
                .build()

            cm.registerNetworkCallback(req, object : ConnectivityManager.NetworkCallback() {
                override fun onAvailable(network: Network) {
                    scheduleRebind(appCtx, onNetworkChanged)
                }

                override fun onLost(network: Network) {
                    scheduleRebind(appCtx, onNetworkChanged)
                }

                override fun onCapabilitiesChanged(network: Network, networkCapabilities: NetworkCapabilities) {
                    val cur = findBestPhysicalNetworkHandle(cm)
                    if (cur != lastReportedHandle) {
                        scheduleRebind(appCtx, onNetworkChanged)
                    }
                }
            })
        } catch (_: Exception) {
            registered.set(false)
        }
    }

    private fun scheduleRebind(context: Context, onNetworkChanged: () -> Unit) {
        pendingNotify?.cancel(false)
        pendingNotify = scheduler.schedule({
            refreshPhysicalNetHandle(context, forceRebind = true)
            runCatching { onNetworkChanged() }
        }, 350L, TimeUnit.MILLISECONDS)
    }

    fun refreshPhysicalNetHandle(context: Context, forceRebind: Boolean = false) {
        val cm = context.applicationContext.getSystemService(Context.CONNECTIVITY_SERVICE) as? ConnectivityManager ?: return
        val handle = findBestPhysicalNetworkHandle(cm)
        val changed = (handle != lastReportedHandle)
        lastReportedHandle = handle
        val doRebind = forceRebind || changed
        if (doRebind) {
            lastForceRebindEpochMs.set(System.currentTimeMillis())
        }
        try {
            nativeSetPhysicalNetHandle(handle, doRebind)
        } catch (_: UnsatisfiedLinkError) {
            // libzt.so not yet loaded; safe to retry once ZeroTierNode loads it
        } catch (_: Exception) {
        }
    }

    /**
     * Throttled forced UDP rebind used when recovering from OEM tombstone freeze or
     * sudden carrier NAT expiry without flooding libzt's Binder on concurrent requests.
     */
    fun forceRebindThrottled(context: Context, minIntervalMs: Long = 2500L): Boolean {
        val now = System.currentTimeMillis()
        val prev = lastForceRebindEpochMs.get()
        if ((now - prev) < minIntervalMs) return false
        if (!lastForceRebindEpochMs.compareAndSet(prev, now)) return false
        refreshPhysicalNetHandle(context, forceRebind = true)
        return true
    }

    @Suppress("DEPRECATION")
    fun hasAnyInternetNetwork(context: Context): Boolean {
        val cm = context.applicationContext.getSystemService(Context.CONNECTIVITY_SERVICE) as? ConnectivityManager
            ?: return true
        return try {
            val active = cm.activeNetwork?.let { cm.getNetworkCapabilities(it) }
            if (active != null && active.hasCapability(NetworkCapabilities.NET_CAPABILITY_INTERNET)) {
                return true
            }
            cm.allNetworks.any { net ->
                cm.getNetworkCapabilities(net)?.hasCapability(NetworkCapabilities.NET_CAPABILITY_INTERNET) == true
            }
        } catch (_: Exception) {
            true
        }
    }

    @Suppress("DEPRECATION")
    private fun findBestPhysicalNetworkHandle(cm: ConnectivityManager): Long {
        return try {
            var validatedWifi = 0L
            var wifiHandle = 0L
            var validatedCell = 0L
            var cellHandle = 0L
            var otherHandle = 0L
            for (net in cm.allNetworks) {
                val caps = cm.getNetworkCapabilities(net) ?: continue
                if (caps.hasTransport(NetworkCapabilities.TRANSPORT_VPN)) continue
                if (!caps.hasCapability(NetworkCapabilities.NET_CAPABILITY_INTERNET)) continue
                val validated = caps.hasCapability(NetworkCapabilities.NET_CAPABILITY_VALIDATED)
                val h = net.networkHandle
                when {
                    caps.hasTransport(NetworkCapabilities.TRANSPORT_WIFI) -> {
                        if (validated && validatedWifi == 0L) validatedWifi = h
                        if (wifiHandle == 0L) wifiHandle = h
                    }
                    caps.hasTransport(NetworkCapabilities.TRANSPORT_CELLULAR) -> {
                        if (validated && validatedCell == 0L) validatedCell = h
                        if (cellHandle == 0L) cellHandle = h
                    }
                    otherHandle == 0L -> otherHandle = h
                }
            }
            when {
                validatedWifi != 0L -> validatedWifi
                wifiHandle != 0L -> wifiHandle
                validatedCell != 0L -> validatedCell
                cellHandle != 0L -> cellHandle
                else -> otherHandle
            }
        } catch (_: Exception) {
            0L
        }
    }
}
