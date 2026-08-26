package com.carsick.recorder.ui

import android.net.Uri
import androidx.lifecycle.ViewModel
import androidx.lifecycle.ViewModelProvider
import androidx.lifecycle.viewModelScope
import com.carsick.recorder.AppContainer
import com.carsick.recorder.data.Settings
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.launch

/** 设置界面 ViewModel。 */
class SettingsViewModel(private val container: AppContainer) : ViewModel() {

    val settings: StateFlow<Settings> = container.repository.settings
        .stateIn(viewModelScope, SharingStarted.WhileSubscribed(5000), Settings())

    fun update(transform: (Settings) -> Settings) {
        viewModelScope.launch { container.prefs.updateSettings(transform) }
    }

    /**
     * 保存用户在系统铃声选择器中选定的铃声：
     * 复制到应用私有目录（保证进程被杀/强停后仍可播放），并记录显示名。
     */
    fun setRingtone(uri: Uri, title: String) {
        viewModelScope.launch {
            val stored = container.repository.persistRingtone(uri)
            container.prefs.updateSettings {
                it.copy(ringtoneUri = stored, ringtoneTitle = title)
            }
        }
    }

    fun sendTestReminder() {
        viewModelScope.launch {
            // 走与正式到点完全一致的提醒路径（1 条通知 + 循环响铃指定时长）。
            container.repository.triggerTestReminder()
        }
    }
}

class SettingsViewModelFactory(private val container: AppContainer) : ViewModelProvider.Factory {
    @Suppress("UNCHECKED_CAST")
    override fun <T : ViewModel> create(modelClass: Class<T>): T = SettingsViewModel(container) as T
}
