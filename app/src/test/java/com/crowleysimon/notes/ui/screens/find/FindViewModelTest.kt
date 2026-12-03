package com.crowleysimon.notes.ui.screens.find

import android.content.Context
import androidx.room.Room
import androidx.test.core.app.ApplicationProvider
import com.crowleysimon.notes.data.NotesDatabase
import com.crowleysimon.notes.data.NotesRepository
import com.crowleysimon.notes.testing.MainDispatcherRule
import java.time.Clock
import java.time.Instant
import java.time.ZoneId
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.launch
import kotlinx.coroutines.test.UnconfinedTestDispatcher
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
class FindViewModelTest {
    @get:Rule
    val mainDispatcherRule = MainDispatcherRule(UnconfinedTestDispatcher())

    private lateinit var database: NotesDatabase
    private lateinit var repository: NotesRepository
    private lateinit var viewModel: FindViewModel

    @Before
    fun setUp() {
        val context = ApplicationProvider.getApplicationContext<Context>()
        database = Room.inMemoryDatabaseBuilder(context, NotesDatabase::class.java)
            .allowMainThreadQueries()
            .setQueryExecutor { it.run() }
            .build()
        repository = NotesRepository(
            database.notesDao(),
            Clock.fixed(Instant.parse("2026-09-11T10:00:00Z"), ZoneId.of("UTC")),
        )
        viewModel = FindViewModel(repository)
    }

    @After
    fun tearDown() {
        database.close()
    }

    @Test
    fun `query filters notes by text`() = runTest {
        repository.createTextNote("Wifi password is hunter2")
        repository.createTextNote("Shopping list")
        val collectJob = launch { viewModel.results.collect {} }
        advanceUntilIdle()

        viewModel.setQuery("hunter")
        advanceUntilIdle()

        assertEquals(1, viewModel.results.value.size)
        assertEquals("Wifi password is hunter2", viewModel.results.value[0].title)
        collectJob.cancel()
    }

    @Test
    fun `blank query returns no results`() = runTest {
        repository.createTextNote("Wifi password is hunter2")
        val collectJob = launch { viewModel.results.collect {} }
        advanceUntilIdle()

        viewModel.setQuery("")
        advanceUntilIdle()

        assertEquals(0, viewModel.results.value.size)
        collectJob.cancel()
    }
}
