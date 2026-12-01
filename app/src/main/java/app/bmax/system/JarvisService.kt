package app.bmax.system

import android.Manifest
import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.app.Service
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.content.pm.ServiceInfo
import android.os.Build
import android.os.IBinder
import android.util.Log
import androidx.core.app.NotificationCompat
import androidx.core.app.ServiceCompat
import androidx.core.content.ContextCompat
import app.bmax.R
import app.bmax.core.Jarvis
import app.bmax.ui.MainActivity
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.launch

/** Keeps Jarvis listening while you use other apps. A notification shows it's on and stops it. */
class JarvisService : Service() {
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Default)
    @Volatile private var running = false

    override fun onBind(intent: Intent?): IBinder? = null

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        if (intent?.action == ACTION_STOP) {
            if (intent.getBooleanExtra(EXTRA_USER, false)) Jarvis.setAlwaysOn(this, false) // Stop in the notification = off until turned on again
            stop(); return START_NOT_STICKY
        }
        if (running) return START_NOT_STICKY
        if (ContextCompat.checkSelfPermission(this, Manifest.permission.RECORD_AUDIO) != PackageManager.PERMISSION_GRANTED) {
            stopSelf(); return START_NOT_STICKY
        }
        channel()
        try {
            ServiceCompat.startForeground(this, ID, notification("Listening", hint()),
                if (Build.VERSION.SDK_INT >= 30) ServiceInfo.FOREGROUND_SERVICE_TYPE_MICROPHONE else 0)
        } catch (e: Exception) {
            Log.e("Jarvis", "startForeground", e); stopSelf(); return START_NOT_STICKY
        }
        running = true
        isRunning = true
        scope.launch {
            app.bmax.core.Hearing.warm(this@JarvisService)
            try {
                Jarvis.loop(this@JarvisService, { running }) { e ->
                    update(if (e.ok) e.result else "Didn't work: ${e.result}", "“${e.heard}”")
                }
            } catch (e: Exception) {
                Log.e("Jarvis", "loop", e)
                update("Stopped", e.message ?: "Something went wrong")
            }
            running = false
            stopSelf()
        }
        return START_NOT_STICKY
    }

    private fun stop() { running = false; stopSelf() }

    override fun onDestroy() { running = false; isRunning = false; scope.cancel(); super.onDestroy() }

    private fun hint() = if (Jarvis.needsWakeWord(this)) "Say “Max, …”" else "Say a command"

    private fun channel() {
        val nm = getSystemService(NotificationManager::class.java)
        nm.createNotificationChannel(NotificationChannel(CHANNEL, getString(R.string.jarvis_label), NotificationManager.IMPORTANCE_LOW).apply {
            description = "Shown while Bmax listens for voice commands"; setShowBadge(false)
        })
    }

    private fun update(title: String, text: String) {
        runCatching { getSystemService(NotificationManager::class.java).notify(ID, notification(title, text)) }
    }

    private fun notification(title: String, text: String): Notification {
        val open = PendingIntent.getActivity(this, 0,
            Intent(this, MainActivity::class.java).putExtra(MainActivity.EXTRA_ROUTE, "flows").addFlags(Intent.FLAG_ACTIVITY_NEW_TASK),
            PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT)
        val stop = PendingIntent.getService(this, 1, Intent(this, JarvisService::class.java).setAction(ACTION_STOP).putExtra(EXTRA_USER, true), PendingIntent.FLAG_IMMUTABLE)
        return NotificationCompat.Builder(this, CHANNEL)
            .setSmallIcon(R.drawable.ic_tile_voice)
            .setContentTitle(title).setContentText(text)
            .setOngoing(true).setOnlyAlertOnce(true).setSilent(true)
            .setCategory(NotificationCompat.CATEGORY_SERVICE)
            .setContentIntent(open)
            .addAction(0, "Stop", stop)
            .build()
    }

    companion object {
        private const val CHANNEL = "jarvis"
        private const val ID = 7
        private const val ACTION_STOP = "app.bmax.jarvis.STOP"
        private const val EXTRA_USER = "user"
        @Volatile var isRunning = false
            private set

        fun start(ctx: Context) { if (!isRunning) ContextCompat.startForegroundService(ctx, Intent(ctx, JarvisService::class.java)) }
        fun stop(ctx: Context) = ctx.startService(Intent(ctx, JarvisService::class.java).setAction(ACTION_STOP))
    }
}
