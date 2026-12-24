package com.crowleysimon.notes.ui.screens.more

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
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.test.advanceUntilIdle
import kotlinx.coroutines.test.runTest
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner

@OptIn(ExperimentalCoroutinesApi::class)
@RunWith(RobolectricTestRunner::class)
class MoreViewModelTest {
    @get:Rule
    val mainDispatcherRule = MainDispatcherRule()

    private lateinit var context: Context
    private lateinit var database: NotesDatabase
    private lateinit var repository: NotesRepository
    private lateinit var scheduler: FakeReminderScheduler
    private lateinit var viewModel: MoreViewModel

    private val clock = Clock.fixed(Instant.parse("2026-09-11T10:00:00Z"), ZoneId.of("UTC"))

    @Before
    fun setUp() {
        context = ApplicationProvider.getApplicationContext()
        grantPostNotifications()
        database = Room.inMemoryDatabaseBuilder(context, NotesDatabase::class.java)
            .allowMainThreadQueries()
            .setQueryExecutor { it.run() }
            .build()
        repository = NotesRepository(database.notesDao(), clock)
        scheduler = FakeReminderScheduler()
        viewModel = MoreViewModel(
            repository,
            ReminderCleanup(repository, scheduler, ReminderNotifications(context, repository)),
        )
    }

    @After
    fun tearDown() {
        database.close()
    }

    @Test
    fun `deleting a note cancels its alarm and posted notification`() = runTest {
        val noteId = repository.createTextNote("Call Mum")
        repository.setNoteReminder(noteId, clock.millis() + 60_000)
        ReminderNotifications(context, repository).show(noteId, null, clock.millis() + 60_000, "Call Mum", "Call Mum")

        viewModel.deleteNote(noteId)
        advanceUntilIdle()

        assertEquals(listOf(noteId), scheduler.cancelled.map { it.noteId })
        assertTrue(NotificationManagerCompat.from(context).activeNotifications.isEmpty())
        assertTrue(repository.observeNotes().first().isEmpty())
    }

    @Test
    fun `deleting an item cancels its alarm and notification`() = runTest {
        val listId = repository.createChecklist("Shopping", listOf("Milk"))
        val itemId = repository.observeNote(listId).first()!!.activeItems.single().id
        repository.setItemReminder(itemId, clock.millis() + 60_000)
        ReminderNotifications(context, repository).show(listId, itemId, clock.millis() + 60_000, "Milk", "Shopping")

        viewModel.deleteItem(listId, itemId)
        advanceUntilIdle()

        assertEquals(listOf(itemId), scheduler.cancelled.mapNotNull { it.itemId })
        assertTrue(NotificationManagerCompat.from(context).activeNotifications.isEmpty())
        assertTrue(repository.observeNote(listId).first()!!.activeItems.isEmpty())
    }

    @Test
    fun `deleting a checklist cancels item alarms and notifications`() = runTest {
        val listId = repository.createChecklist("Shopping", listOf("Milk"))
        val itemId = repository.observeNote(listId).first()!!.activeItems.single().id
        repository.setItemReminder(itemId, clock.millis() + 60_000)
        ReminderNotifications(context, repository).show(listId, itemId, clock.millis() + 60_000, "Milk", "Shopping")

        viewModel.deleteNote(listId)
        advanceUntilIdle()

        assertEquals(setOf(listId), scheduler.cancelled.map { it.noteId }.toSet())
        assertEquals(setOf(itemId), scheduler.cancelled.mapNotNull { it.itemId }.toSet())
        assertTrue(NotificationManagerCompat.from(context).activeNotifications.isEmpty())
        assertTrue(repository.observeNotes().first().isEmpty())
    }
}
