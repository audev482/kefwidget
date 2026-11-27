package com.audev482.kefwidget.widget

import android.app.PendingIntent
import android.appwidget.AppWidgetManager
import android.appwidget.AppWidgetProvider
import android.content.ComponentName
import android.content.Context
import android.content.Intent
import android.os.Bundle
import android.util.SizeF
import android.widget.RemoteViews
import androidx.core.content.ContextCompat
import com.audev482.kefwidget.KefWidgetApp
import com.audev482.kefwidget.R
import com.audev482.kefwidget.domain.KefWidgetUiState
import com.audev482.kefwidget.ui.MainActivity
import com.kef.lsxii.model.enums.PhysicalSource
import com.kef.lsxii.model.enums.SpeakerStatus
import kotlinx.coroutines.launch
import kotlinx.coroutines.withTimeoutOrNull
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

/**
 * Responsive KEF LSX II Remote Control Widget for Googlebook / Android:
 * - Compact 1x1 (`SizeF(56f, 56f)`): Squircle remote badge with status dot, volume %, and tap-to-mute.
 * - Medium 2x2 (`SizeF(180f, 130f)`): Header (name + power + refresh), Now Playing, Volume (-5/-/%/+/+5/Mute), Transport.
 * - Expanded 3x3+ (`SizeF(250f, 220f)`): Full dense remote with 6-source grid (Wi-Fi, BT, TV, Opt, USB, AUX),
 *   volume strip, transport strip, power, refresh, and setup shortcut.
 */
class KefWidgetProvider : AppWidgetProvider() {

    override fun onUpdate(
        context: Context,
        appWidgetManager: AppWidgetManager,
        appWidgetIds: IntArray
    ) {
        val app = context.applicationContext as? KefWidgetApp ?: return
        val pendingResult = goAsync()
        app.appScope.launch {
            try {
                withTimeoutOrNull(WIDGET_UPDATE_TIMEOUT_MS) {
                    val cached = app.repository.initialize()
                    for (widgetId in appWidgetIds) {
                        appWidgetManager.updateAppWidget(
                            widgetId,
                            buildResponsiveRemoteViews(context, cached)
                        )
                    }
                    val refreshed = app.repository.refreshState().getOrDefault(cached)
                    for (widgetId in appWidgetIds) {
                        appWidgetManager.updateAppWidget(
                            widgetId,
                            buildResponsiveRemoteViews(context, refreshed)
                        )
                    }
                }
            } finally {
                pendingResult?.finish()
            }
        }
    }

    override fun onAppWidgetOptionsChanged(
        context: Context,
        appWidgetManager: AppWidgetManager,
        appWidgetId: Int,
        newOptions: Bundle
    ) {
        super.onAppWidgetOptionsChanged(context, appWidgetManager, appWidgetId, newOptions)
        val app = context.applicationContext as? KefWidgetApp ?: return
        val pendingResult = goAsync()
        app.appScope.launch {
            try {
                withTimeoutOrNull(WIDGET_UPDATE_TIMEOUT_MS) {
                    val state = app.repository.initialize()
                    appWidgetManager.updateAppWidget(
                        appWidgetId,
                        buildResponsiveRemoteViews(context, state)
                    )
                }
            } finally {
                pendingResult?.finish()
            }
        }
    }

