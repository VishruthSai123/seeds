package com.openmausbot.companion.lifecycle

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
import android.os.PowerManager
import androidx.core.app.NotificationCompat
import androidx.core.app.ServiceCompat
import com.openmausbot.companion.MainActivity
import com.openmausbot.companion.R

/**
 * Keeps a live call's microphone and playback alive while the screen is off or
 * the app is in the background. Android 14+ grants background microphone only
 * to a foreground service with the `microphone` type, started while the call
 * screen is visible; the partial wake lock keeps the recorder running when the
 * display sleeps.
 */
class CallAudioService : Service() {
    private var wake: PowerManager.WakeLock? = null

    override fun onBind(intent: Intent?): IBinder? = null

    override fun onCreate() {
        super.onCreate()
        ensureChannel()
    }

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        val name = intent?.getStringExtra(EXTRA_NAME).orEmpty().ifBlank { getString(R.string.app_name) }
        val types = ServiceInfo.FOREGROUND_SERVICE_TYPE_MICROPHONE or
            ServiceInfo.FOREGROUND_SERVICE_TYPE_MEDIA_PLAYBACK
        try {
            ServiceCompat.startForeground(this, NOTIFICATION_ID, buildNotification(name), types)
        } catch (_: Throwable) {
            // The runtime microphone grant may not have landed yet. The call
            // asks again when its recorder reaches LISTENING.
            stopSelf()
            return START_NOT_STICKY
        }
        if (wake == null) {
            val power = getSystemService(PowerManager::class.java)
            wake = power?.newWakeLock(PowerManager.PARTIAL_WAKE_LOCK, "Seeds:call")?.apply {
                setReferenceCounted(false)
                acquire(MAX_CALL_MS)
            }
        }
        return START_NOT_STICKY
    }

    override fun onDestroy() {
        wake?.let { if (it.isHeld) it.release() }
        wake = null
        super.onDestroy()
    }

    private fun buildNotification(name: String): Notification {
        val open = PendingIntent.getActivity(
            this,
            0,
            Intent(this, MainActivity::class.java).addFlags(Intent.FLAG_ACTIVITY_SINGLE_TOP),
            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE,
        )
        return NotificationCompat.Builder(this, CHANNEL_ID)
            .setSmallIcon(R.drawable.ic_maus_mark)
            .setContentTitle(getString(R.string.call_notification_title, name))
            .setContentText(getString(R.string.call_notification_text))
            .setContentIntent(open)
            .setPriority(NotificationCompat.PRIORITY_LOW)
            .setOngoing(true)
            .setSilent(true)
            .setCategory(NotificationCompat.CATEGORY_SERVICE)
            .build()
    }

    private fun ensureChannel() {
        if (Build.VERSION.SDK_INT < Build.VERSION_CODES.O) return
        val system = getSystemService(NotificationManager::class.java) ?: return
        val channel = NotificationChannel(
            CHANNEL_ID,
            getString(R.string.notification_channel_call),
            NotificationManager.IMPORTANCE_LOW,
        ).apply {
            description = getString(R.string.notification_channel_call_desc)
            setShowBadge(false)
            setSound(null, null)
        }
        system.createNotificationChannel(channel)
    }

    companion object {
        const val CHANNEL_ID = "call_audio"
        const val NOTIFICATION_ID = 3
        private const val EXTRA_NAME = "botName"
        private const val MAX_CALL_MS = 2 * 60 * 60 * 1000L

        fun start(context: Context, name: String) {
            runCatching {
                androidx.core.content.ContextCompat.startForegroundService(
                    context,
                    Intent(context, CallAudioService::class.java).putExtra(EXTRA_NAME, name),
                )
            }
        }

        fun stop(context: Context) {
            context.stopService(Intent(context, CallAudioService::class.java))
        }
    }
}
