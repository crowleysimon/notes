package com.crowleysimon.notes

import android.app.AlarmManager
import android.app.Application
import android.app.NotificationManager
import androidx.test.core.app.ApplicationProvider
import com.crowleysimon.notes.data.NotesDatabase
import com.crowleysimon.notes.data.NotesRepository
import com.crowleysimon.notes.reminders.ReminderScheduler
import com.crowleysimon.notes.testing.GrantPostNotificationsRule
import com.crowleysimon.notes.testing.robots.MainActivityHost
import com.crowleysimon.notes.testing.robots.NotificationOpenRobot
import dagger.hilt.android.testing.HiltAndroidRule
import dagger.hilt.android.testing.HiltAndroidTest
import dagger.hilt.android.testing.HiltTestApplication
import javax.inject.Inject
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.Shadows.shadowOf
import org.robolectric.annotation.Config
import org.robolectric.shadows.ShadowLooper

/**
 * BG-18 end to end: an armed reminder fires through the real receiver, the
 * notification it posts is read back off the platform, and *sending its content
 * PendingIntent* opens the note in the running activity.
 *
 * `CaptureFlowTest` covers `handleNoteIntent` when called directly, and
 * `ReminderAlarmFlowTest` covers the alarm-to-notification half; neither sends
 * the production PendingIntent, so a wrong component or extra key would pass
 * both. The assertion separates the target note's screen from the list ("Open"
 * hint) and from the other seeded note.
 */
@HiltAndroidTest
@RunWith(RobolectricTestRunner::class)
@Config(application = HiltTestApplication::class, sdk = [34], qualifiers = "w360dp-h800dp")
class NotificationOpenFlowTest {
    @get:Rule(order = -1)
    val notificationsRule = GrantPostNotificationsRule()

    @get:Rule(order = 0)
    val hiltRule = HiltAndroidRule(this)

    @get:Rule(order = 1)
    val host = MainActivityHost()
    private val robot = NotificationOpenRobot(host)

    @Inject
    lateinit var repository: NotesRepository

    @Inject
    lateinit var database: NotesDatabase

    @Inject
    lateinit var scheduler: ReminderScheduler

    private lateinit var application: Application

    @Before
    fun setUp() {
        hiltRule.inject()
        application = ApplicationProvider.getApplicationContext()
        shadowOf(notificationManager()).setNotificationsEnabled(true)
        runBlocking { database.clearAllTables() }
    }

    private fun notificationManager(): NotificationManager =
        application.getSystemService(NotificationManager::class.java)

    private fun onScreen(text: String): Boolean =
        robot.onAllNodesWithText(text, substring = true).fetchSemanticsNodes().isNotEmpty()

    /** Polls a condition that completes on a background (receiver) dispatcher. */
    private fun awaitCondition(what: String, read: () -> Boolean) {
        repeat(500) {
            ShadowLooper.idleMainLooper()
            if (read()) return
            Thread.sleep(10)
        }
        throw AssertionError("timed out waiting for $what")
    }

    @Test
    fun `sending the posted reminder's content intent opens its note`() {
        val target = runBlocking { repository.createTextNote("Call the plumber\nabout the quote") }
        runBlocking { repository.createTextNote("Other note") }
        val at = System.currentTimeMillis() + 60_000
        runBlocking {
            repository.setNoteReminder(target, at)
            scheduler.rescheduleAll()
        }

        val alarmManager = application.getSystemService(AlarmManager::class.java)
        shadowOf(alarmManager).fireAlarm(shadowOf(alarmManager).scheduledAlarms.single())
        ShadowLooper.idleMainLooper()
        awaitCondition("the reminder notification") {
            shadowOf(notificationManager()).allNotifications.isNotEmpty()
        }

        val contentIntent = shadowOf(notificationManager()).allNotifications.single().contentIntent!!
        contentIntent.send()
        ShadowLooper.idleMainLooper()

        // The production PendingIntent puts the note id in the intent the platform
        // receives. Robolectric has no activity stack: send() records the launch
        // as a startActivity instead of delivering onNewIntent to the running
        // SINGLE_TOP instance, so the recorded intent is read back, asserted, and
        // handed to the activity's real onNewIntent — the method the system calls
        // on a single-top relaunch.
        val delivered = shadowOf(application).nextStartedActivity!!
        assertEquals(MainActivity::class.java.name, delivered.component?.className)
        assertEquals(
            "the content intent must carry the note's id under the app's key",
            target,
            delivered.getStringExtra(MainActivity.EXTRA_NOTE_ID),
        )
        // onNewIntent is protected; handleNoteIntent is the real method it
        // delegates to, so the delivered intent takes the production path.
        robot.runOnUiThread { robot.activity.handleNoteIntent(delivered) }
        robot.waitForIdle()

        // "Edit" is the note screen's hint and "New" only exists on the list, so
        // the pair is destination-unique; the list snippet also contains the
        // target body, so waiting on the body alone would be vacuous.
        robot.waitUntil(timeoutMillis = 5_000) { onScreen("Edit") && !onScreen("New") }
        assertTrue("the note screen must be open", onScreen("Edit"))
        assertFalse("and not the list", onScreen("New"))
        assertFalse("and not the other note", onScreen("Other note"))
    }
}
