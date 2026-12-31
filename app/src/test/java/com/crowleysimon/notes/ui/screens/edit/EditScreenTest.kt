package com.crowleysimon.notes.ui.screens.edit

import android.content.Context
import androidx.compose.ui.input.InputMode
import androidx.compose.ui.input.key.Key
import androidx.compose.ui.semantics.SemanticsProperties
import androidx.compose.ui.test.ComposeUiTestConfig
import androidx.compose.ui.test.assert
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.assertIsFocused
import androidx.compose.ui.test.assertIsSelected
import androidx.compose.ui.test.assertTextEquals
import androidx.compose.ui.test.hasAnyAncestor
import androidx.compose.ui.test.hasSetTextAction
import androidx.compose.ui.test.hasTestTag
import androidx.compose.ui.test.junit4.v2.createComposeRule
import androidx.compose.ui.test.onAllNodesWithText
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.onRoot
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performImeAction
import androidx.compose.ui.test.performKeyInput
import androidx.compose.ui.test.performTextClearance
import androidx.compose.ui.test.performTextInput
import androidx.compose.ui.test.performTextReplacement
import androidx.compose.ui.test.pressKey
import androidx.compose.ui.text.TextRange
import androidx.lifecycle.SavedStateHandle
import androidx.lifecycle.viewModelScope
import androidx.room.Room
import androidx.test.core.app.ApplicationProvider
import com.crowleysimon.notes.R
import com.crowleysimon.notes.data.NoteWithItems
import com.crowleysimon.notes.data.NotesDao
import com.crowleysimon.notes.data.NotesDatabase
import com.crowleysimon.notes.data.NotesRepository
import com.crowleysimon.notes.reminders.ReminderCleanup
import com.crowleysimon.notes.reminders.ReminderNotifications
import com.crowleysimon.notes.testing.FakeReminderScheduler
import com.crowleysimon.notes.testing.holdDigitsInOrder
import com.crowleysimon.notes.testing.pressDigitsInOrder
import com.crowleysimon.notes.ui.nav.AppController
import com.crowleysimon.notes.ui.nav.Navigator
import java.time.Clock
import java.time.Instant
import java.time.ZoneId
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.Job
import kotlinx.coroutines.cancel
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.emitAll
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.flow
import kotlinx.coroutines.runBlocking
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Before
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

/**
 * EditScreen is where a user changes a note, and nothing rendered it directly: the
 * body, the item variant of the title and the save hint all had no coverage.
 *
 * Keyboard input mode is load-bearing, as in HintBarFocusTest: the Save row is a
 * `clickable`, whose `Focusability.SystemDefined` only grants focus outside touch
 * mode. A real D-pad press leaves touch mode before the app sees the key, so the
 * harness has to model that for the Down-to-Save path to be testable.
 */
@RunWith(RobolectricTestRunner::class)
class EditScreenTest {
    @get:Rule
    val composeRule = createComposeRule(ComposeUiTestConfig(inputMode = InputMode.Keyboard))

    private val context: Context = ApplicationProvider.getApplicationContext()

    private lateinit var database: NotesDatabase
    private lateinit var repository: NotesRepository
    private lateinit var controller: AppController
    private lateinit var viewModel: EditViewModel
    private val viewModels = mutableListOf<EditViewModel>()

    private var closed = 0

    private val clock = Clock.fixed(Instant.parse("2026-09-11T10:00:00Z"), ZoneId.of("UTC"))

    private fun str(id: Int) = context.getString(id)

    @Before
    fun setUp() {
        database = Room.inMemoryDatabaseBuilder(context, NotesDatabase::class.java)
            .allowMainThreadQueries()
            .setQueryExecutor { it.run() }
            .build()
        repository = NotesRepository(database.notesDao(), clock)
        controller = AppController(Navigator())
        viewModel = EditViewModel(
            repository,
            ReminderCleanup(repository, FakeReminderScheduler(), ReminderNotifications(context, repository)),
            SavedStateHandle(),
        ).also { viewModels += it }
    }

