package com.crowleysimon.notes

import android.Manifest
import android.app.AlarmManager
import android.app.Application
import android.app.Notification
import android.app.NotificationManager
import android.app.PendingIntent
import android.content.Context
import android.content.Intent
import androidx.test.core.app.ApplicationProvider
import com.crowleysimon.notes.MainActivity
import com.crowleysimon.notes.ui.screens.note.NoteViewModel
import java.time.Clock
import com.crowleysimon.notes.data.NoteListItem
import com.crowleysimon.notes.data.NotesRepository
import com.crowleysimon.notes.data.ReminderTarget
import com.crowleysimon.notes.reminders.ReminderActionHandler
import com.crowleysimon.notes.reminders.AlarmReminderScheduler
import com.crowleysimon.notes.reminders.ReminderNotifications
import com.crowleysimon.notes.reminders.ReminderCleanup
import com.crowleysimon.notes.reminders.ReminderReceiver
import com.crowleysimon.notes.reminders.ReminderScheduler
import dagger.hilt.android.testing.HiltAndroidRule
import dagger.hilt.android.testing.HiltAndroidTest
import dagger.hilt.android.testing.HiltTestApplication
import javax.inject.Inject
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.runBlocking
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.Robolectric
import org.robolectric.RobolectricTestRunner
import org.robolectric.Shadows.shadowOf
import org.robolectric.annotation.Config
import org.robolectric.shadows.ShadowAlarmManager
import org.robolectric.shadows.ShadowAlarmManager.ScheduledAlarm
import org.robolectric.shadows.ShadowLooper

/**
 * Tier 5 for the reminder service: real alarms, fired by the platform, into the real
 * receiver, onto the real notification manager.
 *
 * `MenuAndReminderFlowTest` already proves the scheduler is wired — a preset chosen
 * with OK arms a real `RTC_WAKEUP` alarm. It stops there, and everything *after* the
 * alarm fires was untested, which is the half of the feature a user actually meets:
 *
 *  - the alarm firing. `ShadowAlarmManager.fireAlarm` delivers the armed
 *    `PendingIntent` the way the platform would, so the production receiver runs with
 *    Hilt injection, reads the real database and posts through the real
 *    `NotificationManagerCompat`.
 *  - the two notification actions. Their `PendingIntent`s are read back off the
 *    notification the app really posted, so the action string, request code and extras
 *    are the production ones — and `Snooze` is a second platform round trip, because
 *    it has to re-arm a real alarm.
 *  - the two permission gates. Notifications being switched off must stop the
 *    notification *without* eating the fired reminder's clearing, and the
 *    exact-alarm permission decides whether the alarm is exact or merely
 *    allowed while idle.
 *  - the re-arm broadcasts. Android deletes armed alarms on reboot and on a time
 *    change, so `BootReceiver` and `ExactAlarmPermissionReceiver` re-arm from the
 *    database. These are sent as real broadcasts resolved through the manifest, so
 *    the receivers under test are the ones the system would run, with injection.
 *
 * There is no activity in this file on purpose: everything here is the service
 * boundary, driven the way the platform drives it.
 */
@HiltAndroidTest
@RunWith(RobolectricTestRunner::class)
@Config(application = HiltTestApplication::class, sdk = [34])
class ReminderAlarmFlowTest {
    @get:Rule(order = 0)
    val hiltRule = HiltAndroidRule(this)

    @Inject
    lateinit var repository: NotesRepository

    @Inject
    lateinit var scheduler: ReminderScheduler

    @Inject
    lateinit var cleanup: ReminderCleanup

    @Inject
    lateinit var clock: Clock

    private lateinit var context: Context

    @Before
    fun setUp() {
        hiltRule.inject()
        context = ApplicationProvider.getApplicationContext()
        shadowOf(context as Application)
            .grantPermissions(Manifest.permission.POST_NOTIFICATIONS)
        shadowOf(notificationManager()).setNotificationsEnabled(true)
        ShadowAlarmManager.setCanScheduleExactAlarms(true)
        // No clearAllTables here: the graph — and with it the in-memory database — is
        // rebuilt for every test method, so each test starts empty. Room's clear
        // blocks on the transaction executor, which a Robolectric test without an
        // activity and a running looper never gets to run.
    }

