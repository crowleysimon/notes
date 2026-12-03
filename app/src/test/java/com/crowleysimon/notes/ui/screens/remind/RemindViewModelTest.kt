package com.crowleysimon.notes.ui.screens.remind

import android.content.Context
import androidx.datastore.preferences.core.PreferenceDataStoreFactory
import androidx.room.Room
import androidx.test.core.app.ApplicationProvider
import com.crowleysimon.notes.data.NotesDatabase
import com.crowleysimon.notes.data.NotesRepository
import com.crowleysimon.notes.reminders.ReminderPreset
import com.crowleysimon.notes.settings.SettingsStore
import com.crowleysimon.notes.testing.FakeReminderScheduler
import com.crowleysimon.notes.testing.MainDispatcherRule
import java.io.File
import java.time.Clock
import java.time.Instant
import java.time.ZoneId
import java.time.ZonedDateTime
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.test.runTest
import kotlinx.coroutines.withTimeout
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner

@RunWith(RobolectricTestRunner::class)
class RemindViewModelTest {
    @get:Rule
    val mainDispatcherRule = MainDispatcherRule()

    private lateinit var database: NotesDatabase
    private lateinit var repository: NotesRepository
    private lateinit var scheduler: FakeReminderScheduler
    private lateinit var viewModel: RemindViewModel

    private val settingsScope = CoroutineScope(SupervisorJob() + Dispatchers.IO)

    private val clock = Clock.fixed(Instant.parse("2026-09-11T10:00:00Z"), ZoneId.of("UTC"))

    @Before
    fun setUp() {
        val context = ApplicationProvider.getApplicationContext<Context>()
        File(context.cacheDir, "settings.preferences_pb").delete()
        database = Room.inMemoryDatabaseBuilder(context, NotesDatabase::class.java)
            .allowMainThreadQueries()
            .setQueryExecutor { it.run() }
            .build()
        repository = NotesRepository(database.notesDao(), clock)
        scheduler = FakeReminderScheduler()
        viewModel = RemindViewModel(
            repository,
            scheduler,
            clock,
            SettingsStore(
                PreferenceDataStoreFactory.create(scope = settingsScope) {
                    File(context.cacheDir, "settings.preferences_pb")
                },
            ),
        )
    }

    @After
    fun tearDown() {
        database.close()
        settingsScope.cancel()
        val context = ApplicationProvider.getApplicationContext<Context>()
        File(context.cacheDir, "settings.preferences_pb").delete()
    }

    @Test
    fun `applying a preset stores and schedules the reminder`() = runTest {
        val noteId = repository.createTextNote("Call Mum")
        val expected = ReminderPreset.Tonight
            .resolve(ZonedDateTime.now(clock))!!
            .toInstant()
            .toEpochMilli()

        viewModel.applyPreset(noteId, null, ReminderPreset.Tonight)

        assertEquals(expected, repository.observeNote(noteId).first()!!.note.reminderAt)
        assertEquals(1, scheduler.scheduled.size)
        assertEquals(expected, scheduler.scheduled.single().second)
    }

    /**
     * The "Pick date & time" preset hands the picker's fields straight to this, and it
     * is the only part of that path that is app logic rather than platform UI — so
     * without a test the chosen date and time could be off by a month, a day or the
     * timezone, and the alarm would land at the wrong moment with nothing to fail.
     *
     * The month is 1-based here (the picker reports it that way) and the zone is the
     * injected clock's, so the assertion pins both conversions.
     */
    @Test
    fun `a custom date and time is stored and scheduled at that instant`() = runTest {
        val noteId = repository.createTextNote("Call Mum")
        val expected = ZonedDateTime.of(2026, 12, 24, 18, 30, 0, 0, clock.zone)
            .toInstant()
            .toEpochMilli()

        viewModel.applyCustom(noteId, null, 2026, 12, 24, 18, 30)

        assertEquals(expected, repository.observeNote(noteId).first()!!.note.reminderAt)
        assertEquals(1, scheduler.scheduled.size)
        assertEquals(expected, scheduler.scheduled.single().second)
    }

    /** The same, for a checklist item: the custom time lands on the item, not the note. */
    @Test
    fun `a custom date and time for an item leaves the note alone`() = runTest {
        val listId = repository.createChecklist("Chores", listOf("Take bins out"))
        val itemId = repository.observeNote(listId).first()!!.activeItems.single().id
        val expected = ZonedDateTime.of(2026, 1, 2, 7, 5, 0, 0, clock.zone)
            .toInstant()
            .toEpochMilli()

        viewModel.applyCustom(listId, itemId, 2026, 1, 2, 7, 5)

        val stored = repository.observeNote(listId).first()!!
        assertNull(stored.note.reminderAt)
        assertEquals(expected, stored.items.single().reminderAt)
        assertEquals(itemId, scheduler.scheduled.single().first.itemId)
    }

    @Test
    fun `item preset schedules an item target`() = runTest {
        val listId = repository.createChecklist("Chores", listOf("Take bins out"))
        val itemId = repository.observeNote(listId).first()!!.activeItems.single().id

        viewModel.applyPreset(listId, itemId, ReminderPreset.InOneHour)

        assertEquals(1, scheduler.scheduled.size)
        assertEquals(itemId, scheduler.scheduled.single().first.itemId)
    }

    @Test
    fun `clearing a reminder cancels the alarm`() = runTest {
        val noteId = repository.createTextNote("Call Mum")
        viewModel.applyPreset(noteId, null, ReminderPreset.InOneHour)

        viewModel.clearReminder(noteId, null)

        assertNull(repository.observeNote(noteId).first()!!.note.reminderAt)
        assertEquals(1, scheduler.cancelled.size)
    }

    @Test
    fun `current reminder follows the selected target`() = runTest {
        val listId = repository.createChecklist("Shopping", listOf("Milk"))
        val itemId = repository.observeNote(listId).first()!!.activeItems.single().id
        val at = clock.millis() + 60_000
        repository.setItemReminder(itemId, at)

        assertEquals(at, viewModel.currentReminder(listId, itemId).first())
        assertNull(viewModel.currentReminder(listId, null).first())
    }

    /**
     * runBlocking, not runTest: the assertion waits on a DataStore write that lands on
     * a real IO dispatcher, and runTest's virtual clock cannot advance a real
     * dispatcher, so the wait would trip runTest's one-minute real-time guard under
     * load (the pattern `SettingsViewModelTest` documents). The wait is bounded so a
     * write that never lands fails rather than hanging the suite.
     */
    @Test
    fun `marking the exact alarm hint persists it`() = runBlocking {
        assertFalse(viewModel.exactAlarmHintShown.value)
        viewModel.markExactAlarmHintShown()
        assertTrue(
            "the hint must be persisted, not just held in memory",
            withTimeout(5_000) { viewModel.exactAlarmHintShown.first { it } },
        )
    }
}