    @After
    fun tearDown() {
        runBlocking {
            viewModels.forEach { vm ->
                vm.viewModelScope.cancel()
                vm.viewModelScope.coroutineContext[Job]?.join()
            }
        }
        database.close()
    }

    private fun setScreen(
        noteId: String,
        itemId: String? = null,
        newItem: Boolean = false,
        editViewModel: EditViewModel = viewModel,
    ) {
        closed = 0
        composeRule.setContent {
            EditScreen(
                noteId = noteId,
                itemId = itemId,
                controller = controller,
                onClose = { closed++ },
                newItem = newItem,
                viewModel = editViewModel,
            )
        }
    }

    /**
     * Holds back the note flow's first emission, so a test can act while the
     * editor still considers the note unloaded.
     */
    private class GatedObserveDao(
        private val delegate: NotesDao,
        private val gate: CompletableDeferred<Unit>,
    ) : NotesDao by delegate {
        override fun observeNote(id: String): Flow<NoteWithItems?> = flow {
            gate.await()
            emitAll(delegate.observeNote(id))
        }
    }

    private fun awaitText(text: String) {
        composeRule.waitUntil(timeoutMillis = 5_000) {
            composeRule.onAllNodesWithText(text).fetchSemanticsNodes().isNotEmpty()
        }
    }

    @Test
    fun `a note opens with its body in the field and the keyboard holds the shortcuts`() {
        val noteId = runBlocking { repository.createTextNote("Call Mum about the shed") }
        setScreen(noteId)

        awaitText("Call Mum about the shed")
        composeRule.onNodeWithText(str(R.string.title_edit)).assertIsDisplayed()
        composeRule.onNodeWithText(str(R.string.common_save)).assertIsDisplayed()
        // A soft keyboard is up, so the Call/Star/Pound shortcuts must not fire.
        composeRule.runOnIdle { assertFalse(controller.hardwareShortcutsEnabled) }
    }

    /**
     * "Type instead" opens this screen on an empty note. The field held focus
     * but drew no container and no hint, so the page read as blank white. It
     * now sits in the shared FocusableRow focus ring and shows a muted
     * placeholder until the first character replaces it.
     */
    @Test
    fun anEmptyNoteShowsAPlaceholderInsideTheFocusedFieldContainerUntilTyping() {
        val noteId = runBlocking { repository.createTextNote("") }
        setScreen(noteId)

        // A literal, not R.string, so the test still compiles when the
        // production string addition is reverted for the failure proof.
        composeRule.waitUntil(timeoutMillis = 5_000) {
            composeRule.onAllNodesWithText("Note").fetchSemanticsNodes().isNotEmpty()
        }
        val field = composeRule.onNode(hasSetTextAction())
        field.assertIsFocused()
        composeRule.onNodeWithText("Note").assertIsDisplayed()

        // The field must live inside the focus-ring container, not merely have
        // a placeholder rendered somewhere beside it.
        composeRule.onNodeWithTag("edit-field-container").assertIsSelected()
        field.assert(hasAnyAncestor(hasTestTag("edit-field-container")))

        field.performTextInput("Milk")
        composeRule.onNodeWithText("Note").assertDoesNotExist()
        field.assertTextEquals("Milk")
    }

    /**
     * A T9 IME remaps the keypad to letters, so "2026" becomes words before
     * the field sees it. The editor consumes each number key and types the
     * literal digit itself; a held digit sends repeats that must append once.
     *
     * The mapping is pinned through the real field rather than a direct call
     * to `literalDigit`: the proof runner reverts the production change and
     * recompiles these tests, so a test naming the new function would fail to
     * build before it could fail as a test.
     */
    @Test
    fun keypadDigitsTypeLiterallyInTheEditorAndAHeldDigitAppendsOnce() {
        val noteId = runBlocking { repository.createTextNote("") }
        setScreen(noteId)
        composeRule.waitUntil(timeoutMillis = 5_000) {
            composeRule.onAllNodesWithText("Note").fetchSemanticsNodes().isNotEmpty()
        }
        val field = composeRule.onNode(hasSetTextAction())

        composeRule.pressDigitsInOrder()
        field.assertTextEquals("0123456789")

        // The platform's own typed-key handling repeats for a held key, so
        // without consuming the repeats the field would hold one digit per
        // repeat instead of one per key.
        field.performTextClearance()
        composeRule.holdDigitsInOrder()
        field.assertTextEquals("0123456789")
    }