    @After
    fun tearDown() {
        // The exact-alarm switch is static state in Robolectric's shadow, so leaving
        // it off would leak into the next class in the run.
        ShadowAlarmManager.setCanScheduleExactAlarms(true)
    }

    // ---------------------------------------------------------------- helpers

    private fun alarmManager(): AlarmManager = context.getSystemService(AlarmManager::class.java)

    private fun notificationManager(): NotificationManager =
        context.getSystemService(NotificationManager::class.java)

    private fun scheduledAlarms(): List<ScheduledAlarm> = shadowOf(alarmManager()).scheduledAlarms

    private fun target(noteId: String, itemId: String? = null) =
        ReminderTarget(noteId = noteId, itemId = itemId, text = "", noteTitle = "")

    private fun seedNote(body: String): String = runBlocking { repository.createTextNote(body) }

    private fun reminderOf(noteId: String): Long? =
        runBlocking { repository.getNote(noteId)?.note?.reminderAt }

    private fun itemReminderOf(noteId: String, itemId: String): Long? = runBlocking {
        repository.getNote(noteId)?.items?.firstOrNull { it.id == itemId }?.reminderAt
    }

    /** The list-screen row for [id], exactly what `ListScreen` draws the bell from. */
    private fun listRow(id: String): NoteListItem =
        runBlocking { repository.observeNotes().first() }.single { it.id == id }

    private fun posted(): List<Notification> = shadowOf(notificationManager()).allNotifications

    private fun titleOf(notification: Notification): String? =
        notification.extras.getString(Notification.EXTRA_TITLE)

    private fun textOf(notification: Notification): String? =
        notification.extras.getString(Notification.EXTRA_TEXT)

    /**
     * The receiver runs on `Dispatchers.IO` behind `goAsync`, so its effect lands on
     * a later turn than the broadcast. Polling for the condition is the honest wait
     * (guidelines §6); a fixed sleep then assert would be a race.
     *
     * The bound counts attempts rather than comparing a wall clock on purpose: in a
     * Robolectric test with no activity the simulated clock does not advance on its
     * own, so a `SystemClock.uptimeMillis()` deadline never arrives and the wait
     * hangs instead of failing. Counting attempts cannot hang.
     *
     * Each attempt idles the main looper first. A broadcast is delivered there, and
     * the receivers here run behind `goAsync`, so a test that never idles the looper
     * waits for a receiver that was never called — which looks exactly like a receiver
     * that does nothing.
     */
    private fun awaitCondition(what: String, attempts: Int = 1_000, read: () -> Boolean) {
        repeat(attempts) {
            ShadowLooper.idleMainLooper()
            if (read()) return
            Thread.sleep(10)
        }
        throw AssertionError("timed out waiting for $what")
    }

    private fun fire(alarm: ScheduledAlarm) {
        shadowOf(alarmManager()).fireAlarm(alarm)
        // Delivery lands on the main looper; the receiver's work follows on Dispatchers.IO.
        ShadowLooper.idleMainLooper()
    }

    private fun fireOnlyAlarm() = fire(scheduledAlarms().single())

    /** The armed alarm whose intent names [noteId]. */
    private fun alarmFor(noteId: String): ScheduledAlarm = scheduledAlarms().first {
        shadowOf(it.operation).savedIntent.getStringExtra(ReminderReceiver.EXTRA_NOTE_ID) == noteId
    }

    /** Delivers a `PendingIntent` the way the platform does when its action is used. */
    private fun deliver(pendingIntent: PendingIntent) {
        pendingIntent.send()
        ShadowLooper.idleMainLooper()
    }

    private fun actionNamed(vararg words: String): PendingIntent =
        posted().single().actions.first { action -> words.all { action.title.contains(it, true) } }
            .actionIntent!!

    // ------------------------------------------------------------------ tests

