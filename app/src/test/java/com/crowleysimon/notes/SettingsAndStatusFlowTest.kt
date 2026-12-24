package com.crowleysimon.notes

import android.Manifest
import android.app.Application
import android.view.KeyEvent
import androidx.compose.ui.input.InputMode
import androidx.compose.ui.test.ComposeUiTestConfig
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.junit4.v2.createAndroidComposeRule
import androidx.compose.ui.test.onAllNodesWithText
import androidx.compose.ui.test.onNodeWithText
import androidx.test.core.app.ApplicationProvider
import com.crowleysimon.family.ui.status.FamilyStatusContract
import com.crowleysimon.notes.data.NotesDatabase
import com.crowleysimon.notes.data.NotesRepository
import com.crowleysimon.notes.di.TestAppModule
import com.crowleysimon.notes.settings.HintBarStyle
import com.crowleysimon.notes.settings.SettingsStore
import com.crowleysimon.notes.settings.ThemeMode
import com.crowleysimon.notes.status.NotesStatusProvider
import com.crowleysimon.notes.status.NotesStatusStore
import com.crowleysimon.notes.status.notesStatusPermissionCheck
import com.crowleysimon.notes.testing.GrantPostNotificationsRule
import com.crowleysimon.notes.testing.dispatchKey
import com.crowleysimon.notes.testing.nextStartedIntent
import dagger.hilt.android.testing.HiltAndroidRule
import dagger.hilt.android.testing.HiltAndroidTest
import dagger.hilt.android.testing.HiltTestApplication
import java.time.Duration as JavaDuration
import java.time.Instant
import java.time.ZoneOffset
import javax.inject.Inject
import kotlin.time.Duration
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.runBlocking
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.Robolectric
import org.robolectric.RobolectricTestRunner
import org.robolectric.Shadows.shadowOf
import org.robolectric.annotation.Config
import org.robolectric.shadows.ShadowAlarmManager

/**
 * End-to-end Settings, deep-stack recreation, and Launcher status-provider flows:
 * - Horizontal D-pad Left/Right adjusts Theme and Hint bar, persists across
 *   Activity recreation, and `Hint bar: Off` suppresses ListScreen hints.
 * - Horizontal D-pad keys on non-adjustable Settings rows are no-ops.
 * - Activity recreation on a deep stack (`List -> Settings -> Licences -> LicenceText`)
 *   restores the leaf screen and Back unwinds all three levels cleanly.
 * - Setting and clearing a reminder through RemindScreen updates
 *   [NotesStatusStore] and [NotesStatusProvider].
 */
@HiltAndroidTest
@RunWith(RobolectricTestRunner::class)
@Config(application = HiltTestApplication::class, sdk = [34], qualifiers = "w360dp-h800dp")
class SettingsAndStatusFlowTest {
    private lateinit var previousPermissionCheck: (android.content.Context) -> Int
    @get:Rule(order = -1)
    val notificationsRule = GrantPostNotificationsRule()

    @get:Rule(order = 0)
    val hiltRule = HiltAndroidRule(this)

    @get:Rule(order = 1)
    val composeRule = createAndroidComposeRule<MainActivity>(
        ComposeUiTestConfig(inputMode = InputMode.Keyboard, testTimeout = Duration.INFINITE),
    )

    @Inject
    lateinit var repository: NotesRepository

    @Inject
    lateinit var database: NotesDatabase

    @Inject
    lateinit var settings: SettingsStore

    @Before
    fun setUp() {
        previousPermissionCheck = notesStatusPermissionCheck
        notesStatusPermissionCheck = { android.content.pm.PackageManager.PERMISSION_GRANTED }
        hiltRule.inject()
        val app = ApplicationProvider.getApplicationContext<Application>()
        shadowOf(app).grantPermissions(
            Manifest.permission.RECORD_AUDIO,
            Manifest.permission.POST_NOTIFICATIONS,
        )
        ShadowAlarmManager.setCanScheduleExactAlarms(true)
        TestAppModule.clock.pin(BASE_TIME, ZoneOffset.UTC)
        runBlocking {
            database.clearAllTables()
            repository.refreshStatusSnapshot()
        }
    }