    @Test
    fun `the hint bar promises Down to save and Back to erase while the field holds focus`() {
        val noteId = runBlocking { repository.createTextNote("Old body") }
        setScreen(noteId)
        awaitText("Old body")

        // The TT9 IME owns Back — it backspaces — and it keeps OK for the line
        // break, so while the caret is in the field the bar promises the one
        // key that hands focus to Save and names Back for what it really does.
        // The old `▲` claim is gone: Up never reached Save on the handset.
        composeRule.onNodeWithText("Down").assertIsDisplayed()
        composeRule.onNodeWithText(str(R.string.hint_erase)).assertIsDisplayed()
        composeRule.onNodeWithText("Close").assertDoesNotExist()
        composeRule.onNodeWithText("▲").assertDoesNotExist()
    }

    @Test
    fun `the hint bar hides once Save has focus`() {
        val noteId = runBlocking { repository.createTextNote("Old body") }
        setScreen(noteId)
        awaitText("Old body")

        composeRule.onRoot().performKeyInput { pressKey(Key.DirectionDown) }
        composeRule.onNodeWithTag("edit-save").assertIsFocused()

        // Focus leaving the field drops the IME; the focused Save row is
        // self-evident, so the hint bar hides rather than stating OK/Back.
        composeRule.onNodeWithTag("hint-bar").assertDoesNotExist()
        composeRule.onNodeWithText("Down").assertDoesNotExist()
        composeRule.onNodeWithText(str(R.string.hint_erase)).assertDoesNotExist()
    }

    /**
     * The keypad path out of the field. The TT9 IME swallows Up (it never
     * reached Save on the handset) and eats hardware Back as backspace
     * (probe shots 0002/0003), so Down is the way out — the same key Podcasts'
     * AddUrl screen hands focus to its action row with. Down must focus Save,
     * and OK on it must run the same save as the touch path.
     */
    @Test
    fun `Down from the field focuses Save and OK commits the typed body and closes`() {
        val noteId = runBlocking { repository.createTextNote("Old body") }
        setScreen(noteId)
        awaitText("Old body")

        val field = composeRule.onNode(hasSetTextAction())
        field.performTextReplacement("alpha")
        field.assertIsFocused()

        composeRule.onRoot().performKeyInput { pressKey(Key.DirectionDown) }

        composeRule.onNodeWithTag("edit-save").assertIsFocused()
        composeRule.onRoot().performKeyInput { pressKey(Key.DirectionCenter) }

        composeRule.waitUntil(timeoutMillis = 5_000) { closed == 1 }
        assertEquals("alpha", runBlocking { repository.observeNote(noteId).first() }!!.note.body)
    }

    /**
     * A physical T9 handset turns OK into an IME editor action while the field
     * owns focus, so the field never sees a raw KeyEvent. The Done action must
     * run the same save the Save row does instead of being dropped on device.
     */
    @Test
    fun imeDoneSavesTheTypedBodyAndCloses() {
        val noteId = runBlocking { repository.createTextNote("Old body") }
        setScreen(noteId)
        awaitText("Old body")

        val field = composeRule.onNode(hasSetTextAction())
        field.performTextReplacement("alpha")
        field.performImeAction()

        composeRule.waitUntil(timeoutMillis = 5_000) { closed == 1 }
        assertEquals("alpha", runBlocking { repository.observeNote(noteId).first() }!!.note.body)
    }