    /**
     * The end-to-end path a user relies on: a reminder in the database becomes a real
     * alarm with the right type, trigger time and intent, and firing it posts a real
     * notification whose title and text are the note's. That visible notification keeps
     * the delivered due time so its guarded Snooze/Mark-done actions can resolve it.
     */
    @Test
    fun an_armed_alarm_fires_into_a_real_notification_with_exact_token_actions() {
        val id = seedNote("Call the dentist")
        val at = System.currentTimeMillis() + 3_600_000
        runBlocking { repository.setNoteReminder(id, at) }

        runBlocking { scheduler.schedule(target(id), at) }

        val alarm = scheduledAlarms().single()
        assertEquals(AlarmManager.RTC_WAKEUP, alarm.type)
        assertEquals(at, alarm.triggerAtTime)
        assertEquals(
            "an exact alarm has no window",
            ShadowAlarmManager.WINDOW_EXACT,
            alarm.windowLengthMs,
        )
        assertTrue("the alarm must be allowed while idle", alarm.isAllowWhileIdle)
        // The intent the platform will deliver names the app's own receiver and the
        // note it is for: a PendingIntent with the wrong component, or a missing
        // extra, would fire into nothing at all.
        val saved = shadowOf(alarm.operation).savedIntent
        assertEquals(ReminderReceiver::class.java.name, saved.component?.className)
        assertEquals(id, saved.getStringExtra(ReminderReceiver.EXTRA_NOTE_ID))
        assertNull(saved.getStringExtra(ReminderReceiver.EXTRA_ITEM_ID))

        fireOnlyAlarm()

        awaitCondition("the reminder notification") { posted().isNotEmpty() }
        val notification = posted().single()
        assertEquals("Call the dentist", titleOf(notification))
        assertEquals("Call the dentist", textOf(notification))
        assertEquals("Snooze and Mark done are the actions offered", 2, notification.actions.size)
        assertEquals(
            "a visible notification retains its exact token until Snooze or Mark done",
            at,
            reminderOf(id),
        )
    }

    /**
     * Snooze is the promise the notification makes, and it is another platform round
     * trip: the action `PendingIntent` is read back off the posted notification, so
     * this exercises the production action string, request code and extras, and the
     * alarm it re-arms is a real one.
     */
    @Test
    fun snooze_re_arms_a_real_alarm_ten_minutes_out_and_dismisses_the_notification() {
        val id = seedNote("Take the bread out")
        val at = System.currentTimeMillis() + 60_000
        runBlocking { repository.setNoteReminder(id, at) }
        runBlocking { scheduler.schedule(target(id), at) }
        fireOnlyAlarm()
        awaitCondition("the reminder notification") { posted().isNotEmpty() }

        val before = System.currentTimeMillis()
        deliver(actionNamed("Snooze"))

        awaitCondition("the snoozed alarm") { scheduledAlarms().size == 1 }
        val snoozed = scheduledAlarms().single()
        assertEquals(AlarmManager.RTC_WAKEUP, snoozed.type)
        val delay = snoozed.triggerAtTime - before
        assertTrue(
            "snooze must re-arm about ten minutes out, was $delay ms",
            delay in (ReminderActionHandler.SNOOZE_MILLIS - 5_000)..(ReminderActionHandler.SNOOZE_MILLIS + 60_000),
        )
        assertEquals(
            "the stored reminder and the re-armed alarm must be the same instant",
            snoozed.triggerAtTime,
            reminderOf(id),
        )
        awaitCondition("the notification to be dismissed") { posted().isEmpty() }
    }

    /**
     * Mark done is the other action: it clears the reminder and takes the notification
     * away, and it must not re-arm anything — a "done" reminder that comes back would
     * be worse than no reminder at all.
     */
    @Test
    fun mark_done_clears_the_reminder_without_re_arming_anything() {
        val id = seedNote("Renew the parking permit")
        val at = System.currentTimeMillis() + 60_000
        runBlocking { repository.setNoteReminder(id, at) }
        runBlocking { scheduler.schedule(target(id), at) }
        fireOnlyAlarm()
        awaitCondition("the reminder notification") { posted().isNotEmpty() }

        deliver(actionNamed("Mark done"))

        awaitCondition("the notification to be dismissed") { posted().isEmpty() }
        assertNull("the reminder must be cleared", reminderOf(id))
        assertTrue("and nothing re-armed", scheduledAlarms().isEmpty())
    }

