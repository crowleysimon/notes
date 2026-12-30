package com.crowleysimon.notes

import android.view.KeyEvent
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.junit4.v2.createAndroidComposeRule
import androidx.compose.ui.test.onAllNodesWithText
import androidx.compose.ui.test.onNodeWithText
import com.crowleysimon.notes.data.NotesDatabase
import com.crowleysimon.notes.data.NotesRepository
import com.crowleysimon.notes.testing.GrantPostNotificationsRule
import com.crowleysimon.notes.testing.dispatchKey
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
    val composeRule = createAndroidComposeRule<MainActivity>()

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
        composeRule.onAllNodesWithText(text).fetchSemanticsNodes().isNotEmpty()

    private fun pressOk() {
        composeRule.runOnUiThread {
            composeRule.activity.dispatchKey(KeyEvent.KEYCODE_DPAD_CENTER)
        }
        composeRule.waitForIdle()
    }

    @Test
    fun okIsInertOnEmptyListAndOpensTheFirstNoteOnceCreated() {
        composeRule.waitUntil(timeoutMillis = 5_000) { onScreen("No notes yet") }
        composeRule.onNodeWithText("No notes yet").assertIsDisplayed()
        // Call New remains the way to create the first note; obvious OK · Open is omitted.
        composeRule.onNodeWithText("New").assertIsDisplayed()
        assertFalse("obvious OK Open hint must not be shown", onScreen("Open"))

        pressOk()
        composeRule.onNodeWithText("No notes yet").assertIsDisplayed()
        assertFalse("OK must not leave the empty list", onScreen("Edit"))

        runBlocking { repository.createTextNote("Call Mum\nabout the shed") }
        composeRule.waitUntil(timeoutMillis = 5_000) { onScreen("Call Mum") }
        assertFalse("obvious OK Open hint must remain omitted even with notes", onScreen("Open"))
        assertFalse("the note is not open yet", onScreen("Edit"))

        pressOk()
        composeRule.waitUntil(timeoutMillis = 5_000) { onScreen("Edit") }
        // v2 NoteScreen shows the title in ScreenHeader and only the remaining lines in the body.
        assertTrue("the opened note's body must be on screen", onScreen("about the shed"))
        assertFalse("the list's New hint must be gone on the note screen", onScreen("New"))
    }
}