    /**
     * The Back hint is documentation, not decoration: the IME swallows the
     * real Back key, so the tappable hint is the only Back a touch user gets
     * while the field holds focus (family §1) and it has to do what it says.
     */
    @Test
    @Config(qualifiers = "w360dp-h800dp")
    fun `the Back Erase hint drops the last character from the field`() {
        val noteId = runBlocking { repository.createTextNote("Old body") }
        setScreen(noteId)
        awaitText("Old body")

        composeRule.onNodeWithText(str(R.string.hint_erase)).performClick()

        composeRule.onNode(hasSetTextAction()).assertTextEquals("Old bod")
        composeRule.runOnIdle { assertEquals(0, closed) }
    }

    /**
     * The rule is "Back Erase while text remains": on an empty note there is
     * nothing to erase, so the bar must not offer a tap that does nothing
     * (family §1 — no dead hints). The hint appears with the first character
     * and still drops exactly one.
     */
    @Test
    @Config(qualifiers = "w360dp-h800dp")
    fun `the Back Erase hint appears only once text remains and drops one character`() {
        val noteId = runBlocking { repository.createTextNote("") }
        setScreen(noteId)

        composeRule.waitUntil(timeoutMillis = 5_000) {
            composeRule.onAllNodesWithText("Down").fetchSemanticsNodes().isNotEmpty()
        }
        composeRule.onNodeWithText(str(R.string.hint_erase)).assertDoesNotExist()

        val field = composeRule.onNode(hasSetTextAction())
        field.performTextInput("ab")
        field.assertTextEquals("ab")

        composeRule.onNodeWithText(str(R.string.hint_erase)).assertIsDisplayed()
        composeRule.onNodeWithText(str(R.string.hint_erase)).performClick()

        field.assertTextEquals("a")
        composeRule.runOnIdle { assertEquals(0, closed) }
    }

    /**
     * The editor used to keep only the String, so the field rebuilt its
     * selection with the text: a seeded note opened with the caret at 0, and
     * Down from Save came back to a field whose next key spliced in front of
     * the body. The draft now carries its TextFieldValue selection, and a
     * loaded note seeds the caret at the end.
     */
    @Test
    fun `returning from Save keeps the caret at the end of the typed body`() {
        val noteId = runBlocking { repository.createTextNote("Old body") }
        setScreen(noteId)
        awaitText("Old body")

        val field = composeRule.onNode(hasSetTextAction())
        field.assertTextEquals("Old body")
        assertEquals(
            TextRange("Old body".length),
            field.fetchSemanticsNode().config[SemanticsProperties.TextSelectionRange],
        )

        field.performTextClearance()
        field.performTextInput("alpha")
        field.assertTextEquals("alpha")

        composeRule.onRoot().performKeyInput { pressKey(Key.DirectionDown) }
        composeRule.onNodeWithTag("edit-save").assertIsFocused()
        composeRule.onRoot().performKeyInput { pressKey(Key.DirectionDown) }

        field.assertIsFocused()
        field.performTextInput("bravo")
        field.assertTextEquals("alphabravo")
        assertEquals(
            TextRange("alphabravo".length),
            field.fetchSemanticsNode().config[SemanticsProperties.TextSelectionRange],
        )
    }

    @Test
    fun `saving writes the edited body back and closes`() {
        val noteId = runBlocking { repository.createTextNote("Old body") }
        setScreen(noteId)
        awaitText("Old body")

        composeRule.onNodeWithText("Old body").performTextReplacement("New body")
        composeRule.onNodeWithText(str(R.string.common_save)).performClick()

        composeRule.waitUntil(timeoutMillis = 5_000) { closed == 1 }
        assertEquals("New body", runBlocking { repository.observeNote(noteId).first() }!!.note.body)
    }

