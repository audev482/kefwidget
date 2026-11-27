package com.audev482.kefwidget.data

import com.audev482.kefwidget.domain.SpeakerLiveState
import com.kef.lsxii.client.KefSpeaker
import com.kef.lsxii.client.KefSpeakerDiscovery
import com.kef.lsxii.model.DiscoveredSpeaker
import com.kef.lsxii.model.enums.PhysicalSource
import com.kef.lsxii.model.enums.PlaybackState
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.async
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.withContext

interface KefSpeakerGateway {
    suspend fun discoverSpeakers(): List<DiscoveredSpeaker>
    suspend fun fetchLiveState(host: String): SpeakerLiveState
    suspend fun fetchSpeakerInfo(host: String): Pair<String, String>
    suspend fun setPower(host: String, turnOn: Boolean)
    suspend fun setVolume(host: String, volume: Int)
    suspend fun setMute(host: String, muted: Boolean, restoreVolume: Int)
    suspend fun setSource(host: String, source: PhysicalSource)
    suspend fun playPause(host: String)
    suspend fun nextTrack(host: String)
    suspend fun previousTrack(host: String)
}

class DefaultKefSpeakerGateway : KefSpeakerGateway {
    private val speakers = mutableMapOf<String, KefSpeaker>()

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
        coroutineScope {
            val name = async { runCatching { speaker.deviceInfo.getDeviceName() }.getOrNull().orEmpty() }
            val model = async { runCatching { speaker.deviceInfo.getModelName() }.getOrNull().orEmpty() }
            name.await() to model.await()
        }
    }

    override suspend fun fetchLiveState(host: String): SpeakerLiveState = withContext(Dispatchers.IO) {
        val speaker = speakerFor(host)
        val status = speaker.power.getStatus()
        coroutineScope {
            val sourceDeferred = async {
                runCatching { speaker.source.getSource() }.getOrDefault(PhysicalSource.WIFI)
            }
            val volumeDeferred = async {
                runCatching { speaker.volume.getVolume() }.getOrDefault(0)
            }
            val playerDeferred = async {
                runCatching { speaker.player.getPlayerData() }.getOrNull()
            }

            val source = sourceDeferred.await()
            val volume = volumeDeferred.await()
            val playerData = playerDeferred.await()

            SpeakerLiveState(
                status = status,
                source = source,
                volume = volume,
                lastNonZeroVolume = if (volume > 0) volume else 30,
                isMuted = volume == 0,
                playbackState = playerData?.state ?: PlaybackState.STOPPED,
                trackTitle = playerData?.trackRoles?.title.orEmpty(),
                trackArtist = playerData?.trackRoles?.mediaData?.metaData?.artist.orEmpty(),
                lastUpdatedMs = System.currentTimeMillis(),
                isOnline = true,
                errorMessage = null
            )
        }
    }

    override suspend fun setPower(host: String, turnOn: Boolean) = withContext(Dispatchers.IO) {
        val speaker = speakerFor(host)
        if (turnOn) speaker.power.powerOn() else speaker.power.standby()
        Unit
    }

    override suspend fun setVolume(host: String, volume: Int) = withContext(Dispatchers.IO) {
        speakerFor(host).volume.setVolume(volume.coerceIn(0, 100))
        Unit
    }

    override suspend fun setMute(host: String, muted: Boolean, restoreVolume: Int) = withContext(Dispatchers.IO) {
        val speaker = speakerFor(host)
        if (muted) {
            speaker.volume.mute()
        } else {
            speaker.volume.setVolume(restoreVolume.coerceIn(1, 100))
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
