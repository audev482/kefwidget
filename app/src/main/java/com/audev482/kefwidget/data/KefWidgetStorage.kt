package com.audev482.kefwidget.data

import android.content.Context
import androidx.datastore.preferences.core.booleanPreferencesKey
import androidx.datastore.preferences.core.edit
import androidx.datastore.preferences.core.intPreferencesKey
import androidx.datastore.preferences.core.longPreferencesKey
import androidx.datastore.preferences.core.stringPreferencesKey
import androidx.datastore.preferences.preferencesDataStore
import com.audev482.kefwidget.domain.KefWidgetDomain
import com.audev482.kefwidget.domain.KefWidgetUiState
import com.audev482.kefwidget.domain.SpeakerConfig
import com.audev482.kefwidget.domain.SpeakerLiveState
import kotlinx.coroutines.flow.first

interface KefWidgetStorage {
    suspend fun load(): KefWidgetUiState
    suspend fun save(state: KefWidgetUiState)
}

private val Context.kefWidgetDataStore by preferencesDataStore(name = "kef_widget_prefs")

class DataStoreKefWidgetStorage(private val context: Context) : KefWidgetStorage {
    private object Keys {
        val HOST = stringPreferencesKey("speaker_host")
        val NAME = stringPreferencesKey("speaker_name")
        val MODEL = stringPreferencesKey("speaker_model")
        val STATUS = stringPreferencesKey("live_status")
        val SOURCE = stringPreferencesKey("live_source")
        val VOLUME = intPreferencesKey("live_volume")
        val LAST_NON_ZERO_VOLUME = intPreferencesKey("live_last_non_zero_volume")
        val MUTED = booleanPreferencesKey("live_muted")
        val PLAYBACK = stringPreferencesKey("live_playback")
        val TRACK_TITLE = stringPreferencesKey("live_track_title")
        val TRACK_ARTIST = stringPreferencesKey("live_track_artist")
        val LAST_UPDATED = longPreferencesKey("live_last_updated")
        val ONLINE = booleanPreferencesKey("live_online")
        val ERROR = stringPreferencesKey("live_error")
    }

    override suspend fun load(): KefWidgetUiState {
        val prefs = context.kefWidgetDataStore.data.first()
        return KefWidgetUiState(
            config = SpeakerConfig(
                host = prefs[Keys.HOST].orEmpty(),
                name = prefs[Keys.NAME].orEmpty(),
                model = prefs[Keys.MODEL].orEmpty()
            ),
            live = SpeakerLiveState(
                status = KefWidgetDomain.statusFromApiName(prefs[Keys.STATUS]),
                source = KefWidgetDomain.sourceFromApiName(prefs[Keys.SOURCE]),
                volume = prefs[Keys.VOLUME] ?: 0,
                lastNonZeroVolume = (prefs[Keys.LAST_NON_ZERO_VOLUME] ?: 30).coerceIn(1, 100),
                isMuted = prefs[Keys.MUTED] ?: false,
                playbackState = KefWidgetDomain.playbackFromApiName(prefs[Keys.PLAYBACK]),
                trackTitle = prefs[Keys.TRACK_TITLE].orEmpty(),
                trackArtist = prefs[Keys.TRACK_ARTIST].orEmpty(),
                lastUpdatedMs = prefs[Keys.LAST_UPDATED] ?: 0L,
                isOnline = prefs[Keys.ONLINE] ?: false,
                errorMessage = prefs[Keys.ERROR]?.takeIf { it.isNotBlank() }
            )
        )
    }

    override suspend fun save(state: KefWidgetUiState) {
        context.kefWidgetDataStore.edit { prefs ->
            prefs[Keys.HOST] = state.config.host
            prefs[Keys.NAME] = state.config.name
            prefs[Keys.MODEL] = state.config.model
            prefs[Keys.STATUS] = state.live.status.name
            prefs[Keys.SOURCE] = state.live.source.name
            prefs[Keys.VOLUME] = state.live.volume
            prefs[Keys.LAST_NON_ZERO_VOLUME] = state.live.lastNonZeroVolume.coerceIn(1, 100)
            prefs[Keys.MUTED] = state.live.isMuted
            prefs[Keys.PLAYBACK] = state.live.playbackState.name
            prefs[Keys.TRACK_TITLE] = state.live.trackTitle
            prefs[Keys.TRACK_ARTIST] = state.live.trackArtist
            prefs[Keys.LAST_UPDATED] = state.live.lastUpdatedMs
            prefs[Keys.ONLINE] = state.live.isOnline
            prefs[Keys.ERROR] = state.live.errorMessage.orEmpty()
        }
    }
}
