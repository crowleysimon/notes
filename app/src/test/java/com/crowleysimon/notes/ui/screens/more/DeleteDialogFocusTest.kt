package com.crowleysimon.notes.ui.screens.more

import android.content.Context
import androidx.lifecycle.viewModelScope
import androidx.room.Room
import androidx.test.core.app.ApplicationProvider
import com.crowleysimon.notes.R
import com.crowleysimon.notes.data.NotesDatabase
import com.crowleysimon.notes.data.NotesRepository
import com.crowleysimon.notes.reminders.ReminderCleanup
import com.crowleysimon.notes.reminders.ReminderNotifications
import com.crowleysimon.notes.testing.FakeReminderScheduler
import com.crowleysimon.notes.testing.robots.LegacyComposeRobotHost
import com.crowleysimon.notes.testing.robots.DeleteDialogFocusRobot
import com.crowleysimon.notes.ui.nav.MoreContext
import java.time.Clock
import java.time.Instant
import java.time.ZoneId
import kotlinx.coroutines.Job
import kotlinx.coroutines.cancel
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.runBlocking
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Before
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

/**
 * A delete confirmation must own the key surface while it is up: the dialog's
 * own hints replace the screen's, and the row behind it must lose focus so the
 * user never sees two focus rings at once.
 *
 * The non-`v2` compose rule is load-bearing here for the same reason as
 * [com.crowleysimon.notes.ConfirmDialogTest]: under `v2` the dialog window does
 * not take focus, so this host could not tell whether the dialog actually
 * displaced the background focus.
 */
@Suppress("DEPRECATION")
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34])
class DeleteDialogFocusTest {
    @get:Rule
    val host = LegacyComposeRobotHost()
    private val robot = DeleteDialogFocusRobot(host)

    private val context: Context = ApplicationProvider.getApplicationContext()

    private lateinit var database: NotesDatabase
    private lateinit var repository: NotesRepository
    private lateinit var viewModel: MoreViewModel

    private val clock = Clock.fixed(Instant.parse("2026-09-11T10:00:00Z"), ZoneId.of("UTC"))

    private fun str(id: Int) = context.getString(id)

    @Before
    fun setUp() {
        database = Room.inMemoryDatabaseBuilder(context, NotesDatabase::class.java)
            .allowMainThreadQueries()
            .setQueryExecutor { it.run() }
            .build()
        repository = NotesRepository(database.notesDao(), clock)
        viewModel = MoreViewModel(
            repository,
            ReminderCleanup(repository, FakeReminderScheduler(), ReminderNotifications(context, repository)),
        )
    }

    @After
    fun tearDown() {
        runBlocking {
            viewModel.viewModelScope.cancel()
            viewModel.viewModelScope.coroutineContext[Job]?.join()
        }
        database.close()
    }

    private fun setScreen(noteId: String, itemId: String) {
        robot.setContent {
            MoreScreen(
                context = MoreContext.NoteContext(noteId, itemId),
                onClose = {},
                onDeleted = {},
                onOpenRemind = { _, _ -> },
                onOpenEdit = { _, _ -> },
                onOpenNote = {},
                onOpenSettings = {},
                viewModel = viewModel,
            )
        }
    }

    private fun awaitText(text: String) {
        robot.waitUntil(timeoutMillis = 5_000) {
            robot.onAllNodesWithText(text, substring = true)
                .fetchSemanticsNodes().isNotEmpty()
        }
    }

    private fun assertDialogOwnsFocus(title: String) {
        robot.onNodeWithText(title).assertIsDisplayed()

        // Only the dialog's default-focused Cancel button may carry focus; the
        // More row behind the modal must have given its ring up.
        robot.onNode(robot.hasText(str(R.string.common_cancel)) and robot.isFocused())
            .assertIsFocused()
        assertEquals(
            "only the dialog button may be focused while $title is up",
            1,
            robot.onAllNodes(robot.isFocused()).fetchSemanticsNodes().size,
        )

        // Neither the More list nor the confirmation dialog shows obvious hints.
        robot.onNodeWithTag("hint-bar").assertDoesNotExist()
    }

    private fun cancelDialog(title: String) {
        robot.onNode(robot.hasText(str(R.string.common_cancel)) and robot.isEnabled()).performClick()
        robot.waitUntil(timeoutMillis = 5_000) {
            robot.onAllNodesWithText(title).fetchSemanticsNodes().isEmpty()
        }
    }

    @Test
    fun bothDeleteDialogsTakeFocusAndReplaceTheScreenHints() {
        val noteId = runBlocking { repository.createChecklist("Chores", listOf("Bins")) }
        val itemId = runBlocking { repository.observeNote(noteId).first()!! }
            .activeItems.single().id
        setScreen(noteId, itemId)

        awaitText(str(R.string.more_delete_item))
        robot.onNodeWithText(str(R.string.more_delete_item), substring = true)
            .performClick()
        assertDialogOwnsFocus(str(R.string.delete_item_title))
        cancelDialog(str(R.string.delete_item_title))

        awaitText(str(R.string.more_delete_note))
        robot.onNodeWithText(str(R.string.more_delete_note), substring = true)
            .performClick()
        assertDialogOwnsFocus(str(R.string.delete_note_title))
    }
}
