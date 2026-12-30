package com.crowleysimon.notes

import android.Manifest
import android.app.AlarmManager
import android.app.Application
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.onAllNodesWithText
import androidx.compose.ui.test.onNodeWithText
import androidx.test.core.app.ApplicationProvider
import com.crowleysimon.notes.data.NotesDatabase
import com.crowleysimon.notes.data.NotesRepository
import com.crowleysimon.notes.di.TestAppModule
import com.crowleysimon.notes.reminders.ReminderScheduler
import com.crowleysimon.notes.testing.GrantPostNotificationsRule
import com.crowleysimon.notes.testing.robots.NotesAppRobot
import dagger.hilt.android.testing.HiltAndroidRule
import dagger.hilt.android.testing.HiltAndroidTest
import dagger.hilt.android.testing.HiltTestApplication
import java.time.Duration as JavaDuration
import java.time.Instant
import java.time.ZoneOffset
import javax.inject.Inject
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
    val app = NotesAppRobot.keyboardWithInfiniteTimeout()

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

    private fun onScreen(text: String): Boolean =
        app.composeRule.onAllNodesWithText(text, substring = true).fetchSemanticsNodes().isNotEmpty()

    private fun awaitText(text: String) {
        app.await(timeoutMillis = 5_000) { onScreen(text) }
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

        app.list.awaitNote("First pinned")
        app.list.awaitNote("Second pinned")

        // Second pinned is newer and pinned, so it sits at row 0; OK opens it.
        app.list.openFocused()
        awaitText("Second body")

        // Star opens note-context More: 1=Remind, 2=Unpin.
        app.note.openMore()
        awaitText("Unpin")
        app.more.unpinByShortcut()

        // Back on the note screen; wait for Room to persist pinned = false.
        app.await(timeoutMillis = 5_000) {
            runBlocking { repository.getNote(secondId)?.note?.pinned == false }
        }
        assertFalse(runBlocking { repository.getNote(secondId) }!!.note.pinned)

        app.dispatchBack()
        app.list.awaitNote("First pinned")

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

        app.list.awaitNote("Errands")
        app.list.openFocused()
        app.note.awaitItemUnchecked("Milk")

        // Checklist with focused item: 1=Remind, 2=Edit item, 3=Delete item,
        // 4=Pin to top, 5=Edit title, 6=Delete note.
        app.note.openMore()
        awaitText("Edit title")
        app.more.editTitleByShortcut()

        awaitText("Save · changes are kept")
        app.edit.replaceText("Weekly shop")
        app.edit.saveViaKeyboard()

        app.note.awaitItemUnchecked("Milk")
        awaitText("Weekly shop")

        val stored = runBlocking { repository.getNote(checklistId) }!!
        assertEquals("Weekly shop", stored.note.body)
        assertEquals(listOf("Milk", "Bread"), stored.activeItems.map { it.text })

        app.dispatchBack()
        app.list.awaitShown()
        app.composeRule.onNodeWithText("Weekly shop").assertIsDisplayed()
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

        app.list.awaitNote("Tasks")
        app.list.openFocused()
        app.note.awaitItemUnchecked("First task")
        app.note.awaitItemUnchecked("Second task")

        // Focus Second task, open More, choose Delete item (digit 3).
        app.note.moveDown()
        app.note.openMore()
        awaitText("Delete item")
        app.more.deleteItemByShortcut()
        app.more.awaitDeleteItemDialog()

        // Cancelling first must leave both items and both alarms untouched.
        app.more.cancelDeleteDialog("Delete item?")
        assertEquals(2, runBlocking { repository.getNote(checklistId)!!.activeItems.size })
        assertEquals(2, scheduledAlarmsCount())

        // Re-open Delete item and confirm.
        app.more.deleteItemByShortcut()
        app.more.awaitDeleteItemDialog()
        app.more.confirmDeleteDialog()

        app.await(timeoutMillis = 5_000) {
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

        app.list.awaitNote("Groceries")
        app.list.openFocused()
        app.note.awaitItemUnchecked("Apples")

        // Move focus to Bananas (index 1), visit More, then Back out.
        app.note.moveDown()
        app.note.openMore()
        awaitText("Edit item")
        app.dispatchBack()
        app.note.awaitItemUnchecked("Bananas")

        // OK must toggle the remembered Bananas row, not reset to Apples.
        app.note.toggleFocusedItem()
        app.note.awaitItemChecked("Bananas")

        val items = runBlocking { repository.getNote(checklistId)!!.activeItems }
        assertFalse("Apples must stay unchecked", items[0].checked)
        assertTrue("Bananas must be checked", items[1].checked)
        assertFalse("Cherries must stay unchecked", items[2].checked)
    }

    @Test
    fun `held OK on a text note opens the editor exactly once`() {
        runBlocking { repository.createTextNote("Quick memo\nLine two body") }

        app.list.awaitNote("Quick memo")
        app.list.openFocused()
        awaitText("Line two body")

        app.note.holdOpenEditor(repeats = 3)
        awaitText("Save · changes are kept")

        // A single Back must return straight to the note screen, proving the
        // held OK did not stack multiple Edit screens.
        app.dispatchBack()
        awaitText("Line two body")
        app.await(timeoutMillis = 5_000) { !onScreen("Save · changes are kept") }
    }

    private companion object {
        val BASE_TIME: Instant = Instant.parse("2026-06-15T10:00:00Z")
    }
}
