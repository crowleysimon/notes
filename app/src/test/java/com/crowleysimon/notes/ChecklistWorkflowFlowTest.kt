package com.crowleysimon.notes

import android.Manifest
import android.app.AlarmManager
import android.app.Application
import android.view.KeyEvent
import androidx.compose.ui.input.InputMode
import androidx.compose.ui.test.ComposeUiTestConfig
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.hasSetTextAction
import androidx.compose.ui.test.hasText
import androidx.compose.ui.test.isEnabled
import androidx.compose.ui.test.junit4.v2.createAndroidComposeRule
import androidx.compose.ui.test.onAllNodesWithText
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performTextReplacement
import androidx.test.core.app.ApplicationProvider
import com.crowleysimon.notes.data.NotesDatabase
import com.crowleysimon.notes.data.NotesRepository
import com.crowleysimon.notes.di.TestAppModule
import com.crowleysimon.notes.reminders.ReminderScheduler
import com.crowleysimon.notes.testing.GrantPostNotificationsRule
import com.crowleysimon.notes.testing.dispatchKey
import com.crowleysimon.notes.testing.dispatchKeyDown
import com.crowleysimon.notes.testing.dispatchKeyUp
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
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.Shadows.shadowOf
import org.robolectric.annotation.Config

/**
 * End-to-end checklist and note-menu workflows through the real Activity, Hilt
 * graph, Room database, and AlarmManager shadows:
 * - Unpinning a pinned note moves it below a still-pinned note and clears its pin state.
 * - Editing a checklist title via More updates the title without disturbing items.
 * - Cancelling and confirming item deletion via More disarms only that item's alarm.
 * - Checklist item focus memory survives visiting More and backing out.
 * - Pressing or holding OK on a text note opens the editor exactly once.
 */
@HiltAndroidTest
@RunWith(RobolectricTestRunner::class)
@Config(application = HiltTestApplication::class, sdk = [34], qualifiers = "w360dp-h800dp")
class ChecklistWorkflowFlowTest {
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
    lateinit var reminderScheduler: ReminderScheduler

    @Before
    fun setUp() {
        hiltRule.inject()
        shadowOf(ApplicationProvider.getApplicationContext<Application>())
            .grantPermissions(Manifest.permission.RECORD_AUDIO, Manifest.permission.POST_NOTIFICATIONS)
        TestAppModule.clock.pin(BASE_TIME, ZoneOffset.UTC)
        runBlocking { database.clearAllTables() }
    }

    @After
    fun tearDown() {
        TestAppModule.clock.reset()
    }

    private fun press(keyCode: Int, repeatCount: Int = 0) {
        composeRule.runOnUiThread { composeRule.activity.dispatchKey(keyCode, repeatCount) }
        composeRule.waitForIdle()
    }

