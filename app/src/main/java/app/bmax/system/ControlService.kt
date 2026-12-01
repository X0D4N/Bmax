package app.bmax.system

import android.accessibilityservice.AccessibilityService
import android.content.Context
import android.content.Intent
import android.provider.Settings
import android.view.accessibility.AccessibilityEvent

/**
 * Optional "phone control" for voice commands. It only performs system-wide button presses
 * (Home, Back, Recents, notifications, lock, screenshot). It never reads window content.
 * While it is on, Android also lets Bmax open apps from the background, so Jarvis can act
 * on commands while you are inside another app.
 */
class ControlService : AccessibilityService() {
    override fun onServiceConnected() { instance = this }
    override fun onUnbind(intent: Intent?): Boolean { instance = null; return super.onUnbind(intent) }
    override fun onDestroy() { instance = null; super.onDestroy() }
    override fun onAccessibilityEvent(event: AccessibilityEvent?) = Unit
    override fun onInterrupt() = Unit

    companion object {
        @Volatile private var instance: ControlService? = null
        /** Either accessibility service can press system buttons (Screen actions includes Phone control). */
        val on: Boolean get() = instance != null || ScreenService.on

        fun press(action: Int): Boolean = (instance ?: ScreenService.instance)?.performGlobalAction(action) ?: false

        /** True when the user has switched the service on in Accessibility settings (even if not yet bound). */
        fun enabled(ctx: Context): Boolean {
            if (on) return true
            val list = Settings.Secure.getString(ctx.contentResolver, Settings.Secure.ENABLED_ACCESSIBILITY_SERVICES) ?: return false
            return list.split(':').any { it.equals("${ctx.packageName}/${ControlService::class.java.name}", true) || it.equals("${ctx.packageName}/.system.ControlService", true) }
        }

        fun openSettings(ctx: Context) = ctx.startActivity(Intent(Settings.ACTION_ACCESSIBILITY_SETTINGS).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK))
    }
}
