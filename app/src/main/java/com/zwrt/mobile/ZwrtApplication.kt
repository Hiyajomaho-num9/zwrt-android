package com.zwrt.mobile

import android.app.Activity
import android.app.Application
import android.os.Bundle
import com.zwrt.mobile.net.RouterSessionEngine

/**
 * Process-level Application entry point.
 *
 * Guarantees:
 * 1. PhysicalNetworkMonitor & libzt prewarm start immediately on process creation (cold start,
 *    desktop widget refresh, or Quick Settings tile tap — 300~600ms ahead of first UI frame).
 * 2. Automatic DORMANT (background) / ACTIVE (foreground) tracking across all Activities so
 *    idle Keep-Alive sockets close cleanly before OEM tombstone freeze and reconnect seamlessly on resume.
 */
class ZwrtApplication : Application() {

    override fun onCreate() {
        super.onCreate()
        RouterSessionEngine.init(this)

        registerActivityLifecycleCallbacks(object : ActivityLifecycleCallbacks {
            override fun onActivityStarted(activity: Activity) {
                RouterSessionEngine.onActivityStarted()
            }

            override fun onActivityStopped(activity: Activity) {
                RouterSessionEngine.onActivityStopped()
            }

            override fun onActivityCreated(activity: Activity, savedInstanceState: Bundle?) {}
            override fun onActivityResumed(activity: Activity) {}
            override fun onActivityPaused(activity: Activity) {}
            override fun onActivitySaveInstanceState(activity: Activity, outState: Bundle) {}
            override fun onActivityDestroyed(activity: Activity) {}
        })
    }
}
