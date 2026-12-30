package com.crowleysimon.notes

import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.onAllNodesWithText
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import com.crowleysimon.notes.data.NotesDatabase
import com.crowleysimon.notes.data.NotesRepository
import com.crowleysimon.notes.testing.robots.NotesAppRobot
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

    @Test
    fun deleteNoteAsksForConfirmation() {
        runBlocking { repository.createTextNote("Call Mum") }
        app.list.openNote("Call Mum")

        app.composeRule.onNodeWithText("More").performClick()
        app.more.selectOption("Delete note")
        app.more.awaitDeleteNoteDialog()
        assertEquals(1, runBlocking { repository.observeNotes().first() }.size)

        app.more.cancelDeleteDialog("Delete note?")
        assertEquals(1, runBlocking { repository.observeNotes().first() }.size)

        app.more.selectOption("Delete note")
        app.more.confirmDeleteDialog()
        app.list.awaitEmpty()
        assertTrue(runBlocking { repository.observeNotes().first() }.isEmpty())
    }

    @Test
    fun itemMenuOffersEditAndDelete() {
        runBlocking { repository.createChecklist("Chores", listOf("Bins")) }
        app.list.openNote("Chores")

        app.composeRule.onNodeWithText("More").performClick()

        app.composeRule.onNodeWithText("Edit item", substring = true).assertIsDisplayed()
        app.composeRule.onNodeWithText("Delete item", substring = true).assertIsDisplayed()
        app.composeRule.onNodeWithText("Edit title", substring = true).assertIsDisplayed()

        app.more.selectOption("Delete item")
        app.more.awaitDeleteItemDialog()
        app.more.confirmDeleteDialog()

        app.await(timeoutMillis = 5_000) {
            app.composeRule.onAllNodesWithText("Bins", substring = true).fetchSemanticsNodes().isEmpty()
        }
        assertEquals(0, runBlocking { repository.observeNotes().first().single().itemCount })
    }
}