    /**
     * The permission gate, and the reason it matters: with notifications switched
     * off the app cannot tell the user anything, so it must still *consume* the
     * fired reminder rather than silently leave a past `reminderAt` stored. A
     * stored past reminder paints the list row Overdue forever with no
     * notification to dismiss, and no alarm is left to clear it. Both halves are
     * asserted: nothing may be posted *and* the reminder is cleared — the stored
     * `reminderAt` becomes null and the list row no longer reports Overdue.
     */
    @Test
    fun a_fired_alarm_clears_the_reminder_even_when_notifications_are_denied() {
        val id = seedNote("Water the plants")
        val at = System.currentTimeMillis() - 60_000
        // Keep an already-armed, newly-due alarm while notifications are off. The scheduler
        // deliberately cancels newly submitted past reminders instead of arming them again.
        runBlocking { repository.setNoteReminder(id, at) }
        val pendingAlarm = runBlocking {
            (scheduler as AlarmReminderScheduler).pendingIntentAt(
                requireNotNull(repository.reminderOperation(target(id))),
                at,
                PendingIntent.FLAG_UPDATE_CURRENT,
            )
        }!!
        alarmManager().setExactAndAllowWhileIdle(AlarmManager.RTC_WAKEUP, at, pendingAlarm)
        shadowOf(notificationManager()).setNotificationsEnabled(false)

        assertEquals("setup: the past reminder is stored", at, reminderOf(id))
        assertTrue(
            "setup: a stored past reminder reports the list row Overdue",
            listRow(id).reminderOverdue,
        )

        fireOnlyAlarm()

        awaitCondition("the fired reminder to be cleared") { reminderOf(id) == null }
        assertTrue("nothing may be posted while notifications are off", posted().isEmpty())
        assertNull("reminderAt must be null once the alarm has fired", reminderOf(id))
        assertFalse("the list row must no longer report Overdue", listRow(id).reminderOverdue)
        assertFalse("and no reminder bell remains", listRow(id).hasReminder)
    }

    /**
     * Without the exact-alarm permission the app must still arm the reminder, just
     * inexactly — the choice is between a late reminder and no reminder at all. Both
     * halves are asserted, so arming nothing, or arming exactly regardless, fails.
     */
    @Test
    fun without_the_exact_alarm_permission_the_reminder_is_still_armed_inexactly() {
        val id = seedNote("Pay the electricity bill")
        val at = System.currentTimeMillis() + 7_200_000
        runBlocking { repository.setNoteReminder(id, at) }
        ShadowAlarmManager.setCanScheduleExactAlarms(false)

        runBlocking { scheduler.schedule(target(id), at) }

        val alarm = scheduledAlarms().single()
        assertEquals("the reminder must still be armed", at, alarm.triggerAtTime)
        assertEquals(AlarmManager.RTC_WAKEUP, alarm.type)
        assertEquals(
            "an inexact alarm has a window, an exact one has none",
            ShadowAlarmManager.WINDOW_HEURISTIC,
            alarm.windowLengthMs,
        )
        assertTrue("and it must still be allowed while idle", alarm.isAllowWhileIdle)
    }

    /** The same reminder with the permission granted is exact — the Settings row's point. */
    @Test
    fun with_the_exact_alarm_permission_the_alarm_is_exact() {
        val id = seedNote("Pay the electricity bill")
        val at = System.currentTimeMillis() + 7_200_000
        runBlocking { repository.setNoteReminder(id, at) }
        ShadowAlarmManager.setCanScheduleExactAlarms(true)

        runBlocking { scheduler.schedule(target(id), at) }

        assertEquals(ShadowAlarmManager.WINDOW_EXACT, scheduledAlarms().single().windowLengthMs)
    }

    /**
     * Android deletes armed alarms on reboot, so the app re-arms from the database.
     * The broadcast is sent as the system sends it — an implicit `BOOT_COMPLETED`
     * resolved through the manifest — so the receiver under test is the declared one,
     * with Hilt injection.
     *
     * Only *future* reminders come back: one in the past must not be re-armed, or the
     * app would buzz for a moment that has already gone.
     */
    @Test
    fun a_boot_broadcast_re_arms_every_future_reminder_and_nothing_else() {
        val future = seedNote("Standup")
        val past = seedNote("Yesterday's retro")
        seedNote("No reminder here")
        val futureAt = System.currentTimeMillis() + 3_600_000
        val pastAt = System.currentTimeMillis() - 3_600_000
        runBlocking {
            repository.setNoteReminder(future, futureAt)
            repository.setNoteReminder(past, pastAt)
        }

        context.sendBroadcast(Intent(Intent.ACTION_BOOT_COMPLETED))
        ShadowLooper.idleMainLooper()

        awaitCondition("the reminders to be re-armed") { scheduledAlarms().size == 1 }
        val alarm = scheduledAlarms().single()
        assertEquals(futureAt, alarm.triggerAtTime)
        assertEquals(AlarmManager.RTC_WAKEUP, alarm.type)
        assertEquals(
            "only the future note may be re-armed",
            future,
            shadowOf(alarm.operation).savedIntent.getStringExtra(ReminderReceiver.EXTRA_NOTE_ID),
        )
    }

