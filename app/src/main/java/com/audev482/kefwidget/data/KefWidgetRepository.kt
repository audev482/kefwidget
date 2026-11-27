package com.audev482.kefwidget.data

import com.audev482.kefwidget.domain.KefWidgetDomain
import com.audev482.kefwidget.domain.KefWidgetUiState
import com.audev482.kefwidget.domain.SpeakerConfig
import com.kef.lsxii.model.DiscoveredSpeaker
import com.kef.lsxii.model.enums.PhysicalSource
import com.kef.lsxii.model.enums.PlaybackState
import com.kef.lsxii.model.enums.SpeakerStatus
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock

fun interface WidgetUpdater {
    fun updateWidgets(state: KefWidgetUiState)
}

class KefWidgetRepository(
    private val storage: KefWidgetStorage,
    private val gateway: KefSpeakerGateway,
    private val widgetUpdater: WidgetUpdater,
    private val volumeDebounceMs: Long = 80L,
    private val backgroundScope: CoroutineScope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
) {
    private val _state = MutableStateFlow(KefWidgetUiState())
    val state: StateFlow<KefWidgetUiState> = _state.asStateFlow()

    private val _diagnostics = MutableStateFlow<List<String>>(emptyList())
    val diagnostics: StateFlow<List<String>> = _diagnostics.asStateFlow()

    private val initMutex = Mutex()
    private val stateLock = Any()
    private var initialized = false
    private var pendingVolumeJob: Job? = null

    fun clearDiagnostics() {
        _diagnostics.value = emptyList()
    }

    private fun logEvent(source: String, detail: String) {
        val ts = java.text.SimpleDateFormat("HH:mm:ss.SSS", java.util.Locale.US)
            .format(java.util.Date())
        val line = "[$ts] $source: $detail"
        synchronized(stateLock) {
            _diagnostics.value = (listOf(line) + _diagnostics.value).take(30)
        }
    }

    private fun formatThrowable(err: Throwable): String {
        val parts = mutableListOf<String>()
        var cur: Throwable? = err
        while (cur != null && parts.size < 4) {
            parts.add("${cur.javaClass.simpleName}(${cur.message})")
            cur = cur.cause
        }
        return parts.joinToString(" -> ")
    }

    suspend fun initialize(): KefWidgetUiState {
        if (initialized) return _state.value
        return initMutex.withLock {
            if (!initialized) {
                _state.value = storage.load()
                initialized = true
            }
            _state.value
        }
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

        val t0 = System.currentTimeMillis()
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
            logEvent("refresh", "OK ${System.currentTimeMillis() - t0}ms vol=${fetched.volume} src=${fetched.source} status=${fetched.status}")
            updated
        }.onFailure { err ->
            logEvent("refresh", "FAIL ${System.currentTimeMillis() - t0}ms ${formatThrowable(err)}")
            recordError(err)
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
            if (turnOn) refreshState().getOrDefault(optimistic) else optimistic
        }.onFailure { err ->
            recordError(err)
        }
    }

    /**
     * Updates the volume optimistically and immediately refreshes the widget, then coalesces
     * rapid taps so only the latest target volume is sent to the speaker (never a queued burst).
     */
    suspend fun adjustVolume(delta: Int): Result<KefWidgetUiState> {
        initialize()
        val host = _state.value.config.host
        if (host.isBlank()) return Result.success(_state.value)

        val optimistic: KefWidgetUiState
        val target: Int
        synchronized(stateLock) {
            val current = _state.value.live
            target = KefWidgetDomain.clampVolume(current.volume + delta)
            optimistic = _state.value.copy(
                live = current.copy(
                    volume = target,
                    lastNonZeroVolume = if (target > 0) target else current.lastNonZeroVolume,
                    isMuted = target == 0,
                    isOnline = true,
                    errorMessage = null,
                    lastUpdatedMs = System.currentTimeMillis()
                )
            )
            _state.value = optimistic
        }
        widgetUpdater.updateWidgets(optimistic)

        if (volumeDebounceMs <= 0L) {
            return sendVolumeNow(host, target, optimistic)
        }

        val job = synchronized(stateLock) {
            pendingVolumeJob?.cancel()
            backgroundScope.launch {
                delay(volumeDebounceMs)
                sendVolumeNow(host, target, _state.value)
            }.also { pendingVolumeJob = it }
        }
        job.join()
        return Result.success(_state.value)
    }

    private suspend fun sendVolumeNow(
        host: String,
        target: Int,
        snapshot: KefWidgetUiState
    ): Result<KefWidgetUiState> {
        val t0 = System.currentTimeMillis()
        return runCatching {
            gateway.setVolume(host, target)
            storage.save(snapshot)
            logEvent("setVol($target)", "OK ${System.currentTimeMillis() - t0}ms")
            snapshot
        }.onFailure { err ->
            logEvent("setVol($target)", "FAIL ${System.currentTimeMillis() - t0}ms ${formatThrowable(err)}")
            recordError(err)
        }
    }

    suspend fun toggleMute(): Result<KefWidgetUiState> {
        initialize()
        val host = _state.value.config.host
        if (host.isBlank()) return Result.success(_state.value)

        val current = _state.value.live
        val nextMute = !current.isMuted
        val restoreVol = current.lastNonZeroVolume.coerceIn(1, 100)
        return runCatching {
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
            recordError(err)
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
        }.onFailure { err ->
            recordError(err)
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
        }.onFailure { err ->
            recordError(err)
        }
    }

    suspend fun nextTrack(): Result<KefWidgetUiState> {
        initialize()
        val host = _state.value.config.host
        if (host.isBlank()) return Result.success(_state.value)

        return runCatching {
            gateway.nextTrack(host)
            refreshState().getOrDefault(_state.value)
        }.onFailure { err ->
            recordError(err)
        }
    }

    suspend fun previousTrack(): Result<KefWidgetUiState> {
        initialize()
        val host = _state.value.config.host
        if (host.isBlank()) return Result.success(_state.value)

        return runCatching {
            gateway.previousTrack(host)
            refreshState().getOrDefault(_state.value)
        }.onFailure { err ->
            recordError(err)
        }
    }

    private suspend fun recordError(err: Throwable) {
        val raw = err.cause?.message?.takeIf { it.isNotBlank() }
            ?: err.message?.substringAfterLast(": ")?.takeIf { it.isNotBlank() }
            ?: err.javaClass.simpleName
        val offline = _state.value.copy(
            live = _state.value.live.copy(
                isOnline = false,
                errorMessage = raw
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
