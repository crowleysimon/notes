package com.crowleysimon.notes.data

import android.content.Context
import androidx.room.Room
import androidx.test.core.app.ApplicationProvider
import com.crowleysimon.notes.R
import java.time.Clock
import java.time.Instant
import java.time.ZoneId
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.test.runTest
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner

@RunWith(RobolectricTestRunner::class)
class NotesRepositoryTest {
    private lateinit var database: NotesDatabase
    private lateinit var repository: NotesRepository

    private val clock = Clock.fixed(Instant.parse("2026-09-11T10:00:00Z"), ZoneId.of("UTC"))

    @Before
    fun setUp() {
        val context = ApplicationProvider.getApplicationContext<Context>()
        database = Room.inMemoryDatabaseBuilder(context, NotesDatabase::class.java)
            .allowMainThreadQueries()
            .build()
        repository = NotesRepository(database.notesDao(), clock)
    }

    @After
    fun tearDown() {
        database.close()
    }

    @Test
    fun `created text note appears with derived title and snippet`() = runTest {
        val id = repository.createTextNote("Call Mum tomorrow\nAbout the shed")

        val notes = repository.observeNotes().first()

        assertEquals(1, notes.size)
        assertEquals(id, notes[0].id)
        assertEquals("Call Mum tomorrow", notes[0].title)
        assertEquals("About the shed", notes[0].snippet)
        assertFalse(notes[0].pinned)
    }

    @Test
    fun `list item reports an item reminder`() = runTest {
        val listId = repository.createChecklist("Chores", listOf("Bins"))
        val itemId = repository.observeNote(listId).first()!!.activeItems.single().id
        repository.setItemReminder(itemId, clock.millis() + 60_000)

        val listItem = repository.observeNotes().first().single()

        assertTrue(listItem.hasReminder)
        assertFalse(listItem.reminderOverdue)
    }

    @Test
    fun `list item is overdue when a reminder is past due`() = runTest {
        val listId = repository.createChecklist("Chores", listOf("Bins"))
        val itemId = repository.observeNote(listId).first()!!.activeItems.single().id
        repository.setItemReminder(itemId, clock.millis() - 60_000)

        val listItem = repository.observeNotes().first().single()

        assertTrue(listItem.hasReminder)
        assertTrue(listItem.reminderOverdue)
    }

    @Test
    fun `pinned notes sort before newer unpinned notes`() = runTest {
        val older = repository.createTextNote("Older")
        repository.createTextNote("Newer")
        repository.togglePin(older)

        val notes = repository.observeNotes().first()

        assertEquals(listOf("Older", "Newer"), notes.map { it.title })
    }

    @Test
    fun `soft delete hides note and undo restores it`() = runTest {
        val id = repository.createTextNote("Temporary")

        repository.deleteNote(id)
        assertTrue(repository.observeNotes().first().isEmpty())

        repository.undoDeleteNote(id)
        assertEquals(1, repository.observeNotes().first().size)
    }

    @Test
    fun `getNote does not return a soft-deleted note`() = runTest {
        val id = repository.createTextNote("Temporary")

        repository.deleteNote(id)

        assertNull(repository.getNote(id))
    }

    @Test
    fun `undo after deleting a checklist restores its items`() = runTest {
        val id = repository.createChecklist("Shopping", listOf("Milk", "Eggs"))

        repository.deleteNote(id)
        repository.undoDeleteNote(id)

        val note = repository.observeNote(id).first()!!
        assertEquals(listOf("Milk", "Eggs"), note.activeItems.map { it.text })
    }

    @Test
    fun `append items assigns positions and reports progress`() = runTest {
        val id = repository.createChecklist("Shopping", listOf("Milk"))

        repository.appendItems(id, listOf("Eggs", "Bread"))

        val note = repository.observeNote(id).first()!!
        assertEquals(listOf("Milk", "Eggs", "Bread"), note.activeItems.map { it.text })
        assertEquals(listOf(0, 1, 2), note.activeItems.map { it.position })

        val listItem = repository.observeNotes().first().single()
        assertEquals(0, listItem.checkedCount)
        assertEquals(3, listItem.itemCount)
    }

    @Test
    fun `append items returns the inserted item ids`() = runTest {
        val id = repository.createChecklist("Shopping", listOf("Milk"))

        val inserted = repository.appendItems(id, listOf("Eggs", "Bread"))

        val note = repository.observeNote(id).first()!!
        assertEquals(listOf("Eggs", "Bread"), inserted.map { itemId ->
            note.activeItems.first { it.id == itemId }.text
        })
    }