    /**
     * A time change moves every future reminder's wall-clock instant, so the app
     * re-arms on `TIMEZONE_CHANGED` and `TIME_SET` as well. The stored instant is
     * epoch-based, so what is asserted is that the alarm is re-armed at all: a
     * receiver that ignored the action would leave the queue empty.
     */
    @Test
    fun a_time_change_broadcast_re_arms_the_stored_reminders() {
        val id = seedNote("Check the oven")
        val at = System.currentTimeMillis() + 5_400_000
        runBlocking { repository.setNoteReminder(id, at) }

        context.sendBroadcast(Intent(Intent.ACTION_TIMEZONE_CHANGED))
        ShadowLooper.idleMainLooper()

        awaitCondition("the reminder to be re-armed") { scheduledAlarms().size == 1 }
        assertEquals(at, scheduledAlarms().single().triggerAtTime)
    }

    /**
     * The manifest's filter names both `TIME_SET` and `TIMEZONE_CHANGED`, and a time
     * change moves every wall-clock reminder just like a zone change. The broadcast is
     * the platform's `ACTION_TIME_CHANGED` (whose value is `android.intent.action.TIME_SET`),
     * sent through the manifest so the declared receiver is the one under test.
     */
    @Test
    fun a_time_set_broadcast_re_arms_the_stored_reminders() {
        val id = seedNote("Check the oven")
        val at = System.currentTimeMillis() + 5_400_000
        runBlocking { repository.setNoteReminder(id, at) }

        context.sendBroadcast(Intent(Intent.ACTION_TIME_CHANGED))
        ShadowLooper.idleMainLooper()

        awaitCondition("the reminder to be re-armed after TIME_SET") {
            scheduledAlarms().size == 1
        }
        assertEquals(at, scheduledAlarms().single().triggerAtTime)
    }

    /**
     * Granting the exact-alarm permission re-arms as well, because Android deletes the
     * pending alarms when it is revoked. Both halves are asserted on the *same*
     * reminder: first the inexact alarm the user had, then the exact one they get after
     * granting — which is exactly what the Settings row asks them to do.
     */
    @Test
    fun the_exact_alarm_permission_broadcast_re_arms_as_an_exact_alarm() {
        val id = seedNote("Collect the dry cleaning")
        val at = System.currentTimeMillis() + 90_000
        runBlocking { repository.setNoteReminder(id, at) }

        ShadowAlarmManager.setCanScheduleExactAlarms(false)
        context.sendBroadcast(Intent(EXACT_ALARM_PERMISSION_CHANGED))
        ShadowLooper.idleMainLooper()
        awaitCondition("the inexact reminder to be armed") { scheduledAlarms().size == 1 }
        assertEquals(
            ShadowAlarmManager.WINDOW_HEURISTIC,
            scheduledAlarms().single().windowLengthMs,
        )

        ShadowAlarmManager.setCanScheduleExactAlarms(true)
        context.sendBroadcast(Intent(EXACT_ALARM_PERMISSION_CHANGED))
        ShadowLooper.idleMainLooper()

        awaitCondition("the reminder to be re-armed exactly") {
            scheduledAlarms().singleOrNull()?.windowLengthMs == ShadowAlarmManager.WINDOW_EXACT
        }
        assertEquals(at, scheduledAlarms().single().triggerAtTime)
    }

    /**
     * Re-arming is idempotent, because the app re-arms on every start: the same
     * reminder must not accumulate a queue of duplicate alarms, or the phone buzzes
     * once per launch.
     */
    @Test
    fun re_arming_the_same_reminder_repeatedly_leaves_one_alarm() {
        val id = seedNote("Book the dentist")
        val at = System.currentTimeMillis() + 3_600_000
        runBlocking { repository.setNoteReminder(id, at) }

        runBlocking { scheduler.rescheduleAll() }
        runBlocking { scheduler.rescheduleAll() }
        runBlocking { scheduler.rescheduleAll() }

        assertEquals(1, scheduledAlarms().size)
        assertEquals(at, scheduledAlarms().single().triggerAtTime)
    }

