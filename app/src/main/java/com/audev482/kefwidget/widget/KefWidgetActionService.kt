package com.audev482.kefwidget.widget

import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.Service
import android.content.Intent
import android.content.pm.ServiceInfo
import android.os.Build
import android.os.IBinder
import com.audev482.kefwidget.KefWidgetApp
import com.audev482.kefwidget.R
import com.audev482.kefwidget.domain.KefWidgetDomain
import kotlinx.coroutines.launch
import kotlinx.coroutines.withTimeoutOrNull
import java.util.concurrent.atomic.AtomicInteger

/**
 * Short-lived Foreground Service (`shortService`) launched directly from widget button taps via
 * `PendingIntent.getForegroundService`. Promoting the process out of cached/background state
 * prevents Android 15/16/17's BPF firewall from dropping LAN TCP packets to the KEF speaker.
 */
class KefWidgetActionService : Service() {

    private val activeJobs = AtomicInteger(0)

    override fun onBind(intent: Intent?): IBinder? = null

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        ensureNotificationChannel()
        val notification = Notification.Builder(this, CHANNEL_ID)
            .setContentTitle("KEF Remote")
            .setContentText("Sending command to speaker...")
            .setSmallIcon(R.mipmap.ic_launcher)
            .setOngoing(true)
            .build()

        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.UPSIDE_DOWN_CAKE) {
            startForeground(
                NOTIFICATION_ID,
                notification,
                ServiceInfo.FOREGROUND_SERVICE_TYPE_SHORT_SERVICE
            )
        } else {
            startForeground(NOTIFICATION_ID, notification)
        }

        val app = applicationContext as? KefWidgetApp
        val action = intent?.action
        if (app == null || action == null) {
            stopIfIdle(startId)
            return START_NOT_STICKY
        }

        activeJobs.incrementAndGet()
        app.appScope.launch {
            try {
                withTimeoutOrNull(ACTION_TIMEOUT_MS) {
                    when (action) {
                        KefWidgetActionReceiver.ACTION_POWER -> app.repository.togglePower()
                        KefWidgetActionReceiver.ACTION_VOLUME_DELTA -> {
                            val delta = intent.getIntExtra(KefWidgetActionReceiver.EXTRA_VOLUME_DELTA, 0)
                            if (delta != 0) app.repository.adjustVolume(delta)
                        }
                        KefWidgetActionReceiver.ACTION_MUTE -> app.repository.toggleMute()
                        KefWidgetActionReceiver.ACTION_SELECT_SOURCE -> {
                            val sourceName = intent.getStringExtra(KefWidgetActionReceiver.EXTRA_SOURCE_NAME)
                            if (!sourceName.isNullOrBlank()) {
                                val source = KefWidgetDomain.sourceFromApiName(sourceName)
                                app.repository.selectSource(source)
                            }
                        }
                        KefWidgetActionReceiver.ACTION_PLAY_PAUSE -> app.repository.playPause()
                        KefWidgetActionReceiver.ACTION_NEXT -> app.repository.nextTrack()
                        KefWidgetActionReceiver.ACTION_PREV -> app.repository.previousTrack()
                        KefWidgetActionReceiver.ACTION_REFRESH -> app.repository.refreshState()
                    }
                }
            } finally {
                if (activeJobs.decrementAndGet() <= 0) {
                    stopIfIdle(startId)
                }
            }
        }

        return START_NOT_STICKY
    }

    private fun stopIfIdle(startId: Int) {
        stopForeground(STOP_FOREGROUND_REMOVE)
        stopSelf(startId)
    }

    private fun ensureNotificationChannel() {
        val manager = getSystemService(NotificationManager::class.java) ?: return
        if (manager.getNotificationChannel(CHANNEL_ID) == null) {
            val channel = NotificationChannel(
                CHANNEL_ID,
                "KEF Remote Actions",
                NotificationManager.IMPORTANCE_MIN
            ).apply {
                setShowBadge(false)
                enableLights(false)
                enableVibration(false)
            }
            manager.createNotificationChannel(channel)
        }
    }

    companion object {
        private const val CHANNEL_ID = "kef_widget_actions"
        private const val NOTIFICATION_ID = 48201
        private const val ACTION_TIMEOUT_MS = 8_000L
    }
}
