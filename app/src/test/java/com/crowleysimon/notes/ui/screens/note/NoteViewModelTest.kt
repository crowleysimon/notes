package com.crowleysimon.notes.ui.screens.note

import android.content.Context
import androidx.room.Room
import androidx.test.core.app.ApplicationProvider
import com.crowleysimon.notes.data.NotesDatabase
import com.crowleysimon.notes.data.NotesRepository
import com.crowleysimon.notes.reminders.ReminderCleanup
import com.crowleysimon.notes.reminders.ReminderNotifications
import com.crowleysimon.notes.testing.FakeReminderScheduler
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
class NoteViewModelTest {
    @get:Rule
    val mainDispatcherRule = MainDispatcherRule()

    private lateinit var database: NotesDatabase
    private lateinit var repository: NotesRepository
    private lateinit var viewModel: NoteViewModel

    private val clock = Clock.fixed(Instant.parse("2026-09-11T10:00:00Z"), ZoneId.of("UTC"))

    @Before
    fun setUp() {
        val context = ApplicationProvider.getApplicationContext<Context>()
        database = Room.inMemoryDatabaseBuilder(context, NotesDatabase::class.java)
            .allowMainThreadQueries()
            .setQueryExecutor { it.run() }
            .build()
        repository = NotesRepository(database.notesDao(), clock)
        viewModel = NoteViewModel(
                repository,
                ReminderCleanup(repository, FakeReminderScheduler(), ReminderNotifications(context, repository)),
                clock,
            )
    }

    @After
    fun tearDown() {
        database.close()
    }

    @Test
    fun `leaving an empty checklist deletes it`() = runTest {
        val listId = repository.createChecklist("")

        viewModel.deleteIfEmptyChecklist(listId)
        advanceUntilIdle()

        assertTrue(repository.observeNotes().first().isEmpty())
    }

    @Test
    fun `leaving a checklist with items keeps it`() = runTest {
        val listId = repository.createChecklist("", listOf("Bins"))

        viewModel.deleteIfEmptyChecklist(listId)
        advanceUntilIdle()

        assertEquals(1, repository.observeNotes().first().size)
    }

    @Test
    fun `leaving a titled checklist keeps it`() = runTest {
        val listId = repository.createChecklist("Chores")

        viewModel.deleteIfEmptyChecklist(listId)
        advanceUntilIdle()

        assertEquals(1, repository.observeNotes().first().size)
    }
}
