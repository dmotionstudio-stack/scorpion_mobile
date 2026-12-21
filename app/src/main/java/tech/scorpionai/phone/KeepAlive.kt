package tech.scorpionai.phone

import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.app.Service
import android.content.Context
import android.content.Intent
import android.content.pm.ServiceInfo
import android.os.Build
import android.os.IBinder

/**
 * Keeps Scorpion running when it is not on the screen (Menu, Voice, Keep running in the background): the loaded model, a download or an
 * answer being written carry on, and Always listening keeps hearing "Hey Scorpion". Android requires a visible notification for this;
 * its Stop button ends it. The service does no work of its own: it only keeps the app's process from being put to sleep.
 */
class KeepAlive : Service() {
    override fun onBind(intent: Intent?): IBinder? = null

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        if (intent?.action == ACTION_STOP) {
            getSharedPreferences("scorpion", MODE_PRIVATE).edit().putBoolean("background", false).apply()
            stopForeground(STOP_FOREGROUND_REMOVE)
            stopSelf()
            return START_NOT_STICKY
        }
        val nm = getSystemService(NotificationManager::class.java)
        nm.createNotificationChannel(NotificationChannel(CHANNEL, "Running in the background", NotificationManager.IMPORTANCE_LOW))
        val open = PendingIntent.getActivity(this, 0, Intent(this, MainActivity::class.java), PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT)
        val stop = PendingIntent.getService(this, 1, Intent(this, KeepAlive::class.java).setAction(ACTION_STOP), PendingIntent.FLAG_IMMUTABLE)
        val note = Notification.Builder(this, CHANNEL)
            .setSmallIcon(R.mipmap.ic_launcher)
            .setContentTitle("Scorpion is running in the background")
            .setContentText("Everything stays on the phone. Tap to open.")
            .setContentIntent(open)
            .setOngoing(true)
            .addAction(Notification.Action.Builder(null, "Stop", stop).build())
            .build()
        try {
            if (Build.VERSION.SDK_INT >= 30) startForeground(ID, note, ServiceInfo.FOREGROUND_SERVICE_TYPE_MICROPHONE) else startForeground(ID, note)
        } catch (_: Exception) {
            // The phone refused (for example the microphone is not allowed yet): the app goes on without it.
            stopSelf()
        }
        return START_NOT_STICKY
    }

    companion object {
        private const val CHANNEL = "background"
        private const val ID = 7
        const val ACTION_STOP = "tech.scorpionai.phone.STOP_BACKGROUND"

        fun start(c: Context) {
            try {
                c.startForegroundService(Intent(c, KeepAlive::class.java))
            } catch (_: Exception) { /* not allowed right now */ }
        }

        fun stop(c: Context) {
            c.stopService(Intent(c, KeepAlive::class.java))
        }
    }
}
