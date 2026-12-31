package com.crowleysimon.notes.ui.screens.more

import android.content.Context
import androidx.compose.ui.input.key.Key
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.hasText
import androidx.compose.ui.test.isEnabled
import androidx.compose.ui.test.junit4.v2.createComposeRule
import androidx.compose.ui.test.onAllNodesWithText
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.onRoot
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performKeyInput
import androidx.compose.ui.test.pressKey
import androidx.lifecycle.viewModelScope
import androidx.room.Room
import androidx.test.core.app.ApplicationProvider
import com.crowleysimon.notes.R
import com.crowleysimon.notes.data.NotesDatabase
import com.crowleysimon.notes.data.NotesRepository
import com.crowleysimon.notes.reminders.ReminderCleanup
import com.crowleysimon.notes.reminders.ReminderNotifications
import com.crowleysimon.notes.testing.FakeReminderScheduler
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
    val composeRule = createComposeRule()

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
        composeRule.setContent {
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
        composeRule.waitUntil(timeoutMillis = 5_000) {
            composeRule.onAllNodesWithText(text, substring = substring)
                .fetchSemanticsNodes().isNotEmpty()
        }
    }

    @Test
    fun `the list menu offers new note, new checklist and settings`() {
        setScreen()

        composeRule.onNodeWithText(str(R.string.title_more)).assertIsDisplayed()
        composeRule.onNodeWithText("1 ${str(R.string.more_new_text_note)}").assertIsDisplayed()
        composeRule.onNodeWithText("2 ${str(R.string.more_new_checklist)}").assertIsDisplayed()
        composeRule.onNodeWithText("3 ${str(R.string.title_settings)}").assertIsDisplayed()
        // Nothing note-specific belongs in the list menu.
        composeRule.onNodeWithText(str(R.string.more_delete_note), substring = true)
            .assertDoesNotExist()
    }

    @Test
    fun `choosing a new checklist creates it and opens it`() {
        setScreen()

        composeRule.onNodeWithText("2 ${str(R.string.more_new_checklist)}").performClick()

        composeRule.waitUntil(timeoutMillis = 5_000) { openedNotes.size == 1 }
        assertEquals(1, closed)
        val created = runBlocking { repository.observeNotes().first() }.single()
        assertEquals(listOf(created.id), openedNotes)
    }

    @Test
    fun `choosing settings closes the menu and opens settings`() {
        setScreen()

        composeRule.onNodeWithText("3 ${str(R.string.title_settings)}").performClick()

        assertEquals(1, closed)
        assertEquals(1, openedSettings)
    }

    @Test
    fun `a note menu offers to turn a text note into a checklist`() {
        val noteId = runBlocking { repository.createTextNote("Call Mum\nRing back") }
        setScreen(noteId)

        awaitText(str(R.string.more_turn_into_checklist), substring = true)
        composeRule.onNodeWithText(str(R.string.more_edit_note), substring = true)
            .assertIsDisplayed()
        // Editing a checklist edits its title, not its body.
        composeRule.onNodeWithText(str(R.string.more_edit_title), substring = true)
            .assertDoesNotExist()
        // No item is focused from the note screen, so the item rows are absent.
        composeRule.onNodeWithText(str(R.string.more_delete_item), substring = true)
            .assertDoesNotExist()
    }

    @Test
    fun `a focused item adds the item-only rows`() {
        val listId = runBlocking { repository.createChecklist("Chores", listOf("Bins")) }
        val itemId = runBlocking { repository.observeNote(listId).first()!! }
            .activeItems.single().id
        setScreen(listId, itemId)

        awaitText(str(R.string.more_edit_item), substring = true)
        composeRule.onNodeWithText(str(R.string.more_delete_item), substring = true)
            .assertIsDisplayed()
        // The note is a checklist already, so there is no convert row.
        composeRule.onNodeWithText(str(R.string.more_turn_into_checklist), substring = true)
            .assertDoesNotExist()
        composeRule.onNodeWithText(str(R.string.more_edit_title), substring = true)
            .assertIsDisplayed()
    }

    @Test
    fun `a pinned note offers to unpin rather than to pin`() {
        val noteId = runBlocking { repository.createTextNote("Call Mum") }
        runBlocking { repository.togglePin(noteId) }
        setScreen(noteId)

        awaitText(str(R.string.more_unpin), substring = true)
        composeRule.onNodeWithText(" " + str(R.string.more_pin), substring = true)
            .assertDoesNotExist()
    }

    @Test
    fun `deleting a note asks first and the dialog deletes it`() {
        val noteId = runBlocking { repository.createTextNote("Call Mum") }
        setScreen(noteId)
        awaitText(str(R.string.more_delete_note), substring = true)

        composeRule.onNodeWithText(str(R.string.more_delete_note), substring = true)
            .performClick()

        composeRule.onNodeWithText(str(R.string.delete_note_title)).assertIsDisplayed()
        composeRule.onNodeWithText(str(R.string.delete_note_message)).assertIsDisplayed()
        // Nothing is deleted until the dialog is confirmed.
        assertEquals(1, runBlocking { repository.observeNotes().first() }.size)

        composeRule.onNodeWithText(str(R.string.common_delete)).performClick()

        composeRule.waitUntil(timeoutMillis = 5_000) { deleted == 1 }
        composeRule.waitUntil(timeoutMillis = 5_000) {
            runBlocking { repository.observeNotes().first() }.isEmpty()
        }
    }

    @Test
    fun `cancelling the delete dialog keeps the note and dismisses it`() {
        val noteId = runBlocking { repository.createTextNote("Call Mum") }
        setScreen(noteId)
        awaitText(str(R.string.more_delete_note), substring = true)
        composeRule.onNodeWithText(str(R.string.more_delete_note), substring = true)
            .performClick()
        composeRule.onNodeWithText(str(R.string.delete_note_title)).assertIsDisplayed()

        composeRule.onNode(hasText(str(R.string.common_cancel)) and isEnabled()).performClick()

        composeRule.waitUntil(timeoutMillis = 5_000) {
            composeRule.onAllNodesWithText(str(R.string.delete_note_title))
                .fetchSemanticsNodes().isEmpty()
        }
        assertEquals(0, deleted)
        assertEquals(1, runBlocking { repository.observeNotes().first() }.size)
    }

    @Test
    fun `moving down puts the focus on the next row`() {
        setScreen()

        composeRule.onRoot().performKeyInput { pressKey(Key.DirectionDown) }
        composeRule.onRoot().performKeyInput { pressKey(Key.DirectionCenter) }

        composeRule.waitUntil(timeoutMillis = 5_000) { openedNotes.size == 1 }
        assertEquals(1, closed)
    }
}
