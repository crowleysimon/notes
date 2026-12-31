package com.crowleysimon.notes

import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.onAllNodesWithText
import androidx.compose.ui.test.onNodeWithText
import com.crowleysimon.notes.data.NotesDatabase
import com.crowleysimon.notes.data.NotesRepository
import com.crowleysimon.notes.testing.GrantPostNotificationsRule
import com.crowleysimon.notes.testing.robots.NotesAppRobot
import dagger.hilt.android.testing.HiltAndroidRule
import dagger.hilt.android.testing.HiltAndroidTest
import dagger.hilt.android.testing.HiltTestApplication
import javax.inject.Inject
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

/**
 * The list's OK hint is a promise about the row it would open. With no rows the
 * hint must be absent, and OK must stay inert; the first note must bring both
 * the hint and the action to life.
 */
@HiltAndroidTest
@RunWith(RobolectricTestRunner::class)
@Config(application = HiltTestApplication::class, sdk = [34], qualifiers = "w360dp-h800dp")
class ListEmptyOpenHintFlowTest {
    @get:Rule(order = -1)
    val notificationsRule = GrantPostNotificationsRule()

    @get:Rule(order = 0)
    val hiltRule = HiltAndroidRule(this)

    @get:Rule(order = 1)
    val app = NotesAppRobot()

    @Inject
    lateinit var repository: NotesRepository

    @Inject
    lateinit var database: NotesDatabase

    @Before
    fun setUp() {
        hiltRule.inject()
        runBlocking { database.clearAllTables() }
    }

    private fun onScreen(text: String): Boolean =
        app.composeRule.onAllNodesWithText(text).fetchSemanticsNodes().isNotEmpty()

    @Test
    fun okIsInertOnEmptyListAndOpensTheFirstNoteOnceCreated() {
        app.list.awaitEmpty()
        app.list.assertEmpty()
        // Call New remains the way to create the first note; obvious OK · Open is omitted.
        app.composeRule.onNodeWithText("New").assertIsDisplayed()
        assertFalse("obvious OK Open hint must not be shown", onScreen("Open"))

        app.list.openFocused()
        app.list.assertEmpty()
        assertFalse("OK must not leave the empty list", onScreen("Edit"))

        runBlocking { repository.createTextNote("Call Mum\nabout the shed") }
        app.list.awaitNote("Call Mum")
        assertFalse("obvious OK Open hint must remain omitted even with notes", onScreen("Open"))
        assertFalse("the note is not open yet", onScreen("Edit"))

        app.list.openFocused()
        app.await(timeoutMillis = 5_000) { onScreen("Edit") }
        // v2 NoteScreen shows the title in ScreenHeader and only the remaining lines in the body.
        assertTrue("the opened note's body must be on screen", onScreen("about the shed"))
        assertFalse("the list's New hint must be gone on the note screen", onScreen("New"))
    }
}