    @After
    fun tearDown() {
        notesStatusPermissionCheck = previousPermissionCheck
        TestAppModule.clock.reset()
        ShadowAlarmManager.setCanScheduleExactAlarms(true)
    }

    private fun press(keyCode: Int) {
        composeRule.runOnUiThread { composeRule.activity.dispatchKey(keyCode) }
        composeRule.waitForIdle()
    }

    private fun pressBack() {
        composeRule.activityRule.scenario.onActivity {
            it.onBackPressedDispatcher.onBackPressed()
        }
        composeRule.waitForIdle()
    }

    private fun onScreen(text: String): Boolean =
        composeRule.onAllNodesWithText(text, substring = true).fetchSemanticsNodes().isNotEmpty()

    private fun awaitText(text: String) {
        composeRule.waitUntil(timeoutMillis = 5_000) { onScreen(text) }
    }

    private fun openSettings() {
        awaitText("Notes")
        press(KeyEvent.KEYCODE_STAR)
        awaitText("New text note")
        press(KeyEvent.KEYCODE_3)
        awaitText("Theme: ")
    }

    @Test
    fun `Left and Right adjust Theme and Hint bar and persist across activity recreation`() {
        openSettings()
        awaitText("Theme: System")
        awaitText("Hint bar: Full")

        // Right cycles forward (System -> Light), Left cycles backward (Light -> System -> Dark).
        press(KeyEvent.KEYCODE_DPAD_RIGHT)
        awaitText("Theme: Light")
        press(KeyEvent.KEYCODE_DPAD_LEFT)
        awaitText("Theme: System")
        press(KeyEvent.KEYCODE_DPAD_LEFT)
        awaitText("Theme: Dark")

        // Move down to Hint bar and adjust with Right: Full -> Compact -> Off.
        press(KeyEvent.KEYCODE_DPAD_DOWN)
        press(KeyEvent.KEYCODE_DPAD_RIGHT)
        awaitText("Hint bar: Compact")
        press(KeyEvent.KEYCODE_DPAD_RIGHT)
        awaitText("Hint bar: Off")

        // Recreate the activity and verify both settings survive on screen and in DataStore.
        composeRule.activityRule.scenario.recreate()
        composeRule.waitForIdle()

        awaitText("Theme: Dark")
        awaitText("Hint bar: Off")
        assertEquals(ThemeMode.DARK, runBlocking { settings.themeMode.first() })
        assertEquals(HintBarStyle.OFF, runBlocking { settings.hintBarStyle.first() })

        // Returning to ListScreen with Hint bar: Off must hide the bottom hint bar labels.
        pressBack()
        awaitText("No notes yet")
        composeRule.onNodeWithText("New").assertDoesNotExist()
        composeRule.onNodeWithText("Find").assertDoesNotExist()
        composeRule.onNodeWithText("More").assertDoesNotExist()
    }

    @Test
    fun `Left and Right on non-adjustable Settings rows are no-ops`() {
        openSettings()
        awaitText("Theme: System")

        // Row 2 is Notifications (Theme, Hint bar, Notifications).
        press(KeyEvent.KEYCODE_DPAD_DOWN)
        press(KeyEvent.KEYCODE_DPAD_DOWN)
        press(KeyEvent.KEYCODE_DPAD_RIGHT)
        press(KeyEvent.KEYCODE_DPAD_LEFT)

        composeRule.onNodeWithText("Theme: System").assertIsDisplayed()
        assertNull(
            "horizontal keys on Notifications must not launch a system settings intent",
            composeRule.activity.nextStartedIntent(),
        )
    }

