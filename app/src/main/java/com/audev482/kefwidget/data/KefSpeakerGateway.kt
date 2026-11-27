package com.audev482.kefwidget.data

import com.audev482.kefwidget.domain.SpeakerLiveState
import com.kef.lsxii.client.KefSpeaker
import com.kef.lsxii.client.KefSpeakerDiscovery
import com.kef.lsxii.model.DiscoveredSpeaker
import com.kef.lsxii.model.enums.PhysicalSource
import com.kef.lsxii.model.enums.PlaybackState

interface KefSpeakerGateway {
    suspend fun discoverSpeakers(): List<DiscoveredSpeaker>
    suspend fun fetchLiveState(host: String): SpeakerLiveState
    suspend fun fetchSpeakerInfo(host: String): Pair<String, String>
    suspend fun setPower(host: String, turnOn: Boolean)
    suspend fun setVolume(host: String, volume: Int)
    suspend fun setMute(host: String, muted: Boolean)
    suspend fun setSource(host: String, source: PhysicalSource)
    suspend fun playPause(host: String)
    suspend fun nextTrack(host: String)
    suspend fun previousTrack(host: String)
}

class DefaultKefSpeakerGateway : KefSpeakerGateway {
    private val speakers = mutableMapOf<String, KefSpeaker>()
    private val preMuteVolumes = mutableMapOf<String, Int>()

    @Synchronized
    private fun speakerFor(host: String): KefSpeaker {
        return speakers.getOrPut(host) {
            KefSpeaker(host = host, connectTimeoutMs = 3_000L, readTimeoutMs = 4_000L)
        }
    }

    override suspend fun discoverSpeakers(): List<DiscoveredSpeaker> {
        return KefSpeakerDiscovery.discover(timeoutMs = 3_500L)
    }

    override suspend fun fetchSpeakerInfo(host: String): Pair<String, String> {
        val speaker = speakerFor(host)
        val name = runCatching { speaker.deviceInfo.getDeviceName() }.getOrNull().orEmpty()
        val model = runCatching { speaker.deviceInfo.getModelName() }.getOrNull().orEmpty()
        return name to model
    }

    override suspend fun fetchLiveState(host: String): SpeakerLiveState {
        val speaker = speakerFor(host)
        val status = speaker.power.getStatus()
        val source = runCatching { speaker.source.getSource() }.getOrDefault(PhysicalSource.WIFI)
        val volume = runCatching { speaker.volume.getVolume() }.getOrDefault(0)
        val playback = runCatching { speaker.player.getPlaybackState() }
            .getOrDefault(PlaybackState.STOPPED)
        val title = runCatching { speaker.player.getCurrentTitle() }.getOrNull().orEmpty()
        val artist = runCatching { speaker.player.getCurrentArtist() }.getOrNull().orEmpty()

        return SpeakerLiveState(
            status = status,
            source = source,
            volume = volume,
            isMuted = volume == 0,
            playbackState = playback,
            trackTitle = title,
            trackArtist = artist,
            lastUpdatedMs = System.currentTimeMillis(),
            isOnline = true,
            errorMessage = null
        )
    }

    override suspend fun setPower(host: String, turnOn: Boolean) {
        val speaker = speakerFor(host)
        if (turnOn) {
            speaker.power.powerOn()
        } else {
            speaker.power.standby()
        }
    }

    override suspend fun setVolume(host: String, volume: Int) {
        val clamped = volume.coerceIn(0, 100)
        if (clamped > 0) preMuteVolumes[host] = clamped
        speakerFor(host).volume.setVolume(clamped)
    }

    override suspend fun setMute(host: String, muted: Boolean) {
        val speaker = speakerFor(host)
        if (muted) {
            val current = runCatching { speaker.volume.getVolume() }.getOrDefault(0)
            if (current > 0) preMuteVolumes[host] = current
            speaker.volume.mute()
        } else {
            val restore = preMuteVolumes[host]?.takeIf { it > 0 } ?: 30
            speaker.volume.setVolume(restore)
        }
    }

    override suspend fun setSource(host: String, source: PhysicalSource) {
        speakerFor(host).source.setSource(source)
    }

    override suspend fun playPause(host: String) {
        speakerFor(host).player.togglePlayPause()
    }

    override suspend fun nextTrack(host: String) {
        speakerFor(host).player.next()
    }

    override suspend fun previousTrack(host: String) {
        speakerFor(host).player.previous()
    }
}