    @Test
    fun `editing a checklist item titles the screen for the item`() {
        val listId = runBlocking { repository.createChecklist("Shopping", listOf("Eggz")) }
        val itemId = runBlocking { repository.observeNote(listId).first()!! }
            .activeItems.single().id
        setScreen(listId, itemId)

        awaitText("Eggz")
        composeRule.onNodeWithText(str(R.string.title_edit_item)).assertIsDisplayed()
        // The item text, not the checklist title, is what is being edited.
        composeRule.onNodeWithText(str(R.string.title_edit)).assertDoesNotExist()

        composeRule.onNodeWithText("Eggz").performTextReplacement("Eggs")
        composeRule.onNodeWithText(str(R.string.common_save)).performClick()

        composeRule.waitUntil(timeoutMillis = 5_000) { closed == 1 }
        assertEquals(
            listOf("Eggs"),
            runBlocking { repository.observeNote(listId).first()!! }.activeItems.map { it.text },
        )
    }

    /**
     * Room's flow starts as null, which also means "deleted". Save tapped
     * before the first emission used to treat the still-empty field as a
     * blank edit of an existing note and delete it (or wipe its body). The
     * editor now waits for the note to load before trusting a null
     * observation.
     */
    @Test
    fun `saving before the note loads leaves the stored note untouched`() {
        val noteId = runBlocking { repository.createTextNote("Stored body") }
        val gate = CompletableDeferred<Unit>()
        val loadingRepository = NotesRepository(GatedObserveDao(database.notesDao(), gate), clock)
        val loadingViewModel = EditViewModel(
            loadingRepository,
            ReminderCleanup(loadingRepository, FakeReminderScheduler(), ReminderNotifications(context, loadingRepository)),
            SavedStateHandle(),
        ).also { viewModels += it }
        setScreen(noteId, editViewModel = loadingViewModel)

        // The screen is up, but the note has not emitted: the field is still
        // empty and shows its placeholder, not the stored body.
        awaitText(str(R.string.title_edit))
        composeRule.onNodeWithText("Stored body").assertDoesNotExist()
        composeRule.onNodeWithText("Note").assertIsDisplayed()

        composeRule.onNodeWithText(str(R.string.common_save)).performClick()

        // Nothing was written: the stored body survives and the note exists.
        composeRule.waitUntil(timeoutMillis = 5_000) { closed == 1 }
        assertEquals(
            "Stored body",
            runBlocking { repository.getNote(noteId) }!!.note.body,
        )

        gate.complete(Unit)
    }

    /**
     * A checklist deleted while its Add item editor is open leaves the typed
     * item with nowhere to go. Saving must not pop as if it saved: the draft
     * stays in the field, the editor stays open, and the failure is shown.
     */
    @Test
    fun savingTypedItemForDeletedNoteKeepsDraftAndShowsFailure() {
        val listId = runBlocking { repository.createChecklist("Shopping", listOf("Eggs")) }
        setScreen(listId, newItem = true)

        awaitText(str(R.string.title_edit_item))
        val field = composeRule.onNode(hasSetTextAction())
        field.performTextReplacement("Buy milk")
        field.assertTextEquals("Buy milk")

        // The parent note goes away under the open editor.
        runBlocking { repository.deleteNote(listId) }

        composeRule.onNodeWithText(str(R.string.common_save)).performClick()

        // A literal, not R.string, so the test still compiles when the
        // production string addition is reverted for the failure proof.
        composeRule.waitUntil(timeoutMillis = 5_000) {
            composeRule.onAllNodesWithText("Save failed — note not found")
                .fetchSemanticsNodes().isNotEmpty()
        }
        composeRule.onNodeWithText("Save failed — note not found").assertIsDisplayed()
        composeRule.onNodeWithTag("edit-save-error").assertIsDisplayed()
        // No false "saved" pop, and the typed text is still there to retry
        // with or discard explicitly.
        composeRule.runOnIdle { assertEquals(0, closed) }
        composeRule.onNode(hasSetTextAction()).assertTextEquals("Buy milk")
    }
}
