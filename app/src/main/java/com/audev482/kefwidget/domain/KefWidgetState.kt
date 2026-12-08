package com.audev482.kefwidget.domain

import com.kef.lsxii.model.enums.PhysicalSource
import com.kef.lsxii.model.enums.PlaybackState
import com.kef.lsxii.model.enums.SpeakerStatus

data class SpeakerConfig(
    val host: String = "",
    val name: String = "",
    val model: String = ""
) {
    val isConfigured: Boolean get() = host.isNotBlank()
}

data class SpeakerLiveState(
    val status: SpeakerStatus = SpeakerStatus.STANDBY,
    val source: PhysicalSource = PhysicalSource.WIFI,
    val volume: Int = 0,
    val lastNonZeroVolume: Int = 30,
    val isMuted: Boolean = false,
    val playbackState: PlaybackState = PlaybackState.STOPPED,
    val trackTitle: String = "",
    val trackArtist: String = "",
    val lastUpdatedMs: Long = 0L,
    val isOnline: Boolean = false,
    val errorMessage: String? = null
) {
    val isAwake: Boolean get() = isOnline && status == SpeakerStatus.POWER_ON
    val isPlaying: Boolean get() = playbackState == PlaybackState.PLAYING
}

data class KefWidgetUiState(
    val config: SpeakerConfig = SpeakerConfig(),
    val live: SpeakerLiveState = SpeakerLiveState()
) {
    val displayName: String
        get() = config.name.ifBlank {
            config.host.ifBlank { "KEF Speaker" }
        }

    val nowPlayingPrimary: String
        get() = when {
            !config.isConfigured -> "Tap to configure speaker"
            !live.isOnline -> live.errorMessage ?: "Speaker offline"
            live.status == SpeakerStatus.STANDBY -> "Standby"
            live.trackTitle.isNotBlank() -> live.trackTitle
            else -> KefWidgetDomain.formatSourceLabel(live.source)
        }

    val nowPlayingSecondary: String
        get() = when {
            !config.isConfigured -> "Discover or enter IP"
            !live.isOnline -> config.host
            live.status == SpeakerStatus.STANDBY -> "Tap power to wake"
            live.trackArtist.isNotBlank() ->
                "${live.trackArtist} • ${KefWidgetDomain.formatSourceLabel(live.source)}"
            else -> config.host
        }
}

object KefWidgetDomain {
    fun clampVolume(value: Int): Int = value.coerceIn(0, 100)

    fun formatSourceLabel(source: PhysicalSource): String = when (source) {
        PhysicalSource.WIFI -> "Wi-Fi"
        PhysicalSource.BLUETOOTH -> "Bluetooth"
        PhysicalSource.TV -> "TV"
        PhysicalSource.OPTICAL -> "Optical"
        PhysicalSource.COAXIAL -> "Coax"
        PhysicalSource.ANALOG -> "AUX"
        PhysicalSource.USB -> "USB"
        PhysicalSource.POWER_ON -> "Power On"
        PhysicalSource.STANDBY -> "Standby"
    }

    fun sourceFromApiName(name: String?): PhysicalSource {
        if (name.isNullOrBlank()) return PhysicalSource.WIFI
        return PhysicalSource.entries.firstOrNull {
            it.name.equals(name, ignoreCase = true) || it.apiValue.equals(name, ignoreCase = true)
        } ?: PhysicalSource.WIFI
    }

    fun statusFromApiName(name: String?): SpeakerStatus {
        if (name.isNullOrBlank()) return SpeakerStatus.STANDBY
        return SpeakerStatus.entries.firstOrNull {
            it.name.equals(name, ignoreCase = true) || it.apiValue.equals(name, ignoreCase = true)
        } ?: SpeakerStatus.STANDBY
    }

    fun playbackFromApiName(name: String?): PlaybackState {
        if (name.isNullOrBlank()) return PlaybackState.STOPPED
        return PlaybackState.entries.firstOrNull {
            it.name.equals(name, ignoreCase = true) || it.apiValue.equals(name, ignoreCase = true)
        } ?: PlaybackState.STOPPED
    }
}
