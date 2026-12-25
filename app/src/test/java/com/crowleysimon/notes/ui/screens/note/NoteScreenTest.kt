package com.crowleysimon.notes.ui.screens.note

import android.content.Context
import androidx.compose.ui.input.key.Key
import androidx.lifecycle.viewModelScope
import androidx.room.Room
import androidx.test.core.app.ApplicationProvider
import com.crowleysimon.notes.R
import com.crowleysimon.notes.data.NotesDatabase
import com.crowleysimon.notes.data.NotesRepository
import com.crowleysimon.notes.reminders.ReminderCleanup
import com.crowleysimon.notes.reminders.ReminderNotifications
import com.crowleysimon.notes.testing.FakeReminderScheduler
import com.crowleysimon.notes.testing.robots.ComposeRobotHost
import com.crowleysimon.notes.testing.robots.NoteScreenRobot
import com.crowleysimon.notes.ui.nav.AppController
import com.crowleysimon.notes.ui.nav.Navigator
import com.crowleysimon.notes.ui.theme.NotesTheme
import java.time.Clock
import java.time.Instant
import java.time.ZoneId
import java.util.TimeZone
import kotlinx.coroutines.Job
import kotlinx.coroutines.cancel
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.runBlocking
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner

/**
 * The note screen is what the user reads after every list tap, find hit or reminder
 * notification, and nothing rendered it: the checklist tick marks, the progress
 * subtitle and the reminder bell were all unchecked. Reminder timestamps are seeded
 * relative to the fixed clock, so overdue reads as overdue whenever the test runs
 * rather than depending on the wall clock.
 */
@RunWith(RobolectricTestRunner::class)
class NoteScreenTest {
    @get:Rule
    val host = ComposeRobotHost()
    private val robot = NoteScreenRobot(host)

    private val context: Context = ApplicationProvider.getApplicationContext()

    private lateinit var database: NotesDatabase
    private lateinit var repository: NotesRepository
    private lateinit var controller: AppController
    private lateinit var viewModel: NoteViewModel
    private val viewModels = mutableListOf<NoteViewModel>()

    private val clock = Clock.fixed(Instant.parse("2026-09-11T10:00:00Z"), ZoneId.of("UTC"))

    private fun str(id: Int, vararg args: Any) = context.getString(id, *args)

    private fun rowWithState(state: String, vararg texts: String) = robot.rowWithState(state, *texts)

    // The screen formats reminder times in the device zone, so pin it rather than
    // letting the machine's zone decide what the expected string is.
    private val defaultZone: TimeZone = TimeZone.getDefault()

    @Before
    fun setUp() {
        TimeZone.setDefault(TimeZone.getTimeZone("UTC"))
        database = Room.inMemoryDatabaseBuilder(context, NotesDatabase::class.java)
            .allowMainThreadQueries()
            .setQueryExecutor { it.run() }
            .build()
        repository = NotesRepository(database.notesDao(), clock)
        controller = AppController(Navigator())
        viewModel = NoteViewModel(
            repository,
            ReminderCleanup(repository, FakeReminderScheduler(), ReminderNotifications(context, repository)),
            clock,
        )
    }

    @After
    fun tearDown() {
        runBlocking {
            viewModels.forEach { vm ->
                vm.viewModelScope.cancel()
                vm.viewModelScope.coroutineContext[Job]?.join()
            }
        }
        TimeZone.setDefault(defaultZone)
        database.close()
    }

    private fun setScreen(
        noteId: String,
        onDictateItem: () -> Unit = {},
        onOpenEdit: () -> Unit = {},
    ) {
        viewModels += viewModel
        robot.setContent {
            NotesTheme(darkTheme = true) {
                NoteScreen(
                    noteId = noteId,
                    controller = controller,
                    onOpenEdit = onOpenEdit,
                    onDictateItem = onDictateItem,
                    onMore = {},
                    onFind = {},
                    onBack = {},
                    viewModel = viewModel,
                )
            }
        }
    }

    private fun awaitText(text: String, substring: Boolean = false) {
        robot.waitUntil(timeoutMillis = 5_000) {
            robot.onAllNodesWithText(text, substring = substring)
                .fetchSemanticsNodes().isNotEmpty()
        }
    }

    @Test
    fun `a text note shows its body and the find and more hints`() {
        val noteId = runBlocking { repository.createTextNote("Call Mum about the shed") }
        setScreen(noteId)

        awaitText("Call Mum about the shed")
        robot.onNodeWithText(str(R.string.common_find)).assertIsDisplayed()
        robot.onNodeWithText(str(R.string.common_more)).assertIsDisplayed()
        // A text note is not a checklist, so there is nothing to tick.
        robot.onNodeWithText("Toggle").assertDoesNotExist()
    }

