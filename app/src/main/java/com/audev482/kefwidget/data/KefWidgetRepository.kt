package com.audev482.kefwidget.data

import com.audev482.kefwidget.domain.KefWidgetDomain
import com.audev482.kefwidget.domain.KefWidgetUiState
import com.audev482.kefwidget.domain.SpeakerConfig
import com.kef.lsxii.model.DiscoveredSpeaker
import com.kef.lsxii.model.enums.PhysicalSource
import com.kef.lsxii.model.enums.PlaybackState
import com.kef.lsxii.model.enums.SpeakerStatus
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock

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

    private val actionMutex = Mutex()
    private var initialized = false

    suspend fun initialize(): KefWidgetUiState = actionMutex.withLock {
        ensureInitializedLocked()
    }

    private suspend fun ensureInitializedLocked(): KefWidgetUiState {
        if (!initialized) {
            _state.value = storage.load()
            initialized = true
        }
        return _state.value
    }

    suspend fun discoverSpeakers(): Result<List<DiscoveredSpeaker>> = runCatching {
        gateway.discoverSpeakers()
    }

    suspend fun saveSpeaker(host: String, name: String = "", model: String = ""): Result<KefWidgetUiState> =
        actionMutex.withLock {
            ensureInitializedLocked()
            val trimmedHost = host.trim()
            if (trimmedHost.isBlank()) {
                return@withLock Result.failure(IllegalArgumentException("Speaker IP cannot be empty"))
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
            refreshStateLocked()
        }

    suspend fun refreshState(): Result<KefWidgetUiState> = actionMutex.withLock {
        ensureInitializedLocked()
        refreshStateLocked()
    }

    private suspend fun refreshStateLocked(): Result<KefWidgetUiState> {
        val host = _state.value.config.host
        if (host.isBlank()) return Result.success(_state.value)

        return runCatching {
            val fetched = gateway.fetchLiveState(host)
            val preservedLastNonZero = when {
                fetched.volume > 0 -> fetched.volume
                _state.value.live.lastNonZeroVolume > 0 -> _state.value.live.lastNonZeroVolume
                else -> 30
            }
            val updated = _state.value.copy(
                live = fetched.copy(lastNonZeroVolume = preservedLastNonZero)
            )
            persistAndNotify(updated)
            updated
        }.onFailure { err ->
            recordErrorLocked(err)
        }
    }

    suspend fun togglePower(): Result<KefWidgetUiState> = actionMutex.withLock {
        ensureInitializedLocked()
        val host = _state.value.config.host
        if (host.isBlank()) return@withLock Result.success(_state.value)

        val turnOn = _state.value.live.status != SpeakerStatus.POWER_ON
        runCatching {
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
            if (turnOn) refreshStateLocked().getOrDefault(optimistic) else optimistic
        }.onFailure { err ->
            recordErrorLocked(err)
        }
    }

    suspend fun adjustVolume(delta: Int): Result<KefWidgetUiState> = actionMutex.withLock {
        ensureInitializedLocked()
        val host = _state.value.config.host
        if (host.isBlank()) return@withLock Result.success(_state.value)

        val current = _state.value.live
        val target = KefWidgetDomain.clampVolume(current.volume + delta)
        val optimistic = _state.value.copy(
            live = current.copy(
                volume = target,
                lastNonZeroVolume = if (target > 0) target else current.lastNonZeroVolume,
                isMuted = target == 0,
                isOnline = true,
                errorMessage = null,
                lastUpdatedMs = System.currentTimeMillis()
            )
        )
        // Update widget immediately for instant feedback before network round-trip
        _state.value = optimistic
        widgetUpdater.updateWidgets(optimistic)

        runCatching {
            gateway.setVolume(host, target)
            storage.save(optimistic)
            optimistic
        }.onFailure { err ->
            recordErrorLocked(err)
        }
    }

    suspend fun toggleMute(): Result<KefWidgetUiState> = actionMutex.withLock {
        ensureInitializedLocked()
        val host = _state.value.config.host
        if (host.isBlank()) return@withLock Result.success(_state.value)

        val current = _state.value.live
        val nextMute = !current.isMuted
        val restoreVol = current.lastNonZeroVolume.coerceIn(1, 100)
        runCatching {
            gateway.setMute(host, nextMute, restoreVol)
            val newVolume = if (nextMute) 0 else restoreVol
            val newLastNonZero = if (nextMute && current.volume > 0) {
                current.volume
            } else {
                restoreVol
            }
            val optimistic = _state.value.copy(
                live = current.copy(
                    volume = newVolume,
                    lastNonZeroVolume = newLastNonZero,
                    isMuted = nextMute,
                    isOnline = true,
                    errorMessage = null,
                    lastUpdatedMs = System.currentTimeMillis()
                )
            )
            persistAndNotify(optimistic)
            optimistic
        }.onFailure { err ->
            recordErrorLocked(err)
        }
    }

    suspend fun selectSource(source: PhysicalSource): Result<KefWidgetUiState> = actionMutex.withLock {
        ensureInitializedLocked()
        val host = _state.value.config.host
        if (host.isBlank()) return@withLock Result.success(_state.value)

        runCatching {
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
        }.onFailure { err ->
            recordErrorLocked(err)
        }
    }

    suspend fun playPause(): Result<KefWidgetUiState> = actionMutex.withLock {
        ensureInitializedLocked()
        val host = _state.value.config.host
        if (host.isBlank()) return@withLock Result.success(_state.value)

        runCatching {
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
        }.onFailure { err ->
            recordErrorLocked(err)
        }
    }

    suspend fun nextTrack(): Result<KefWidgetUiState> = actionMutex.withLock {
        ensureInitializedLocked()
        val host = _state.value.config.host
        if (host.isBlank()) return@withLock Result.success(_state.value)

        runCatching {
            gateway.nextTrack(host)
            refreshStateLocked().getOrDefault(_state.value)
        }.onFailure { err ->
            recordErrorLocked(err)
        }
    }

    suspend fun previousTrack(): Result<KefWidgetUiState> = actionMutex.withLock {
        ensureInitializedLocked()
        val host = _state.value.config.host
        if (host.isBlank()) return@withLock Result.success(_state.value)

        runCatching {
            gateway.previousTrack(host)
            refreshStateLocked().getOrDefault(_state.value)
        }.onFailure { err ->
            recordErrorLocked(err)
        }
    }

    private suspend fun recordErrorLocked(err: Throwable) {
        val offline = _state.value.copy(
            live = _state.value.live.copy(
                isOnline = false,
                errorMessage = err.message ?: "Speaker unreachable"
            )
        )
        persistAndNotify(offline)
    }

    private suspend fun persistAndNotify(state: KefWidgetUiState) {
        _state.value = state
        storage.save(state)
        widgetUpdater.updateWidgets(state)
    }
}