    private fun held(keyCode: Int, repeats: Int = 3) {
        for (repeat in 0..repeats) {
            composeRule.runOnUiThread { composeRule.activity.dispatchKeyDown(keyCode, repeat) }
            composeRule.waitForIdle()
        }
        composeRule.runOnUiThread { composeRule.activity.dispatchKeyUp(keyCode, repeats) }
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

    private fun scheduledAlarmsCount(): Int {
        val alarmManager = ApplicationProvider.getApplicationContext<Application>()
            .getSystemService(AlarmManager::class.java)
        return shadowOf(alarmManager).scheduledAlarms.size
    }

    @Test
    fun `unpinning a pinned note moves it below a still-pinned note and clears its pin state`() {
        val firstId = runBlocking { repository.createTextNote("First pinned\nFirst body") }
        runBlocking { repository.togglePin(firstId) }
        TestAppModule.clock.advanceBy(JavaDuration.ofMinutes(1))
        val secondId = runBlocking { repository.createTextNote("Second pinned\nSecond body") }
        runBlocking { repository.togglePin(secondId) }
        // Advance clock so unpinning bumps updatedAt past First pinned; First pinned
        // must still sort ahead because it remains pinned.
        TestAppModule.clock.advanceBy(JavaDuration.ofMinutes(1))

        awaitText("First pinned")
        awaitText("Second pinned")

        // Second pinned is newer and pinned, so it sits at row 0; OK opens it.
        press(KeyEvent.KEYCODE_DPAD_CENTER)
        awaitText("Second body")

        // Star opens note-context More: 1=Remind, 2=Unpin.
        press(KeyEvent.KEYCODE_STAR)
        awaitText("Unpin")
        press(KeyEvent.KEYCODE_2)

        // Back on the note screen; wait for Room to persist pinned = false.
        composeRule.waitUntil(timeoutMillis = 5_000) {
            runBlocking { repository.getNote(secondId)?.note?.pinned == false }
        }
        assertFalse(runBlocking { repository.getNote(secondId) }!!.note.pinned)

        pressBack()
        awaitText("First pinned")

        // Both Room and the list order must now put First pinned ahead of Second pinned.
        val notes = runBlocking { repository.observeNotes().first() }
        assertEquals(listOf("First pinned", "Second pinned"), notes.map { it.title })
        assertTrue("First pinned must remain pinned", notes[0].pinned)
        assertFalse("Second pinned must have its pin cleared", notes[1].pinned)
    }

    @Test
    fun `editing a checklist title from More updates the title without touching its items`() {
        val checklistId = runBlocking {
            repository.createChecklist("Errands", listOf("Milk", "Bread"))
        }

        awaitText("Errands")
        press(KeyEvent.KEYCODE_DPAD_CENTER)
        awaitText("[ ] Milk")

        // Checklist with focused item: 1=Remind, 2=Edit item, 3=Delete item,
        // 4=Pin to top, 5=Edit title, 6=Delete note.
        press(KeyEvent.KEYCODE_STAR)
        awaitText("Edit title")
        press(KeyEvent.KEYCODE_5)

        awaitText("Save · changes are kept")
        composeRule.onNode(hasSetTextAction()).performTextReplacement("Weekly shop")
        composeRule.waitForIdle()
        press(KeyEvent.KEYCODE_DPAD_DOWN)
        press(KeyEvent.KEYCODE_DPAD_CENTER)

        awaitText("[ ] Milk")
        awaitText("Weekly shop")

        val stored = runBlocking { repository.getNote(checklistId) }!!
        assertEquals("Weekly shop", stored.note.body)
        assertEquals(listOf("Milk", "Bread"), stored.activeItems.map { it.text })

        pressBack()
        awaitText("Notes")
        composeRule.onNodeWithText("Weekly shop").assertIsDisplayed()
    }

    @Test
    fun `deleting a checklist item via More confirmation disarms only that item's alarm`() {
        val checklistId = runBlocking {
            repository.createChecklist("Tasks", listOf("First task", "Second task"))
        }
        val items = runBlocking { repository.getNote(checklistId)!!.activeItems }
        val firstAt = BASE_TIME.plus(JavaDuration.ofHours(1)).toEpochMilli()
        val secondAt = BASE_TIME.plus(JavaDuration.ofHours(2)).toEpochMilli()
        runBlocking {
            repository.setItemReminder(items[0].id, firstAt)
            repository.setItemReminder(items[1].id, secondAt)
            reminderScheduler.schedule(
                repository.reminderTarget(checklistId, items[0].id)!!,
                firstAt,
            )
            reminderScheduler.schedule(
                repository.reminderTarget(checklistId, items[1].id)!!,
                secondAt,
            )
        }
        assertEquals("both item alarms must be armed initially", 2, scheduledAlarmsCount())

        awaitText("Tasks")
        press(KeyEvent.KEYCODE_DPAD_CENTER)
        awaitText("[ ] First task")
        awaitText("[ ] Second task")

        // Focus Second task, open More, choose Delete item (digit 3).
        press(KeyEvent.KEYCODE_DPAD_DOWN)
        press(KeyEvent.KEYCODE_STAR)
        awaitText("Delete item")
        press(KeyEvent.KEYCODE_3)
        awaitText("Delete item?")

        // Cancelling first must leave both items and both alarms untouched.
        composeRule.onNode(hasText("Cancel") and isEnabled()).performClick()
        composeRule.waitUntil(timeoutMillis = 5_000) { !onScreen("Delete item?") }
        assertEquals(2, runBlocking { repository.getNote(checklistId)!!.activeItems.size })
        assertEquals(2, scheduledAlarmsCount())

        // Re-open Delete item and confirm.
        press(KeyEvent.KEYCODE_3)
        awaitText("Delete item?")
        composeRule.onNodeWithText("Delete").performClick()

        composeRule.waitUntil(timeoutMillis = 5_000) {
            !onScreen("[ ] Second task") && onScreen("  0/1")
        }
        val remaining = runBlocking { repository.getNote(checklistId)!!.activeItems }
        assertEquals(listOf("First task"), remaining.map { it.text })
        assertEquals(
            "deleting Second task must disarm only Second task's alarm",
            1,
            scheduledAlarmsCount(),
        )
    }

    @Test
    fun `checklist focus memory restores the selected item after returning from More`() {
        val checklistId = runBlocking {
            repository.createChecklist("Groceries", listOf("Apples", "Bananas", "Cherries"))
        }

        awaitText("Groceries")
        press(KeyEvent.KEYCODE_DPAD_CENTER)
        awaitText("[ ] Apples")

        // Move focus to Bananas (index 1), visit More, then Back out.
        press(KeyEvent.KEYCODE_DPAD_DOWN)
        press(KeyEvent.KEYCODE_STAR)
        awaitText("Edit item")
        pressBack()
        awaitText("[ ] Bananas")

        // OK must toggle the remembered Bananas row, not reset to Apples.
        press(KeyEvent.KEYCODE_DPAD_CENTER)
        awaitText("[x] Bananas")

        val items = runBlocking { repository.getNote(checklistId)!!.activeItems }
        assertFalse("Apples must stay unchecked", items[0].checked)
        assertTrue("Bananas must be checked", items[1].checked)
        assertFalse("Cherries must stay unchecked", items[2].checked)
    }

    @Test
    fun `held OK on a text note opens the editor exactly once`() {
        runBlocking { repository.createTextNote("Quick memo\nLine two body") }

        awaitText("Quick memo")
        press(KeyEvent.KEYCODE_DPAD_CENTER)
        awaitText("Line two body")

        held(KeyEvent.KEYCODE_DPAD_CENTER, repeats = 3)
        awaitText("Save · changes are kept")

        // A single Back must return straight to the note screen, proving the
        // held OK did not stack multiple Edit screens.
        pressBack()
        awaitText("Line two body")
        composeRule.waitUntil(timeoutMillis = 5_000) { !onScreen("Save · changes are kept") }
    }

    private companion object {
        val BASE_TIME: Instant = Instant.parse("2026-06-15T10:00:00Z")
    }
}