    /**
     * A text note's body was just a TextView-shaped scroll surface with no focus
     * target, so physical OK had nothing to invoke and a long body could not be
     * scrolled with the D-pad even though the hint bar promised both.
     */
    @Test
    fun `the text body is a focus target that scrolls with Down and opens Edit with OK or Enter`() {
        val longBody = (1..120).joinToString("\n") { "line $it" }
        val noteId = runBlocking { repository.createTextNote(longBody) }
        var editRequests = 0
        setScreen(noteId, onOpenEdit = { editRequests++ })

        awaitText("line 1", substring = true)
        robot.waitForIdle()
        val body = robot.onNode(robot.hasScrollAction())
        body.assertIsFocused()

        fun scrollRange() = body.verticalScrollRange()
        val initial = scrollRange().value()
        assertTrue(
            "the seeded note must be taller than the viewport",
            scrollRange().maxValue() > initial,
        )

        robot.pressKey(Key.DirectionDown)
        robot.waitForIdle()
        val afterDown = scrollRange().value()
        assertTrue(
            "Down must scroll the focused body ($initial -> $afterDown)",
            afterDown > initial,
        )

        robot.pressKey(Key.DirectionCenter)
        robot.waitUntil(timeoutMillis = 5_000) { editRequests == 1 }
        robot.pressKey(Key.Enter)
        robot.waitUntil(timeoutMillis = 5_000) { editRequests == 2 }
    }

    @Test
    fun `an empty text note still exposes the body as the focus target`() {
        val noteId = runBlocking { repository.createTextNote("") }
        var editRequests = 0
        setScreen(noteId, onOpenEdit = { editRequests++ })

        robot.waitUntil(timeoutMillis = 5_000) {
            robot.onAllNodes(robot.hasScrollAction()).fetchSemanticsNodes().isNotEmpty()
        }
        robot.waitForIdle()
        robot.onNode(robot.hasScrollAction()).assertIsFocused()

        robot.pressKey(Key.DirectionCenter)
        robot.waitUntil(timeoutMillis = 5_000) { editRequests == 1 }
    }

    @Test
    fun `a checklist ticks done items and reports its progress`() {
        val listId = runBlocking { repository.createChecklist("Chores", listOf("Bins", "Dishes")) }
        runBlocking {
            val items = repository.observeNote(listId).first()!!.activeItems
            repository.setItemChecked(items.first().id, true)
        }
        setScreen(listId)

        awaitText(str(R.string.note_item_unchecked, "Dishes"))
        robot.onNodeWithText(str(R.string.note_item_checked, "Bins")).assertIsDisplayed()
        // ScreenHeader prefixes its subtitle with two spaces, hence "  1/2". The
        // counts are literal so a wrong progress readout cannot pass.
        robot.onNodeWithText("  ${str(R.string.list_progress, 1, 2)}").assertIsDisplayed()
        // A checklist offers to add an item, not to edit the whole note.
        robot.onNodeWithText(str(R.string.note_hint_add_item)).assertIsDisplayed()
    }

    @Test
    fun `an empty checklist says how to add its first item without offering a dead toggle`() {
        val listId = runBlocking { repository.createChecklist("Chores") }
        var addItemRequests = 0
        setScreen(listId, onDictateItem = { addItemRequests++ })

        awaitText("No items yet", substring = true)
        robot.onNodeWithText("No items yet — press Call to add").assertIsDisplayed()
        // The header must still show the zero count rather than hiding the
        // progress slot and leaving the screen without a count.
        robot.onNodeWithText("  ${str(R.string.list_progress, 0, 0)}").assertIsDisplayed()
        // Obvious OK Toggle is omitted on checklists.
        robot.onNodeWithText("Toggle").assertDoesNotExist()

        robot.onNodeWithText(str(R.string.note_hint_add_item)).performClick()
        assertEquals("Call must start the add-item flow", 1, addItemRequests)
    }

    @Test
    fun `tapping an unticked item ticks it`() {
        val listId = runBlocking { repository.createChecklist("Chores", listOf("Bins")) }
        setScreen(listId)
        awaitText(str(R.string.note_item_unchecked, "Bins"))

        robot.onNodeWithText(str(R.string.note_item_unchecked, "Bins")).performClick()

        awaitText(str(R.string.note_item_checked, "Bins"))
        assertEquals(
            listOf(true),
            runBlocking { repository.observeNote(listId).first()!! }.activeItems.map { it.checked },
        )
    }

    @Test
    fun `down then ok ticks the item under the focus, not the first`() {
        val listId = runBlocking {
            repository.createChecklist("Chores", listOf("Bins", "Dishes"))
        }
        setScreen(listId)
        awaitText(str(R.string.note_item_unchecked, "Bins"))

        robot.pressKey(Key.DirectionDown)
        robot.pressKey(Key.DirectionCenter)

        awaitText(str(R.string.note_item_checked, "Dishes"))
        assertEquals(
            listOf(false, true),
            runBlocking { repository.observeNote(listId).first()!! }.activeItems.map { it.checked },
        )
    }

