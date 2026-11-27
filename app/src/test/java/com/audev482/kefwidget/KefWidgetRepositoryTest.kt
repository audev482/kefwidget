package com.audev482.kefwidget

import com.audev482.kefwidget.data.KefSpeakerGateway
import com.audev482.kefwidget.data.KefWidgetRepository
import com.audev482.kefwidget.data.KefWidgetStorage
import com.audev482.kefwidget.domain.KefWidgetDomain
import com.audev482.kefwidget.domain.KefWidgetUiState
import com.audev482.kefwidget.domain.SpeakerLiveState
import com.audev482.kefwidget.network.LocalNetworkAccessPolicy
import com.kef.lsxii.model.DiscoveredSpeaker
import com.kef.lsxii.model.enums.PhysicalSource
import com.kef.lsxii.model.enums.PlaybackState
import com.kef.lsxii.model.enums.SpeakerStatus
import kotlinx.coroutines.test.runTest
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class KefWidgetRepositoryTest {

    private class FakeStorage(var persisted: KefWidgetUiState = KefWidgetUiState()) : KefWidgetStorage {
        override suspend fun load(): KefWidgetUiState = persisted
        override suspend fun save(state: KefWidgetUiState) {
            persisted = state
        }
    }

    private class FakeGateway : KefSpeakerGateway {
        var powerOn = true
        var volume = 40
        var muted = false
        var source = PhysicalSource.TV
        var playback = PlaybackState.PAUSED
        var shouldFail = false

        override suspend fun discoverSpeakers(): List<DiscoveredSpeaker> = listOf(
            DiscoveredSpeaker(host = "192.168.68.59", deviceName = "Basement speaker", modelName = "LSX II")
        )

        override suspend fun fetchSpeakerInfo(host: String): Pair<String, String> =
            "Basement speaker" to "LSX II"

        override suspend fun fetchLiveState(host: String): SpeakerLiveState {
            if (shouldFail) throw RuntimeException("Connection timed out")
            return SpeakerLiveState(
                status = if (powerOn) SpeakerStatus.POWER_ON else SpeakerStatus.STANDBY,
                source = source,
                volume = volume,
                isMuted = muted,
                playbackState = playback,
                trackTitle = if (source == PhysicalSource.WIFI) "Test Track" else "",
                trackArtist = if (source == PhysicalSource.WIFI) "Test Artist" else "",
                lastUpdatedMs = 12345L,
                isOnline = true
            )
        }

        override suspend fun setPower(host: String, turnOn: Boolean) {
            powerOn = turnOn
        }

        override suspend fun setVolume(host: String, volume: Int) {
            this.volume = volume
        }

        override suspend fun setMute(host: String, muted: Boolean, restoreVolume: Int) {
            if (shouldFail) throw RuntimeException("Mute failed")
            this.muted = muted
            this.volume = if (muted) 0 else restoreVolume
        }

        override suspend fun setSource(host: String, source: PhysicalSource) {
            this.source = source
            this.powerOn = true
        }

        override suspend fun playPause(host: String) {
            playback = if (playback == PlaybackState.PLAYING) PlaybackState.PAUSED else PlaybackState.PLAYING
        }

        override suspend fun nextTrack(host: String) = Unit
        override suspend fun previousTrack(host: String) = Unit
    }

    @Test
    fun `local network policy enforces runtime permission on Android 16+`() {
        assertFalse(LocalNetworkAccessPolicy.isLocalNetworkDenied(35, false))
        assertTrue(LocalNetworkAccessPolicy.isLocalNetworkDenied(36, false))
        assertFalse(LocalNetworkAccessPolicy.isLocalNetworkDenied(36, true))
    }

    @Test
    fun `volume clamping stays within 0 to 100`() {
        assertEquals(0, KefWidgetDomain.clampVolume(-10))
        assertEquals(50, KefWidgetDomain.clampVolume(50))
        assertEquals(100, KefWidgetDomain.clampVolume(125))
    }

    @Test
    fun `saveSpeaker resolves info, refreshes live state, and notifies widget`() = runTest {
        val storage = FakeStorage()
        val gateway = FakeGateway()
        var widgetUpdates = 0
        val repo = KefWidgetRepository(storage, gateway, widgetUpdater = { widgetUpdates++ }, volumeDebounceMs = 0L)

        val result = repo.saveSpeaker("192.168.68.59")
        assertTrue(result.isSuccess)
        val state = result.getOrThrow()
        assertEquals("Basement speaker", state.displayName)
        assertEquals(40, state.live.volume)
        assertEquals(PhysicalSource.TV, state.live.source)
        assertTrue(state.live.isOnline)
        assertTrue(widgetUpdates >= 1)
    }

    @Test
    fun `remote actions update volume, mute, source, playback, and power`() = runTest {
        val storage = FakeStorage()
        val gateway = FakeGateway()
        val repo = KefWidgetRepository(storage, gateway, widgetUpdater = {}, volumeDebounceMs = 0L)
        repo.saveSpeaker("192.168.68.59")

        repo.adjustVolume(+5)
        assertEquals(45, repo.state.value.live.volume)

        repo.toggleMute()
        assertTrue(repo.state.value.live.isMuted)
        assertEquals(0, repo.state.value.live.volume)
        assertEquals(45, repo.state.value.live.lastNonZeroVolume)

        repo.toggleMute()
        assertFalse(repo.state.value.live.isMuted)
        assertEquals(45, repo.state.value.live.volume)

        repo.adjustVolume(+1)
        assertEquals(46, repo.state.value.live.volume)
        assertFalse(repo.state.value.live.isMuted)

        repo.selectSource(PhysicalSource.BLUETOOTH)
        assertEquals(PhysicalSource.BLUETOOTH, repo.state.value.live.source)

        repo.playPause()
        assertTrue(repo.state.value.live.isPlaying)

        repo.togglePower()
        assertEquals(SpeakerStatus.STANDBY, repo.state.value.live.status)
    }

    @Test
    fun `offline speaker sets isOnline false with error message`() = runTest {
        val storage = FakeStorage()
        val gateway = FakeGateway()
        val repo = KefWidgetRepository(storage, gateway, widgetUpdater = {}, volumeDebounceMs = 0L)
        repo.saveSpeaker("192.168.68.59")

        gateway.shouldFail = true
        val res = repo.refreshState()
        assertTrue(res.isFailure)
        assertFalse(repo.state.value.live.isOnline)
        assertEquals("Connection timed out", repo.state.value.live.errorMessage)
    }
}
