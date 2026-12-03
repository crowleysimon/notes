package com.crowleysimon.notes.ui.screens.edit

import android.content.Context
import androidx.core.app.NotificationManagerCompat
import androidx.room.Room
import androidx.test.core.app.ApplicationProvider
import com.crowleysimon.notes.data.NotesDatabase
import com.crowleysimon.notes.data.NotesRepository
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
        notifications = ReminderNotifications(context)
        viewModel = EditViewModel(repository, ReminderCleanup(repository, scheduler, notifications))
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
        notifications.show(id, null, "Call Mum", "Call Mum")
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
    fun `saving a non-blank body updates it`() = runTest {
        val id = repository.createTextNote("Old")
        val saved = CompletableDeferred<Unit>()

        viewModel.save(id, "Updated") { saved.complete(Unit) }
        saved.await()

        assertEquals("Updated", repository.observeNote(id).first()!!.note.body)
    }
}