    /**
     * Deleting a note has to take its alarms with it, through the app's own cleanup
     * path — the one the More menu's "Delete note" runs, which cancels the note's
     * alarm and every item alarm under it before dropping the row.
     *
     * The assertion is on the platform, not on a fake: after the delete the queue must
     * be empty, so a phone cannot buzz for a note the user just threw away.
     */
    @Test
    fun deleting_a_note_disarms_its_alarm_and_every_item_alarm_under_it() {
        val noteId = seedNote("Cancel the milk delivery")
        val itemId = runBlocking { repository.appendItems(noteId, listOf("Return the bottles"))[0] }
        val noteAt = System.currentTimeMillis() + 3_600_000
        val itemAt = System.currentTimeMillis() + 60_000
        runBlocking {
            repository.setNoteReminder(noteId, noteAt)
            repository.setItemReminder(itemId, itemAt)
        }
        runBlocking { scheduler.rescheduleAll() }
        assertEquals("the note and the item are both armed", 2, scheduledAlarms().size)

        runBlocking { cleanup.cancelForNote(noteId) }
        runBlocking { repository.deleteNote(noteId) }

        assertTrue("a deleted note's alarms must be disarmed", scheduledAlarms().isEmpty())
    }

    /** Cancelling takes the alarm away at the platform — the Remind screen's last row. */
    @Test
    fun cancelling_a_target_disarms_its_alarm() {
        val id = seedNote("Ring the plumber")
        val at = System.currentTimeMillis() + 3_600_000
        runBlocking { repository.setNoteReminder(id, at) }
        runBlocking { scheduler.schedule(target(id), at) }
        assertEquals(1, scheduledAlarms().size)

        runBlocking { scheduler.cancel(target(id)) }

        assertTrue("cancelling must take the alarm away", scheduledAlarms().isEmpty())
    }

    /**
     * A checklist item is its own reminder target with its own alarm: the note and the
     * item are separately armable, and the two PendingIntents are distinguishable —
     * which is what lets the receiver tell them apart when one fires.
     */
    @Test
    fun a_checklist_item_is_its_own_alarm_target() {
        val noteId = seedNote("Shopping")
        val itemId = runBlocking { repository.appendItems(noteId, listOf("Masks"))[0] }
        val noteAt = System.currentTimeMillis() + 3_600_000
        val itemAt = System.currentTimeMillis() + 60_000
        runBlocking { scheduler.schedule(target(noteId), noteAt) }
        runBlocking { scheduler.schedule(target(noteId, itemId), itemAt) }

        val alarms = scheduledAlarms()
        assertEquals("the note and the item are two alarms", 2, alarms.size)
        val byItem = alarms.associateBy {
            shadowOf(it.operation).savedIntent.getStringExtra(ReminderReceiver.EXTRA_ITEM_ID)
        }
        // Two keys, one the item id and one the *absent* item id: that is what tells
        // the two PendingIntents apart, and therefore what lets the receiver tell a
        // note reminder from an item reminder when one fires.
        assertEquals(setOf(itemId, null), byItem.keys)
        assertEquals(itemAt, byItem[itemId]!!.triggerAtTime)
        assertEquals(noteAt, byItem[null]!!.triggerAtTime)
    }

    /**
     * Firing an *item* reminder titles the notification with the checklist's title and
     * the text with the item. Its visible actions retain the item's exact due-time token,
     * while the note's own reminder stays untouched — the two are independent.
     */
    @Test
    fun firing_an_item_reminder_keeps_exact_actions_and_keeps_the_note() {
        val noteId = seedNote("Shopping")
        val itemId = runBlocking { repository.appendItems(noteId, listOf("Blue disposable masks"))[0] }
        val noteAt = System.currentTimeMillis() + 3_600_000
        val itemAt = System.currentTimeMillis() + 60_000
        runBlocking {
            repository.setNoteReminder(noteId, noteAt)
            repository.setItemReminder(itemId, itemAt)
        }
        runBlocking { scheduler.rescheduleAll() }

        fire(
            scheduledAlarms().first {
                shadowOf(it.operation).savedIntent
                    .getStringExtra(ReminderReceiver.EXTRA_ITEM_ID) == itemId
            },
        )

        awaitCondition("the item notification") { posted().isNotEmpty() }
        val notification = posted().single()
        assertEquals("Shopping", titleOf(notification))
        assertEquals("Blue disposable masks", textOf(notification))
        assertEquals(
            "visible item actions retain the exact delivered due-time token",
            itemAt,
            itemReminderOf(noteId, itemId),
        )
        assertEquals(
            "the note's own reminder must be untouched",
            noteAt,
            reminderOf(noteId),
        )
    }

