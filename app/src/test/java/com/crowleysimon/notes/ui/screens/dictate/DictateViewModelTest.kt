package com.crowleysimon.notes.ui.screens.dictate

import android.content.Context
import androidx.room.Room
import androidx.test.core.app.ApplicationProvider
import com.crowleysimon.notes.data.NotesDatabase
import com.crowleysimon.notes.data.NotesRepository
import com.crowleysimon.notes.reminders.ReminderCleanup
import com.crowleysimon.notes.reminders.ReminderNotifications
import com.crowleysimon.notes.testing.FakeReminderScheduler
import com.crowleysimon.notes.testing.FakeVoiceCapture
import com.crowleysimon.notes.testing.MainDispatcherRule
import com.crowleysimon.notes.voice.VoiceState
import java.time.Clock
import java.time.Instant
import java.time.ZoneId
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.test.runTest
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import androidx.lifecycle.SavedStateHandle

@RunWith(RobolectricTestRunner::class)
class DictateViewModelTest {
    @get:Rule
    val mainDispatcherRule = MainDispatcherRule()

    private lateinit var database: NotesDatabase
    private lateinit var repository: NotesRepository
    private lateinit var voice: FakeVoiceCapture
    private lateinit var scheduler: FakeReminderScheduler
    private lateinit var viewModel: DictateViewModel

    private val clock = Clock.fixed(Instant.parse("2026-09-11T10:00:00Z"), ZoneId.of("UTC"))

    @Before
    fun setUp() {
        val context = ApplicationProvider.getApplicationContext<Context>()
        database = Room.inMemoryDatabaseBuilder(context, NotesDatabase::class.java)
            .allowMainThreadQueries()
            .build()
        repository = NotesRepository(database.notesDao(), clock)
        voice = FakeVoiceCapture()
        scheduler = FakeReminderScheduler()
        viewModel = DictateViewModel(
            repository,
            voice,
            ReminderCleanup(repository, scheduler, ReminderNotifications(context, repository)),
            SavedStateHandle(),
        )
    }

    @After
    fun tearDown() {
        database.close()
    }

    @Test
    fun `stop and save stores the transcript as a new note`() = runTest {
        voice.emit("Call Mum about the shed")

        viewModel.stopAndSave(null)
        viewModel.mode.first { it is CaptureMode.Saved }

        val notes = repository.observeNotes().first()
        assertEquals(1, notes.size)
        assertEquals("Call Mum about the shed", notes[0].title)
        assertTrue(viewModel.mode.value is CaptureMode.Saved)
    }

    @Test
    fun `second stop while saving does not create a second note`() = runTest {
        voice.emit("One note only")

        viewModel.stopAndSave(null)
        viewModel.stopAndSave(null)
        viewModel.mode.first { it is CaptureMode.Saved }

        assertEquals(1, repository.observeNotes().first().size)
    }

    @Test
    fun `stop after a completed save does not create another note`() = runTest {
        voice.emit("One note only")
        viewModel.stopAndSave(null)
        viewModel.mode.first { it is CaptureMode.Saved }

        viewModel.stopAndSave(null)
        viewModel.stopAndSave(null)

        assertEquals(1, repository.observeNotes().first().size)
    }

    @Test
    fun `empty transcript does not create a note`() = runTest {
        voice.emit("   ")

        viewModel.stopAndSave(null)

        assertTrue(repository.observeNotes().first().isEmpty())
        // The stop ends capture instead of silently reopening the microphone.
        assertTrue(viewModel.mode.value !is CaptureMode.Listening)
    }

    @Test
    fun `stopping with no speech leaves the microphone off`() = runTest {
        voice.emit("   ")

        viewModel.stopAndSave(null)

        assertEquals(VoiceState.Idle, voice.state.value)
        assertEquals(0, voice.startCount)
    }

    @Test
    fun `undo deletes the saved note`() = runTest {
        voice.emit("Temporary")
        viewModel.stopAndSave(null)
        viewModel.mode.first { it is CaptureMode.Saved }

        viewModel.undo()
        viewModel.mode.first { it is CaptureMode.Listening }

        assertTrue(repository.observeNotes().first().isEmpty())
        assertEquals(CaptureMode.Listening, viewModel.mode.value)
    }