    @Test
    fun `toggling an item updates checked progress`() = runTest {
        val id = repository.createChecklist("Shopping", listOf("Milk", "Eggs"))
        val milk = repository.observeNote(id).first()!!.activeItems.first()

        repository.toggleItem(milk.id)

        val listItem = repository.observeNotes().first().single()
        assertEquals(1, listItem.checkedCount)
        assertEquals(2, listItem.itemCount)
    }

    @Test
    fun `convert to checklist splits body into items`() = runTest {
        val id = repository.createTextNote("Milk\nEggs, Bread")

        repository.convertToChecklist(id)

        val note = repository.observeNote(id).first()!!
        assertEquals(NoteKind.CHECKLIST, note.note.kind)
        assertEquals(listOf("Milk", "Eggs", "Bread"), note.activeItems.map { it.text })
    }

    @Test
    fun `search matches note body and checklist item text`() = runTest {
        repository.createTextNote("Wifi password is hunter2")
        val listId = repository.createChecklist("Shopping", listOf("Shoe polish"))

        val bodyResults = repository.search("hunter").first()
        assertEquals(1, bodyResults.size)

        val itemResults = repository.search("shoe").first()
        assertEquals(1, itemResults.size)
        assertEquals(listId, itemResults[0].noteId)
    }

    @Test
    fun `search treats percent and underscore literally`() = runTest {
        repository.createTextNote("Battery at 100%")
        repository.createTextNote("Plain note")

        val percent = repository.search("%").first()
        assertEquals(1, percent.size)
        assertEquals("Battery at 100%", percent[0].title)

        assertTrue(repository.search("_").first().isEmpty())
    }

    @Test
    fun `blank note is found by its displayed empty-title fallback`() = runTest {
        val id = repository.createTextNote("")

        val title = ApplicationProvider.getApplicationContext<Context>()
            .getString(R.string.note_empty_title)
        val results = repository.search(title).first()

        assertEquals(1, results.size)
        assertEquals(id, results[0].noteId)
        assertEquals(title, results[0].title)
    }

    @Test
    fun `blank note list title is the empty-title string resource`() = runTest {
        repository.createTextNote("")

        val listItem = repository.observeNotes().first().single()

        // The list fallback must stay the same string the search matches, so a
        // reader who sees this title can find the note by typing what they see.
        assertEquals(
            ApplicationProvider.getApplicationContext<Context>().getString(R.string.note_empty_title),
            listItem.title,
        )
    }

    @Test
    fun `note and item reminders appear in future reminders`() = runTest {
        val noteId = repository.createTextNote("Call Mum")
        val listId = repository.createChecklist("Chores", listOf("Take bins out"))
        val itemId = repository.observeNote(listId).first()!!.activeItems.single().id
        val noteAt = clock.millis() + 60_000
        val itemAt = clock.millis() + 120_000

        repository.setNoteReminder(noteId, noteAt)
        repository.setItemReminder(itemId, itemAt)

        val reminders = repository.futureReminders()
        assertEquals(setOf(noteId, listId), reminders.map { it.target.noteId }.toSet())
        assertEquals(setOf(noteAt, itemAt), reminders.map { it.atMillis }.toSet())
    }

    @Test
    fun `future reminders excludes past reminders and checked items`() = runTest {
        val noteId = repository.createTextNote("Call Mum")
        val listId = repository.createChecklist("Chores", listOf("Take bins out"))
        val itemId = repository.observeNote(listId).first()!!.activeItems.single().id

        repository.setNoteReminder(noteId, clock.millis() - 1_000)
        repository.setItemReminder(itemId, clock.millis() + 60_000)
        repository.setItemChecked(itemId, true)

        assertTrue(repository.futureReminders().isEmpty())
    }

    @Test
    fun `clearing a reminder removes it`() = runTest {
        val noteId = repository.createTextNote("Call Mum")
        repository.setNoteReminder(noteId, 1_000L)

        repository.setNoteReminder(noteId, null)

        assertNull(repository.observeNote(noteId).first()!!.note.reminderAt)
        assertTrue(repository.futureReminders().isEmpty())
    }

    @Test
    fun `deleting an item clears its reminder`() = runTest {
        val listId = repository.createChecklist("Chores", listOf("Take bins out"))
        val itemId = repository.observeNote(listId).first()!!.activeItems.single().id
        repository.setItemReminder(itemId, clock.millis() + 60_000)

        repository.deleteItem(itemId)

        assertNull(database.notesDao().getItemIncludingDeleted(itemId)!!.reminderAt)
        assertTrue(repository.futureReminders().isEmpty())
    }
}
