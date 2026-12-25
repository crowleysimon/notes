package com.crowleysimon.notes.ui.screens.find

import android.content.Context
import androidx.activity.ComponentActivity
import androidx.compose.ui.input.key.Key
import androidx.lifecycle.viewModelScope
import androidx.room.Room
import androidx.test.core.app.ApplicationProvider
import com.crowleysimon.notes.data.NotesDatabase
import com.crowleysimon.notes.data.NotesRepository
import com.crowleysimon.notes.testing.robots.ComponentActivityHost
import com.crowleysimon.notes.testing.robots.FindScreenRobot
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
    val host = ComponentActivityHost()
    private val robot = FindScreenRobot(host)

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
        robot.setContent {
            FindScreen(
                controller = controller,
                onOpenNote = {},
                onClose = {},
                viewModel = viewModel,
            )
        }

        // The query field takes focus on entry, which disables hardware shortcuts.
        robot.runOnIdle { assertFalse(controller.hardwareShortcutsEnabled) }

        viewModel.setQuery("hunter")
        robot.waitUntil(timeoutMillis = 5_000) {
            robot.onAllNodes(robot.hasText("Wifi password is hunter2")).fetchSemanticsNodes().size == 1
        }

        robot.pressKey(Key.DirectionDown)
        robot.runOnIdle { assertTrue(controller.hardwareShortcutsEnabled) }

        robot.pressKey(Key.DirectionUp)
        robot.runOnIdle { assertFalse(controller.hardwareShortcutsEnabled) }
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
        robot.setContent {
            FindScreen(
                controller = controller,
                onOpenNote = {},
                onClose = {},
                viewModel = viewModel,
            )
        }

        val field = robot.onNode(robot.hasSetTextAction())
        field.assertIsFocused()
        field.performTextReplacement("hunter")
        robot.waitUntil(timeoutMillis = 5_000) {
            robot.onAllNodes(robot.hasText("Wifi password is hunter2")).fetchSemanticsNodes().size == 1
        }

        field.performImeAction()

        field.assertIsNotFocused()
        robot.runOnIdle { assertTrue(controller.hardwareShortcutsEnabled) }
    }

    @Test
    fun resultsHintMovesFocusFromTheQueryToTheResults() {
        runBlocking { repository.createTextNote("Wifi password is hunter2") }
        val viewModel = FindViewModel(repository).also { viewModels += it }
        robot.setContent {
            FindScreen(
                controller = controller,
                onOpenNote = {},
                onClose = {},
                viewModel = viewModel,
            )
        }

        val field = robot.onNode(robot.hasSetTextAction())
        field.assertIsFocused()
        field.performTextReplacement("hunter")
        robot.waitUntil(timeoutMillis = 5_000) {
            robot.onAllNodes(robot.hasText("Wifi password is hunter2")).fetchSemanticsNodes().size == 1
        }

        // The Results hint is displayed while the query field has focus and must
        // be tappable, moving focus to the results the same way the Down key does.
        robot.onNodeWithText("Results").assertIsDisplayed().performClick()

        field.assertIsNotFocused()
        robot.runOnIdle { assertTrue(controller.hardwareShortcutsEnabled) }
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
        robot.setContent {
            FindScreen(
                controller = controller,
                onOpenNote = {},
                onClose = {},
                viewModel = viewModel,
            )
        }

        val field = robot.onNode(robot.hasSetTextAction())
        field.assertIsFocused()

        robot.pressDigitsInOrder()
        field.assertTextEquals("0123456789")

        // The platform's own typed-key handling repeats for a held key, so
        // without consuming the repeats the field would hold one digit per
        // repeat instead of one per key.
        field.performTextClearance()
        robot.holdDigitsInOrder()
        field.assertTextEquals("0123456789")
    }

    @Test
    fun digitKeyInsertsAtCaretAndReplacesSelection() {
        val viewModel = FindViewModel(repository).also { viewModels += it }
        robot.setContent {
            FindScreen(
                controller = controller,
                onOpenNote = {},
                onClose = {},
                viewModel = viewModel,
            )
        }

        val field = robot.onNode(robot.hasSetTextAction())
        field.assertIsFocused()

        field.performTextInput("ab")
        field.assertTextEquals("ab")

        robot.pressKey(Key.DirectionLeft)
        robot.waitForIdle()
        robot.pressKey(Key.One)
        robot.waitForIdle()

        field.assertTextEquals("a1b")
        robot.runOnIdle { assertEquals("a1b", viewModel.query.value) }

        robot.pressShiftLeft()
        robot.waitForIdle()
        robot.pressKey(Key.Two)
        robot.waitForIdle()

        field.assertTextEquals("a2b")
        robot.runOnIdle { assertEquals("a2b", viewModel.query.value) }
    }

    @Test
    fun `a query with no hits shows the empty message and hides the Open hint`() {
        runBlocking { repository.createTextNote("Wifi password is hunter2") }
        val viewModel = FindViewModel(repository).also { viewModels += it }
        robot.setContent {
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
        robot.waitUntil(timeoutMillis = 5_000) {
            robot.onAllNodes(robot.hasText("No notes match")).fetchSemanticsNodes().size == 1
        }
        robot.onNodeWithText("No notes match").assertIsDisplayed()
        // With nothing to open, the OK hint must not be drawn at all.
        robot.onNodeWithText("Open").assertDoesNotExist()
    }

    @Test
    fun downFromNonMatchingQueryFocusesResultsAndBackCloses() {
        runBlocking { repository.createTextNote("Wifi password is hunter2") }
        val viewModel = FindViewModel(repository).also { viewModels += it }
        var closed = 0
        robot.setContent {
            FindScreen(
                controller = controller,
                onOpenNote = {},
                onClose = { closed++ },
                viewModel = viewModel,
            )
        }

        val field = robot.onNode(robot.hasSetTextAction())
        field.assertIsFocused()
        field.performTextReplacement("empty")
        robot.waitUntil(timeoutMillis = 5_000) {
            robot.onAllNodes(robot.hasText("No notes match")).fetchSemanticsNodes().size == 1
        }

        // While the IME owns the field, Back erases; only the way out is promised.
        robot.onNodeWithText("Results").assertIsDisplayed()
        robot.onNodeWithText("Close").assertDoesNotExist()

        robot.pressKey(Key.DirectionDown)

        field.assertIsNotFocused()
        robot.runOnIdle { assertTrue(controller.hardwareShortcutsEnabled) }
        // Focus left the field, so the non-obvious field-exit hint is gone and
        // the hint bar hides rather than showing obvious OK/Back hints.
        robot.onNodeWithText("Results").assertDoesNotExist()
        robot.onNodeWithTag("hint-bar").assertDoesNotExist()

        robot.runOnUiThread {
            robot.activity.onBackPressedDispatcher.onBackPressed()
        }
        robot.waitUntil(timeoutMillis = 5_000) { closed == 1 }
    }
}
