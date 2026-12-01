package app.bmax.system

import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import androidx.core.app.NotificationCompat
import app.bmax.R
import app.bmax.core.Jarvis
import app.bmax.ui.MainActivity

/**
 * Android doesn't let an app turn the microphone on by itself right after a restart, so when
 * "Always listening" is on we post one quiet notification; a tap resumes Max.
 */
class BootReceiver : BroadcastReceiver() {
    override fun onReceive(ctx: Context, intent: Intent) {
        if (intent.action != Intent.ACTION_BOOT_COMPLETED || !Jarvis.alwaysOn(ctx)) return
        runCatching {
            val nm = ctx.getSystemService(NotificationManager::class.java)
            nm.createNotificationChannel(NotificationChannel("jarvis", ctx.getString(R.string.jarvis_label), NotificationManager.IMPORTANCE_LOW))
            val open = PendingIntent.getActivity(ctx, 2,
                Intent(ctx, MainActivity::class.java).putExtra(MainActivity.EXTRA_ROUTE, "flows").addFlags(Intent.FLAG_ACTIVITY_NEW_TASK),
                PendingIntent.FLAG_IMMUTABLE)
            nm.notify(8, NotificationCompat.Builder(ctx, "jarvis")
                .setSmallIcon(R.drawable.ic_tile_voice)
                .setContentTitle("Tap to resume Max")
                .setContentText("Always listening for “Max” after restart")
                .setContentIntent(open).setAutoCancel(true).setSilent(true)
                .build())
        }
    }
}
