package app.bmax

import android.app.Application
import android.content.ComponentCallbacks2
import ai.desertant.core.DesertAnt
import ai.desertant.core.HostBridge
import app.bmax.core.ModelHub

class BmaxApp : Application() {
    override fun onCreate() {
        super.onCreate()
        // Privacy: the Desert Ant SDK may attach device details to its licence ping. Turn that off.
        HostBridge.sendsDeviceContext = false
        if (BuildConfig.DAL_API_KEY.isNotEmpty()) DesertAnt.configure(BuildConfig.DAL_API_KEY)
        ModelHub.init(this)
        registerActivityLifecycleCallbacks(Foreground)
        app.bmax.system.DebugHooks.install(this)
    }

    /** Whether any Bmax window is on screen. Android only lets visible apps open other apps. */
    object Foreground : Application.ActivityLifecycleCallbacks {
        @Volatile private var started = 0
        @Volatile private var leftAt = 0L
        val visible: Boolean get() = started > 0
        /** On screen now, or left it moments ago (Android still lets the app finish a multi-step command). */
        val recentlyVisible: Boolean get() = visible || android.os.SystemClock.elapsedRealtime() - leftAt < 9_000
        override fun onActivityStarted(a: android.app.Activity) { started++ }
        override fun onActivityStopped(a: android.app.Activity) {
            started = (started - 1).coerceAtLeast(0)
            if (started == 0) leftAt = android.os.SystemClock.elapsedRealtime()
        }
        override fun onActivityCreated(a: android.app.Activity, b: android.os.Bundle?) = Unit
        override fun onActivityResumed(a: android.app.Activity) = Unit
        override fun onActivityPaused(a: android.app.Activity) = Unit
        override fun onActivitySaveInstanceState(a: android.app.Activity, b: android.os.Bundle) = Unit
        override fun onActivityDestroyed(a: android.app.Activity) = Unit
    }

    override fun onTrimMemory(level: Int) {
        super.onTrimMemory(level)
        // Free model weights only under real pressure (not on UI_HIDDEN, which fires every time the
        // app goes to the background and would close models still in use by the share sheet or keyboard).
        @Suppress("DEPRECATION")
        if (level == ComponentCallbacks2.TRIM_MEMORY_RUNNING_CRITICAL || level >= ComponentCallbacks2.TRIM_MEMORY_MODERATE) ModelHub.release()
    }
}
