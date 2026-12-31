package com.crowleysimon.notes.ui.screens.dictate

import android.Manifest
import android.app.Application
import android.content.Context
import androidx.activity.ComponentActivity
import androidx.compose.ui.input.InputMode
import androidx.compose.ui.input.key.Key
import androidx.compose.ui.test.ComposeUiTestConfig
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.assertIsNotSelected
import androidx.compose.ui.test.assertIsSelected
import androidx.compose.ui.test.junit4.v2.createAndroidComposeRule
import androidx.compose.ui.test.onAllNodesWithText
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.onRoot
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performKeyInput
import androidx.compose.ui.test.pressKey
import androidx.lifecycle.viewModelScope
import androidx.room.Room
import androidx.test.core.app.ApplicationProvider
import com.crowleysimon.notes.R
import com.crowleysimon.notes.data.NotesDao
import com.crowleysimon.notes.data.NotesDatabase
import com.crowleysimon.notes.data.NotesRepository
import com.crowleysimon.notes.reminders.ReminderCleanup
import com.crowleysimon.notes.reminders.ReminderNotifications
import com.crowleysimon.notes.testing.FakeReminderScheduler
import androidx.lifecycle.SavedStateHandle
import com.crowleysimon.notes.testing.FakeVoiceCapture
import java.time.Clock
import java.time.Instant
import java.time.ZoneId
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.awaitCancellation
import kotlinx.coroutines.cancel
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.runBlocking
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.Shadows.shadowOf

/**
 * A save that hangs or throws must never leave the screen stuck on "Saving…"
 * with no way out. The watchdog turns a hung write into the same retryable
 * state as a thrown one, and Back leaves that state instead of doing nothing.
 */
@RunWith(RobolectricTestRunner::class)
class DictateSaveFailureTest {
    @get:Rule
    val composeRule = createAndroidComposeRule<ComponentActivity>(
        ComposeUiTestConfig(inputMode = InputMode.Keyboard),
    )

    private val context: Context = ApplicationProvider.getApplicationContext()

    private lateinit var database: NotesDatabase
    private lateinit var dao: ControllableNotesDao
    private lateinit var repository: NotesRepository
    private lateinit var voice: FakeVoiceCapture
    private lateinit var viewModel: DictateViewModel
    private var backPresses = 0

    private val clock = Clock.fixed(Instant.parse("2026-09-11T10:00:00Z"), ZoneId.of("UTC"))

    @Before
    fun setUp() {
        shadowOf(context as Application).grantPermissions(Manifest.permission.RECORD_AUDIO)
        database = Room.inMemoryDatabaseBuilder(context, NotesDatabase::class.java)
            .allowMainThreadQueries()
            .setQueryExecutor { it.run() }
            .build()
        dao = ControllableNotesDao(database.notesDao())
        repository = NotesRepository(dao, clock)
        voice = FakeVoiceCapture()
        viewModel = DictateViewModel(
            repository,
            voice,
            ReminderCleanup(repository, FakeReminderScheduler(), ReminderNotifications(context, repository)),
            SavedStateHandle(),
        )
        backPresses = 0
    }

    @After
    fun tearDown() {
        viewModel.viewModelScope.cancel()
        org.robolectric.shadows.ShadowLooper.idleMainLooper()
        database.close()
    }

    private fun setScreen() {
        composeRule.setContent {
            DictateScreen(
                appendToNoteId = null,
                onDone = {},
                onOpenEdit = {},
                onBack = { backPresses++ },
                viewModel = viewModel,
            )
        }
    }

    private fun speak(text: String) {
        composeRule.runOnIdle { voice.emit(text) }
        composeRule.waitForIdle()
    }

    private fun stopAndSave(appendToNoteId: String? = null) {
        composeRule.runOnIdle { viewModel.stopAndSave(appendToNoteId) }
        composeRule.waitForIdle()
    }

    private fun pressBack() {
        composeRule.runOnUiThread { composeRule.activity.onBackPressedDispatcher.onBackPressed() }
        composeRule.waitForIdle()
    }

