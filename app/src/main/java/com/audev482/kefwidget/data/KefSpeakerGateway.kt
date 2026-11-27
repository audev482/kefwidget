package com.audev482.kefwidget.data

import com.audev482.kefwidget.domain.SpeakerLiveState
import com.kef.lsxii.client.KefSpeaker
import com.kef.lsxii.client.KefSpeakerDiscovery
import com.kef.lsxii.model.DiscoveredSpeaker
import com.kef.lsxii.model.enums.PhysicalSource
import com.kef.lsxii.model.enums.PlaybackState
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext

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

    override suspend fun discoverSpeakers(): List<DiscoveredSpeaker> = withContext(Dispatchers.IO) {
        KefSpeakerDiscovery.discover(timeoutMs = 3_500L)
    }

    override suspend fun fetchSpeakerInfo(host: String): Pair<String, String> = withContext(Dispatchers.IO) {
        val speaker = speakerFor(host)
        val name = runCatching { speaker.deviceInfo.getDeviceName() }.getOrNull().orEmpty()
        val model = runCatching { speaker.deviceInfo.getModelName() }.getOrNull().orEmpty()
        name to model
    }

    override suspend fun fetchLiveState(host: String): SpeakerLiveState = withContext(Dispatchers.IO) {
        val speaker = speakerFor(host)
        val status = speaker.power.getStatus()
        val source = runCatching { speaker.source.getSource() }.getOrDefault(PhysicalSource.WIFI)
        val volume = runCatching { speaker.volume.getVolume() }.getOrDefault(0)
        val playback = runCatching { speaker.player.getPlaybackState() }
            .getOrDefault(PlaybackState.STOPPED)
        val title = runCatching { speaker.player.getCurrentTitle() }.getOrNull().orEmpty()
        val artist = runCatching { speaker.player.getCurrentArtist() }.getOrNull().orEmpty()

        SpeakerLiveState(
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

    override suspend fun setPower(host: String, turnOn: Boolean) = withContext(Dispatchers.IO) {
        val speaker = speakerFor(host)
        if (turnOn) {
            speaker.power.powerOn()
        } else {
            speaker.power.standby()
        }
        Unit
    }

    override suspend fun setVolume(host: String, volume: Int) = withContext(Dispatchers.IO) {
        val clamped = volume.coerceIn(0, 100)
        if (clamped > 0) preMuteVolumes[host] = clamped
        speakerFor(host).volume.setVolume(clamped)
        Unit
    }

    override suspend fun setMute(host: String, muted: Boolean) = withContext(Dispatchers.IO) {
        val speaker = speakerFor(host)
        if (muted) {
            val current = runCatching { speaker.volume.getVolume() }.getOrDefault(0)
            if (current > 0) preMuteVolumes[host] = current
            speaker.volume.mute()
        } else {
            val restore = preMuteVolumes[host]?.takeIf { it > 0 } ?: 30
            speaker.volume.setVolume(restore)
        }
        Unit
    }

    override suspend fun setSource(host: String, source: PhysicalSource) = withContext(Dispatchers.IO) {
        speakerFor(host).source.setSource(source)
        Unit
    }

    override suspend fun playPause(host: String) = withContext(Dispatchers.IO) {
        speakerFor(host).player.togglePlayPause()
        Unit
    }

    override suspend fun nextTrack(host: String) = withContext(Dispatchers.IO) {
        speakerFor(host).player.next()
        Unit
    }

    override suspend fun previousTrack(host: String) = withContext(Dispatchers.IO) {
        speakerFor(host).player.previous()
        Unit
    }
}
