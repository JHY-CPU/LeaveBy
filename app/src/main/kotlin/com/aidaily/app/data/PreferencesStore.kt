package com.aidaily.app.data

import android.content.Context
import androidx.datastore.core.DataStore
import androidx.datastore.preferences.core.MutablePreferences
import androidx.datastore.preferences.core.Preferences
import androidx.datastore.preferences.core.booleanPreferencesKey
import androidx.datastore.preferences.core.edit
import androidx.datastore.preferences.core.intPreferencesKey
import androidx.datastore.preferences.core.longPreferencesKey
import androidx.datastore.preferences.core.stringPreferencesKey
import androidx.datastore.preferences.preferencesDataStore
import com.aidaily.app.BuildConfig
import com.aidaily.core.model.RhythmMode
import com.aidaily.core.model.RhythmPreferences
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.catch
import kotlinx.coroutines.flow.map
import java.io.IOException
import java.time.LocalDate
import java.time.LocalTime

private val Context.dailyDataStore: DataStore<Preferences> by preferencesDataStore(name = "aidaily_prefs")

/** 用户可调偏好。比赛版的计划正文存 Room，只有偏好与演示时钟放在 DataStore。 */
data class AppPreferences(
    val demoMode: Boolean = true,
    val demoMinute: Int = 8 * 60 + 10,
    val seededV1: Boolean = false,
    val aiEnabled: Boolean = true,
    val extractionBaseUrl: String = BuildConfig.EXTRACTION_BASE_URL,
    val defaultRhythmMode: RhythmMode = RhythmMode.NORMAL,
    val todayMode: RhythmMode? = null,
    val todayModeDate: String? = null,
    val normalOptionalCap: Int = 3,
    val easyOptionalCap: Int = 2,
    val focusOptionalCap: Int = 4,
    val normalBufferMinutes: Int = 0,
    val easyBufferMinutes: Int = 10,
    val focusBufferMinutes: Int = 0,
    val quietStartMinute: Int = 22 * 60 + 30,
    val quietEndMinute: Int = 8 * 60,
    val suggestionsEnabled: Boolean = true,
    val suggestionBudget: Int = 2,
) {
    fun toRhythmPreferences(date: LocalDate): RhythmPreferences {
        val activeToday = todayMode?.takeIf { todayModeDate == date.toString() }
        return RhythmPreferences(
            defaultMode = defaultRhythmMode,
            todayMode = activeToday,
            todayModeDate = if (activeToday != null) date else null,
            normalOptionalCap = normalOptionalCap,
            easyOptionalCap = easyOptionalCap,
            focusOptionalCap = focusOptionalCap,
            normalBufferMinutes = normalBufferMinutes,
            easyBufferMinutes = easyBufferMinutes,
            focusBufferMinutes = focusBufferMinutes,
            quietStart = LocalTime.of(quietStartMinute / 60, quietStartMinute % 60),
            quietEnd = LocalTime.of(quietEndMinute / 60, quietEndMinute % 60),
            suggestionsEnabled = suggestionsEnabled,
            suggestionBudget = suggestionBudget,
        )
    }

    companion object {
        val DEMO_CHECKPOINT_MINUTES = listOf(8 * 60 + 10, 12 * 60 + 15, 12 * 60 + 16, 15 * 60 + 40, 16 * 60 + 30, 16 * 60 + 45)
    }
}

class PreferencesStore(private val context: Context) {
    private object Keys {
        val demoMode = booleanPreferencesKey("demo_mode")
        val demoMinute = intPreferencesKey("demo_minute")
        val seededV1 = booleanPreferencesKey("seeded_v1")
        val aiEnabled = booleanPreferencesKey("ai_enabled")
        val extractionBaseUrl = stringPreferencesKey("extraction_base_url")
        val defaultRhythmMode = stringPreferencesKey("default_rhythm_mode")
        val todayMode = stringPreferencesKey("today_mode")
        val todayModeDate = stringPreferencesKey("today_mode_date")
        val normalOptionalCap = intPreferencesKey("normal_optional_cap")
        val easyOptionalCap = intPreferencesKey("easy_optional_cap")
        val focusOptionalCap = intPreferencesKey("focus_optional_cap")
        val normalBufferMinutes = intPreferencesKey("normal_buffer_minutes")
        val easyBufferMinutes = intPreferencesKey("easy_buffer_minutes")
        val focusBufferMinutes = intPreferencesKey("focus_buffer_minutes")
        val quietStartMinute = intPreferencesKey("quiet_start_minute")
        val quietEndMinute = intPreferencesKey("quiet_end_minute")
        val suggestionsEnabled = booleanPreferencesKey("suggestions_enabled")
        val suggestionBudget = intPreferencesKey("suggestion_budget")
        val lastOpenedAt = longPreferencesKey("last_opened_at")
    }

