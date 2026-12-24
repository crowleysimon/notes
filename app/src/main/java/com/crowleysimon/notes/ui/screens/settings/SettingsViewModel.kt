package com.crowleysimon.notes.ui.screens.settings

import android.content.ContentResolver
import android.net.Uri
import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import com.crowleysimon.notes.data.ExportSerializer
import com.crowleysimon.notes.data.SafeDocumentWriter
import com.crowleysimon.notes.settings.HintBarStyle
import com.crowleysimon.notes.settings.SettingsStore
import com.crowleysimon.notes.settings.ThemeMode
import dagger.hilt.android.lifecycle.HiltViewModel
import java.time.Clock
import java.time.format.DateTimeFormatter
import javax.inject.Inject
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

@HiltViewModel
class SettingsViewModel @Inject constructor(
    private val exportSerializer: ExportSerializer,
    private val clock: Clock,
    private val settings: SettingsStore,
    private val safeDocumentWriter: SafeDocumentWriter,
) : ViewModel() {
    val themeMode: StateFlow<ThemeMode> = settings.themeMode
        .stateIn(viewModelScope, SharingStarted.Eagerly, ThemeMode.SYSTEM)

    val hintBarStyle: StateFlow<HintBarStyle> = settings.hintBarStyle
        .stateIn(viewModelScope, SharingStarted.Eagerly, HintBarStyle.DEFAULT)

    val canFollowFamily: StateFlow<Boolean> =
        combine(settings.isFamilyPreferencesAvailable, settings.hasAppearanceOverride) { available, hasOverride ->
            available && hasOverride
        }.stateIn(viewModelScope, SharingStarted.Eagerly, false)

    fun cycleTheme(direction: Int = 1) {
        viewModelScope.launch { settings.cycleThemeMode(direction) }
    }

    fun cycleHintBarStyle(direction: Int = 1) {
        viewModelScope.launch { settings.cycleHintBarStyle(direction) }
    }

    fun clearAppearanceOverrides() {
        viewModelScope.launch { settings.clearAppearanceOverrides() }
    }

    fun suggestedFileName(extension: String): String =
        "notes-backup-${clock.instant().atZone(clock.zone).toLocalDate().format(DateTimeFormatter.BASIC_ISO_DATE)}.$extension"

    fun exportJson(resolver: ContentResolver, directory: Uri, onResult: (Boolean) -> Unit) {
        export(resolver, directory, "application/json", suggestedFileName("json"), onResult) {
            exportSerializer.toJson()
        }
    }

    fun exportMarkdown(resolver: ContentResolver, directory: Uri, onResult: (Boolean) -> Unit) {
        export(resolver, directory, "text/markdown", suggestedFileName("md"), onResult) {
            exportSerializer.toMarkdown()
        }
    }

    private fun export(
        resolver: ContentResolver,
        directory: Uri,
        mimeType: String,
        displayName: String,
        onResult: (Boolean) -> Unit,
        content: suspend () -> String,
    ) {
        viewModelScope.launch {
            val success = withContext(Dispatchers.IO) {
                runCatching {
                    // Serialization must finish before the provider creates any output.
                    val serialized = content().toByteArray(Charsets.UTF_8)
                    safeDocumentWriter.createInDirectory(resolver, directory, mimeType, displayName, serialized)
                    true
                }.getOrDefault(false)
            }
            onResult(success)
        }
    }
}
