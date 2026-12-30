package com.crowleysimon.notes.ui.screens.list

import android.content.Context
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.width
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.semantics.SemanticsActions
import androidx.compose.ui.semantics.SemanticsProperties
import androidx.compose.ui.semantics.getOrNull
import androidx.compose.ui.test.SemanticsMatcher
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.getUnclippedBoundsInRoot
import androidx.compose.ui.test.hasText
import androidx.compose.ui.test.junit4.v2.createComposeRule
import androidx.compose.ui.test.onAllNodesWithContentDescription
import androidx.compose.ui.test.onAllNodesWithTag
import androidx.compose.ui.test.onAllNodesWithText
import androidx.compose.ui.test.onNodeWithContentDescription
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performSemanticsAction
import androidx.compose.ui.text.TextLayoutResult
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.width
import androidx.lifecycle.viewModelScope
import androidx.room.Room
import androidx.test.core.app.ApplicationProvider
import com.crowleysimon.notes.R
import com.crowleysimon.notes.data.NotesDatabase
import com.crowleysimon.notes.data.NotesRepository
import com.crowleysimon.notes.reminders.ReminderCleanup
import com.crowleysimon.notes.reminders.ReminderNotifications
import com.crowleysimon.notes.testing.FakeReminderScheduler
import com.crowleysimon.notes.ui.nav.AppController
import com.crowleysimon.notes.ui.nav.Navigator
import java.time.Clock
import java.time.Instant
import java.time.ZoneId
import kotlinx.coroutines.Job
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
import org.robolectric.annotation.GraphicsMode

/**
 * The list is the app's home screen and no test rendered it, so the empty state, the
 * pin and progress decorations and the per-row reminder bell were only ever checked
 * by reading the source. A row is one merged semantics node, so the assertions here
 * match on the whole row's texts rather than on individual fragments.
 */
@RunWith(RobolectricTestRunner::class)
class ListScreenTest {
    @get:Rule
    val composeRule = createComposeRule()

    private val context: Context = ApplicationProvider.getApplicationContext()

    private lateinit var database: NotesDatabase
    private lateinit var repository: NotesRepository
    private lateinit var controller: AppController
    private lateinit var viewModel: ListViewModel
    private val viewModels = mutableListOf<ListViewModel>()
    private val opened = mutableListOf<String>()

    private val clock = Clock.fixed(Instant.parse("2026-09-11T10:00:00Z"), ZoneId.of("UTC"))

    private fun str(id: Int, vararg args: Any) = context.getString(id, *args)

    /** A list row is a single merged node whose texts are, in order, its parts. */
    private fun row(vararg texts: String) = SemanticsMatcher("row $texts") { node ->
        node.config.getOrNull(SemanticsProperties.Text)?.map { it.text } == texts.toList()
    }

    private fun rowWithState(state: String, vararg texts: String) =
        SemanticsMatcher("row $texts with state $state") { node ->
            node.config.getOrNull(SemanticsProperties.Text)?.map { it.text } == texts.toList() &&
                node.config.getOrNull(SemanticsProperties.StateDescription) == state
        }

    private fun rowWithContentDescription(description: String, vararg texts: String) =
        SemanticsMatcher("row $texts with contentDescription $description") { node ->
            node.config.getOrNull(SemanticsProperties.Text)?.map { it.text } == texts.toList() &&
                node.config.getOrNull(SemanticsProperties.ContentDescription)?.contains(description) == true
        }