    /**
     * A checked item is not a pending chore, so it must not be armed in the first
     * place — otherwise the user ticks something off and still gets buzzed for it.
     */
    @Test
    fun a_ticked_item_is_not_re_armed() {
        val noteId = seedNote("Shopping")
        val itemId = runBlocking { repository.appendItems(noteId, listOf("Masks"))[0] }
        val itemAt = System.currentTimeMillis() + 60_000
        runBlocking {
            repository.setItemReminder(itemId, itemAt)
            repository.setItemChecked(itemId, true)
        }

        runBlocking { scheduler.rescheduleAll() }

        assertTrue("a done item must not be re-armed", scheduledAlarms().isEmpty())
    }

    /**
     * An alarm that fires for a note which no longer exists posts nothing, rather than
     * announcing something the user deleted an hour ago.
     *
     * The negative alone would pass against a receiver that never ran at all, so the
     * same test fires a live note's alarm too and waits for *its* notification: that
     * arrival is the receiver having run, and it is the condition the old
     * `Thread.sleep(300)` was standing in for. Both alarms are fired back to back, so
     * when the live one has posted, the deleted one has had the same window — and
     * exactly one notification is allowed to exist.
     */
    @Test
    fun firing_a_deleted_notes_alarm_posts_nothing_where_a_live_one_posts() {
        val deleted = seedNote("Deleted before it fired")
        val deletedAt = System.currentTimeMillis() + 60_000
        runBlocking { repository.setNoteReminder(deleted, deletedAt) }
        runBlocking { scheduler.schedule(target(deleted), deletedAt) }
        runBlocking { repository.deleteNote(deleted) }

        val live = seedNote("Still here")
        val liveAt = System.currentTimeMillis() + 60_000
        runBlocking { repository.setNoteReminder(live, liveAt) }
        runBlocking { scheduler.schedule(target(live), liveAt) }

        fire(alarmFor(deleted))
        fire(alarmFor(live))

        awaitCondition("the live note's reminder notification") { posted().isNotEmpty() }
        assertEquals("only the live note's reminder may be posted", 1, posted().size)
        assertEquals("and it is the live note's", "Still here", titleOf(posted().single()))
    }

    /**
     * The startup sweep. `MainActivity.onCreate` calls `rescheduleAll` on every start
     * because revoking the exact-alarm permission deletes the armed alarms without a
     * broadcast. Nothing asserted that the call is actually there: the boot and
     * time-change tests drive the receivers directly, so the activity's own sweep was
     * uncovered.
     *
     * A real activity is launched over a seeded mix — a future unchecked note, a past
     * note, and a checked checklist item with a future reminder. Only the first is a
     * pending chore, so exactly one alarm may be armed, at the future note's instant.
     */
    @Test
    fun the_startup_sweep_arms_exactly_the_future_unchecked_reminders() {
        val futureNote = seedNote("Future note")
        val pastNote = seedNote("Past note")
        val checklist = runBlocking { repository.createChecklist("Chores", listOf("Bins")) }
        val itemId = runBlocking { repository.getNote(checklist) }!!.activeItems.single().id
        val futureAt = System.currentTimeMillis() + 3_600_000
        val pastAt = System.currentTimeMillis() - 3_600_000
        runBlocking {
            repository.setNoteReminder(futureNote, futureAt)
            repository.setNoteReminder(pastNote, pastAt)
            repository.setItemReminder(itemId, futureAt + 60_000)
            repository.setItemChecked(itemId, true)
        }
        assertTrue("nothing may be armed before the activity starts", scheduledAlarms().isEmpty())

        val activity = Robolectric.buildActivity(MainActivity::class.java).setup()
        try {
            awaitCondition("the startup sweep to arm the future reminder") {
                scheduledAlarms().isNotEmpty()
            }
            assertEquals(
                "only the future, unchecked reminder may be armed",
                1,
                scheduledAlarms().size,
            )
            val alarm = scheduledAlarms().single()
            assertEquals(futureAt, alarm.triggerAtTime)
            assertEquals(
                futureNote,
                shadowOf(alarm.operation).savedIntent
                    .getStringExtra(ReminderReceiver.EXTRA_NOTE_ID),
            )
        } finally {
            activity.pause().stop().destroy()
        }
    }

