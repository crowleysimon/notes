package com.crowleysimon.notes.ui.screens.find

import android.content.Context
import androidx.activity.ComponentActivity
import androidx.compose.ui.input.key.Key
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.assertIsFocused
import androidx.compose.ui.test.assertIsNotFocused
import androidx.compose.ui.test.assertTextEquals
import androidx.compose.ui.test.hasSetTextAction
import androidx.compose.ui.test.hasText
import androidx.compose.ui.test.junit4.v2.createAndroidComposeRule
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
import androidx.lifecycle.viewModelScope
import androidx.room.Room
import androidx.test.core.app.ApplicationProvider
import com.crowleysimon.notes.data.NotesDatabase
import com.crowleysimon.notes.data.NotesRepository
import com.crowleysimon.notes.testing.holdDigitsInOrder
import com.crowleysimon.notes.testing.pressDigitsInOrder
import com.crowleysimon.notes.ui.nav.AppController
import com.crowleysimon.notes.ui.nav.Navigator
import java.time.Clock
import java.time.Instant
import java.time.ZoneId
import kotlinx.coroutines.Job
import kotlinx.coroutines.cancel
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

@RunWith(RobolectricTestRunner::class)
class FindScreenTest {
    @get:Rule
    val composeRule = createAndroidComposeRule<ComponentActivity>()

    private lateinit var database: NotesDatabase
    private lateinit var repository: NotesRepository
    private lateinit var controller: AppController
    private val viewModels = mutableListOf<FindViewModel>()

    private val clock = Clock.fixed(Instant.parse("2026-09-11T10:00:00Z"), ZoneId.of("UTC"))

