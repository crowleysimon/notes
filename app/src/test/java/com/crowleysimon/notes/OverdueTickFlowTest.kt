package com.crowleysimon.notes

import android.Manifest
import android.app.Application
import android.os.Looper
import androidx.test.core.app.ApplicationProvider
import com.crowleysimon.notes.data.NotesDatabase
import com.crowleysimon.notes.data.NotesRepository
import com.crowleysimon.notes.di.TestAppModule
import com.crowleysimon.notes.testing.robots.NotesAppRobot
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
    val app = NotesAppRobot()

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

    /** Moves the pinned clock past the reminder and fires the 30 s ticker. */
    private fun advancePastTheTick() {
        TestAppModule.clock.advanceBy(Duration.ofMinutes(15))
        shadowOf(Looper.getMainLooper()).idleFor(Duration.ofSeconds(31))
        app.waitForIdle()
    }

    @Test
    fun `the note reminder line flips to overdue while the screen is open`() {
        TestAppModule.clock.pin(base)
        val id = runBlocking { repository.createTextNote("Call Mum") }
        runBlocking { repository.setNoteReminder(id, base.toEpochMilli() + 10 * 60_000) }

        app.list.openNote("Call Mum")
        app.note.assertReminderState("Upcoming")
        assertEquals(0, app.note.countReminderState("Overdue"))

        advancePastTheTick()

        app.note.assertReminderState("Overdue")
        assertEquals(0, app.note.countReminderState("Upcoming"))
    }

    @Test
    fun `an item reminder bell is drawn and flips to overdue while the note is open`() {
        TestAppModule.clock.pin(base)
        val id = runBlocking { repository.createChecklist("Chores", listOf("Bins")) }
        val itemId = runBlocking { repository.getNote(id) }!!.activeItems.single().id
        runBlocking { repository.setItemReminder(itemId, base.toEpochMilli() + 10 * 60_000) }

        app.list.openNote("Chores")
        assertTrue("the item's bell must be drawn", app.note.hasReminderBell())
        assertEquals("the item's reminder state must be drawn", 1, app.note.countReminderState("Upcoming"))

        advancePastTheTick()

        assertTrue("the bell must stay while overdue", app.note.hasReminderBell())
        assertEquals("the item's reminder state must stay", 1, app.note.countReminderState("Overdue"))
    }
}
