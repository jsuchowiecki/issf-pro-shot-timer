package com.proshottimer.service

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
import com.proshottimer.R
import com.proshottimer.ui.MainActivity

/**
 * Keeps the process and CPU alive during a session so Doze/battery managers
 * cannot throttle the 150 s / 300 s windows or a long program. The wake lock
 * covers the timing coroutine; the activity separately keeps the SCREEN on
 * (FLAG_KEEP_SCREEN_ON) while range mode is visible.
 */
class SessionForegroundService : Service() {

    private var wakeLock: PowerManager.WakeLock? = null

    override fun onCreate() {
        super.onCreate()
        val nm = getSystemService(NotificationManager::class.java)
        nm.createNotificationChannel(
            NotificationChannel(CHANNEL_ID, getString(R.string.notification_channel), NotificationManager.IMPORTANCE_LOW),
        )
    }

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        val tapIntent = PendingIntent.getActivity(
            this, 0, Intent(this, MainActivity::class.java), PendingIntent.FLAG_IMMUTABLE,
        )
        val notification: Notification = Notification.Builder(this, CHANNEL_ID)
            .setSmallIcon(R.drawable.ic_notification)
            .setContentTitle(getString(R.string.notification_session_running))
            .setContentIntent(tapIntent)
            .setOngoing(true)
            .build()
        if (Build.VERSION.SDK_INT >= 30) {
            // The microphone type needs RECORD_AUDIO (a SecurityException on
            // Android 14+ without it). Cues-only sessions run as media playback:
            // they play the cue tones and need the same protection from Doze.
            val withMic = intent?.getBooleanExtra(EXTRA_MICROPHONE, false) == true
            val type = if (withMic) {
                ServiceInfo.FOREGROUND_SERVICE_TYPE_MICROPHONE or ServiceInfo.FOREGROUND_SERVICE_TYPE_MEDIA_PLAYBACK
            } else {
                ServiceInfo.FOREGROUND_SERVICE_TYPE_MEDIA_PLAYBACK
            }
            startForeground(NOTIFICATION_ID, notification, type)
        } else {
            startForeground(NOTIFICATION_ID, notification)
        }

        pendingStarts = (pendingStarts - 1).coerceAtLeast(0)
        if (!wanted) {
            // The session ended while this start was on its way; see stop().
            if (pendingStarts == 0) stopSelf()
            return START_NOT_STICKY
        }

        if (wakeLock == null) {
            wakeLock = (getSystemService(Context.POWER_SERVICE) as PowerManager)
                .newWakeLock(PowerManager.PARTIAL_WAKE_LOCK, "proshottimer:session")
                .apply { acquire(MAX_SESSION_MS) }
        }
        // Not sticky: after a process death there is no session to protect, and a
        // restarted service would only hold the wake lock for up to 3 hours.
        return START_NOT_STICKY
    }

    override fun onDestroy() {
        wakeLock?.takeIf { it.isHeld }?.release()
        wakeLock = null
        super.onDestroy()
    }

    override fun onBind(intent: Intent?): IBinder? = null

    companion object {
        private const val CHANNEL_ID = "session"
        private const val NOTIFICATION_ID = 1
        private const val MAX_SESSION_MS = 3 * 60 * 60 * 1000L // hard cap: 3 h
        private const val EXTRA_MICROPHONE = "microphone"

        /** A session is running. This and [pendingStarts] are touched on the main thread only. */
        private var wanted = false

        /** Starts that Android has accepted but not delivered to [onStartCommand] yet. */
        private var pendingStarts = 0

        /** @param withMicrophone RECORD_AUDIO is granted and shot detection runs. */
        fun start(context: Context, withMicrophone: Boolean) {
            context.startForegroundService(
                Intent(context, SessionForegroundService::class.java).putExtra(EXTRA_MICROPHONE, withMicrophone),
            )
            wanted = true
            pendingStarts++
        }

        /**
         * Android crashes the app if a service is stopped between startForegroundService()
         * and its startForeground(). Leaving the range at once does just that, so a service
         * that is still starting is left to stop itself.
         */
        fun stop(context: Context) {
            wanted = false
            if (pendingStarts == 0) context.stopService(Intent(context, SessionForegroundService::class.java))
        }
    }
}
