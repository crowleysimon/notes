package com.crowleysimon.notes.ui.screens.edit

import android.content.Context
import androidx.core.app.NotificationManagerCompat
import androidx.room.Room
import androidx.lifecycle.SavedStateHandle
import androidx.test.core.app.ApplicationProvider
import com.crowleysimon.notes.data.NotesDao
import com.crowleysimon.notes.data.NotesDatabase
import com.crowleysimon.notes.data.NotesRepository
import com.crowleysimon.notes.data.TextSaveResult
import com.crowleysimon.notes.reminders.ReminderCleanup
import com.crowleysimon.notes.reminders.ReminderNotifications
import com.crowleysimon.notes.testing.FakeReminderScheduler
import com.crowleysimon.notes.testing.grantPostNotifications
import com.crowleysimon.notes.testing.MainDispatcherRule
import java.time.Clock
import java.time.Instant
import java.time.ZoneId
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.test.runTest
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner

@RunWith(RobolectricTestRunner::class)
class EditViewModelTest {
    @get:Rule
    val mainDispatcherRule = MainDispatcherRule()

    private lateinit var context: Context
    private lateinit var database: NotesDatabase
    private lateinit var repository: NotesRepository
    private lateinit var scheduler: FakeReminderScheduler
    private lateinit var notifications: ReminderNotifications
    private lateinit var viewModel: EditViewModel

    private val clock = Clock.fixed(Instant.parse("2026-09-11T10:00:00Z"), ZoneId.of("UTC"))

    @Before
    fun setUp() {
        context = ApplicationProvider.getApplicationContext()
        grantPostNotifications()
        database = Room.inMemoryDatabaseBuilder(context, NotesDatabase::class.java)
            .allowMainThreadQueries()
            .build()
        repository = NotesRepository(database.notesDao(), clock)
        scheduler = FakeReminderScheduler()
        notifications = ReminderNotifications(context, repository)
        viewModel = EditViewModel(repository, ReminderCleanup(repository, scheduler, notifications), SavedStateHandle())
    }

    @After
    fun tearDown() {
        database.close()
    }

    @Test
    fun `saving a blank checklist keeps it and its items`() = runTest {
        val id = repository.createChecklist("", listOf("Milk"))
        val saved = CompletableDeferred<Unit>()

        viewModel.save(id, "") { saved.complete(Unit) }
        saved.await()

        val note = repository.observeNote(id).first()
        assertNotNull(note)
        assertEquals(listOf("Milk"), note!!.activeItems.map { it.text })
    }

    @Test
    fun `saving a blank new text note deletes it`() = runTest {
        val id = repository.createTextNote("")
        val saved = CompletableDeferred<Unit>()

        viewModel.save(id, "") { saved.complete(Unit) }
        saved.await()

        assertNull(repository.observeNote(id).first())
    }

    @Test
    fun `saving a blank body on a note with a reminder cancels its alarm and notification`() = runTest {
        val id = repository.createTextNote("Call Mum")
        repository.setNoteReminder(id, clock.millis() + 60_000)
        notifications.show(id, null, clock.millis() + 60_000, "Call Mum", "Call Mum")
        val saved = CompletableDeferred<Unit>()

        viewModel.save(id, "") { saved.complete(Unit) }
        saved.await()

        assertNull(repository.observeNote(id).first())
        assertEquals(listOf(id), scheduler.cancelled.map { it.noteId })
        assertTrue(NotificationManagerCompat.from(context).activeNotifications.isEmpty())
    }

    @Test
    fun `saving an item updates its text`() = runTest {
        val listId = repository.createChecklist("Shopping", listOf("Eggz"))
        val itemId = repository.observeNote(listId).first()!!.activeItems.single().id
        val saved = CompletableDeferred<Unit>()

        viewModel.save(listId, itemId, "Eggs") { saved.complete(Unit) }
        saved.await()

        assertEquals(
            listOf("Eggs"),
            repository.observeNote(listId).first()!!.activeItems.map { it.text },
        )
    }

    @Test
    fun `saving a blank item keeps its original text`() = runTest {
        val listId = repository.createChecklist("Shopping", listOf("Eggs"))
        val itemId = repository.observeNote(listId).first()!!.activeItems.single().id
        val saved = CompletableDeferred<Unit>()

        viewModel.save(listId, itemId, "   ") { saved.complete(Unit) }
        saved.await()

        assertEquals(
            listOf("Eggs"),
            repository.observeNote(listId).first()!!.activeItems.map { it.text },
        )
    }

    @Test
    fun `single flight and a restored operation token cannot duplicate a checklist item`() = runTest {
        val listId = repository.createChecklist("Shopping")
        val started = CompletableDeferred<Unit>()
        val releaseWrite = CompletableDeferred<Unit>()
        val realDao = database.notesDao()
        val gateDao = object : NotesDao by realDao {
            override suspend fun addChecklistItems(
                noteId: String,
                texts: List<String>,
                updatedAt: Long,
                operationId: String,
            ): List<String> {
                started.complete(Unit)
                releaseWrite.await()
                return realDao.addChecklistItems(noteId, texts, updatedAt, operationId)
            }
        }
        val savedState = SavedStateHandle()
        val gated = EditViewModel(
            NotesRepository(gateDao, clock),
            ReminderCleanup(repository, scheduler, notifications),
            savedState,
        )
        val token = gated.operationId(listId, "item")
        val results = mutableListOf<TextSaveResult>()
        val firstResult = CompletableDeferred<TextSaveResult>()

        gated.addItem(listId, "Milk", token) { result ->
            results += result
            firstResult.complete(result)
        }
        gated.addItem(listId, "Milk again", token, results::add)
        started.await()

        // Recreation while the write is unsettled must preserve the original idempotency token.
        val restored = EditViewModel(
            NotesRepository(realDao, clock),
            ReminderCleanup(repository, scheduler, notifications),
            savedState,
        )
        assertEquals(token, restored.operationId(listId, "item"))

        releaseWrite.complete(Unit)
        assertEquals(TextSaveResult.Saved, firstResult.await())
        assertEquals(listOf(TextSaveResult.Saved), results)
        assertEquals(listOf("Milk"), repository.getNote(listId)!!.activeItems.map { it.text })

        // A confirmed save clears its token. Explicitly replaying the old operation still cannot
        // append a second item if a delayed result arrives after that confirmation.
        assertNotEquals(token, restored.operationId(listId, "item"))
        val replayResult = CompletableDeferred<TextSaveResult>()
        restored.addItem(listId, "Milk from restoration", token, replayResult::complete)
        assertEquals(TextSaveResult.Saved, replayResult.await())
        assertEquals(listOf("Milk"), repository.getNote(listId)!!.activeItems.map { it.text })
    }

    @Test
    fun `a stale base revision reports conflict without replacing concurrent text`() = runTest {
        val noteId = repository.createTextNote("Original")
        val base = repository.getNote(noteId)!!.note.revision
        val first = CompletableDeferred<TextSaveResult>()
        val second = CompletableDeferred<TextSaveResult>()

        viewModel.save(noteId, null, "First editor", base, "edit-one", first::complete)
        assertEquals(TextSaveResult.Saved, first.await())

        // A second editor still holds the revision it originally loaded.
        viewModel.save(noteId, null, "My unsaved second edit", base, "edit-two", second::complete)
        assertEquals(TextSaveResult.Conflict, second.await())
        assertEquals("First editor", repository.getNote(noteId)!!.note.body)
    }
}
