package com.crowleysimon.notes.ui.screens.more

import android.content.Context
import androidx.compose.ui.input.key.Key
import androidx.lifecycle.viewModelScope
import androidx.room.Room
import androidx.test.core.app.ApplicationProvider
import com.crowleysimon.notes.R
import com.crowleysimon.notes.data.NotesDatabase
import com.crowleysimon.notes.data.NotesRepository
import com.crowleysimon.notes.reminders.ReminderCleanup
import com.crowleysimon.notes.reminders.ReminderNotifications
import com.crowleysimon.notes.testing.FakeReminderScheduler
import com.crowleysimon.notes.testing.robots.ComposeRobotHost
import com.crowleysimon.notes.testing.robots.MoreScreenRobot
import com.crowleysimon.notes.ui.nav.MoreContext
import java.time.Clock
import java.time.Instant
import java.time.ZoneId
import kotlinx.coroutines.Job
import kotlinx.coroutines.cancel
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.runBlocking
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Before
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner

/**
 * MoreFlowTest reaches this screen through Hilt, but only ever on a note context and
 * only for the delete dialogs. The list context, the numbered shortcuts and the
 * pin/unpin label were never rendered by any test.
 */
@RunWith(RobolectricTestRunner::class)
class MoreScreenTest {
    @get:Rule
    val host = ComposeRobotHost()
    private val robot = MoreScreenRobot(host)

    private val context: Context = ApplicationProvider.getApplicationContext()

    private lateinit var database: NotesDatabase
    private lateinit var repository: NotesRepository
    private lateinit var viewModel: MoreViewModel
    private val viewModels = mutableListOf<MoreViewModel>()

    private var closed = 0
    private var deleted = 0
    private var openedSettings = 0
    private val openedNotes = mutableListOf<String>()
    private val openedEdits = mutableListOf<Pair<String, String?>>()

    private val clock = Clock.fixed(Instant.parse("2026-09-11T10:00:00Z"), ZoneId.of("UTC"))

    private fun str(id: Int) = context.getString(id)

    @Before
    fun setUp() {
        database = Room.inMemoryDatabaseBuilder(context, NotesDatabase::class.java)
            .allowMainThreadQueries()
            .setQueryExecutor { it.run() }
            .build()
        repository = NotesRepository(database.notesDao(), clock)
        viewModel = MoreViewModel(
            repository,
            ReminderCleanup(repository, FakeReminderScheduler(), ReminderNotifications(context, repository)),
        )
    }

    @After
    fun tearDown() {
        runBlocking {
            viewModels.forEach { vm ->
                vm.viewModelScope.cancel()
                vm.viewModelScope.coroutineContext[Job]?.join()
            }
        }
        database.close()
    }

    private fun setScreen(noteId: String? = null, itemId: String? = null) {
        closed = 0
        deleted = 0
        openedSettings = 0
        openedNotes.clear()
        openedEdits.clear()
        viewModels += viewModel
        robot.setContent {
            MoreScreen(
                context = if (noteId == null) {
                    MoreContext.ListContext
                } else {
                    MoreContext.NoteContext(noteId, itemId)
                },
                onClose = { closed++ },
                onDeleted = { deleted++ },
                onOpenRemind = { _, _ -> },
                onOpenEdit = { id, item -> openedEdits += id to item },
                onOpenNote = { openedNotes += it },
                onOpenSettings = { openedSettings++ },
                viewModel = viewModel,
            )
        }
    }

    private fun awaitText(text: String, substring: Boolean = false) {
        robot.waitUntil(timeoutMillis = 5_000) {
            robot.onAllNodesWithText(text, substring = substring)
                .fetchSemanticsNodes().isNotEmpty()
        }
    }

    @Test
    fun `the list menu offers new note, new checklist and settings`() {
        setScreen()

        robot.onNodeWithText(str(R.string.title_more)).assertIsDisplayed()
        robot.onNodeWithText("1 ${str(R.string.more_new_text_note)}").assertIsDisplayed()
        robot.onNodeWithText("2 ${str(R.string.more_new_checklist)}").assertIsDisplayed()
        robot.onNodeWithText("3 ${str(R.string.title_settings)}").assertIsDisplayed()
        // Nothing note-specific belongs in the list menu.
        robot.onNodeWithText(str(R.string.more_delete_note), substring = true)
            .assertDoesNotExist()
    }

