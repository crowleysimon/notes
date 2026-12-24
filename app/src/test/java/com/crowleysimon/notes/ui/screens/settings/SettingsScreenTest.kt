package com.crowleysimon.notes.ui.screens.settings

import android.app.Application
import android.content.Context
import android.provider.Settings
import androidx.compose.ui.input.key.Key
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.junit4.v2.createComposeRule
import androidx.compose.ui.test.onAllNodesWithText
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.onRoot
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performKeyInput
import androidx.compose.ui.test.pressKey
import androidx.datastore.preferences.core.PreferenceDataStoreFactory
import androidx.room.Room
import androidx.test.core.app.ApplicationProvider
import com.crowleysimon.notes.data.ExportSerializer
import com.crowleysimon.notes.data.NotesDatabase
import com.crowleysimon.notes.data.NotesRepository
import com.crowleysimon.notes.data.SafeDocumentWriter
import com.crowleysimon.notes.settings.SettingsStore
import java.io.File
import java.time.Clock
import java.time.Instant
import java.time.ZoneId
import java.util.UUID
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.runBlocking
import androidx.lifecycle.viewModelScope
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Before
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.Shadows.shadowOf

@RunWith(RobolectricTestRunner::class)
class SettingsScreenTest {
    @get:Rule
    val composeRule = createComposeRule()

    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
    private lateinit var database: NotesDatabase
    private lateinit var viewModel: SettingsViewModel
    private val viewModels = mutableListOf<SettingsViewModel>()

    private val clock = Clock.fixed(Instant.parse("2026-09-11T10:00:00Z"), ZoneId.of("UTC"))

    @Before
    fun setUp() {
        val context = ApplicationProvider.getApplicationContext<Context>()
        database = Room.inMemoryDatabaseBuilder(context, NotesDatabase::class.java)
            .allowMainThreadQueries()
            .setQueryExecutor { it.run() }
            .build()
        val settings = SettingsStore(
            PreferenceDataStoreFactory.create(scope = scope) {
                File(context.cacheDir, "settings-test-${UUID.randomUUID()}.preferences_pb")
            },
        )
        viewModel = SettingsViewModel(
            ExportSerializer(NotesRepository(database.notesDao(), clock), clock),
            clock,
            settings,
            SafeDocumentWriter(context),
        ).also { viewModels += it }
    }

    @After
    fun tearDown() {
        runBlocking {
            viewModels.forEach { vm ->
                vm.viewModelScope.cancel()
                vm.viewModelScope.coroutineContext[Job]?.join()
            }
        }
        scope.cancel()
        database.close()
    }

    @Test
    fun `permission rows show the denied state and open system settings`() {
        composeRule.setContent {
            SettingsScreen(onOpenLicences = {}, viewModel = viewModel)
        }

        composeRule.onNodeWithText("Notifications: Off").assertIsDisplayed()
        composeRule.onNodeWithText("Exact alarms: Not allowed").assertIsDisplayed()

        composeRule.onNodeWithText("Notifications: Off").performClick()

        val started = shadowOf(ApplicationProvider.getApplicationContext<Application>())
            .nextStartedActivity
        assertEquals(Settings.ACTION_APP_NOTIFICATION_SETTINGS, started?.action)
    }

    @Test
    fun `left and right adjust theme and hint bar and adjust hint hides on action rows`() {
        composeRule.setContent {
            SettingsScreen(onOpenLicences = {}, viewModel = viewModel)
        }

        fun awaitText(text: String) {
            composeRule.waitUntil(timeoutMillis = 5_000) {
                composeRule.onAllNodesWithText(text).fetchSemanticsNodes().isNotEmpty()
            }
        }

        // Row 0: Theme (adjustable)
        composeRule.onNodeWithText("Theme: System").assertIsDisplayed()
        composeRule.onNodeWithTag("hint-bar").assertIsDisplayed()
        composeRule.onNodeWithText("◀▶").assertIsDisplayed()
        composeRule.onNodeWithText("Adjust").assertIsDisplayed()

        // Right advances System -> Light; Left steps back Light -> System -> Dark.
        composeRule.onRoot().performKeyInput { pressKey(Key.DirectionRight) }
        awaitText("Theme: Light")
        composeRule.onRoot().performKeyInput { pressKey(Key.DirectionLeft) }
        awaitText("Theme: System")
        composeRule.onRoot().performKeyInput { pressKey(Key.DirectionLeft) }
        awaitText("Theme: Dark")

        // Row 1: Hint bar (adjustable)
        composeRule.onRoot().performKeyInput { pressKey(Key.DirectionDown) }
        composeRule.onNodeWithText("Hint bar: Full").assertIsDisplayed()
        composeRule.onNodeWithText("Adjust").assertIsDisplayed()

        composeRule.onRoot().performKeyInput { pressKey(Key.DirectionRight) }
        awaitText("Hint bar: Compact")
        composeRule.onRoot().performKeyInput { pressKey(Key.DirectionLeft) }
        awaitText("Hint bar: Full")
        composeRule.onRoot().performKeyInput { pressKey(Key.DirectionLeft) }
        awaitText("Hint bar: Off")

        // Tapping the Adjust hint advances the focused adjustable row.
        composeRule.onNodeWithText("Adjust").performClick()
        awaitText("Hint bar: Full")

        // Row 2: Notifications (action row) hides the Adjust hint and hint bar.
        composeRule.onRoot().performKeyInput { pressKey(Key.DirectionDown) }
        composeRule.onNodeWithText("Adjust").assertDoesNotExist()
        composeRule.onNodeWithTag("hint-bar").assertDoesNotExist()
    }
}