    /**
     * The channel is created on demand at high importance, which is what makes a
     * reminder a heads-up notification rather than a silent row in the shade.
     */
    @Test
    fun firing_creates_the_reminder_channel_at_high_importance() {
        val id = seedNote("Standup in five")
        val at = System.currentTimeMillis() + 60_000
        runBlocking { repository.setNoteReminder(id, at) }
        runBlocking { scheduler.schedule(target(id), at) }

        fireOnlyAlarm()

        awaitCondition("the notification") { posted().isNotEmpty() }
        val channel = notificationManager()
            .getNotificationChannel(ReminderNotifications.CHANNEL_ID)
        assertNotNull("the reminder channel must exist", channel)
        assertEquals(NotificationManager.IMPORTANCE_HIGH, channel!!.importance)
    }

    /**
     * The Back path off an emptied checklist, and the one that motivated
     * `cleanup.cancelForNote` on this path.
     *
     * Back calls [NoteViewModel.deleteIfEmptyChecklist] with no ceremony: if the note
     * is a checklist with a blank body and nothing left in it, the note is deleted on
     * the spot, without asking. Before the fix that delete went straight to the
     * repository, so the alarm the note had been given stayed armed in the platform
     * and the phone rang an hour later for a note the user had just thrown away. And
     * it could not be mopped up afterwards: `rescheduleAll` only ever adds, and
     * `AlarmManager` has no API to enumerate what is pending, so once the orphan
     * exists there is no way to find it.
     *
     * The fixture is a blank-bodied checklist whose only item has been removed, so
     * `activeItems` is empty -- note that emptiness is `deletedAt`, not `checked`, so
     * the item has to be deleted rather than ticked. The item carries no reminder,
     * which is why exactly one alarm is armed here: the note's own.
     *
     * Driven through the real [NoteViewModel] built by the real Hilt factory, so the
     * [ReminderCleanup] doing the cancelling is the graph's own singleton wired to the
     * real `AlarmManager`. The assertion is on the platform's alarm queue.
     */
    @Test
    fun back_off_an_emptied_checklist_takes_its_alarm_with_it() {
        val noteId = runBlocking { repository.createChecklist("") }
        val itemId = runBlocking { repository.appendItems(noteId, listOf("Return the bottles"))[0] }
        runBlocking { repository.setNoteReminder(noteId, System.currentTimeMillis() + 3_600_000) }
        runBlocking { scheduler.rescheduleAll() }
        assertEquals("only the note's own alarm is armed", 1, scheduledAlarms().size)

        // The More menu's "Delete item", which is what empties a checklist. It does not
        // clean the note's reminders up -- deleting the *note* is supposed to.
        runBlocking { repository.deleteItem(itemId) }

        noteViewModel().deleteIfEmptyChecklist(noteId)

        // The delete runs on the ViewModel's own scope, so the call returns before the
        // work lands. Waiting on the note's disappearance also separates the two
        // failures this test can have: if the note were never deleted the wait times
        // out here, rather than the alarm assertion passing for the wrong reason.
        awaitCondition("the emptied checklist to be deleted") {
            runBlocking { repository.getNote(noteId) } == null
        }
        assertTrue(
            "an alarm for a note the user just deleted must not stay armed",
            scheduledAlarms().isEmpty(),
        )
    }

    /**
     * A real [NoteViewModel] over the real graph: the repository, the cleanup and the
     * clock are all this test's injected singletons, so the [ReminderCleanup] doing the
     * cancelling is the app's own, wired to the real `AlarmManager`. Built directly
     * rather than through a `ViewModelProvider.Factory` because this class has no
     * activity, and reaching the `ViewModelComponent` for the factory means an
     * `@EntryPoint`, which rewrites the generated component for every test class in
     * the module.
     */
    private fun noteViewModel(): NoteViewModel = NoteViewModel(repository, cleanup, clock)

    private companion object {
        /** The action the system sends when the exact-alarm permission changes. */
        const val EXACT_ALARM_PERMISSION_CHANGED =
            "android.app.action.SCHEDULE_EXACT_ALARM_PERMISSION_STATE_CHANGED"
    }
}