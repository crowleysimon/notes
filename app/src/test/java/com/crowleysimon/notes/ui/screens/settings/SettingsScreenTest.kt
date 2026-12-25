package com.crowleysimon.notes.ui.screens.settings

import android.app.Application
import android.content.Context
import android.provider.Settings
import androidx.compose.ui.input.key.Key
import androidx.datastore.preferences.core.PreferenceDataStoreFactory
import androidx.lifecycle.viewModelScope
import androidx.room.Room
import androidx.test.core.app.ApplicationProvider
import com.crowleysimon.notes.data.ExportSerializer
import com.crowleysimon.notes.data.NotesDatabase
import com.crowleysimon.notes.data.NotesRepository
import com.crowleysimon.notes.data.SafeDocumentWriter
import com.crowleysimon.notes.settings.SettingsStore
import com.crowleysimon.notes.testing.robots.ComposeRobotHost
import com.crowleysimon.notes.testing.robots.SettingsScreenRobot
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
    val host = ComposeRobotHost()
    private val robot = SettingsScreenRobot(host)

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
            SafeDocumentWriter(),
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
        robot.setContent {
            SettingsScreen(onOpenLicences = {}, viewModel = viewModel)
        }

        robot.onNodeWithText("Notifications: Off").assertIsDisplayed()
        robot.onNodeWithText("Exact alarms: Not allowed").assertIsDisplayed()

        robot.onNodeWithText("Notifications: Off").performClick()

        val started = shadowOf(ApplicationProvider.getApplicationContext<Application>())
            .nextStartedActivity
        assertEquals(Settings.ACTION_APP_NOTIFICATION_SETTINGS, started?.action)
    }

    @Test
    fun `left and right adjust theme and hint bar and adjust hint hides on action rows`() {
        robot.setContent {
            SettingsScreen(onOpenLicences = {}, viewModel = viewModel)
        }

        fun awaitText(text: String) {
            robot.waitUntil(timeoutMillis = 5_000) {
                robot.onAllNodesWithText(text).fetchSemanticsNodes().isNotEmpty()
            }
        }

        // Row 0: Theme (adjustable)
        robot.onNodeWithText("Theme: System").assertIsDisplayed()
        robot.onNodeWithTag("hint-bar").assertIsDisplayed()
        robot.onNodeWithText("◀▶").assertIsDisplayed()
        robot.onNodeWithText("Adjust").assertIsDisplayed()

        // Right advances System -> Light; Left steps back Light -> System -> Dark.
        robot.pressKey(Key.DirectionRight)
        awaitText("Theme: Light")
        robot.pressKey(Key.DirectionLeft)
        awaitText("Theme: System")
        robot.pressKey(Key.DirectionLeft)
        awaitText("Theme: Dark")

        // Row 1: Hint bar (adjustable)
        robot.pressKey(Key.DirectionDown)
        robot.onNodeWithText("Hint bar: Full").assertIsDisplayed()
        robot.onNodeWithText("Adjust").assertIsDisplayed()

        robot.pressKey(Key.DirectionRight)
        awaitText("Hint bar: Compact")
        robot.pressKey(Key.DirectionLeft)
        awaitText("Hint bar: Full")
        robot.pressKey(Key.DirectionLeft)
        awaitText("Hint bar: Off")

        // Tapping the Adjust hint advances the focused adjustable row.
        robot.onNodeWithText("Adjust").performClick()
        awaitText("Hint bar: Full")

        // Row 2: Notifications (action row) hides the Adjust hint and hint bar.
        robot.pressKey(Key.DirectionDown)
        robot.onNodeWithText("Adjust").assertDoesNotExist()
        robot.onNodeWithTag("hint-bar").assertDoesNotExist()
    }
}