    val preferences: Flow<AppPreferences> = context.dailyDataStore.data
        .catch { error ->
            if (error is IOException) emit(androidx.datastore.preferences.core.emptyPreferences()) else throw error
        }
        .map { prefs -> prefs.toAppPreferences() }

    private fun Preferences.toAppPreferences(): AppPreferences {
        val defaults = AppPreferences()
        return AppPreferences(
            demoMode = this[Keys.demoMode] ?: defaults.demoMode,
            demoMinute = this[Keys.demoMinute] ?: defaults.demoMinute,
            seededV1 = this[Keys.seededV1] ?: defaults.seededV1,
            aiEnabled = this[Keys.aiEnabled] ?: defaults.aiEnabled,
            extractionBaseUrl = this[Keys.extractionBaseUrl] ?: defaults.extractionBaseUrl,
            defaultRhythmMode = this[Keys.defaultRhythmMode]?.let { runCatching { RhythmMode.valueOf(it) }.getOrNull() } ?: defaults.defaultRhythmMode,
            todayMode = this[Keys.todayMode]?.let { runCatching { RhythmMode.valueOf(it) }.getOrNull() },
            todayModeDate = this[Keys.todayModeDate],
            normalOptionalCap = (this[Keys.normalOptionalCap] ?: defaults.normalOptionalCap).coerceIn(0, 8),
            easyOptionalCap = (this[Keys.easyOptionalCap] ?: defaults.easyOptionalCap).coerceIn(0, 8),
            focusOptionalCap = (this[Keys.focusOptionalCap] ?: defaults.focusOptionalCap).coerceIn(0, 8),
            normalBufferMinutes = (this[Keys.normalBufferMinutes] ?: defaults.normalBufferMinutes).coerceIn(0, 60),
            easyBufferMinutes = (this[Keys.easyBufferMinutes] ?: defaults.easyBufferMinutes).coerceIn(0, 60),
            focusBufferMinutes = (this[Keys.focusBufferMinutes] ?: defaults.focusBufferMinutes).coerceIn(0, 60),
            quietStartMinute = this[Keys.quietStartMinute] ?: defaults.quietStartMinute,
            quietEndMinute = this[Keys.quietEndMinute] ?: defaults.quietEndMinute,
            suggestionsEnabled = this[Keys.suggestionsEnabled] ?: defaults.suggestionsEnabled,
            suggestionBudget = (this[Keys.suggestionBudget] ?: defaults.suggestionBudget).coerceIn(0, 2),
        )
    }

    private fun MutablePreferences.write(value: AppPreferences) {
        this[Keys.demoMode] = value.demoMode
        this[Keys.demoMinute] = value.demoMinute.coerceIn(0, 1439)
        this[Keys.seededV1] = value.seededV1
        this[Keys.aiEnabled] = value.aiEnabled
        this[Keys.extractionBaseUrl] = value.extractionBaseUrl.trim()
        this[Keys.defaultRhythmMode] = value.defaultRhythmMode.name
        if (value.todayMode != null && value.todayModeDate != null) {
            this[Keys.todayMode] = value.todayMode.name
            this[Keys.todayModeDate] = value.todayModeDate
        } else {
            remove(Keys.todayMode)
            remove(Keys.todayModeDate)
        }
        this[Keys.normalOptionalCap] = value.normalOptionalCap.coerceIn(0, 8)
        this[Keys.easyOptionalCap] = value.easyOptionalCap.coerceIn(0, 8)
        this[Keys.focusOptionalCap] = value.focusOptionalCap.coerceIn(0, 8)
        this[Keys.normalBufferMinutes] = value.normalBufferMinutes.coerceIn(0, 60)
        this[Keys.easyBufferMinutes] = value.easyBufferMinutes.coerceIn(0, 60)
        this[Keys.focusBufferMinutes] = value.focusBufferMinutes.coerceIn(0, 60)
        this[Keys.quietStartMinute] = value.quietStartMinute.coerceIn(0, 1439)
        this[Keys.quietEndMinute] = value.quietEndMinute.coerceIn(0, 1439)
        this[Keys.suggestionsEnabled] = value.suggestionsEnabled
        this[Keys.suggestionBudget] = value.suggestionBudget.coerceIn(0, 2)
    }

    suspend fun update(transform: (AppPreferences) -> AppPreferences) {
        context.dailyDataStore.edit { prefs ->
            prefs.write(transform(prefs.toAppPreferences()))
        }
    }

    suspend fun setDemoTime(minutes: Int) = update { it.copy(demoMode = true, demoMinute = minutes.coerceIn(0, 1439)) }

    suspend fun resetDemoTime() = update { it.copy(demoMode = true, demoMinute = AppPreferences.DEMO_CHECKPOINT_MINUTES.first()) }

    suspend fun markSeeded() = update { it.copy(seededV1 = true) }

    suspend fun clearTodayRhythm() = update { it.copy(todayMode = null, todayModeDate = null) }
}
