package com.crowleysimon.notes.reminders

import android.content.Context
import androidx.core.app.NotificationManagerCompat
import androidx.room.Room
import androidx.test.core.app.ApplicationProvider
import com.crowleysimon.notes.data.NotesDatabase
import com.crowleysimon.notes.data.NotesRepository
import com.crowleysimon.notes.testing.FakeReminderScheduler
import com.crowleysimon.notes.testing.grantPostNotifications
import java.time.Clock
import java.time.Instant
import java.time.ZoneId
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.test.runTest
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner

@RunWith(RobolectricTestRunner::class)
class ReminderActionHandlerTest {
    private lateinit var context: Context
    private lateinit var database: NotesDatabase
    private lateinit var repository: NotesRepository
    private lateinit var scheduler: FakeReminderScheduler
    private lateinit var notifications: ReminderNotifications
    private lateinit var handler: ReminderActionHandler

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
        handler = ReminderActionHandler(
            repository = repository,
            scheduler = scheduler,
            notifications = notifications,
            clock = clock,
            context = context,
        )
    }

    @After
    fun tearDown() {
        database.close()
    }

    @Test
    fun `snooze schedules ten minutes later and persists it`() = runTest {
        val noteId = repository.createTextNote("Call Mum")

        handler.handle(ReminderReceiver.ACTION_SNOOZE, noteId, null)

        val at = clock.millis() + 600_000L
        assertEquals(1, scheduler.scheduled.size)
        assertEquals(at, scheduler.scheduled[0].second)
        assertEquals(noteId, scheduler.scheduled[0].first.noteId)
        assertEquals(at, repository.observeNote(noteId).first()!!.note.reminderAt)
    }

    @Test
    fun `mark done checks a checklist item and clears its reminder`() = runTest {
        val listId = repository.createChecklist("Chores", listOf("Take bins out"))
        val itemId = repository.observeNote(listId).first()!!.activeItems.single().id
        repository.setItemReminder(itemId, clock.millis() + 60_000)

        handler.handle(ReminderReceiver.ACTION_MARK_DONE, listId, itemId)

        val item = repository.observeNote(listId).first()!!.activeItems.single()
        assertEquals(1, repository.observeNotes().first().single().checkedCount)
        assertNull(item.reminderAt)
    }

    @Test
    fun `mark done clears a note reminder`() = runTest {
        val noteId = repository.createTextNote("Call Mum")
        repository.setNoteReminder(noteId, clock.millis() + 60_000)

        handler.handle(ReminderReceiver.ACTION_MARK_DONE, noteId, null)

        assertNull(repository.observeNote(noteId).first()!!.note.reminderAt)
    }

    @Test
    fun `snooze on a deleted note cancels the notification and does not reschedule`() = runTest {
        val noteId = repository.createTextNote("Call Mum")
        repository.setNoteReminder(noteId, clock.millis() + 60_000)
        notifications.show(noteId, null, "Call Mum", "Call Mum")
        repository.deleteNote(noteId)

        handler.handle(ReminderReceiver.ACTION_SNOOZE, noteId, null)

        assertTrue(scheduler.scheduled.isEmpty())
        assertTrue(NotificationManagerCompat.from(context).activeNotifications.isEmpty())
    }

    @Test
    fun `snooze on a deleted item cancels the notification and does not reschedule`() = runTest {
        val listId = repository.createChecklist("Chores", listOf("Take bins out"))
        val itemId = repository.observeNote(listId).first()!!.activeItems.single().id
        repository.setItemReminder(itemId, clock.millis() + 60_000)
        notifications.show(listId, itemId, "Take bins out", "Chores")
        repository.deleteItem(itemId)

        handler.handle(ReminderReceiver.ACTION_SNOOZE, listId, itemId)

        assertTrue(scheduler.scheduled.isEmpty())
        assertTrue(NotificationManagerCompat.from(context).activeNotifications.isEmpty())
    }

    @Test
    fun `mark done on a deleted note cancels the notification`() = runTest {
        val noteId = repository.createTextNote("Call Mum")
        notifications.show(noteId, null, "Call Mum", "Call Mum")
        repository.deleteNote(noteId)

        handler.handle(ReminderReceiver.ACTION_MARK_DONE, noteId, null)

        assertTrue(NotificationManagerCompat.from(context).activeNotifications.isEmpty())
    }
}
