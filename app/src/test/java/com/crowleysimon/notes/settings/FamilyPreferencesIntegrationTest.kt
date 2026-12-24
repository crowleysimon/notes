package com.crowleysimon.notes.settings

import android.content.ContentProvider
import android.content.ContentValues
import android.content.Context
import android.database.Cursor
import android.database.MatrixCursor
import android.net.Uri
import android.os.Looper
import androidx.datastore.preferences.core.PreferenceDataStoreFactory
import androidx.lifecycle.viewModelScope
import androidx.room.Room
import androidx.test.core.app.ApplicationProvider
import com.crowleysimon.family.ui.prefs.FamilyPreferencesClient
import com.crowleysimon.family.ui.prefs.FamilyPreferencesContract
import com.crowleysimon.notes.data.ExportSerializer
import com.crowleysimon.notes.data.NotesDatabase
import com.crowleysimon.notes.data.NotesRepository
import com.crowleysimon.notes.data.SafeDocumentWriter
import com.crowleysimon.notes.testing.MainDispatcherRule
import com.crowleysimon.notes.ui.screens.settings.SettingsViewModel
import java.io.File
import java.time.Clock
import java.time.Instant
import java.time.ZoneId
import java.util.UUID
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withTimeout
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.Robolectric
import org.robolectric.RobolectricTestRunner
import org.robolectric.Shadows.shadowOf

@RunWith(RobolectricTestRunner::class)
class FamilyPreferencesIntegrationTest {
    @get:Rule
    val mainDispatcherRule = MainDispatcherRule()

    private fun newStore(context: Context, scope: CoroutineScope): SettingsStore =
        SettingsStore(
            dataStore = PreferenceDataStoreFactory.create(scope = scope) {
                File(context.cacheDir, "family-prefs-${UUID.randomUUID()}.preferences_pb")
            },
            familyPreferences = FamilyPreferencesClient.observe(context),
        )

    @Test
    fun `falls back to system theme and default hint bar when Settings provider is absent`() = runBlocking {
        val context = ApplicationProvider.getApplicationContext<Context>()
        val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
        try {
            val store = newStore(context, scope)
            assertEquals(ThemeMode.SYSTEM, store.themeMode.first())
            assertEquals(HintBarStyle.DEFAULT, store.hintBarStyle.first())
            assertNull(store.themeModeOverride.first())
            assertNull(store.hintBarStyleOverride.first())
            assertFalse(store.isFamilyPreferencesAvailable.first())
            assertFalse(store.hasAppearanceOverride.first())

            // Cycling behaves identically to the pre-existing behavior when provider is absent.
            store.cycleThemeMode(1)
            assertEquals(ThemeMode.LIGHT, store.themeMode.first())
            store.cycleHintBarStyle(1)
            assertEquals(HintBarStyle.COMPACT, store.hintBarStyle.first())
        } finally {
            scope.cancel()
        }
    }

    @Test
    fun `reflects family provider defaults and gives local overrides precedence until cleared`() = runBlocking {
        val context = ApplicationProvider.getApplicationContext<Context>()
        Robolectric.buildContentProvider(FakeFamilyPrefsProvider::class.java)
            .create(FamilyPreferencesContract.AUTHORITY)
        FakeFamilyPrefsProvider.theme = "DARK"
        FakeFamilyPrefsProvider.hint = "COMPACT"

        val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
        val database = Room.inMemoryDatabaseBuilder(context, NotesDatabase::class.java)
            .allowMainThreadQueries()
            .setQueryExecutor { it.run() }
            .build()
        val clock = Clock.fixed(Instant.parse("2026-09-15T10:00:00Z"), ZoneId.of("UTC"))
        val store = newStore(context, scope)
        val viewModel = SettingsViewModel(
            exportSerializer = ExportSerializer(NotesRepository(database.notesDao(), clock), clock),
            clock = clock,
            settings = store,
            safeDocumentWriter = SafeDocumentWriter(context),
        )
        try {
            // Follows family provider when no local override is saved.
            assertTrue(store.isFamilyPreferencesAvailable.first())
            assertEquals(ThemeMode.DARK, store.themeMode.first())
            assertEquals(HintBarStyle.COMPACT, store.hintBarStyle.first())
            assertFalse(store.hasAppearanceOverride.first())
            assertFalse(viewModel.canFollowFamily.value)

            // Local overrides take precedence over family values.
            store.setThemeMode(ThemeMode.LIGHT)
            store.setHintBarStyle(HintBarStyle.OFF)
            assertEquals(ThemeMode.LIGHT, store.themeMode.first())
            assertEquals(HintBarStyle.OFF, store.hintBarStyle.first())
            assertEquals(ThemeMode.LIGHT, store.themeModeOverride.first())
            assertEquals(HintBarStyle.OFF, store.hintBarStyleOverride.first())
            assertTrue(store.hasAppearanceOverride.first())
            withTimeout(5_000) {
                assertTrue(viewModel.canFollowFamily.first { it })
            }

            // Clearing overrides ("Follow family") returns to family provider values.
            store.clearAppearanceOverrides()
            shadowOf(Looper.getMainLooper()).idle()
            withTimeout(5_000) {
                assertEquals(ThemeMode.DARK, store.themeMode.first { it == ThemeMode.DARK })
                assertEquals(HintBarStyle.COMPACT, store.hintBarStyle.first { it == HintBarStyle.COMPACT })
                assertFalse(viewModel.canFollowFamily.first { !it })
            }
            assertNull(store.themeModeOverride.first())
            assertNull(store.hintBarStyleOverride.first())
        } finally {
            viewModel.viewModelScope.cancel()
            database.close()
            scope.cancel()
        }
    }

    class FakeFamilyPrefsProvider : ContentProvider() {
        companion object {
            var theme: String = "SYSTEM"
            var hint: String = "DEFAULT"
        }

        override fun onCreate(): Boolean = true

        override fun query(
            uri: Uri,
            projection: Array<out String>?,
            selection: String?,
            selectionArgs: Array<out String>?,
            sortOrder: String?,
        ): Cursor = MatrixCursor(FamilyPreferencesContract.PROJECTION).apply {
            addRow(arrayOf(theme, hint))
        }

        override fun getType(uri: Uri): String? = null
        override fun insert(uri: Uri, values: ContentValues?): Uri? = null
        override fun delete(uri: Uri, selection: String?, selectionArgs: Array<out String>?): Int = 0
        override fun update(uri: Uri, values: ContentValues?, selection: String?, selectionArgs: Array<out String>?): Int = 0
    }
}
