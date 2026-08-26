package com.carsick.recorder.data

import android.content.Context
import androidx.datastore.core.DataStore
import androidx.datastore.preferences.core.Preferences
import androidx.datastore.preferences.core.booleanPreferencesKey
import androidx.datastore.preferences.core.edit
import androidx.datastore.preferences.core.floatPreferencesKey
import androidx.datastore.preferences.core.intPreferencesKey
import androidx.datastore.preferences.core.longPreferencesKey
import androidx.datastore.preferences.core.stringPreferencesKey
import androidx.datastore.preferences.preferencesDataStore
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.map

/** DataStore 单例扩展。 */
private val Context.appDataStore: DataStore<Preferences> by preferencesDataStore("carsick_prefs")

/**
 * 偏好存储：同时管理 [Settings] 与 [RecordState]。
 *
 * 集中在一个 DataStore 文件中，保证一次读/写即可恢复完整运行状态（满足"App 重启后恢复"）。
 */
class AppPrefs(private val context: Context) {

    private object Keys {
        // Settings
        val baseHour = intPreferencesKey("base_hour")
        val baseMinute = intPreferencesKey("base_minute")
        val intervalMinutes = intPreferencesKey("interval_minutes")
        val sound = booleanPreferencesKey("sound")
        val lockScreen = booleanPreferencesKey("lock_screen")
        val overlayAlpha = floatPreferencesKey("overlay_alpha")
        val ringtoneUri = stringPreferencesKey("ringtone_uri")
        val ringtoneTitle = stringPreferencesKey("ringtone_title")
        val ringDurationSeconds = intPreferencesKey("ring_duration_seconds")

        // RecordState
        val status = intPreferencesKey("record_status")
        val baseTime = longPreferencesKey("base_time")
        val intervalMs = longPreferencesKey("interval_ms")
        val sessionStart = longPreferencesKey("session_start")
    }

    val settings: Flow<Settings> = context.appDataStore.data.map { p ->
        Settings(
            baseHour = p[Keys.baseHour] ?: 0,
            baseMinute = p[Keys.baseMinute] ?: 0,
            intervalMinutes = p[Keys.intervalMinutes] ?: 5,
            sound = p[Keys.sound] ?: true,
            lockScreen = p[Keys.lockScreen] ?: true,
            overlayAlpha = p[Keys.overlayAlpha] ?: 0.8f,
            ringtoneUri = p[Keys.ringtoneUri] ?: "",
            ringtoneTitle = p[Keys.ringtoneTitle] ?: "",
            ringDurationSeconds = p[Keys.ringDurationSeconds]?.coerceIn(1, Settings.RING_DURATION_MAX) ?: 6
        )
    }

    val recordState: Flow<RecordState> = context.appDataStore.data.map { p ->
        RecordState(
            status = RecordStatus.entries.getOrElse(p[Keys.status] ?: 0) { RecordStatus.NOT_STARTED },
            baseTime = p[Keys.baseTime] ?: 0L,
            intervalMs = p[Keys.intervalMs] ?: (5L * 60_000L),
            sessionStart = p[Keys.sessionStart] ?: 0L
        )
    }

    suspend fun updateSettings(transform: (Settings) -> Settings) {
        context.appDataStore.edit { prefs ->
            val current = Settings(
                baseHour = prefs[Keys.baseHour] ?: 0,
                baseMinute = prefs[Keys.baseMinute] ?: 0,
                intervalMinutes = prefs[Keys.intervalMinutes] ?: 5,
                sound = prefs[Keys.sound] ?: true,
                lockScreen = prefs[Keys.lockScreen] ?: true,
                overlayAlpha = prefs[Keys.overlayAlpha] ?: 0.8f,
                ringtoneUri = prefs[Keys.ringtoneUri] ?: "",
                ringtoneTitle = prefs[Keys.ringtoneTitle] ?: "",
                ringDurationSeconds = prefs[Keys.ringDurationSeconds]?.coerceIn(1, Settings.RING_DURATION_MAX) ?: 6
            )
            val next = transform(current)
            prefs[Keys.baseHour] = next.baseHour
            prefs[Keys.baseMinute] = next.baseMinute
            prefs[Keys.intervalMinutes] = next.intervalMinutes
            prefs[Keys.sound] = next.sound
            prefs[Keys.lockScreen] = next.lockScreen
            prefs[Keys.overlayAlpha] = next.overlayAlpha
            prefs[Keys.ringtoneUri] = next.ringtoneUri
            prefs[Keys.ringtoneTitle] = next.ringtoneTitle
            prefs[Keys.ringDurationSeconds] = next.ringDurationSeconds.coerceIn(1, Settings.RING_DURATION_MAX)
        }
    }

    suspend fun updateState(transform: (RecordState) -> RecordState) {
        context.appDataStore.edit { prefs ->
            val current = RecordState(
                status = RecordStatus.entries.getOrElse(prefs[Keys.status] ?: 0) { RecordStatus.NOT_STARTED },
                baseTime = prefs[Keys.baseTime] ?: 0L,
                intervalMs = prefs[Keys.intervalMs] ?: (5L * 60_000L),
                sessionStart = prefs[Keys.sessionStart] ?: 0L
            )
            val next = transform(current)
            prefs[Keys.status] = next.status.ordinal
            prefs[Keys.baseTime] = next.baseTime
            prefs[Keys.intervalMs] = next.intervalMs
            prefs[Keys.sessionStart] = next.sessionStart
        }
    }
}