    @Test
    fun `undo restarts capture`() = runTest {
        voice.emit("Temporary")
        viewModel.stopAndSave(null)
        viewModel.mode.first { it is CaptureMode.Saved }

        viewModel.undo()
        viewModel.mode.first { it is CaptureMode.Listening }

        assertEquals(1, voice.startCount)
        assertEquals(VoiceState.Listening, voice.state.value)
    }

    @Test
    fun `append mode adds one item per utterance`() = runTest {
        val listId = repository.createChecklist("Shopping", listOf("Milk"))
        voice.emitUtterances("Eggs", "Bread")

        viewModel.stopAndSave(listId)
        viewModel.mode.first { it is CaptureMode.Saved }

        val items = repository.observeNote(listId).first()!!.activeItems
        assertEquals(listOf("Milk", "Eggs", "Bread"), items.map { it.text })
        val saved = viewModel.mode.value as CaptureMode.Saved
        assertEquals(items.drop(1).map { it.id }, saved.appendedItemIds)
    }

    @Test
    fun `undo removes all appended items`() = runTest {
        val listId = repository.createChecklist("Shopping", listOf("Milk"))
        voice.emitUtterances("Eggs", "Bread")
        viewModel.stopAndSave(listId)
        viewModel.mode.first { it is CaptureMode.Saved }

        viewModel.undo()
        viewModel.mode.first { it is CaptureMode.Listening }

        val items = repository.observeNote(listId).first()!!.activeItems
        assertEquals(listOf("Milk"), items.map { it.text })
    }

    @Test
    fun `undo of appended items cancels their alarms`() = runTest {
        val listId = repository.createChecklist("Shopping", listOf("Milk"))
        voice.emitUtterances("Eggs", "Bread")
        viewModel.stopAndSave(listId)
        val saved = viewModel.mode.first { it is CaptureMode.Saved } as CaptureMode.Saved
        saved.appendedItemIds.forEach { repository.setItemReminder(it, clock.millis() + 60_000) }

        viewModel.undo()
        viewModel.mode.first { it is CaptureMode.Listening }

        assertEquals(saved.appendedItemIds, scheduler.cancelled.map { it.itemId })
        assertEquals(listOf("Milk"), repository.observeNote(listId).first()!!.activeItems.map { it.text })
    }

    @Test
    fun `undo of a new note cancels its alarm`() = runTest {
        voice.emit("Temporary")
        viewModel.stopAndSave(null)
        val saved = viewModel.mode.first { it is CaptureMode.Saved } as CaptureMode.Saved
        repository.setNoteReminder(saved.noteId, clock.millis() + 60_000)

        viewModel.undo()
        viewModel.mode.first { it is CaptureMode.Listening }

        assertEquals(listOf(saved.noteId), scheduler.cancelled.map { it.noteId })
    }

    @Test
    fun `leaving while listening saves a non-blank transcript`() = runTest {
        voice.emit("Half a thought")

        viewModel.onLeave(null)

        viewModel.mode.first { it is CaptureMode.Saved }
        val notes = repository.observeNotes().first()
        assertEquals(1, notes.size)
        assertEquals("Half a thought", notes[0].title)
    }

    @Test
    fun `leaving while listening with no speech discards`() = runTest {
        viewModel.onLeave(null)

        assertTrue(repository.observeNotes().first().isEmpty())
        assertEquals("", voice.transcript.value)
        assertEquals(VoiceState.Idle, voice.state.value)
    }

    @Test
    fun `leaving after the typed fallback does not save a duplicate`() = runTest {
        voice.emit("Half a thought")
        val created = CompletableDeferred<Unit>()
        viewModel.createTypedNote { created.complete(Unit) }
        created.await()

        viewModel.onLeave(null)

        assertEquals(1, repository.observeNotes().first().size)
    }

    @Test
    fun `permission denial is reported`() = runTest {
        viewModel.onPermissionDenied()

        assertTrue(viewModel.permissionDenied.value)
    }

    @Test
    fun `typed fallback creates a note and opens it`() = runTest {
        voice.emit("Half a thought")
        val opened = CompletableDeferred<String>()

        viewModel.createTypedNote { opened.complete(it) }

        val noteId = opened.await()
        val notes = repository.observeNotes().first()
        assertEquals(1, notes.size)
        assertEquals(noteId, notes[0].id)
        assertEquals("Half a thought", notes[0].title)
    }
}
