package com.crowleysimon.notes.settings

import android.content.Context
import androidx.datastore.core.DataStore
import androidx.datastore.preferences.core.Preferences
import androidx.datastore.preferences.core.booleanPreferencesKey
import androidx.datastore.preferences.core.edit
import androidx.datastore.preferences.core.emptyPreferences
import androidx.datastore.preferences.core.stringPreferencesKey
import com.crowleysimon.family.ui.prefs.FamilyPreferences
import com.crowleysimon.family.ui.prefs.FamilyPreferencesClient
import dagger.hilt.android.qualifiers.ApplicationContext
import java.io.IOException
import javax.inject.Inject
import javax.inject.Singleton
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.catch
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.flowOf
import kotlinx.coroutines.flow.map

@Singleton
class SettingsStore(
    private val dataStore: DataStore<Preferences>,
    private val familyPreferences: Flow<FamilyPreferences?> = flowOf(null),
) {
    @Inject
    constructor(
        dataStore: DataStore<Preferences>,
        @ApplicationContext context: Context,
    ) : this(
        dataStore = dataStore,
        familyPreferences = FamilyPreferencesClient.observe(context),
    )

    val isFamilyPreferencesAvailable: Flow<Boolean> = familyPreferences
        .map { it != null }
        .distinctUntilChanged()

    val themeModeOverride: Flow<ThemeMode?> = dataStore.data
        .catch { throwable ->
            if (throwable is IOException) emit(emptyPreferences()) else throw throwable
        }
        .map { preferences ->
            preferences[KEY_THEME_MODE]
                ?.let { stored -> ThemeMode.entries.firstOrNull { it.name == stored } }
        }
        .distinctUntilChanged()

    val themeMode: Flow<ThemeMode> =
        combine(themeModeOverride, familyPreferences) { local, family ->
            local ?: family?.themeMode?.toLocal() ?: ThemeMode.SYSTEM
        }.distinctUntilChanged()

    suspend fun setThemeMode(mode: ThemeMode) {
        dataStore.edit { it[KEY_THEME_MODE] = mode.name }
    }

    suspend fun clearThemeModeOverride() {
        dataStore.edit { it.remove(KEY_THEME_MODE) }
    }

    suspend fun cycleThemeMode(direction: Int = 1) {
        val current = themeMode.first()
        val entries = ThemeMode.entries
        val next = entries[(current.ordinal + direction).mod(entries.size)]
        setThemeMode(next)
    }

    val exactAlarmHintShown: Flow<Boolean> = dataStore.data
        .catch { throwable ->
            if (throwable is IOException) emit(emptyPreferences()) else throw throwable
        }
        .map { preferences ->
            preferences[KEY_EXACT_ALARM_HINT] ?: false
        }

    suspend fun setExactAlarmHintShown(value: Boolean) {
        dataStore.edit { it[KEY_EXACT_ALARM_HINT] = value }
    }

    val hintBarStyleOverride: Flow<HintBarStyle?> = dataStore.data
        .catch { throwable ->
            if (throwable is IOException) emit(emptyPreferences()) else throw throwable
        }
        .map { preferences ->
            preferences[KEY_HINT_BAR_STYLE]
                ?.let { stored -> HintBarStyle.entries.firstOrNull { it.name == stored } }
        }
        .distinctUntilChanged()

    val hintBarStyle: Flow<HintBarStyle> =
        combine(hintBarStyleOverride, familyPreferences) { local, family ->
            local ?: family?.hintBarStyle?.toLocal() ?: HintBarStyle.DEFAULT
        }.distinctUntilChanged()

    suspend fun setHintBarStyle(style: HintBarStyle) {
        dataStore.edit { it[KEY_HINT_BAR_STYLE] = style.name }
    }

    suspend fun clearHintBarStyleOverride() {
        dataStore.edit { it.remove(KEY_HINT_BAR_STYLE) }
    }

    suspend fun cycleHintBarStyle(direction: Int = 1) {
        val current = hintBarStyle.first()
        val entries = HintBarStyle.entries
        val next = entries[(current.ordinal + direction).mod(entries.size)]
        setHintBarStyle(next)
    }

    val hasAppearanceOverride: Flow<Boolean> =
        combine(themeModeOverride, hintBarStyleOverride) { theme, hint ->
            theme != null || hint != null
        }.distinctUntilChanged()

    suspend fun clearAppearanceOverrides() {
        dataStore.edit { prefs ->
            prefs.remove(KEY_THEME_MODE)
            prefs.remove(KEY_HINT_BAR_STYLE)
        }
    }

    val notificationPermissionRequested: Flow<Boolean> = dataStore.data
        .catch { throwable ->
            if (throwable is IOException) emit(emptyPreferences()) else throw throwable
        }
        .map { preferences ->
            preferences[KEY_NOTIFICATION_PERMISSION_REQUESTED] ?: false
        }

    suspend fun setNotificationPermissionRequested(value: Boolean) {
        dataStore.edit { it[KEY_NOTIFICATION_PERMISSION_REQUESTED] = value }
    }

    private companion object {
        val KEY_THEME_MODE = stringPreferencesKey("themeMode")
        val KEY_EXACT_ALARM_HINT = booleanPreferencesKey("exactAlarmHintShown")
        val KEY_HINT_BAR_STYLE = stringPreferencesKey("hintBarStyle")
        val KEY_NOTIFICATION_PERMISSION_REQUESTED =
            booleanPreferencesKey("notificationPermissionRequested")
    }
}
