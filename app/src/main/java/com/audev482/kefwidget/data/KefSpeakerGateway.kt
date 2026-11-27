package com.audev482.kefwidget.data

import com.audev482.kefwidget.domain.SpeakerLiveState
import com.kef.lsxii.client.KefSpeaker
import com.kef.lsxii.client.KefSpeakerDiscovery
import com.kef.lsxii.model.DiscoveredSpeaker
import com.kef.lsxii.model.enums.PhysicalSource
import com.kef.lsxii.model.enums.PlaybackState
import com.kef.lsxii.model.values.KefValue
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
            KefSpeaker(host = host, connectTimeoutMs = 1_500L, readTimeoutMs = 2_500L)
        }
    }

    @Synchronized
    private fun resetSpeaker(host: String) {
        speakers.remove(host)?.let { old ->
            runCatching { old.close() }
        }
    }

    /**
     * Executes [block] against the cached [KefSpeaker] for [host]. If the first attempt fails
     * (e.g., stale keep-alive socket after Android Doze or Wi-Fi power-save), evicts the client
     * and retries once on a fresh connection.
     */
    private suspend fun <T> withRetry(host: String, block: suspend (KefSpeaker) -> T): T =
        withContext(Dispatchers.IO) {
            try {
                block(speakerFor(host))
            } catch (first: Exception) {
                resetSpeaker(host)
                block(speakerFor(host))
            }
        }

    override suspend fun discoverSpeakers(): List<DiscoveredSpeaker> = withContext(Dispatchers.IO) {
        KefSpeakerDiscovery.discover(timeoutMs = 3_000L)
    }

    override suspend fun fetchSpeakerInfo(host: String): Pair<String, String> = withRetry(host) { speaker ->
        coroutineScope {
            val name = async { runCatching { speaker.deviceInfo.getDeviceName() }.getOrNull().orEmpty() }
            val model = async { runCatching { speaker.deviceInfo.getModelName() }.getOrNull().orEmpty() }
            name.await() to model.await()
        }
    }

    override suspend fun fetchLiveState(host: String): SpeakerLiveState = withRetry(host) { speaker ->
        coroutineScope {
            val statusDeferred = async { speaker.power.getStatus() }
            val sourceDeferred = async {
                runCatching { speaker.source.getSource() }.getOrDefault(PhysicalSource.WIFI)
            }
            val volumeDeferred = async {
                runCatching { speaker.volume.getVolume() }.getOrDefault(0)
            }
            val muteDeferred = async<Boolean?> {
                runCatching {
                    val v = speaker.transport.getData("settings:/mediaPlayer/mute")
                    (v as? KefValue.BoolValue)?.value
                }.getOrNull()
            }
            val playerDeferred = async {
                runCatching { speaker.player.getPlayerData() }.getOrNull()
            }

            val status = statusDeferred.await()
            val source = sourceDeferred.await()
            val volume = volumeDeferred.await()
            val isMuted = muteDeferred.await() ?: (volume == 0)
            val playerData = playerDeferred.await()

            SpeakerLiveState(
                status = status,
                source = source,
                volume = volume,
                lastNonZeroVolume = if (volume > 0) volume else 30,
                isMuted = isMuted,
                playbackState = playerData?.state ?: PlaybackState.STOPPED,
                trackTitle = playerData?.trackRoles?.title.orEmpty(),
                trackArtist = playerData?.trackRoles?.mediaData?.metaData?.artist.orEmpty(),
                lastUpdatedMs = System.currentTimeMillis(),
                isOnline = true,
                errorMessage = null
            )
        }
    }

    override suspend fun setPower(host: String, turnOn: Boolean) = withRetry(host) { speaker ->
        if (turnOn) speaker.power.powerOn() else speaker.power.standby()
        Unit
    }

    override suspend fun setVolume(host: String, volume: Int) = withRetry(host) { speaker ->
        speaker.volume.setVolume(volume.coerceIn(0, 100))
        Unit
    }

    override suspend fun setMute(host: String, muted: Boolean, restoreVolume: Int) = withRetry(host) { speaker ->
        val usedNativeMute = runCatching {
            speaker.transport.setData(
                path = "settings:/mediaPlayer/mute",
                value = KefValue.BoolValue(muted)
            )
            true
        }.getOrDefault(false)
        if (!usedNativeMute) {
            if (muted) {
                speaker.volume.mute()
            } else {
                speaker.volume.setVolume(restoreVolume.coerceIn(1, 100))
            }
        }
        Unit
    }

    override suspend fun setSource(host: String, source: PhysicalSource) = withRetry(host) { speaker ->
        speaker.source.setSource(source)
        Unit
    }

    override suspend fun playPause(host: String) = withRetry(host) { speaker ->
        speaker.player.togglePlayPause()
        Unit
    }

    override suspend fun nextTrack(host: String) = withRetry(host) { speaker ->
        speaker.player.next()
        Unit
    }

    override suspend fun previousTrack(host: String) = withRetry(host) { speaker ->
        speaker.player.previous()
        Unit
    }
}
