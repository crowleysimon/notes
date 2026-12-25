package com.crowleysimon.notes

import com.crowleysimon.notes.data.NotesDatabase
import com.crowleysimon.notes.data.NotesRepository
import com.crowleysimon.notes.testing.robots.MainActivityHost
import com.crowleysimon.notes.testing.robots.MoreFlowRobot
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
    val host = MainActivityHost()
    private val robot = MoreFlowRobot(host)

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

        robot.onNodeWithText("More").performClick()
        robot.onNodeWithText("Delete note", substring = true).performClick()
        robot.onNodeWithText("Delete note?").assertIsDisplayed()
        assertEquals(1, runBlocking { repository.observeNotes().first() }.size)

        robot.onNode(robot.hasText("Cancel") and robot.isEnabled()).performClick()
        robot.waitUntil(timeoutMillis = 5_000) {
            robot.onAllNodesWithText("Delete note?").fetchSemanticsNodes().isEmpty()
        }
        assertEquals(1, runBlocking { repository.observeNotes().first() }.size)

        robot.onNodeWithText("Delete note", substring = true).performClick()
        robot.onNodeWithText("Delete").performClick()
        robot.waitUntil(timeoutMillis = 5_000) {
            robot.onAllNodesWithText("No notes yet").fetchSemanticsNodes().isNotEmpty()
        }
        assertTrue(runBlocking { repository.observeNotes().first() }.isEmpty())
    }

    @Test
    fun itemMenuOffersEditAndDelete() {
        runBlocking { repository.createChecklist("Chores", listOf("Bins")) }
        openNote("Chores")

        robot.onNodeWithText("More").performClick()

        robot.onNodeWithText("Edit item", substring = true).assertIsDisplayed()
        robot.onNodeWithText("Delete item", substring = true).assertIsDisplayed()
        robot.onNodeWithText("Edit title", substring = true).assertIsDisplayed()

        robot.onNodeWithText("Delete item", substring = true).performClick()
        robot.onNodeWithText("Delete item?").assertIsDisplayed()
        robot.onNodeWithText("Delete").performClick()

        robot.waitUntil(timeoutMillis = 5_000) {
            robot.onAllNodesWithText("Bins", substring = true).fetchSemanticsNodes().isEmpty()
        }
        assertEquals(0, runBlocking { repository.observeNotes().first().single().itemCount })
    }

    private fun openNote(title: String) {
        robot.waitUntil(timeoutMillis = 5_000) {
            robot.onAllNodesWithText(title).fetchSemanticsNodes().isNotEmpty()
        }
        robot.onNodeWithText(title).performClick()
    }
}
