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
import org.junit.Assert.assertFalse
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
    private val dueAt = clock.millis() + 60_000L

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
        handler = ReminderActionHandler(repository, scheduler, notifications, clock)
    }

    @After
    fun tearDown() {
        database.close()
    }

    @Test
    fun `snooze with the exact due token schedules ten minutes later and persists it`() = runTest {
        val noteId = repository.createTextNote("Call Mum")
        repository.setNoteReminder(noteId, dueAt)

        handler.handle(ReminderReceiver.ACTION_SNOOZE, noteId, null, dueAt)

        val at = clock.millis() + 600_000L
        assertEquals(1, scheduler.scheduled.size)
        assertEquals(at, scheduler.scheduled[0].second)
        assertEquals(noteId, scheduler.scheduled[0].first.noteId)
        assertEquals(at, repository.observeNote(noteId).first()!!.note.reminderAt)
    }

    @Test
    fun `snooze validates an item due time rather than its parent note due time`() = runTest {
        val listId = repository.createChecklist("Chores", listOf("Take bins out"))
        val itemId = repository.observeNote(listId).first()!!.activeItems.single().id
        val noteDueAt = dueAt + 120_000L
        repository.setNoteReminder(listId, noteDueAt)
        repository.setItemReminder(itemId, dueAt)

        handler.handle(ReminderReceiver.ACTION_SNOOZE, listId, itemId, dueAt)

        val at = clock.millis() + 600_000L
        val note = repository.observeNote(listId).first()!!
        assertEquals(at, note.activeItems.single().reminderAt)
        assertEquals("Snoozing an item leaves the independent note reminder alone", noteDueAt, note.note.reminderAt)
        assertEquals(1, scheduler.scheduled.size)
        assertEquals(itemId, scheduler.scheduled.single().first.itemId)
        assertEquals(at, scheduler.scheduled.single().second)
    }

    @Test
    fun `mark done checks a checklist item and clears its exact reminder`() = runTest {
        val listId = repository.createChecklist("Chores", listOf("Take bins out"))
        val itemId = repository.observeNote(listId).first()!!.activeItems.single().id
        repository.setItemReminder(itemId, dueAt)

        handler.handle(ReminderReceiver.ACTION_MARK_DONE, listId, itemId, dueAt)

        val item = repository.observeNote(listId).first()!!.activeItems.single()
        assertEquals(1, repository.observeNotes().first().single().checkedCount)
        assertNull(item.reminderAt)
    }

    @Test
    fun `mark done clears an exact note reminder`() = runTest {
        val noteId = repository.createTextNote("Call Mum")
        repository.setNoteReminder(noteId, dueAt)

        handler.handle(ReminderReceiver.ACTION_MARK_DONE, noteId, null, dueAt)

        assertNull(repository.observeNote(noteId).first()!!.note.reminderAt)
    }

    @Test
    fun `old snooze cannot move a rescheduled reminder or cancel its alarm`() = runTest {
        val noteId = repository.createTextNote("Call Mum")
        val newDueAt = dueAt + 120_000L
        repository.setNoteReminder(noteId, dueAt)
        notifications.show(noteId, null, dueAt, "Call Mum", "Call Mum")
        repository.setNoteReminder(noteId, newDueAt)

        handler.handle(ReminderReceiver.ACTION_SNOOZE, noteId, null, dueAt)

        assertEquals(newDueAt, repository.observeNote(noteId).first()!!.note.reminderAt)
        assertTrue(scheduler.scheduled.isEmpty())
        assertTrue(scheduler.cancelled.isEmpty())
        assertEquals(1, NotificationManagerCompat.from(context).activeNotifications.size)
    }

    @Test
    fun `old mark done cannot check a rescheduled item or cancel its alarm`() = runTest {
        val listId = repository.createChecklist("Chores", listOf("Take bins out"))
        val itemId = repository.observeNote(listId).first()!!.activeItems.single().id
        val newDueAt = dueAt + 120_000L
        repository.setItemReminder(itemId, dueAt)
        notifications.show(listId, itemId, dueAt, "Take bins out", "Chores")
        repository.setItemReminder(itemId, newDueAt)

        handler.handle(ReminderReceiver.ACTION_MARK_DONE, listId, itemId, dueAt)

        val item = repository.observeNote(listId).first()!!.activeItems.single()
        assertEquals(newDueAt, item.reminderAt)
        assertFalse(item.checked)
        assertTrue(scheduler.cancelled.isEmpty())
        assertEquals(1, NotificationManagerCompat.from(context).activeNotifications.size)
    }

    @Test
    fun `both actions do nothing when their exact reminder was cleared`() = runTest {
        val noteId = repository.createTextNote("Call Mum")
        repository.setNoteReminder(noteId, dueAt)
        notifications.show(noteId, null, dueAt, "Call Mum", "Call Mum")
        repository.setNoteReminder(noteId, null)

        handler.handle(ReminderReceiver.ACTION_SNOOZE, noteId, null, dueAt)
        handler.handle(ReminderReceiver.ACTION_MARK_DONE, noteId, null, dueAt)

        assertNull(repository.observeNote(noteId).first()!!.note.reminderAt)
        assertTrue(scheduler.scheduled.isEmpty())
        assertTrue(scheduler.cancelled.isEmpty())
    }
}
