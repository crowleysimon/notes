package com.crowleysimon.notes.ui.screens.settings

import android.content.Context
import android.net.Uri
import androidx.datastore.core.DataStore
import androidx.datastore.preferences.core.Preferences
import androidx.datastore.preferences.core.emptyPreferences
import androidx.room.Room
import androidx.test.core.app.ApplicationProvider
import com.crowleysimon.notes.data.ExportSerializer
import com.crowleysimon.notes.data.InMemoryDocumentsProvider
import com.crowleysimon.notes.data.NotesDatabase
import com.crowleysimon.notes.data.NotesRepository
import com.crowleysimon.notes.data.SafeDocumentWriter
import com.crowleysimon.notes.settings.HintBarStyle
import com.crowleysimon.notes.settings.SettingsStore
import com.crowleysimon.notes.settings.ThemeMode
import com.crowleysimon.notes.testing.MainDispatcherRule
import java.time.Clock
import java.time.Instant
import java.time.ZoneId
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.test.runTest
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner

@RunWith(RobolectricTestRunner::class)
class SettingsViewModelTest {
    @get:Rule
    val mainDispatcherRule = MainDispatcherRule()

    private lateinit var database: NotesDatabase
    private lateinit var settings: SettingsStore

    private val clock = Clock.fixed(Instant.parse("2026-09-11T10:00:00Z"), ZoneId.of("UTC"))

    @Before
    fun setUp() {
        val context = ApplicationProvider.getApplicationContext<Context>()
        database = Room.inMemoryDatabaseBuilder(context, NotesDatabase::class.java)
            .allowMainThreadQueries()
            .setQueryExecutor { it.run() }
            .build()
        // The ViewModel only needs a store it can update synchronously.
        // SettingsStoreTest owns the real-file DataStore coverage; using one
        // here made these tests wait on real IO from runBlocking and
        // intermittently never resume, hanging the full suite.
        settings = SettingsStore(InMemoryPreferencesDataStore())
    }

    @After
    fun tearDown() {
        database.close()
    }

    private fun viewModel(): SettingsViewModel = SettingsViewModel(
        ExportSerializer(NotesRepository(database.notesDao(), clock), clock),
        clock,
        settings,
        SafeDocumentWriter(),
    )

    @Test
    fun `cycling the theme updates the store`() = runTest {
        val viewModel = viewModel()

        assertEquals(ThemeMode.SYSTEM, viewModel.themeMode.value)

        viewModel.cycleTheme()

        assertEquals(ThemeMode.LIGHT, settings.themeMode.first())
    }

    @Test
    fun `cycling the hint bar style wraps through the options`() = runTest {
        val viewModel = viewModel()

        viewModel.cycleHintBarStyle()
        assertEquals(HintBarStyle.COMPACT, settings.hintBarStyle.first())
        viewModel.cycleHintBarStyle()
        assertEquals(HintBarStyle.OFF, settings.hintBarStyle.first())
        viewModel.cycleHintBarStyle()
        assertEquals(HintBarStyle.DEFAULT, settings.hintBarStyle.first())
    }

    @Test
    fun `cycling theme and hint bar style backward wraps cleanly`() = runTest {
        val viewModel = viewModel()

        viewModel.cycleTheme(-1)
        assertEquals(ThemeMode.DARK, settings.themeMode.first())
        viewModel.cycleTheme(-1)
        assertEquals(ThemeMode.LIGHT, settings.themeMode.first())
        viewModel.cycleTheme(-1)
        assertEquals(ThemeMode.SYSTEM, settings.themeMode.first())

        viewModel.cycleHintBarStyle(-1)
        assertEquals(HintBarStyle.OFF, settings.hintBarStyle.first())
        viewModel.cycleHintBarStyle(-1)
        assertEquals(HintBarStyle.COMPACT, settings.hintBarStyle.first())
        viewModel.cycleHintBarStyle(-1)
        assertEquals(HintBarStyle.DEFAULT, settings.hintBarStyle.first())
    }

    @Test
    fun `provider creation failure preserves the previous export and reports failure`() = runTest {
        val context = ApplicationProvider.getApplicationContext<Context>()
        val resolver = context.contentResolver
        val directory = Uri.parse("content://${InMemoryDocumentsProvider.EXPORT_AUTHORITY}/tree/folder")
        val previous = Uri.parse("content://${InMemoryDocumentsProvider.EXPORT_AUTHORITY}/document/last-good")
        val provider = InMemoryDocumentsProvider.register(resolver)
        provider.documents[previous] = "last good".toByteArray()
        provider.creationFailure = SecurityException("No persisted directory grant")
        val result = CompletableDeferred<Boolean>()

        viewModel().exportJson(resolver, directory) { result.complete(it) }

        assertFalse(result.await())
        assertEquals("last good", provider.documents[previous]!!.decodeToString())
        assertTrue(provider.created.isEmpty())
        assertTrue(provider.opens.isEmpty())
        assertTrue(provider.deletions.isEmpty())
    }

    /**
     * A synchronous, in-memory stand-in for the preferences file. Updates land
     * before [DataStore.updateData] returns, so the ViewModel's fire-and-forget
     * write is observable immediately and cannot be lost to IO scheduling.
     */
    private class InMemoryPreferencesDataStore : DataStore<Preferences> {
        private val state = MutableStateFlow(emptyPreferences())

        override val data: Flow<Preferences> = state

        override suspend fun updateData(
            transform: suspend (t: Preferences) -> Preferences,
        ): Preferences {
            val updated = transform(state.value)
            state.value = updated
            return updated
        }
    }
}