    private fun awaitSaveFailed(timeoutMillis: Long = 10_000) {
        try {
            composeRule.waitUntil(timeoutMillis = timeoutMillis) {
                org.robolectric.shadows.ShadowLooper.idleMainLooper()
                viewModel.mode.value is CaptureMode.SaveFailed &&
                    composeRule.onAllNodesWithText("Retry").fetchSemanticsNodes().isNotEmpty()
            }
            composeRule.waitForIdle()
        } catch (error: Throwable) {
            throw AssertionError("Expected SaveFailed/Retry, actual mode was ${viewModel.mode.value}", error)
        }
    }

    @Test
    fun `a hung save leaves Saving after the watchdog and Back waits for reconciliation`() {
        dao.writes = WriteBehaviour.Hang
        setScreen()
        speak("Hung note")
        stopAndSave()

        assertTrue("save should begin, was ${viewModel.mode.value}", viewModel.mode.value is CaptureMode.Saving)
        composeRule.onNodeWithText(context.getString(R.string.dictate_saving)).assertIsDisplayed()

        // The five-second watchdog is the only thing that fires here: the fake
        // DAO never returns, so without it the mode would stay Saving forever.
        composeRule.waitUntil(timeoutMillis = 8_000) {
            composeRule.onAllNodesWithText("Retry").fetchSemanticsNodes().isNotEmpty()
        }
        composeRule.waitForIdle()

        assertFalse("the watchdog must move off Saving", viewModel.mode.value is CaptureMode.Saving)
        composeRule.onNodeWithText("Retry").assertIsDisplayed()
        composeRule.onNodeWithText("Discard").assertIsDisplayed()

        // Back may not hide an unsettled write that can still commit.
        pressBack()

        assertEquals(0, backPresses)
        assertTrue("an unsettled write stays reconciling", (viewModel.mode.value as CaptureMode.SaveFailed).reconciling)
    }

    @Test
    fun `a throwing save leaves Saving and offers retry and discard`() {
        dao.writes = WriteBehaviour.ThrowOnce
        setScreen()
        speak("Throwing note")
        stopAndSave()
        awaitSaveFailed()

        assertFalse(viewModel.mode.value is CaptureMode.Saving)
        composeRule.onNodeWithText("Retry").assertIsDisplayed()
        composeRule.onNodeWithText("Discard").assertIsDisplayed()
    }

    @Test
    fun `failed save actions show a selected state and move it with the keypad`() {
        dao.writes = WriteBehaviour.ThrowOnce
        setScreen()
        speak("Choose carefully")
        stopAndSave()
        awaitSaveFailed()

        // Retry is the default, but Discard must be visibly its own action and
        // not a label lost on the primary container (1.24:1 in the dark scheme).
        composeRule.onNodeWithText("Retry").assertIsSelected()
        composeRule.onNodeWithText("Discard").assertIsNotSelected()

        composeRule.onRoot().performKeyInput { pressKey(Key.DirectionRight) }

        composeRule.onNodeWithText("Retry").assertIsNotSelected()
        composeRule.onNodeWithText("Discard").assertIsSelected()
    }

    @Test
    fun `retry after a failed save stores the note`() {
        dao.writes = WriteBehaviour.ThrowOnce
        setScreen()
        speak("Try again")
        stopAndSave()
        awaitSaveFailed()

        composeRule.onNodeWithText("Retry").performClick()
        composeRule.waitUntil(timeoutMillis = 5_000) {
            composeRule.onAllNodesWithText(context.getString(R.string.dictate_saved))
                .fetchSemanticsNodes().isNotEmpty()
        }

        val notes = runBlocking { repository.observeNotes().first() }
        assertEquals(1, notes.size)
        assertEquals("Try again", notes[0].title)
    }

    @Test
    fun `Back after a failed save closes the screen instead of doing nothing`() {
        dao.writes = WriteBehaviour.ThrowOnce
        setScreen()
        speak("Back me out")
        stopAndSave()
        awaitSaveFailed()

        composeRule.onNodeWithText("Retry").assertIsDisplayed()

        pressBack()

        // Back is navigation, not an implicit approval to erase a failed draft.
        assertEquals(1, backPresses)
        assertTrue(viewModel.mode.value is CaptureMode.SaveFailed)
    }