    companion object {
        private const val WIDGET_UPDATE_TIMEOUT_MS = 8_000L

        private const val RC_OPEN_SETUP = 2001
        private const val RC_POWER = 2002
        private const val RC_REFRESH = 2003
        private const val RC_MUTE = 2004
        private const val RC_VOL_DOWN_5 = 2005
        private const val RC_VOL_DOWN_1 = 2006
        private const val RC_VOL_UP_1 = 2007
        private const val RC_VOL_UP_5 = 2008
        private const val RC_PLAY_PAUSE = 2009
        private const val RC_PREV = 2010
        private const val RC_NEXT = 2011
        private const val RC_SRC_WIFI = 2020
        private const val RC_SRC_BT = 2021
        private const val RC_SRC_TV = 2022
        private const val RC_SRC_OPT = 2023
        private const val RC_SRC_USB = 2024
        private const val RC_SRC_AUX = 2025

        fun updateAllWidgets(context: Context, state: KefWidgetUiState) {
            val manager = AppWidgetManager.getInstance(context)
            val component = ComponentName(context, KefWidgetProvider::class.java)
            val ids = manager.getAppWidgetIds(component)
            if (ids.isEmpty()) return
            val views = buildResponsiveRemoteViews(context, state)
            for (id in ids) {
                manager.updateAppWidget(id, views)
            }
        }

        fun buildResponsiveRemoteViews(context: Context, state: KefWidgetUiState): RemoteViews {
            val compact = buildCompactViews(context, state)
            val medium = buildMediumViews(context, state)
            val expanded = buildExpandedViews(context, state)
            return RemoteViews(
                mapOf(
                    SizeF(56f, 56f) to compact,
                    SizeF(180f, 130f) to medium,
                    SizeF(250f, 220f) to expanded
                )
            )
        }

        private fun buildCompactViews(context: Context, state: KefWidgetUiState): RemoteViews {
            val views = RemoteViews(context.packageName, R.layout.widget_kef_compact)
            val volumeText = when {
                !state.config.isConfigured -> "SET"
                !state.live.isOnline -> "OFF"
                state.live.isMuted -> "MUTE"
                else -> "${state.live.volume}%"
            }
            views.setTextViewText(R.id.tv_compact_volume, volumeText)
            views.setTextViewText(
                R.id.tv_compact_label,
                if (state.live.isAwake) "KEF" else "STBY"
            )
            views.setOnClickPendingIntent(
                R.id.compact_root,
                if (state.config.isConfigured) {
                    actionIntent(context, KefWidgetActionReceiver.ACTION_MUTE, RC_MUTE)
                } else {
                    openSetupIntent(context)
                }
            )
            return views
        }

        private fun buildMediumViews(context: Context, state: KefWidgetUiState): RemoteViews {
            val views = RemoteViews(context.packageName, R.layout.widget_kef_medium)
            bindHeader(context, views, state)
            bindNowPlaying(views, state)
            bindVolumeStrip(context, views, state)
            bindTransportStrip(context, views, state)
            return views
        }

        private fun buildExpandedViews(context: Context, state: KefWidgetUiState): RemoteViews {
            val views = RemoteViews(context.packageName, R.layout.widget_kef_expanded)
            bindHeader(context, views, state)
            bindNowPlaying(views, state)
            bindVolumeStrip(context, views, state)
            bindTransportStrip(context, views, state)
            bindSourceGrid(context, views, state)

            val footerText = if (state.config.isConfigured) {
                val timeStr = if (state.live.lastUpdatedMs > 0L) {
                    SimpleDateFormat("HH:mm", Locale.getDefault()).format(Date(state.live.lastUpdatedMs))
                } else {
                    "--:--"
                }
                "${state.config.host}  •  Synced $timeStr"
            } else {
                "Tap gear icon to discover speaker"
            }
            views.setTextViewText(R.id.tv_footer_status, footerText)
            views.setOnClickPendingIntent(R.id.btn_setup, openSetupIntent(context))
            return views
        }

        private fun bindHeader(context: Context, views: RemoteViews, state: KefWidgetUiState) {
            views.setTextViewText(R.id.tv_speaker_name, state.displayName)
            val statusColor = when {
                !state.config.isConfigured || !state.live.isOnline ->
                    ContextCompat.getColor(context, R.color.status_offline)
                state.live.status == SpeakerStatus.POWER_ON ->
                    ContextCompat.getColor(context, R.color.status_online)
                else ->
                    ContextCompat.getColor(context, R.color.status_standby)
            }
            views.setTextColor(R.id.tv_status_dot, statusColor)

            val powerBg = if (state.live.isAwake) {
                R.drawable.bg_btn_power_on
            } else {
                R.drawable.bg_btn_control
            }
            val powerTextColor = ContextCompat.getColor(
                context,
                if (state.live.isAwake) R.color.accent_on_primary else R.color.text_primary
            )
            views.setInt(R.id.btn_power, "setBackgroundResource", powerBg)
            views.setTextColor(R.id.btn_power, powerTextColor)
            views.setTextViewText(R.id.btn_power, if (state.live.isAwake) "ON" else "OFF")
            views.setOnClickPendingIntent(
                R.id.btn_power,
                actionIntent(context, KefWidgetActionReceiver.ACTION_POWER, RC_POWER)
            )
            views.setOnClickPendingIntent(
                R.id.btn_refresh,
                actionIntent(context, KefWidgetActionReceiver.ACTION_REFRESH, RC_REFRESH)
            )
            views.setOnClickPendingIntent(R.id.header_title_group, openSetupIntent(context))
        }

        private fun bindNowPlaying(views: RemoteViews, state: KefWidgetUiState) {
            views.setTextViewText(R.id.tv_now_playing_primary, state.nowPlayingPrimary)
            views.setTextViewText(R.id.tv_now_playing_secondary, state.nowPlayingSecondary)
        }

        private fun bindVolumeStrip(context: Context, views: RemoteViews, state: KefWidgetUiState) {
            val volLabel = if (state.live.isMuted) "MUTE" else "${state.live.volume}%"
            views.setTextViewText(R.id.tv_volume_value, volLabel)
            val volBg = if (state.live.isMuted) {
                R.drawable.bg_pill_muted
            } else {
                R.drawable.bg_pill_volume
            }
            val volTextColor = ContextCompat.getColor(
                context,
                if (state.live.isMuted) R.color.accent_muted_text else R.color.text_primary
            )
            views.setInt(R.id.tv_volume_value, "setBackgroundResource", volBg)
            views.setTextColor(R.id.tv_volume_value, volTextColor)

            views.setOnClickPendingIntent(
                R.id.btn_vol_down_5,
                volumeDeltaIntent(context, -5, RC_VOL_DOWN_5)
            )
            views.setOnClickPendingIntent(
                R.id.btn_vol_down_1,
                volumeDeltaIntent(context, -1, RC_VOL_DOWN_1)
            )
            views.setOnClickPendingIntent(
                R.id.tv_volume_value,
                actionIntent(context, KefWidgetActionReceiver.ACTION_MUTE, RC_MUTE)
            )
            views.setOnClickPendingIntent(
                R.id.btn_vol_up_1,
                volumeDeltaIntent(context, +1, RC_VOL_UP_1)
            )
            views.setOnClickPendingIntent(
                R.id.btn_vol_up_5,
                volumeDeltaIntent(context, +5, RC_VOL_UP_5)
            )
        }

        private fun bindTransportStrip(context: Context, views: RemoteViews, state: KefWidgetUiState) {
            views.setTextViewText(
                R.id.btn_play_pause,
                if (state.live.isPlaying) "Pause" else "Play"
            )
            views.setTextViewText(
                R.id.btn_mute,
                if (state.live.isMuted) "Unmute" else "Mute"
            )
            val muteBg = if (state.live.isMuted) {
                R.drawable.bg_btn_active
            } else {
                R.drawable.bg_btn_control
            }
            val muteTextColor = ContextCompat.getColor(
                context,
                if (state.live.isMuted) R.color.accent_on_primary else R.color.text_primary
            )
            views.setInt(R.id.btn_mute, "setBackgroundResource", muteBg)
            views.setTextColor(R.id.btn_mute, muteTextColor)

            views.setOnClickPendingIntent(
                R.id.btn_prev,
                actionIntent(context, KefWidgetActionReceiver.ACTION_PREV, RC_PREV)
            )
            views.setOnClickPendingIntent(
                R.id.btn_play_pause,
                actionIntent(context, KefWidgetActionReceiver.ACTION_PLAY_PAUSE, RC_PLAY_PAUSE)
            )
            views.setOnClickPendingIntent(
                R.id.btn_next,
                actionIntent(context, KefWidgetActionReceiver.ACTION_NEXT, RC_NEXT)
            )
            views.setOnClickPendingIntent(
                R.id.btn_mute,
                actionIntent(context, KefWidgetActionReceiver.ACTION_MUTE, RC_MUTE)
            )
        }

        private fun bindSourceGrid(context: Context, views: RemoteViews, state: KefWidgetUiState) {
            val activeSource = state.live.source
            val sources = listOf(
                Triple(R.id.btn_src_wifi, PhysicalSource.WIFI, RC_SRC_WIFI),
                Triple(R.id.btn_src_bt, PhysicalSource.BLUETOOTH, RC_SRC_BT),
                Triple(R.id.btn_src_tv, PhysicalSource.TV, RC_SRC_TV),
                Triple(R.id.btn_src_opt, PhysicalSource.OPTICAL, RC_SRC_OPT),
                Triple(R.id.btn_src_usb, PhysicalSource.COAXIAL, RC_SRC_USB),
                Triple(R.id.btn_src_aux, PhysicalSource.ANALOG, RC_SRC_AUX)
            )
            val activeTextColor = ContextCompat.getColor(context, R.color.accent_on_primary)
            val normalTextColor = ContextCompat.getColor(context, R.color.text_primary)

            for ((viewId, source, rc) in sources) {
                val isSelected = activeSource == source && state.live.isAwake
                views.setInt(
                    viewId,
                    "setBackgroundResource",
                    if (isSelected) R.drawable.bg_btn_active else R.drawable.bg_btn_control
                )
                views.setTextColor(viewId, if (isSelected) activeTextColor else normalTextColor)
                views.setOnClickPendingIntent(viewId, sourceIntent(context, source, rc))
            }
        }

        private fun openSetupIntent(context: Context): PendingIntent {
            val intent = Intent(context, MainActivity::class.java).apply {
                flags = Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_CLEAR_TOP
            }
            return PendingIntent.getActivity(
                context,
                RC_OPEN_SETUP,
                intent,
                PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE
            )
        }

        private fun actionIntent(context: Context, action: String, requestCode: Int): PendingIntent {
            val intent = Intent(context, KefWidgetActionReceiver::class.java).apply {
                this.action = action
                addFlags(Intent.FLAG_RECEIVER_FOREGROUND)
            }
            return PendingIntent.getBroadcast(
                context,
                requestCode,
                intent,
                PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE
            )
        }

        private fun volumeDeltaIntent(context: Context, delta: Int, requestCode: Int): PendingIntent {
            val intent = Intent(context, KefWidgetActionReceiver::class.java).apply {
                action = KefWidgetActionReceiver.ACTION_VOLUME_DELTA
                putExtra(KefWidgetActionReceiver.EXTRA_VOLUME_DELTA, delta)
                addFlags(Intent.FLAG_RECEIVER_FOREGROUND)
            }
            return PendingIntent.getBroadcast(
                context,
                requestCode,
                intent,
                PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE
            )
        }

        private fun sourceIntent(context: Context, source: PhysicalSource, requestCode: Int): PendingIntent {
            val intent = Intent(context, KefWidgetActionReceiver::class.java).apply {
                action = KefWidgetActionReceiver.ACTION_SELECT_SOURCE
                putExtra(KefWidgetActionReceiver.EXTRA_SOURCE_NAME, source.name)
                addFlags(Intent.FLAG_RECEIVER_FOREGROUND)
            }
            return PendingIntent.getBroadcast(
                context,
                requestCode,
                intent,
                PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE
            )
        }
    }
}
