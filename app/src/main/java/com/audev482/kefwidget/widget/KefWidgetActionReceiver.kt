package com.audev482.kefwidget.widget

import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import com.audev482.kefwidget.KefWidgetApp
import com.audev482.kefwidget.domain.KefWidgetDomain
import kotlinx.coroutines.launch
import kotlinx.coroutines.withTimeoutOrNull

class KefWidgetActionReceiver : BroadcastReceiver() {
    override fun onReceive(context: Context, intent: Intent) {
        val app = context.applicationContext as? KefWidgetApp ?: return
        val pendingResult = goAsync()

        app.appScope.launch {
            try {
                withTimeoutOrNull(ACTION_TIMEOUT_MS) {
                    when (intent.action) {
                        ACTION_POWER -> app.repository.togglePower()
                        ACTION_VOLUME_DELTA -> {
                            val delta = intent.getIntExtra(EXTRA_VOLUME_DELTA, 0)
                            if (delta != 0) app.repository.adjustVolume(delta)
                        }
                        ACTION_MUTE -> app.repository.toggleMute()
                        ACTION_SELECT_SOURCE -> {
                            val sourceName = intent.getStringExtra(EXTRA_SOURCE_NAME)
                            if (!sourceName.isNullOrBlank()) {
                                val source = KefWidgetDomain.sourceFromApiName(sourceName)
                                app.repository.selectSource(source)
                            }
                        }
                        ACTION_PLAY_PAUSE -> app.repository.playPause()
                        ACTION_NEXT -> app.repository.nextTrack()
                        ACTION_PREV -> app.repository.previousTrack()
                        ACTION_REFRESH -> app.repository.refreshState()
                    }
                }
            } finally {
                pendingResult?.finish()
            }
        }
    }

    companion object {
        const val ACTION_POWER = "com.audev482.kefwidget.action.POWER"
        const val ACTION_VOLUME_DELTA = "com.audev482.kefwidget.action.VOLUME_DELTA"
        const val ACTION_MUTE = "com.audev482.kefwidget.action.MUTE"
        const val ACTION_SELECT_SOURCE = "com.audev482.kefwidget.action.SELECT_SOURCE"
        const val ACTION_PLAY_PAUSE = "com.audev482.kefwidget.action.PLAY_PAUSE"
        const val ACTION_NEXT = "com.audev482.kefwidget.action.NEXT"
        const val ACTION_PREV = "com.audev482.kefwidget.action.PREV"
        const val ACTION_REFRESH = "com.audev482.kefwidget.action.REFRESH"

        const val EXTRA_VOLUME_DELTA = "extra_volume_delta"
        const val EXTRA_SOURCE_NAME = "extra_source_name"

        private const val ACTION_TIMEOUT_MS = 8_000L
    }
}
