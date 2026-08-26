package com.carsick.recorder.ui

import androidx.lifecycle.ViewModel
import androidx.lifecycle.ViewModelProvider
import androidx.lifecycle.viewModelScope
import com.carsick.recorder.AppContainer
import com.carsick.recorder.core.TimeCalculator
import com.carsick.recorder.data.RecordState
import com.carsick.recorder.data.Settings
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.flow
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.launch

/**
 * 主界面 UI 状态。所有时间展示均由 [now]（真实系统时间）+ [state] 实时推导，
 * 不使用累加计时器，保证从后台恢复后立即正确。
 */
data class MainUiState(
    val state: RecordState = RecordState(),
    val settings: Settings = Settings(),
    val now: Long = 0L
) {
    val isActive: Boolean get() = state.isActive

    val elapsedText: String
        get() = if (state.isActive) TimeCalculator.formatHms(
            TimeCalculator.elapsedMs(state.baseTime, now)
        ) else "00:00:00"

    val currentTimeText: String get() = TimeCalculator.formatHmsClock(now)

    val baseTimeText: String
        get() = if (state.isActive) TimeCalculator.formatHm(state.baseTime) else "--:--"

    val nextInquiryText: String
        get() = if (state.isActive)
            TimeCalculator.formatHm(
                TimeCalculator.nextTheoreticalTime(state.baseTime, state.intervalMs, now)
            ) else "--:--"

    val distanceToNextText: String
        get() = if (state.isActive)
            TimeCalculator.formatCountdown(
                TimeCalculator.distanceToNext(state.baseTime, state.intervalMs, now)
            ) else "--:--"
}

class MainViewModel(private val container: AppContainer) : ViewModel() {

    private val repo = container.repository

    /** 每秒刷新一次的系统时间流（UI 实时显示"已经过"用）。 */
    private val ticker: Flow<Long> = flow {
        while (true) {
            emit(System.currentTimeMillis())
            delay(1000)
        }
    }

    val uiState: StateFlow<MainUiState> = combine(
        repo.recordState, repo.settings, ticker
    ) { rs, settings, now ->
        MainUiState(rs, settings, now)
    }.stateIn(viewModelScope, SharingStarted.WhileSubscribed(5000), MainUiState())

    init {
        // 打开 App 时立即重算：恢复错过的提醒、刷新闹钟（满足"从后台恢复立即正确"）。
        // 若有到期节点，同样响铃指定时长。
        viewModelScope.launch {
            try {
                if (repo.recomputeAndSync(System.currentTimeMillis())) {
                    repo.ringForDuration()
                }
            } catch (_: Throwable) {
                // 兜底：重算失败时补排下一次闹钟，避免提醒链路中断。
                runCatching { repo.scheduleFallbackNextAlarm() }
            }
        }
    }

    /**
     * 开始记录。
     * @param useNow true=以当前时刻为基准时间；false=使用 [hour]:[minute] 作为今天的基准时间。
     * @param hour 基准小时（0-23），仅 useNow=false 时有效。
     * @param minute 基准分钟（0-59），仅 useNow=false 时有效。
     *
     * 允许设定的基准时间早于当前时刻（用于补录已过去的节点）：
     * 时间轴仍按 基准时间 + N×间隔 计算，到期的历史节点会被 [recomputeAndSync]
     * 补建为记录（最新到期节点自动确认，更早的标记为错过）。
     */
    fun startRecording(useNow: Boolean, hour: Int, minute: Int) {
        viewModelScope.launch {
            val settings = repo.settings.first()
            val now = System.currentTimeMillis()
            val baseTime = if (useNow) {
                now
            } else {
                TimeCalculator.baseTimeFromClock(hour, minute)
            }
            repo.startRecording(baseTime, settings.intervalMs)
        }
    }

    fun pause() = viewModelScope.launch { repo.pauseRecording() }

    fun resume(continueTimeline: Boolean) =
        viewModelScope.launch { repo.resumeRecording(continueTimeline) }

    fun end() = viewModelScope.launch { repo.endRecording() }

    fun resetToNotStarted() = viewModelScope.launch { repo.resetToNotStarted() }
}

class MainViewModelFactory(private val container: AppContainer) : ViewModelProvider.Factory {
    @Suppress("UNCHECKED_CAST")
    override fun <T : ViewModel> create(modelClass: Class<T>): T = MainViewModel(container) as T
}