    @Test
    fun `choosing a new checklist creates it and opens it`() {
        setScreen()

        robot.onNodeWithText("2 ${str(R.string.more_new_checklist)}").performClick()

        robot.waitUntil(timeoutMillis = 5_000) { openedNotes.size == 1 }
        assertEquals(1, closed)
        val created = runBlocking { repository.observeNotes().first() }.single()
        assertEquals(listOf(created.id), openedNotes)
    }

    @Test
    fun `choosing settings closes the menu and opens settings`() {
        setScreen()

        robot.onNodeWithText("3 ${str(R.string.title_settings)}").performClick()

        assertEquals(1, closed)
        assertEquals(1, openedSettings)
    }

    @Test
    fun `a note menu offers to turn a text note into a checklist`() {
        val noteId = runBlocking { repository.createTextNote("Call Mum\nRing back") }
        setScreen(noteId)

        awaitText(str(R.string.more_turn_into_checklist), substring = true)
        robot.onNodeWithText(str(R.string.more_edit_note), substring = true)
            .assertIsDisplayed()
        // Editing a checklist edits its title, not its body.
        robot.onNodeWithText(str(R.string.more_edit_title), substring = true)
            .assertDoesNotExist()
        // No item is focused from the note screen, so the item rows are absent.
        robot.onNodeWithText(str(R.string.more_delete_item), substring = true)
            .assertDoesNotExist()
    }

    @Test
    fun `a focused item adds the item-only rows`() {
        val listId = runBlocking { repository.createChecklist("Chores", listOf("Bins")) }
        val itemId = runBlocking { repository.observeNote(listId).first()!! }
            .activeItems.single().id
        setScreen(listId, itemId)

        awaitText(str(R.string.more_edit_item), substring = true)
        robot.onNodeWithText(str(R.string.more_delete_item), substring = true)
            .assertIsDisplayed()
        // The note is a checklist already, so there is no convert row.
        robot.onNodeWithText(str(R.string.more_turn_into_checklist), substring = true)
            .assertDoesNotExist()
        robot.onNodeWithText(str(R.string.more_edit_title), substring = true)
            .assertIsDisplayed()
    }

    @Test
    fun `a pinned note offers to unpin rather than to pin`() {
        val noteId = runBlocking { repository.createTextNote("Call Mum") }
        runBlocking { repository.togglePin(noteId) }
        setScreen(noteId)

        awaitText(str(R.string.more_unpin), substring = true)
        robot.onNodeWithText(" " + str(R.string.more_pin), substring = true)
            .assertDoesNotExist()
    }

    @Test
    fun `deleting a note asks first and the dialog deletes it`() {
        val noteId = runBlocking { repository.createTextNote("Call Mum") }
        setScreen(noteId)
        awaitText(str(R.string.more_delete_note), substring = true)

        robot.onNodeWithText(str(R.string.more_delete_note), substring = true)
            .performClick()

        robot.onNodeWithText(str(R.string.delete_note_title)).assertIsDisplayed()
        robot.onNodeWithText(str(R.string.delete_note_message)).assertIsDisplayed()
        // Nothing is deleted until the dialog is confirmed.
        assertEquals(1, runBlocking { repository.observeNotes().first() }.size)

        robot.onNodeWithText(str(R.string.common_delete)).performClick()

        robot.waitUntil(timeoutMillis = 5_000) { deleted == 1 }
        robot.waitUntil(timeoutMillis = 5_000) {
            runBlocking { repository.observeNotes().first() }.isEmpty()
        }
    }

    @Test
    fun `cancelling the delete dialog keeps the note and dismisses it`() {
        val noteId = runBlocking { repository.createTextNote("Call Mum") }
        setScreen(noteId)
        awaitText(str(R.string.more_delete_note), substring = true)
        robot.onNodeWithText(str(R.string.more_delete_note), substring = true)
            .performClick()
        robot.onNodeWithText(str(R.string.delete_note_title)).assertIsDisplayed()

        robot.onNode(robot.hasText(str(R.string.common_cancel)) and robot.isEnabled()).performClick()

        robot.waitUntil(timeoutMillis = 5_000) {
            robot.onAllNodesWithText(str(R.string.delete_note_title))
                .fetchSemanticsNodes().isEmpty()
        }
        assertEquals(0, deleted)
        assertEquals(1, runBlocking { repository.observeNotes().first() }.size)
    }

    @Test
    fun `moving down puts the focus on the next row`() {
        setScreen()

        robot.pressKey(Key.DirectionDown)
        robot.pressKey(Key.DirectionCenter)

        robot.waitUntil(timeoutMillis = 5_000) { openedNotes.size == 1 }
        assertEquals(1, closed)
    }
}