    @Before
    fun setUp() {
        database = Room.inMemoryDatabaseBuilder(context, NotesDatabase::class.java)
            .allowMainThreadQueries()
            .setQueryExecutor { it.run() }
            .build()
        repository = NotesRepository(database.notesDao(), clock)
        controller = AppController(Navigator())
        viewModel = ListViewModel(
            repository,
            ReminderCleanup(repository, FakeReminderScheduler(), ReminderNotifications(context, repository)),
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
        database.close()
    }

    private fun setScreen(width: Dp? = null) {
        opened.clear()
        viewModels += viewModel
        composeRule.setContent {
            val screen: @Composable () -> Unit = {
                ListScreen(controller = controller, onOpenNote = { opened += it }, viewModel = viewModel)
            }
            if (width == null) {
                screen()
            } else {
                Box(modifier = Modifier.width(width)) { screen() }
            }
        }
    }

    private fun awaitRow(vararg texts: String) {
        composeRule.waitUntil(timeoutMillis = 5_000) {
            composeRule.onAllNodes(row(*texts)).fetchSemanticsNodes().isNotEmpty()
        }
    }

    @Test
    fun `an empty list says so and still offers a way to make the first note`() {
        setScreen()

        composeRule.onNodeWithText(str(R.string.list_empty)).assertIsDisplayed()
        // ScreenHeader prefixes its subtitle with two spaces, hence "  0".
        composeRule.onNodeWithText("  0").assertIsDisplayed()
        assertEquals(
            1,
            composeRule.onAllNodesWithText("  0").fetchSemanticsNodes().size,
        )
    }

    @Test
    fun `a note shows its first line as the title and the rest as the snippet`() {
        runBlocking { repository.createTextNote("Call Mum\nabout the shed") }
        setScreen()

        awaitRow("Call Mum", "about the shed")
        composeRule.onNode(row("Call Mum", "about the shed")).assertIsDisplayed()
    }

    @Test
    fun `a checklist row shows its progress and its items, a pinned note shows the pin`() {
        val listId = runBlocking { repository.createChecklist("Chores", listOf("Bins", "Dishes")) }
        val noteId = runBlocking { repository.createTextNote("Call Mum") }
        runBlocking {
            val itemId = repository.observeNote(listId).first()!!.activeItems.first().id
            repository.setItemChecked(itemId, true)
            repository.togglePin(noteId)
        }
        setScreen()

        val pinned = str(R.string.cd_pinned)
        awaitRow("Chores", str(R.string.list_progress, 1, 2), "Bins, Dishes")
        awaitRow("Call Mum")
        composeRule.onNode(rowWithContentDescription(pinned, "Call Mum")).assertIsDisplayed()
        // The pin belongs to the note that was pinned, not to whichever row is on top.
        assertEquals(
            "only the pinned note should carry the pin mark",
            1,
            composeRule.onAllNodesWithContentDescription(pinned).fetchSemanticsNodes().size,
        )
        assertEquals(
            "only the pinned note should draw the pin badge",
            1,
            composeRule.onAllNodesWithTag("pin-badge", useUnmergedTree = true)
                .fetchSemanticsNodes().size,
        )
        assertEquals(
            "the pin must be an icon, not an emoji glyph in the row text",
            0,
            composeRule.onAllNodesWithText("📌", substring = true).fetchSemanticsNodes().size,
        )
    }

    @Test
    fun `only the note with a reminder carries the reminder state`() {
        val remindedId = runBlocking { repository.createTextNote("Call Mum") }
        runBlocking { repository.createTextNote("Water plants") }
        runBlocking { repository.setNoteReminder(remindedId, clock.millis() + 60_000) }
        setScreen()

        val upcoming = str(R.string.note_reminder_upcoming)
        awaitRow("Call Mum")
        // The reminder is per row, not once for the screen.
        composeRule.onNode(rowWithState(upcoming, "Call Mum")).assertIsDisplayed()
        composeRule.onNode(row("Water plants")).assertIsDisplayed()
        assertEquals(
            "only the reminded note should carry the reminder state",
            1,
            composeRule.onAllNodes(
                SemanticsMatcher.expectValue(SemanticsProperties.StateDescription, upcoming),
            ).fetchSemanticsNodes().size,
        )
    }

    @Test
    fun overdue_and_upcoming_reminders_are_distinguishable_by_state_without_the_bell_emoji() {
        val overdueId = runBlocking { repository.createTextNote("Call Mum") }
        val upcomingId = runBlocking { repository.createTextNote("Water plants") }
        runBlocking { repository.setNoteReminder(overdueId, clock.millis() - 60_000) }
        runBlocking { repository.setNoteReminder(upcomingId, clock.millis() + 60_000) }
        setScreen()

        val overdue = str(R.string.note_reminder_overdue)
        val upcoming = str(R.string.note_reminder_upcoming)
        awaitRow("Call Mum")
        awaitRow("Water plants")
        // The compact list row keeps the overdue cue in its state and tinted
        // bell; the word itself lives on the note screen, where there is room.
        composeRule.onNode(rowWithState(overdue, "Call Mum")).assertIsDisplayed()
        composeRule.onNode(rowWithState(upcoming, "Water plants")).assertIsDisplayed()
        assertEquals(
            "each reminded row should draw its own bell icon",
            2,
            composeRule.onAllNodesWithContentDescription("Reminder")
                .fetchSemanticsNodes().size,
        )
        assertEquals(
            "the bell must be an icon, not an emoji glyph in the row text",
            0,
            composeRule.onAllNodesWithText("🔔", substring = true).fetchSemanticsNodes().size,
        )
    }

    /**
     * At 200dp the title, count and overdue reminder used to share one line, so
     * the title was the part that clipped. The metadata now sits on the snippet
     * line, leaving the whole row width for a title that fits.
     */
    @Test
    @GraphicsMode(GraphicsMode.Mode.NATIVE)
    fun listRowAtW200dpKeepsLongTitleCompleteWithCountAndBellVisible() {
        val title = "Call Mum about"
        val listId = runBlocking {
            repository.createChecklist(title, listOf("Bins", "Dishes"))
        }
        runBlocking { repository.setNoteReminder(listId, clock.millis() - 60_000) }
        setScreen(width = 200.dp)

        val progress = str(R.string.list_progress, 0, 2)
        val reminder = str(R.string.common_reminder)
        composeRule.waitUntil(timeoutMillis = 5_000) {
            composeRule.onAllNodes(hasText(title), useUnmergedTree = true)
                .fetchSemanticsNodes().isNotEmpty() &&
                composeRule.onAllNodesWithText(progress, useUnmergedTree = true)
                    .fetchSemanticsNodes().isNotEmpty() &&
                composeRule.onAllNodesWithContentDescription(reminder, useUnmergedTree = true)
                    .fetchSemanticsNodes().isNotEmpty()
        }

        val titleNode = composeRule.onNode(hasText(title), useUnmergedTree = true)
        val titleBounds = titleNode.getUnclippedBoundsInRoot()
        assertTrue(
            "the title must get the row width instead of a slice beside the badges, " +
                "but got ${titleBounds.width}",
            titleBounds.width > 120.dp,
        )
        val layouts = mutableListOf<TextLayoutResult>()
        titleNode.performSemanticsAction(SemanticsActions.GetTextLayoutResult) { it(layouts) }
        assertFalse(
            "the title must not be truncated at 200dp",
            layouts.single().hasVisualOverflow,
        )

        val progressNode = composeRule.onNodeWithText(progress, useUnmergedTree = true)
        val progressBounds = progressNode.getUnclippedBoundsInRoot()
        val bell = composeRule.onNodeWithContentDescription(reminder, useUnmergedTree = true)
        val bellBounds = bell.getUnclippedBoundsInRoot()
        assertTrue(
            "the checklist count must sit below the title, not beside it",
            progressBounds.top >= titleBounds.bottom,
        )
        assertTrue(
            "the reminder bell must sit below the title, not beside it",
            bellBounds.top >= titleBounds.bottom,
        )
        progressNode.assertIsDisplayed()
        bell.assertIsDisplayed()
    }

    @Test
    @GraphicsMode(GraphicsMode.Mode.NATIVE)
    fun longTitleAndSnippetAreEllipsizedWhenTheyDoNotFit() {
        val title = "This is a very long note title that will definitely not fit on one line"
        val snippet = "and this snippet is also much too long to fit on one line"
        runBlocking { repository.createTextNote("$title\n$snippet") }
        setScreen(width = 200.dp)

        awaitRow(title, snippet)

        val titleLayouts = mutableListOf<TextLayoutResult>()
        composeRule.onNode(hasText(title, substring = true), useUnmergedTree = true)
            .performSemanticsAction(SemanticsActions.GetTextLayoutResult) { it(titleLayouts) }
        val titleLayout = titleLayouts.single()
        assertTrue("title should overflow at 200dp", titleLayout.hasVisualOverflow)
        assertEquals(
            "an overlong title must use ellipsis overflow, not hard-clip",
            TextOverflow.Ellipsis,
            titleLayout.layoutInput.overflow,
        )

        val snippetLayouts = mutableListOf<TextLayoutResult>()
        composeRule.onNode(hasText(snippet, substring = true), useUnmergedTree = true)
            .performSemanticsAction(SemanticsActions.GetTextLayoutResult) { it(snippetLayouts) }
        val snippetLayout = snippetLayouts.single()
        assertTrue("snippet should overflow at 200dp", snippetLayout.hasVisualOverflow)
        assertEquals(
            "an overlong snippet must use ellipsis overflow, not hard-clip",
            TextOverflow.Ellipsis,
            snippetLayout.layoutInput.overflow,
        )
    }

    @Test
    fun `tapping a row opens that note`() {
        val noteId = runBlocking { repository.createTextNote("Call Mum") }
        setScreen()

        awaitRow("Call Mum")
        composeRule.onNodeWithText("Call Mum").performClick()

        assertEquals(listOf(noteId), opened)
    }
}