    @Test
    fun `Discard after a failed save closes the screen`() {
        dao.writes = WriteBehaviour.ThrowOnce
        setScreen()
        speak("Throw it away")
        stopAndSave()

        // The write runs off the main dispatcher, so the failed-save row can
        // arrive after stopAndSave's waitForIdle returns. Wait until the action
        // is actually queryable before clicking it.
        composeRule.waitUntil(timeoutMillis = 5_000) {
            composeRule.onAllNodesWithText("Discard").fetchSemanticsNodes().isNotEmpty()
        }
        composeRule.onNodeWithText("Discard").performClick()
        composeRule.waitForIdle()

        assertEquals(1, backPresses)
        assertTrue(viewModel.mode.value is CaptureMode.Listening)
    }

    @Test
    fun `a throwing typed note fallback leaves Saving and retry creates and opens it`() {
        dao.writes = WriteBehaviour.ThrowOnce
        val openedId = java.util.concurrent.atomic.AtomicReference<String?>(null)
        setScreen()
        speak("Typed fallback")
        composeRule.runOnIdle { viewModel.createTypedNote { openedId.set(it) } }
        awaitSaveFailed()

        assertTrue("throwing createTypedNote must land on SaveFailed", viewModel.mode.value is CaptureMode.SaveFailed)
        composeRule.onNodeWithText("Retry").assertIsDisplayed()

        composeRule.onNodeWithText("Retry").performClick()
        composeRule.waitUntil(timeoutMillis = 5_000) {
            org.robolectric.shadows.ShadowLooper.idleMainLooper()
            openedId.get() != null
        }

        val notes = runBlocking { repository.observeNotes().first() }
        assertEquals(1, notes.size)
        assertEquals(notes[0].id, openedId.get())
        assertEquals("Typed fallback", notes[0].title)
    }

    @Test
    fun `a hung typed note fallback leaves Saving after the watchdog and Back waits for reconciliation`() {
        dao.writes = WriteBehaviour.Hang
        setScreen()
        composeRule.runOnIdle { viewModel.createTypedNote { } }
        composeRule.waitForIdle()

        assertTrue("save should begin, was ${viewModel.mode.value}", viewModel.mode.value is CaptureMode.Saving)
        composeRule.waitUntil(timeoutMillis = 8_000) {
            composeRule.onAllNodesWithText("Retry").fetchSemanticsNodes().isNotEmpty()
        }
        composeRule.waitForIdle()

        assertTrue(viewModel.mode.value is CaptureMode.SaveFailed)
        pressBack()
        assertEquals(0, backPresses)
        assertTrue("an unsettled write stays reconciling", (viewModel.mode.value as CaptureMode.SaveFailed).reconciling)
    }

    @Test
    fun `a delayed committed save cannot be duplicated by Retry`() {
        val gate = CompletableDeferred<Unit>()
        dao.createGate = gate
        setScreen()
        speak("Exactly once after a delayed commit")
        stopAndSave()

        awaitSaveFailed()
        assertTrue("the original write must finish before Retry", (viewModel.mode.value as CaptureMode.SaveFailed).reconciling)
        viewModel.retrySave()
        assertTrue(repositoryNotesCount() == 0)

        gate.complete(Unit)
        composeRule.waitUntil(timeoutMillis = 2_000) {
            org.robolectric.shadows.ShadowLooper.idleMainLooper()
            viewModel.mode.value is CaptureMode.Saved
        }
        viewModel.retrySave()
        assertEquals(1, repositoryNotesCount())
    }

    @Test
    fun `Discard waits for a late committed append and keeps Saved reachable`() {
        val note = runBlocking { repository.createTextNote("Commit before discard") }
        val gate = CompletableDeferred<Unit>()
        dao.appendGate = gate
        setScreen()
        speak("unduplicated utterance")
        stopAndSave(note)
        awaitSaveFailed()
        assertTrue((viewModel.mode.value as CaptureMode.SaveFailed).reconciling)

        composeRule.onNodeWithText("Discard").performClick()
        composeRule.waitForIdle()
        assertEquals(0, backPresses)
        // Retry must remain single-flight while the uncertain append is unresolved.
        viewModel.retrySave()
        assertTrue(repositoryNotesCount() == 1)
        gate.complete(Unit)
        composeRule.waitUntil(timeoutMillis = 5_000) {
            org.robolectric.shadows.ShadowLooper.idleMainLooper()
            viewModel.mode.value is CaptureMode.Saved
        }
        assertEquals(0, backPresses)
        assertTrue(viewModel.mode.value is CaptureMode.Saved)
        assertEquals(1, repositoryItemCount(note))
        viewModel.retrySave()
        assertEquals(1, repositoryItemCount(note))
    }

