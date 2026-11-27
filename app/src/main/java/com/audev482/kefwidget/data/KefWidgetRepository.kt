package com.audev482.kefwidget.data

import com.audev482.kefwidget.domain.KefWidgetDomain
import com.audev482.kefwidget.domain.KefWidgetUiState
import com.audev482.kefwidget.domain.SpeakerConfig
import com.audev482.kefwidget.domain.SpeakerLiveState
import com.kef.lsxii.model.DiscoveredSpeaker
import com.kef.lsxii.model.enums.PhysicalSource
import com.kef.lsxii.model.enums.PlaybackState
import com.kef.lsxii.model.enums.SpeakerStatus
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow

fun interface WidgetUpdater {
    fun updateWidgets(state: KefWidgetUiState)
}

class KefWidgetRepository(
    private val storage: KefWidgetStorage,
    private val gateway: KefSpeakerGateway,
    private val widgetUpdater: WidgetUpdater
) {
    private val _state = MutableStateFlow(KefWidgetUiState())
    val state: StateFlow<KefWidgetUiState> = _state.asStateFlow()

    private var initialized = false

    suspend fun initialize(): KefWidgetUiState {
        if (!initialized) {
            _state.value = storage.load()
            initialized = true
        }
        return _state.value
    }

    suspend fun discoverSpeakers(): Result<List<DiscoveredSpeaker>> = runCatching {
        gateway.discoverSpeakers()
    }

    suspend fun saveSpeaker(host: String, name: String = "", model: String = ""): Result<KefWidgetUiState> {
        initialize()
        val trimmedHost = host.trim()
        if (trimmedHost.isBlank()) {
            return Result.failure(IllegalArgumentException("Speaker IP cannot be empty"))
        }

        val (resolvedName, resolvedModel) = if (name.isBlank()) {
            runCatching { gateway.fetchSpeakerInfo(trimmedHost) }.getOrDefault("" to "")
        } else {
            name to model
        }

        val updated = _state.value.copy(
            config = SpeakerConfig(
                host = trimmedHost,
                name = resolvedName.ifBlank { name },
                model = resolvedModel.ifBlank { model }
            )
        )
        persistAndNotify(updated)
        return refreshState()
    }

    suspend fun refreshState(): Result<KefWidgetUiState> {
        initialize()
        val host = _state.value.config.host
        if (host.isBlank()) return Result.success(_state.value)

        return runCatching {
            val live = gateway.fetchLiveState(host)
            val updated = _state.value.copy(live = live)
            persistAndNotify(updated)
            updated
        }.onFailure { err ->
            val offline = _state.value.copy(
                live = _state.value.live.copy(
                    isOnline = false,
                    errorMessage = err.message ?: "Unreachable"
                )
            )
            persistAndNotify(offline)
        }
    }

    suspend fun togglePower(): Result<KefWidgetUiState> {
        initialize()
        val host = _state.value.config.host
        if (host.isBlank()) return Result.success(_state.value)

        val turnOn = _state.value.live.status != SpeakerStatus.POWER_ON
        return runCatching {
            gateway.setPower(host, turnOn)
            val optimistic = _state.value.copy(
                live = _state.value.live.copy(
                    status = if (turnOn) SpeakerStatus.POWER_ON else SpeakerStatus.STANDBY,
                    isOnline = true,
                    errorMessage = null,
                    lastUpdatedMs = System.currentTimeMillis()
                )
            )
            persistAndNotify(optimistic)
            refreshState().getOrDefault(optimistic)
        }
    }

    suspend fun adjustVolume(delta: Int): Result<KefWidgetUiState> {
        initialize()
        val host = _state.value.config.host
        if (host.isBlank()) return Result.success(_state.value)

        val target = KefWidgetDomain.clampVolume(_state.value.live.volume + delta)
        return runCatching {
            gateway.setVolume(host, target)
            val optimistic = _state.value.copy(
                live = _state.value.live.copy(
                    volume = target,
                    isMuted = if (delta > 0) false else _state.value.live.isMuted,
                    isOnline = true,
                    errorMessage = null,
                    lastUpdatedMs = System.currentTimeMillis()
                )
            )
            persistAndNotify(optimistic)
            optimistic
        }
    }

    suspend fun toggleMute(): Result<KefWidgetUiState> {
        initialize()
        val host = _state.value.config.host
        if (host.isBlank()) return Result.success(_state.value)

        val nextMute = !_state.value.live.isMuted
        return runCatching {
            gateway.setMute(host, nextMute)
            val optimistic = _state.value.copy(
                live = _state.value.live.copy(
                    isMuted = nextMute,
                    isOnline = true,
                    errorMessage = null,
                    lastUpdatedMs = System.currentTimeMillis()
                )
            )
            persistAndNotify(optimistic)
            optimistic
        }
    }

    suspend fun selectSource(source: PhysicalSource): Result<KefWidgetUiState> {
        initialize()
        val host = _state.value.config.host
        if (host.isBlank()) return Result.success(_state.value)

        return runCatching {
            gateway.setSource(host, source)
            val optimistic = _state.value.copy(
                live = _state.value.live.copy(
                    status = SpeakerStatus.POWER_ON,
                    source = source,
                    isOnline = true,
                    errorMessage = null,
                    lastUpdatedMs = System.currentTimeMillis()
                )
            )
            persistAndNotify(optimistic)
            optimistic
        }
    }

    suspend fun playPause(): Result<KefWidgetUiState> {
        initialize()
        val host = _state.value.config.host
        if (host.isBlank()) return Result.success(_state.value)

        return runCatching {
            gateway.playPause(host)
            val nextPlayback = if (_state.value.live.isPlaying) {
                PlaybackState.PAUSED
            } else {
                PlaybackState.PLAYING
            }
            val optimistic = _state.value.copy(
                live = _state.value.live.copy(
                    playbackState = nextPlayback,
                    isOnline = true,
                    errorMessage = null,
                    lastUpdatedMs = System.currentTimeMillis()
                )
            )
            persistAndNotify(optimistic)
            optimistic
        }
    }

    suspend fun nextTrack(): Result<KefWidgetUiState> {
        initialize()
        val host = _state.value.config.host
        if (host.isBlank()) return Result.success(_state.value)

        return runCatching {
            gateway.nextTrack(host)
            refreshState().getOrDefault(_state.value)
        }
    }

    suspend fun previousTrack(): Result<KefWidgetUiState> {
        initialize()
        val host = _state.value.config.host
        if (host.isBlank()) return Result.success(_state.value)

        return runCatching {
            gateway.previousTrack(host)
            refreshState().getOrDefault(_state.value)
        }
    }

    private suspend fun persistAndNotify(state: KefWidgetUiState) {
        _state.value = state
        storage.save(state)
        widgetUpdater.updateWidgets(state)
    }
}