    @Before
    fun setUp() {
        val context = ApplicationProvider.getApplicationContext<Context>()
        database = Room.inMemoryDatabaseBuilder(context, NotesDatabase::class.java)
            .allowMainThreadQueries()
            .setQueryExecutor { it.run() }
            .build()
        repository = NotesRepository(database.notesDao(), clock)
        controller = AppController(Navigator())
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

    @Test
    fun `up from the first result returns focus to the query field`() {
        runBlocking { repository.createTextNote("Wifi password is hunter2") }
        val viewModel = FindViewModel(repository).also { viewModels += it }
        composeRule.setContent {
            FindScreen(
                controller = controller,
                onOpenNote = {},
                onClose = {},
                viewModel = viewModel,
            )
        }

        // The query field takes focus on entry, which disables hardware shortcuts.
        composeRule.runOnIdle { assertFalse(controller.hardwareShortcutsEnabled) }

        viewModel.setQuery("hunter")
        composeRule.waitUntil(timeoutMillis = 5_000) {
            composeRule.onAllNodes(hasText("Wifi password is hunter2")).fetchSemanticsNodes().size == 1
        }

        composeRule.onRoot().performKeyInput { pressKey(Key.DirectionDown) }
        composeRule.runOnIdle { assertTrue(controller.hardwareShortcutsEnabled) }

        composeRule.onRoot().performKeyInput { pressKey(Key.DirectionUp) }
        composeRule.runOnIdle { assertFalse(controller.hardwareShortcutsEnabled) }
    }

    /**
     * A physical T9 handset turns OK into an IME editor action while the query
     * field owns focus, so the field never sees a raw KeyEvent. The Search
     * action must hand focus to the results rather than be dropped on device.
     */
    @Test
    fun imeSearchMovesFocusFromTheQueryToTheResults() {
        runBlocking { repository.createTextNote("Wifi password is hunter2") }
        val viewModel = FindViewModel(repository).also { viewModels += it }
        composeRule.setContent {
            FindScreen(
                controller = controller,
                onOpenNote = {},
                onClose = {},
                viewModel = viewModel,
            )
        }

        val field = composeRule.onNode(hasSetTextAction())
        field.assertIsFocused()
        field.performTextReplacement("hunter")
        composeRule.waitUntil(timeoutMillis = 5_000) {
            composeRule.onAllNodes(hasText("Wifi password is hunter2")).fetchSemanticsNodes().size == 1
        }

        field.performImeAction()

        field.assertIsNotFocused()
        composeRule.runOnIdle { assertTrue(controller.hardwareShortcutsEnabled) }
    }

    @Test
    fun resultsHintMovesFocusFromTheQueryToTheResults() {
        runBlocking { repository.createTextNote("Wifi password is hunter2") }
        val viewModel = FindViewModel(repository).also { viewModels += it }
        composeRule.setContent {
            FindScreen(
                controller = controller,
                onOpenNote = {},
                onClose = {},
                viewModel = viewModel,
            )
        }

        val field = composeRule.onNode(hasSetTextAction())
        field.assertIsFocused()
        field.performTextReplacement("hunter")
        composeRule.waitUntil(timeoutMillis = 5_000) {
            composeRule.onAllNodes(hasText("Wifi password is hunter2")).fetchSemanticsNodes().size == 1
        }

        // The Results hint is displayed while the query field has focus and must
        // be tappable, moving focus to the results the same way the Down key does.
        composeRule.onNodeWithText("Results").assertIsDisplayed().performClick()

        field.assertIsNotFocused()
        composeRule.runOnIdle { assertTrue(controller.hardwareShortcutsEnabled) }
    }

    /**
     * A T9 IME remaps the keypad to letters, so a search for "2026" would
     * query words instead of digits. The field consumes each number key and
     * types the literal digit itself; a held digit appends once, not once per
     * repeat.
     *
     * The mapping is pinned through the real field rather than a direct call
     * to `literalDigit`: the proof runner reverts the production change and
     * recompiles these tests, so a test naming the new function would fail to
     * build before it could fail as a test.
     */
    @Test
    fun digitKeysTypeTheirLiteralCharactersIntoTheQueryField() {
        runBlocking { repository.createTextNote("Wifi password is hunter2") }
        val viewModel = FindViewModel(repository).also { viewModels += it }
        composeRule.setContent {
            FindScreen(
                controller = controller,
                onOpenNote = {},
                onClose = {},
                viewModel = viewModel,
            )
        }

        val field = composeRule.onNode(hasSetTextAction())
        field.assertIsFocused()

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
    fun digitKeyInsertsAtCaretAndReplacesSelection() {
        val viewModel = FindViewModel(repository).also { viewModels += it }
        composeRule.setContent {
            FindScreen(
                controller = controller,
                onOpenNote = {},
                onClose = {},
                viewModel = viewModel,
            )
        }

        val field = composeRule.onNode(hasSetTextAction())
        field.assertIsFocused()

        field.performTextInput("ab")
        field.assertTextEquals("ab")

        composeRule.onRoot().performKeyInput { pressKey(Key.DirectionLeft) }
        composeRule.waitForIdle()
        composeRule.onRoot().performKeyInput { pressKey(Key.One) }
        composeRule.waitForIdle()

        field.assertTextEquals("a1b")
        composeRule.runOnIdle { assertEquals("a1b", viewModel.query.value) }

        composeRule.onRoot().performKeyInput {
            keyDown(Key.ShiftLeft)
            pressKey(Key.DirectionLeft)
            keyUp(Key.ShiftLeft)
        }
        composeRule.waitForIdle()
        composeRule.onRoot().performKeyInput { pressKey(Key.Two) }
        composeRule.waitForIdle()

        field.assertTextEquals("a2b")
        composeRule.runOnIdle { assertEquals("a2b", viewModel.query.value) }
    }

    @Test
    fun `a query with no hits shows the empty message and hides the Open hint`() {
        runBlocking { repository.createTextNote("Wifi password is hunter2") }
        val viewModel = FindViewModel(repository).also { viewModels += it }
        composeRule.setContent {
            FindScreen(
                controller = controller,
                onOpenNote = {},
                onClose = {},
                viewModel = viewModel,
            )
        }

        viewModel.setQuery("empty")

        // The seeded note does not contain "empty", so the pane must say so
        // rather than stay blank.
        composeRule.waitUntil(timeoutMillis = 5_000) {
            composeRule.onAllNodes(hasText("No notes match")).fetchSemanticsNodes().size == 1
        }
        composeRule.onNodeWithText("No notes match").assertIsDisplayed()
        // With nothing to open, the OK hint must not be drawn at all.
        composeRule.onNodeWithText("Open").assertDoesNotExist()
    }

    @Test
    fun downFromNonMatchingQueryFocusesResultsAndBackCloses() {
        runBlocking { repository.createTextNote("Wifi password is hunter2") }
        val viewModel = FindViewModel(repository).also { viewModels += it }
        var closed = 0
        composeRule.setContent {
            FindScreen(
                controller = controller,
                onOpenNote = {},
                onClose = { closed++ },
                viewModel = viewModel,
            )
        }

        val field = composeRule.onNode(hasSetTextAction())
        field.assertIsFocused()
        field.performTextReplacement("empty")
        composeRule.waitUntil(timeoutMillis = 5_000) {
            composeRule.onAllNodes(hasText("No notes match")).fetchSemanticsNodes().size == 1
        }

        // While the IME owns the field, Back erases; only the way out is promised.
        composeRule.onNodeWithText("Results").assertIsDisplayed()
        composeRule.onNodeWithText("Close").assertDoesNotExist()

        composeRule.onRoot().performKeyInput { pressKey(Key.DirectionDown) }

        field.assertIsNotFocused()
        composeRule.runOnIdle { assertTrue(controller.hardwareShortcutsEnabled) }
        // Focus left the field, so the non-obvious field-exit hint is gone and
        // the hint bar hides rather than showing obvious OK/Back hints.
        composeRule.onNodeWithText("Results").assertDoesNotExist()
        composeRule.onNodeWithTag("hint-bar").assertDoesNotExist()

        composeRule.runOnUiThread {
            composeRule.activity.onBackPressedDispatcher.onBackPressed()
        }
        composeRule.waitUntil(timeoutMillis = 5_000) { closed == 1 }
    }
}
