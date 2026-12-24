package com.crowleysimon.notes.ui.screens.list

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
import kotlinx.coroutines.launch
import kotlinx.coroutines.test.TestScope
import kotlinx.coroutines.test.advanceUntilIdle
import kotlinx.coroutines.test.runTest
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Before
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner

@OptIn(ExperimentalCoroutinesApi::class)
@RunWith(RobolectricTestRunner::class)
class ListViewModelTest {
    @get:Rule
    val mainDispatcherRule = MainDispatcherRule()

    private class MutableClock(
        private var current: Instant,
        private val zone: ZoneId,
    ) : Clock() {
        override fun getZone(): ZoneId = zone

        override fun withZone(zone: ZoneId): Clock = MutableClock(current, zone)

        override fun instant(): Instant = current

        fun advanceSeconds(seconds: Long) {
            current = current.plusSeconds(seconds)
        }
    }

    private lateinit var database: NotesDatabase
    private lateinit var repository: NotesRepository
    private lateinit var viewModel: ListViewModel

    private val clock = MutableClock(Instant.parse("2026-09-11T10:00:00Z"), ZoneId.of("UTC"))

    @Before
    fun setUp() {
        val context = ApplicationProvider.getApplicationContext<Context>()
        database = Room.inMemoryDatabaseBuilder(context, NotesDatabase::class.java)
            .allowMainThreadQueries()
            .setQueryExecutor { it.run() }
            .build()
        repository = NotesRepository(database.notesDao(), clock)
        viewModel = ListViewModel(
                repository,
                ReminderCleanup(repository, FakeReminderScheduler(), ReminderNotifications(context, repository)),
            )
    }

    @After
    fun tearDown() {
        database.close()
    }

    private fun TestScope.activate() {
        backgroundScope.launch { viewModel.notes.collect {} }
        backgroundScope.launch { viewModel.selectedIndex.collect {} }
    }

    @Test
    fun `selection follows the note when the list reorders`() = runTest {
        activate()
        val first = repository.createTextNote("First")
        clock.advanceSeconds(60)
        repository.createTextNote("Second")
        advanceUntilIdle()
        assertEquals(listOf("Second", "First"), viewModel.notes.value.map { it.title })

        viewModel.select(1)
        clock.advanceSeconds(60)
        repository.updateBody(first, "First updated")
        advanceUntilIdle()

        assertEquals(listOf("First updated", "Second"), viewModel.notes.value.map { it.title })
        assertEquals(0, viewModel.selectedIndex.value)
    }

    @Test
    fun `selection resets to the first note when the selected note is deleted`() = runTest {
        activate()
        repository.createTextNote("First")
        clock.advanceSeconds(60)
        val second = repository.createTextNote("Second")
        advanceUntilIdle()
        viewModel.select(1)
        assertEquals(1, viewModel.selectedIndex.value)

        repository.deleteNote(second)
        advanceUntilIdle()

        assertEquals(listOf("First"), viewModel.notes.value.map { it.title })
        assertEquals(0, viewModel.selectedIndex.value)
    }
}
