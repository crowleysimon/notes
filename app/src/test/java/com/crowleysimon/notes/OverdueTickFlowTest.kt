package com.crowleysimon.notes

import android.Manifest
import android.app.Application
import android.os.Looper
import androidx.compose.ui.semantics.SemanticsProperties
import androidx.compose.ui.test.SemanticsMatcher
import androidx.compose.ui.test.junit4.v2.createAndroidComposeRule
import androidx.compose.ui.test.onAllNodesWithContentDescription
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.test.core.app.ApplicationProvider
import com.crowleysimon.notes.data.NotesDatabase
import com.crowleysimon.notes.data.NotesRepository
import com.crowleysimon.notes.di.TestAppModule
import dagger.hilt.android.testing.HiltAndroidRule
import dagger.hilt.android.testing.HiltAndroidTest
import dagger.hilt.android.testing.HiltTestApplication
import java.time.Duration
import java.time.Instant
import javax.inject.Inject
import kotlinx.coroutines.runBlocking
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.Shadows.shadowOf
import org.robolectric.annotation.Config

/**
 * The overdue comparison ticks while a note is open.
 *
 * The drawn colour is device-only, so the production code publishes the same
 * comparison as a semantics state ("Upcoming"/"Overdue"); with the pin-able
 * `MutableTestClock` the comparison can be flipped while the screen stays
 * composed, and the 30 s ticker is advanced on the main looper. Without the
 * ticker (a one-shot `clock.millis()`) the flip never lands and the test fails.
 */
@HiltAndroidTest
@RunWith(RobolectricTestRunner::class)
@Config(application = HiltTestApplication::class, sdk = [34], qualifiers = "w360dp-h800dp")
class OverdueTickFlowTest {
    @get:Rule(order = 0)
    val hiltRule = HiltAndroidRule(this)

    @get:Rule(order = 1)
    val composeRule = createAndroidComposeRule<MainActivity>()

    @Inject
    lateinit var repository: NotesRepository

    @Inject
    lateinit var database: NotesDatabase

    private val base = Instant.parse("2026-09-11T10:00:00Z")

    @Before
    fun setUp() {
        hiltRule.inject()
        shadowOf(ApplicationProvider.getApplicationContext<Application>())
            .grantPermissions(Manifest.permission.RECORD_AUDIO, Manifest.permission.POST_NOTIFICATIONS)
        TestAppModule.clock.reset()
        runBlocking { database.clearAllTables() }
    }

    @After
    fun tearDown() {
        TestAppModule.clock.reset()
    }

    private fun assertState(text: String) {
        composeRule.onNode(
            SemanticsMatcher.expectValue(SemanticsProperties.StateDescription, text),
        ).assertExists()
    }

    private fun onScreenContentDescription(text: String): Boolean =
        composeRule.onAllNodesWithContentDescription(text).fetchSemanticsNodes().isNotEmpty()

    /** Moves the pinned clock past the reminder and fires the 30 s ticker. */
    private fun advancePastTheTick() {
        TestAppModule.clock.advanceBy(Duration.ofMinutes(15))
        shadowOf(Looper.getMainLooper()).idleFor(Duration.ofSeconds(31))
        composeRule.waitForIdle()
    }

    @Test
    fun `the note reminder line flips to overdue while the screen is open`() {
        TestAppModule.clock.pin(base)
        val id = runBlocking { repository.createTextNote("Call Mum") }
        runBlocking { repository.setNoteReminder(id, base.toEpochMilli() + 10 * 60_000) }

        composeRule.onNodeWithText("Call Mum").performClick()
        composeRule.waitForIdle()
        assertState("Upcoming")
        assertEquals(0, onScreenNodesWithState("Overdue"))

        advancePastTheTick()

        assertState("Overdue")
        assertEquals(0, onScreenNodesWithState("Upcoming"))
    }

    @Test
    fun `an item reminder bell is drawn and flips to overdue while the note is open`() {
        TestAppModule.clock.pin(base)
        val id = runBlocking { repository.createChecklist("Chores", listOf("Bins")) }
        val itemId = runBlocking { repository.getNote(id) }!!.activeItems.single().id
        runBlocking { repository.setItemReminder(itemId, base.toEpochMilli() + 10 * 60_000) }

        composeRule.onNodeWithText("Chores").performClick()
        composeRule.waitForIdle()
        assertTrue("the item's bell must be drawn", onScreenContentDescription("Reminder"))
        assertEquals("the item's reminder state must be drawn", 1, onScreenNodesWithState("Upcoming"))

        advancePastTheTick()

        assertTrue("the bell must stay while overdue", onScreenContentDescription("Reminder"))
        assertEquals("the item's reminder state must stay", 1, onScreenNodesWithState("Overdue"))
    }

    private fun onScreenNodesWithState(text: String): Int =
        composeRule.onAllNodes(
            SemanticsMatcher.expectValue(SemanticsProperties.StateDescription, text),
        ).fetchSemanticsNodes().size
}
