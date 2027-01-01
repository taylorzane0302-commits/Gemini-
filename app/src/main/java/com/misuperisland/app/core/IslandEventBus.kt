package com.misuperisland.app.core

import com.misuperisland.app.model.IslandConfig
import com.misuperisland.app.model.IslandState
import com.misuperisland.app.model.IslandType
import kotlinx.coroutines.flow.MutableSharedFlow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.asSharedFlow
import kotlinx.coroutines.flow.asStateFlow

/**
 * 统一单岛内切分多任务总线（v5）：
 * - 不再使用独立悬浮副窗，彻底杜绝遮挡状态栏信号/Wi-Fi/电量；
 * - 主岛过期/消失时自动调用 removeSlot，无缝晋升次级任务为主岛，绝不残留孤儿副岛。
 */
object IslandEventBus {
    private val activeMap = LinkedHashMap<String, IslandState>()
    private var pinnedSlotKey: String? = null

    private val _state = MutableStateFlow(IslandState())
    val state = _state.asStateFlow()

    private val _secondaryState = MutableStateFlow<IslandState?>(null)
    val secondaryState = _secondaryState.asStateFlow()

    private val _configChanged = MutableSharedFlow<IslandConfig>(extraBufferCapacity = 4)
    val configChanged = _configChanged.asSharedFlow()

    private val _mediaCommand = MutableSharedFlow<MediaCommand>(extraBufferCapacity = 8)
    val mediaCommand = _mediaCommand.asSharedFlow()

    private val _seekCommand = MutableSharedFlow<Long>(extraBufferCapacity = 4)
    val seekCommand = _seekCommand.asSharedFlow()

    private val _previewTrigger = MutableSharedFlow<IslandState>(extraBufferCapacity = 4)
    val previewTrigger = _previewTrigger.asSharedFlow()

    private val _syncedLyrics = MutableStateFlow<Pair<String, List<LrcFetcher.LyricCue>>>("" to emptyList())
    val syncedLyrics = _syncedLyrics.asStateFlow()

    fun updateSyncedLyrics(key: String, cues: List<LrcFetcher.LyricCue>) {
        _syncedLyrics.value = key to cues
    }

    private fun slotFor(s: IslandState): String {
        if (s.slotKey != "default") return s.slotKey
        return when (s.type) {
            IslandType.MUSIC -> "music"
            IslandType.TIMER -> "timer"
            IslandType.RECORDER -> "recorder"
            IslandType.CHARGING -> "charging"
            IslandType.CALL_OR_SYSTEM -> "call"
            IslandType.NOTIFICATION -> "notif"
            IslandType.IDLE -> "idle"
        }
    }

    private fun priority(t: IslandType): Int = when (t) {
        IslandType.CALL_OR_SYSTEM -> 100
        IslandType.CHARGING -> 80
        IslandType.NOTIFICATION -> 70
        IslandType.TIMER -> 60
        IslandType.RECORDER -> 55
        IslandType.MUSIC -> 40
        IslandType.IDLE -> 0
    }

    @Synchronized
    fun updateState(newState: IslandState) {
        val key = slotFor(newState)
        if (newState.type == IslandType.IDLE) {
            activeMap.remove(key)
            if (pinnedSlotKey == key) pinnedSlotKey = null
            if (key == "idle") {
                activeMap.clear()
                pinnedSlotKey = null
            }
        } else {
            activeMap[key] = newState.copy(slotKey = key)
        }
        emitSorted()
    }

    @Synchronized
    fun removeSlot(slotKey: String) {
        activeMap.remove(slotKey)
        if (pinnedSlotKey == slotKey) pinnedSlotKey = null
        emitSorted()
    }

    @Synchronized
    fun swapPrimaryAndSecondary() {
        val sec = _secondaryState.value ?: return
        pinnedSlotKey = sec.slotKey
        emitSorted()
    }

    private fun emitSorted() {
        val sorted = activeMap.values.sortedWith(
            compareByDescending<IslandState> { if (it.slotKey == pinnedSlotKey) 999 else priority(it.type) }
                .thenByDescending { it.timestamp }
        )
        _state.value = sorted.firstOrNull() ?: IslandState(type = IslandType.IDLE)
        _secondaryState.value = sorted.getOrNull(1)
    }

    fun notifyConfigChanged(cfg: IslandConfig) {
        _configChanged.tryEmit(cfg)
    }

    fun sendMediaCommand(cmd: MediaCommand) {
        _mediaCommand.tryEmit(cmd)
    }

    fun sendSeekTo(positionMs: Long) {
        _seekCommand.tryEmit(positionMs)
    }

    fun triggerPreview(state: IslandState) {
        val key = slotFor(state)
        pinnedSlotKey = key
        updateState(state.copy(slotKey = key))
        _previewTrigger.tryEmit(state.copy(slotKey = key))
    }
}

enum class MediaCommand {
    PLAY_PAUSE,
    NEXT,
    PREVIOUS,
    OPEN_APP,
    OPEN_OUTPUT_SWITCHER,
    LIKE
}