    @Test
    fun `a note reminder shows the time it fires at`() {
        val noteId = runBlocking { repository.createTextNote("Call Mum") }
        // A minute before the fixed "now", so the seed is deterministic. The
        // expected string is written out rather than formatted from `at`, so
        // changing the seed cannot quietly change the expectation too.
        runBlocking { repository.setNoteReminder(noteId, clock.millis() - 60_000) }
        setScreen(noteId)

        val line = str(R.string.note_reminder_line, "Fri 11 Sep 2026, 09:59")
        awaitText(line)
        robot.onNodeWithText(line).assertIsDisplayed()
    }

    @Test
    fun `an overdue note reminder publishes Overdue on the line without the bell emoji`() {
        val noteId = runBlocking { repository.createTextNote("Call Mum") }
        runBlocking { repository.setNoteReminder(noteId, clock.millis() - 60_000) }
        setScreen(noteId)

        val line = str(R.string.note_reminder_line, "Fri 11 Sep 2026, 09:59")
        val overdue = str(R.string.note_reminder_overdue)
        awaitText(line)
        // The line itself, not just the bell, carries the state, and the word
        // makes the overdue cue independent of colour.
        robot.onNode(rowWithState(overdue, line, overdue)).assertIsDisplayed()
        assertEquals(
            "the bell must be an icon, not an emoji glyph in the reminder line",
            0,
            robot.onAllNodesWithText("🔔", substring = true).fetchSemanticsNodes().size,
        )
    }

    @Test
    fun `an upcoming note reminder publishes Upcoming on the line`() {
        val noteId = runBlocking { repository.createTextNote("Call Mum") }
        runBlocking { repository.setNoteReminder(noteId, clock.millis() + 60_000) }
        setScreen(noteId)

        val line = str(R.string.note_reminder_line, "Fri 11 Sep 2026, 10:01")
        val upcoming = str(R.string.note_reminder_upcoming)
        awaitText(line)
        robot.onNode(rowWithState(upcoming, line)).assertIsDisplayed()
    }

    @Test
    fun `a note with no reminder shows no reminder line`() {
        val noteId = runBlocking { repository.createTextNote("Call Mum") }
        setScreen(noteId)

        awaitText("Call Mum")
        assertEquals(
            "a note with no reminder should show no bell line",
            0,
            robot.onAllNodesWithText(str(R.string.note_reminder_line, "%s"), substring = true)
                .fetchSemanticsNodes().size,
        )
    }

    @Test
    fun `a checklist item with a reminder carries the reminder state the other items lack`() {
        val listId = runBlocking { repository.createChecklist("Chores", listOf("Bins", "Dishes")) }
        runBlocking {
            val items = repository.observeNote(listId).first()!!.activeItems
            repository.setItemReminder(items.first().id, clock.millis() - 60_000)
        }
        setScreen(listId)

        val overdue = str(R.string.note_reminder_overdue)
        // The state is merged into the reminded item's own row, not the other one.
        awaitText(str(R.string.note_item_unchecked, "Bins"))
        robot.onNode(
            rowWithState(overdue, str(R.string.note_item_unchecked, "Bins"), overdue),
        ).assertIsDisplayed()
        robot.onNodeWithText(str(R.string.note_item_unchecked, "Dishes")).assertIsDisplayed()
        assertEquals(
            "only the reminded item should carry the reminder state",
            1,
            robot.onAllNodes(
                robot.hasStateDescription(overdue),
            ).fetchSemanticsNodes().size,
        )
    }

    @Test
    fun `overdue and upcoming item reminders are distinguishable by state without the bell emoji`() {
        val listId = runBlocking { repository.createChecklist("Chores", listOf("Bins", "Dishes")) }
        runBlocking {
            val items = repository.observeNote(listId).first()!!.activeItems
            repository.setItemReminder(items[0].id, clock.millis() - 60_000)
            repository.setItemReminder(items[1].id, clock.millis() + 60_000)
        }
        setScreen(listId)

        val overdue = str(R.string.note_reminder_overdue)
        val upcoming = str(R.string.note_reminder_upcoming)
        awaitText(str(R.string.note_item_unchecked, "Bins"))
        awaitText(str(R.string.note_item_unchecked, "Dishes"))
        robot.onNode(
            rowWithState(overdue, str(R.string.note_item_unchecked, "Bins"), overdue),
        ).assertIsDisplayed()
        robot.onNode(
            rowWithState(upcoming, str(R.string.note_item_unchecked, "Dishes")),
        ).assertIsDisplayed()
        assertEquals(
            "each reminded item should draw its own bell icon",
            2,
            robot.onAllNodesWithContentDescription("Reminder")
                .fetchSemanticsNodes().size,
        )
        assertEquals(
            "the bell must be an icon, not an emoji glyph in the item text",
            0,
            robot.onAllNodesWithText("🔔", substring = true).fetchSemanticsNodes().size,
        )
    }

    @Test
    fun `a note that no longer exists says so and hides the empty hint bar`() {
        setScreen("no-such-note")

        robot.onNodeWithText(str(R.string.note_not_found)).assertIsDisplayed()
        robot.onNodeWithTag("hint-bar").assertDoesNotExist()
    }
}