    @Test
    fun `recreating on LicenceText restores the deep stack and Back unwinds to List`() {
        openSettings()
        awaitText("Licences")

        // Row 6 is Licences (0=Theme, 1=Hint bar, 2=Notifications, 3=Exact alarms,
        // 4=Export JSON, 5=Export Markdown, 6=Licences).
        repeat(6) { press(KeyEvent.KEYCODE_DPAD_DOWN) }
        press(KeyEvent.KEYCODE_DPAD_CENTER)
        awaitText("Full text")

        // Row 0 is Apache License 2.0.
        press(KeyEvent.KEYCODE_DPAD_CENTER)
        awaitText("Apache License")
        composeRule.waitUntil(timeoutMillis = 5_000) { !onScreen("Full text") }

        // Recreate at depth 3 (List -> Settings -> Licences -> LicenceText).
        composeRule.activityRule.scenario.recreate()
        composeRule.waitForIdle()
        awaitText("Apache License")

        // Unwind one level at a time back to List.
        pressBack()
        awaitText("Full text")

        pressBack()
        awaitText("Theme: ")

        pressBack()
        awaitText("No notes yet")
    }

    @Test
    fun `setting and clearing a reminder through RemindScreen updates NotesStatusProvider`() {
        runBlocking { repository.createTextNote("Dentist appointment") }

        awaitText("Dentist appointment")
        press(KeyEvent.KEYCODE_DPAD_CENTER)
        awaitText("Dentist appointment")

        // Star -> Remind me… (digit 1) -> In 1 hour (row 0) -> OK.
        press(KeyEvent.KEYCODE_STAR)
        awaitText("Remind me…")
        press(KeyEvent.KEYCODE_1)
        awaitText("In 1 hour")
        press(KeyEvent.KEYCODE_DPAD_CENTER)

        val app = ApplicationProvider.getApplicationContext<Application>()
        composeRule.waitUntil(timeoutMillis = 5_000) {
            NotesStatusStore.read(app) != null
        }

        val expectedDue = BASE_TIME.plus(JavaDuration.ofHours(1)).toEpochMilli()
        val provider = Robolectric.setupContentProvider(
            NotesStatusProvider::class.java,
            FamilyStatusContract.Notes.AUTHORITY,
        )
        provider.query(
            FamilyStatusContract.Notes.CONTENT_URI,
            FamilyStatusContract.Notes.PROJECTION,
            null,
            null,
            null,
        ).use { cursor ->
            assertTrue("provider must return the active reminder row", cursor.moveToFirst())
            val titleIdx = cursor.getColumnIndexOrThrow(FamilyStatusContract.Notes.COL_TITLE)
            val dueIdx = cursor.getColumnIndexOrThrow(FamilyStatusContract.Notes.COL_DUE_EPOCH_MS)
            assertEquals("Dentist appointment", cursor.getString(titleIdx))
            assertEquals(expectedDue, cursor.getLong(dueIdx))
        }
        assertNotNull(NotesStatusStore.read(app))

        // Clear the reminder through RemindScreen: presets (4) + Clear reminder (row 4).
        press(KeyEvent.KEYCODE_STAR)
        awaitText("Remind me…")
        press(KeyEvent.KEYCODE_1)
        awaitText("Clear reminder")
        repeat(4) { press(KeyEvent.KEYCODE_DPAD_DOWN) }
        press(KeyEvent.KEYCODE_DPAD_CENTER)

        composeRule.waitUntil(timeoutMillis = 5_000) {
            NotesStatusStore.read(app) == null
        }
        provider.query(
            FamilyStatusContract.Notes.CONTENT_URI,
            FamilyStatusContract.Notes.PROJECTION,
            null,
            null,
            null,
        ).use { cursor ->
            assertEquals("cleared reminder must leave provider empty", 0, cursor.count)
        }
    }

    private companion object {
        val BASE_TIME: Instant = Instant.parse("2026-06-15T10:00:00Z")
    }
}
