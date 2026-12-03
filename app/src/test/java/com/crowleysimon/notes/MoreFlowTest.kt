package com.crowleysimon.notes

import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.hasText
import androidx.compose.ui.test.isEnabled
import androidx.compose.ui.test.junit4.v2.createAndroidComposeRule
import androidx.compose.ui.test.onAllNodesWithText
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import com.crowleysimon.notes.data.NotesDatabase
import com.crowleysimon.notes.data.NotesRepository
import dagger.hilt.android.testing.HiltAndroidRule
import dagger.hilt.android.testing.HiltAndroidTest
import dagger.hilt.android.testing.HiltTestApplication
import javax.inject.Inject
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

@HiltAndroidTest
@RunWith(RobolectricTestRunner::class)
@Config(application = HiltTestApplication::class, sdk = [34])
class MoreFlowTest {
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

    @Test
    fun deleteNoteAsksForConfirmation() {
        runBlocking { repository.createTextNote("Call Mum") }
        openNote("Call Mum")

        composeRule.onNodeWithText("More").performClick()
        composeRule.onNodeWithText("Delete note", substring = true).performClick()
        composeRule.onNodeWithText("Delete note?").assertIsDisplayed()
        assertEquals(1, runBlocking { repository.observeNotes().first() }.size)

        composeRule.onNode(hasText("Cancel") and isEnabled()).performClick()
        composeRule.waitUntil(timeoutMillis = 5_000) {
            composeRule.onAllNodesWithText("Delete note?").fetchSemanticsNodes().isEmpty()
        }
        assertEquals(1, runBlocking { repository.observeNotes().first() }.size)

        composeRule.onNodeWithText("Delete note", substring = true).performClick()
        composeRule.onNodeWithText("Delete").performClick()
        composeRule.waitUntil(timeoutMillis = 5_000) {
            composeRule.onAllNodesWithText("No notes yet").fetchSemanticsNodes().isNotEmpty()
        }
        assertTrue(runBlocking { repository.observeNotes().first() }.isEmpty())
    }

    @Test
    fun itemMenuOffersEditAndDelete() {
        runBlocking { repository.createChecklist("Chores", listOf("Bins")) }
        openNote("Chores")

        composeRule.onNodeWithText("More").performClick()

        composeRule.onNodeWithText("Edit item", substring = true).assertIsDisplayed()
        composeRule.onNodeWithText("Delete item", substring = true).assertIsDisplayed()
        composeRule.onNodeWithText("Edit title", substring = true).assertIsDisplayed()

        composeRule.onNodeWithText("Delete item", substring = true).performClick()
        composeRule.onNodeWithText("Delete item?").assertIsDisplayed()
        composeRule.onNodeWithText("Delete").performClick()

        composeRule.waitUntil(timeoutMillis = 5_000) {
            composeRule.onAllNodesWithText("Bins", substring = true).fetchSemanticsNodes().isEmpty()
        }
        assertEquals(0, runBlocking { repository.observeNotes().first().single().itemCount })
    }

    private fun openNote(title: String) {
        composeRule.waitUntil(timeoutMillis = 5_000) {
            composeRule.onAllNodesWithText(title).fetchSemanticsNodes().isNotEmpty()
        }
        composeRule.onNodeWithText(title).performClick()
    }
}