    @Test
    fun `Discard navigates only after a late append definitely fails`() {
        val note = runBlocking { repository.createTextNote("Fail before discard") }
        val gate = CompletableDeferred<Unit>()
        dao.appendGate = gate
        dao.writes = WriteBehaviour.ThrowOnce
        setScreen()
        speak("not committed")
        stopAndSave(note)
        awaitSaveFailed()
        composeRule.onNodeWithText("Discard").performClick()
        composeRule.waitForIdle()
        assertEquals(0, backPresses)
        gate.complete(Unit)
        composeRule.waitUntil(timeoutMillis = 5_000) { backPresses == 1 }
        assertTrue(viewModel.mode.value is CaptureMode.Listening)
        assertEquals(0, repositoryItemCount(note))
    }

    @Test
    fun `Back waits for a late committed create and keeps Saved reachable`() {
        val gate = CompletableDeferred<Unit>()
        dao.createGate = gate
        setScreen()
        speak("Commit before Back")
        stopAndSave()
        awaitSaveFailed()

        pressBack()
        assertEquals(0, backPresses)
        gate.complete(Unit)
        composeRule.waitUntil(timeoutMillis = 5_000) {
            org.robolectric.shadows.ShadowLooper.idleMainLooper()
            viewModel.mode.value is CaptureMode.Saved
        }

        assertEquals(0, backPresses)
        assertEquals(1, repositoryNotesCount())
        viewModel.retrySave()
        assertEquals(1, repositoryNotesCount())
    }

    @Test
    fun `Back navigates after a late definite failure and retains the draft`() {
        val gate = CompletableDeferred<Unit>()
        dao.createGate = gate
        dao.writes = WriteBehaviour.ThrowOnce
        setScreen()
        speak("Draft retained after Back")
        stopAndSave()
        awaitSaveFailed()

        pressBack()
        assertEquals(0, backPresses)
        gate.complete(Unit)
        composeRule.waitUntil(timeoutMillis = 5_000) { backPresses == 1 }

        val failed = viewModel.mode.value as CaptureMode.SaveFailed
        assertEquals("Draft retained after Back", failed.text)
        assertFalse(failed.reconciling)
        assertEquals(0, repositoryNotesCount())
    }

    private fun repositoryItemCount(noteId: String): Int =
        runBlocking { repository.getNote(noteId)!!.activeItems.size }

    private fun repositoryNotesCount(): Int = runBlocking { repository.observeNotes().first().size }

    private enum class WriteBehaviour { Delegate, Hang, ThrowOnce }

    /**
     * Wraps the real Room DAO so the repository and every query stay real; only
     * the note write is made to hang or fail, which is where the save can wedge.
     */
    private class ControllableNotesDao(
        private val delegate: NotesDao,
    ) : NotesDao by delegate {
        var writes = WriteBehaviour.Delegate
        var createGate: CompletableDeferred<Unit>? = null
        var appendGate: CompletableDeferred<Unit>? = null

        override suspend fun addChecklistItems(noteId: String, texts: List<String>, updatedAt: Long, operationId: String): List<String> {
            appendGate?.await()
            when (writes) {
                WriteBehaviour.Delegate -> return delegate.addChecklistItems(noteId, texts, updatedAt, operationId)
                WriteBehaviour.Hang -> awaitCancellation()
                WriteBehaviour.ThrowOnce -> {
                    writes = WriteBehaviour.Delegate
                    throw IllegalStateException("simulated append failure")
                }
            }
            return emptyList()
        }

        override suspend fun createTextNote(
            id: String,
            body: String,
            createdAt: Long,
            updatedAt: Long,
            operationId: String,
        ): String {
            createGate?.await()
            when (writes) {
                WriteBehaviour.Delegate -> return delegate.createTextNote(id, body, createdAt, updatedAt, operationId)
                WriteBehaviour.Hang -> awaitCancellation()
                WriteBehaviour.ThrowOnce -> {
                    writes = WriteBehaviour.Delegate
                    throw IllegalStateException("simulated write failure")
                }
            }
        }
    }
}
