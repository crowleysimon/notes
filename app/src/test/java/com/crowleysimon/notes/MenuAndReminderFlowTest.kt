package com.crowleysimon.notes

import android.Manifest
import android.app.AlarmManager
import android.app.Application
import android.app.DatePickerDialog
import android.app.TimePickerDialog
import android.content.DialogInterface
import android.content.Intent
import android.os.Looper
import android.provider.Settings
import android.view.KeyEvent
import androidx.compose.ui.test.onAllNodesWithText
import androidx.compose.ui.test.onNodeWithText
import androidx.test.core.app.ApplicationProvider
import com.crowleysimon.notes.data.NotesDatabase
import com.crowleysimon.notes.data.NotesRepository
import com.crowleysimon.notes.reminders.ReminderNotifications
import com.crowleysimon.notes.reminders.ReminderReceiver
import com.crowleysimon.notes.reminders.ReminderScheduler
import com.crowleysimon.notes.settings.SettingsStore
import com.crowleysimon.notes.testing.GrantPostNotificationsRule
import com.crowleysimon.notes.testing.nextStartedIntent
import com.crowleysimon.notes.testing.robots.NotesAppRobot
import dagger.hilt.android.testing.HiltAndroidRule
import dagger.hilt.android.testing.HiltAndroidTest
import dagger.hilt.android.testing.HiltTestApplication
import javax.inject.Inject
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withTimeoutOrNull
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
import org.robolectric.RobolectricTestRunner
import org.robolectric.Shadows.shadowOf
import org.robolectric.annotation.Config
import org.robolectric.shadows.ShadowAlarmManager
import org.robolectric.shadows.ShadowDialog

/**
 * The navigation surface behind the list: More, Find, Remind, Settings and the
 * licence screens, all reached by keypad and all checked against the real
 * graph.
 *
 * Two things here are only visible at this tier.
 *
 * **Reminders.** The Remind screen writes through the real `ReminderScheduler`,
 * which is the production `AlarmReminderScheduler` in this graph, not a fake. So
 * the assertion is on the `AlarmManager`'s own shadow: a preset chosen with OK
 * must leave a real armed alarm, and "Clear reminder" must take it away. A unit
 * test with a fake scheduler cannot tell whether the alarm was ever wired to
 * the platform at all, which is exactly the failure the clock app shipped.
 *
 * **Overdue.** Overdue is drawn in colour, and colour is not observable on the
 * JVM. It is also rendered as text — `RemindScreen` appends " — overdue" — so
 * that suffix is the observable half of the same decision, asserted here against
 * timestamps seeded either side of now.
 *
 * See `family/guidelines.md` §6, layer 4.
 */
@HiltAndroidTest
@RunWith(RobolectricTestRunner::class)
@Config(application = HiltTestApplication::class, sdk = [34], qualifiers = "w360dp-h800dp")
class MenuAndReminderFlowTest {
    /** Before the activity launches, so its first-launch ask cannot block a screen's. */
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

    @Inject
    lateinit var settings: SettingsStore

    @Inject
    lateinit var scheduler: ReminderScheduler

    @Inject
    lateinit var notifications: ReminderNotifications

    @Before
    fun setUp() {
        hiltRule.inject()
        // Exact-alarm availability is static Robolectric state, and other suites
        // leave it denied. Reset it here too, or the warning row steals the first
        // focus in every test below that expects "In 1 hour".
        ShadowAlarmManager.setCanScheduleExactAlarms(true)
        shadowOf(ApplicationProvider.getApplicationContext<Application>())
            .grantPermissions(Manifest.permission.RECORD_AUDIO, Manifest.permission.POST_NOTIFICATIONS)
        runBlocking {
            database.clearAllTables()
            repository.createTextNote("Call Mum")
        }
    }

    @After
    fun tearDown() {
        // The exact-alarm switch is static shadow state; leave it in the state the
        // other classes expect.
        ShadowAlarmManager.setCanScheduleExactAlarms(true)
    }

    private fun onScreen(text: String): Boolean =
        app.composeRule.onAllNodesWithText(text, substring = true).fetchSemanticsNodes().isNotEmpty()

    private fun notes() = runBlocking { repository.observeNotes().first() }

    private fun alarmManager(): AlarmManager =
        ApplicationProvider.getApplicationContext<Application>()
            .getSystemService(AlarmManager::class.java)

    private fun scheduledAlarms() = shadowOf(alarmManager()).scheduledAlarms

    private fun notificationManager(): android.app.NotificationManager =
        ApplicationProvider.getApplicationContext<Application>()
            .getSystemService(android.app.NotificationManager::class.java)

    private fun postedNotifications() = shadowOf(notificationManager()).allNotifications

    /**
     * Unwinds to the list screen. "Notes" is the list's header and appears on no
     * other screen, so it is an unambiguous "we are home" signal.
     */
    private fun returnToList() {
        var hops = 0
        while (!onScreen("Notes") && hops < 6) {
            app.back()
            hops++
        }
        assertTrue("we must be back on the list", onScreen("Notes"))
    }

    private fun openNote(title: String = "Call Mum") {
        // From the list the note's title is the only node carrying it. Once a
        // reminder is set the note screen shows the time in a "[...]" line as
        // well, so the click has to start from the list to be unambiguous.
        returnToList()
        app.list.openNote(title)
        assertTrue("the note must be open", onScreen(title))
    }

    /** From the list: open the note, Star into the note menu, OK on Remind. */
    private fun openRemindScreen() {
        openNote()
        app.note.openMore()
        assertTrue("the note menu must offer a reminder", onScreen("Remind me"))
        app.more.openRemind()
        assertTrue("we must be on the Remind screen", onScreen("In 1 hour"))
    }

    // ----------------------------------------------------------------- reminders

    @Test
    fun `choosing a preset arms a real alarm and stores the reminder`() {
        openRemindScreen()

        val before = System.currentTimeMillis()
        app.remind.selectInOneHour() // row 0 is "In 1 hour"

        // The scheduler in this graph is the production AlarmReminderScheduler,
        // so the alarm has to be visible to the platform's own shadow.
        val alarms = scheduledAlarms()
        assertEquals("one alarm must be armed", 1, alarms.size)
        assertEquals(
            "an exact RTC_WAKEUP alarm, not an inexact one",
            AlarmManager.RTC_WAKEUP,
            alarms.single().type,
        )
        assertTrue(
            "the alarm must be about an hour out, not now",
            alarms.single().triggerAtTime in (before + 3_000_000)..(before + 5_400_000),
        )

        val stored = runBlocking { repository.getNote(notes().single().id) }!!.note.reminderAt
        assertNotNull("the reminder must be stored on the note", stored)
        assertEquals(
            "the stored time and the armed alarm must be the same instant",
            alarms.single().triggerAtTime,
            stored,
        )
    }

    @Test
    fun `a reminder set through the UI survives reopening the screen`() {
        openRemindScreen()
        app.remind.selectInOneHour()
        val stored = runBlocking { repository.getNote(notes().single().id) }!!.note.reminderAt
        assertNotNull(stored)

        // Leave the Remind screen and the note, then come back through the real
        // navigator. The current-reminder line is read from the database, so it
        // can only appear if the write really landed.
        returnToList()
        openRemindScreen()

        app.composeRule.onNodeWithText("Current: ", substring = true).assertExists()
        assertTrue(
            "and the stored time must still be there",
            onScreen("Current: ") && onScreen(formatTimeInDefaultZone(stored!!)),
        )
    }

    @Test
    fun `clearing a reminder disarms the alarm and clears the stored time`() {
        openRemindScreen()
        app.remind.selectInOneHour() // "In 1 hour", which also closes the screen
        assertEquals("the preset armed an alarm", 1, scheduledAlarms().size)

        // A preset closes the screen, so come back to clear what it set.
        openRemindScreen()
        assertTrue(
            "the current reminder must show on the way back in",
            onScreen("Current: "),
        )
        app.remind.clearReminder()

        assertEquals("clearing must take the alarm away", 0, scheduledAlarms().size)
        assertNull(
            "and clear the stored time",
            runBlocking { repository.getNote(notes().single().id) }!!.note.reminderAt,
        )
    }

    /**
     * The custom path is a real date picker followed by a real time picker, and
     * the chosen instant — not the seeded default — must be stored and armed.
     * The pickers are moved to a distinctive future date and time so a regression
     * to "today at now" cannot pass by coincidence.
     */
    @Test
    fun `the custom picker stores and schedules the chosen instant`() {
        openRemindScreen()
        app.remind.chooseCustomPicker()

        val dateDialog = ShadowDialog.getLatestDialog()
        assertTrue("a date picker must open", dateDialog is DatePickerDialog)
        (dateDialog as DatePickerDialog).updateDate(2027, 0, 15)
        dateDialog.getButton(DialogInterface.BUTTON_POSITIVE).performClick()
        // DatePickerDialog hands the click to its listener through a Handler.
        shadowOf(Looper.getMainLooper()).idle()

        val timeDialog = ShadowDialog.getLatestDialog()
        assertTrue("a time picker must follow", timeDialog is TimePickerDialog)
        (timeDialog as TimePickerDialog).updateTime(3, 17)
        timeDialog.getButton(DialogInterface.BUTTON_POSITIVE).performClick()

        val expected = java.time.LocalDateTime.of(2027, 1, 15, 3, 17)
            .atZone(java.time.ZoneId.systemDefault())
            .toInstant()
            .toEpochMilli()
        app.await(timeoutMillis = 5_000) { scheduledAlarms().size == 1 }
        assertEquals(
            "the chosen instant must be armed",
            expected,
            scheduledAlarms().single().triggerAtTime,
        )
        assertEquals(
            "and stored on the note",
            expected,
            runBlocking { repository.getNote(notes().single().id) }!!.note.reminderAt,
        )
        assertFalse("choosing custom closes the screen", onScreen("In 1 hour"))
    }

    /**
     * Remind opened from an item-scoped menu targets the item: the note's own
     * reminder stays null and the armed alarm carries the item id, so the
     * receiver titles the notification by the checklist and texts it by the item.
     */
    @Test
    fun `Remind from the item menu targets the item not the note`() {
        val noteId = notes().single().id
        runBlocking { repository.appendItems(noteId, listOf("Bins")) }
        openNote()
        // The focused row is the first item, so Star opens the item-scoped menu.
        app.note.openMore()
        app.composeRule.onNodeWithText("Edit item", substring = true).assertExists()

        app.more.openRemind() // row 0 is Remind
        assertTrue("Remind must open", onScreen("In 1 hour"))
        app.remind.selectInOneHour() // "In 1 hour", which also closes the screen

        app.await(timeoutMillis = 5_000) { scheduledAlarms().size == 1 }
        val itemId = runBlocking { repository.getNote(noteId) }!!.activeItems.single().id
        assertNull(
            "the note must not get the reminder",
            runBlocking { repository.getNote(noteId) }!!.note.reminderAt,
        )
        assertEquals(
            "the item must carry the reminder",
            scheduledAlarms().single().triggerAtTime,
            runBlocking { repository.getNote(noteId) }!!
                .activeItems.single().reminderAt,
        )
        assertEquals(
            "the armed alarm must name the item",
            itemId,
            shadowOf(scheduledAlarms().single().operation).savedIntent
                .getStringExtra(ReminderReceiver.EXTRA_ITEM_ID),
        )
    }

    @Test
    fun `a reminder in the past is labelled overdue and a future one is not`() {
        val id = notes().single().id
        val overdueAt = System.currentTimeMillis() - 60_000L
        runBlocking { repository.setNoteReminder(id, overdueAt) }

        openRemindScreen()

        app.remind.awaitOverdue()
        assertTrue("the current line must be showing", onScreen("Current: "))
        assertTrue(
            "and it must name the stored time",
            onScreen(formatTimeInDefaultZone(overdueAt)),
        )

        // A future reminder must read the other way, which is what makes the
        // suffix meaningful rather than decoration.
        val futureAt = System.currentTimeMillis() + 60 * 60_000L
        runBlocking { repository.setNoteReminder(id, futureAt) }
        returnToList()
        openRemindScreen()

        app.await(timeoutMillis = 5_000) { onScreen(formatTimeInDefaultZone(futureAt)) }
        app.remind.assertNotOverdue()
    }

    @Test
    fun `the note list marks a note that has a reminder as upcoming`() {
        val id = notes().single().id
        runBlocking { repository.setNoteReminder(id, System.currentTimeMillis() + 3_600_000) }
        app.list.assertShown()

        app.list.assertHasUpcomingReminder()
    }

    // -------------------------------------------------------- reminder permissions

    /**
     * The warning is only useful if it takes the user somewhere. The row's own
     * package has to ride the intent: without `EXTRA_APP_PACKAGE` the system shows
     * a list of every app's notification settings.
     */
    @Test
    fun `tapping the notifications-off warning opens this app's notification settings`() {
        shadowOf(ApplicationProvider.getApplicationContext<Application>())
            .denyPermissions(Manifest.permission.POST_NOTIFICATIONS)
        openRemindScreen()
        val warning = app.activity.getString(R.string.remind_notifications_off)
        assertTrue(
            "with notifications denied the warning must be visible",
            onScreen(warning),
        )

        app.remind.tapWarning(warning)

        val intent = awaitStarted(Settings.ACTION_APP_NOTIFICATION_SETTINGS)
        assertEquals(
            "it must be this app's own notification settings",
            app.activity.packageName,
            intent.getStringExtra(Settings.EXTRA_APP_PACKAGE),
        )
    }

    /**
     * The exact-alarm hint is conditional on the live platform permission: it must
     * appear while `canScheduleExactAlarms()` is false and not while it is true.
     * Asserting only the positive half would pass against a hint that is always
     * drawn.
     */
    @Test
    fun `the exact-alarm hint appears only while exact alarms are denied`() {
        ShadowAlarmManager.setCanScheduleExactAlarms(true)
        openRemindScreen()
        val hint = app.activity.getString(R.string.remind_exact_alarm_hint)
        assertFalse(
            "no hint may show while exact alarms are allowed",
            onScreen(hint),
        )

        returnToList()
        ShadowAlarmManager.setCanScheduleExactAlarms(false)
        openRemindScreen()
        app.composeRule.onNodeWithText(hint, substring = true).assertExists()
    }

    /**
     * Tapping the hint opens the system request for this package — the only route
     * to the toggle. Returning without granting leaves exact alarms denied, so the
     * hint must stay: recording it as dismissed would promise exact reminders the
     * app still cannot schedule. OK on the warning must be able to ask again.
     */
    @Test
    fun returning_from_the_exact_alarm_request_without_granting_keeps_the_warning() {
        ShadowAlarmManager.setCanScheduleExactAlarms(false)
        openRemindScreen()
        val warning = app.activity.getString(R.string.remind_exact_alarm_hint)
        app.composeRule.onNodeWithText(warning, substring = true).assertExists()

        app.remind.tapWarning(warning)

        val firstRequest = awaitStarted(Settings.ACTION_REQUEST_SCHEDULE_EXACT_ALARM)
        assertEquals(
            "the system request must address this package",
            "package:${app.activity.packageName}",
            firstRequest.dataString,
        )

        // Coming back from the system screen without moving the toggle.
        app.scenario.moveToState(
            androidx.lifecycle.Lifecycle.State.CREATED,
        )
        app.scenario.moveToState(
            androidx.lifecycle.Lifecycle.State.RESUMED,
        )

        // Give the old buggy dismissal write time to land; a correct screen never
        // records one while the permission is still denied.
        val markedWhileDenied = runBlocking {
            withTimeoutOrNull(5_000) { settings.exactAlarmHintShown.first { it } } ?: false
        }
        assertFalse("denied access must not be recorded as a dismissal", markedWhileDenied)
        app.composeRule.onNodeWithText(warning, substring = true).assertExists()

        // The warning starts focused and keeps its OK action, so the user can open
        // the request again without navigating.
        drainStartedIntents()
        app.press(KeyEvent.KEYCODE_DPAD_CENTER)
        val secondRequest = awaitStarted(Settings.ACTION_REQUEST_SCHEDULE_EXACT_ALARM)
        assertEquals(
            "OK must still launch the exact-alarm request",
            Settings.ACTION_REQUEST_SCHEDULE_EXACT_ALARM,
            secondRequest.action,
        )
    }

    /**
     * Choosing a preset with notifications denied asks for `POST_NOTIFICATIONS`
     * through the screen's own launcher, so the reminder the user just set can
     * actually surface. The first-launch ask is drained first: MainActivity asks
     * once at startup too (SET-15), and the assertion is about the preset's ask.
     */
    @Test
    fun `choosing a preset with notifications denied requests POST_NOTIFICATIONS`() {
        // Close the SET-15 first-launch ask out of the way *before* denying: the
        // startup effect reads the store asynchronously, and Robolectric never
        // clears the platform's one-outstanding-permission-request flag, so an
        // ask that fires after the deny would suppress the screen's own request.
        // Persisting the asked flag while the permission is granted makes the
        // order deterministic.
        runBlocking { settings.setNotificationPermissionRequested(true) }
        app.waitForIdle()
        shadowOf(ApplicationProvider.getApplicationContext<Application>())
            .denyPermissions(Manifest.permission.POST_NOTIFICATIONS)
        openRemindScreen()
        assertTrue(
            "precondition: the screen must see notifications as off",
            onScreen(app.activity.getString(R.string.remind_notifications_off)),
        )
        drainStartedIntents()

        // The notifications warning starts focused; Down reaches the first preset.
        app.remind.focusFirstPresetAfterWarning()
        app.remind.selectInOneHour() // "In 1 hour"

        val intent = awaitStarted(REQUEST_PERMISSIONS)
        assertTrue(
            "the preset must ask for POST_NOTIFICATIONS, was ${intent.extras}",
            intent.getStringArrayExtra(PERMISSIONS_EXTRA)
                ?.contains(Manifest.permission.POST_NOTIFICATIONS) == true,
        )
    }

    // -------------------------------------------------------------------- more

    @Test
    fun `More from the list creates a checklist that is in the database`() {
        app.list.assertShown()
        app.list.openMore()
        app.composeRule.onNodeWithText("New checklist", substring = true).assertExists()

        app.more.moveDown()
        app.more.confirmFocused() // row 1 is "New checklist"

        assertTrue("it opens the new checklist", onScreen("Checklist"))
        assertEquals("and it is stored", 2, notes().size)
        assertEquals(1, notes().count { it.kind.name == "CHECKLIST" })
    }

    @Test
    fun `pinning from the note menu persists and the list marks the note`() {
        openNote()
        app.note.openMore()
        // With no focused item the menu is Remind / Pin / Turn into checklist /
        // Edit note / Delete note, so row 1 is Pin.
        app.composeRule.onNodeWithText("Pin to top", substring = true).assertExists()
        app.more.moveDown()
        app.more.confirmFocused()

        val id = notes().single().id
        assertTrue("the pin must be stored", runBlocking { repository.getNote(id) }!!.note.pinned)

        // Pinning closes back to the note, so go to the list to see the mark.
        returnToList()
        app.list.assertPinnedBadgeShown()
    }

    /**
     * Pinned-first ordering needs two notes to mean anything: the pinned note is
     * seeded *older*, so only the `pinned DESC` ordering can lift it above the
     * newer one. The mark alone is asserted by the single-note test below.
     */
    @Test
    fun `pinning an older note moves it above a newer one`() {
        runBlocking { repository.createTextNote("Newer note") }
        app.list.awaitNote("Newer note")

        // Row 0 is Newer note, so the older Call Mum is row 1.
        app.list.openNote("Call Mum")
        app.note.openMore()
        app.more.moveDown()
        app.more.confirmFocused() // row 1 of the note menu is Pin

        // Pinning bumps the pinned note's updatedAt too, which would hide a
        // regression on its own. Touch the newer note afterwards, so only
        // `pinned DESC` can keep Call Mum at the top.
        returnToList()
        val newerId = notes().first { it.title == "Newer note" }.id
        runBlocking { repository.updateBody(newerId, "Newer note\njust edited") }
        app.await(timeoutMillis = 5_000) {
            onScreen("just edited")
        }

        app.list.assertPinnedBadgeShown()
        assertEquals(
            "the pinned note must sort first in the repository",
            "Call Mum",
            notes().first().title,
        )
        // And the list's row 0 is the pinned note: OK opens it, so the note
        // screen's hints replace the list's.
        app.list.openFocused()
        assertTrue("OK on row 0 must open the pinned note", onScreen("Edit"))
        assertFalse("and leave the list", onScreen("New"))
    }

    @Test
    fun `turning a note into a checklist through the menu stores the conversion`() {
        val id = notes().single().id
        assertTrue("precondition: the note is a text note", runBlocking { repository.getNote(id) }!!
            .note.kind.name == "TEXT")

        openNote()
        app.note.openMore()
        app.composeRule.onNodeWithText("Turn into checklist", substring = true).assertExists()
        app.more.moveDown(2)
        app.more.confirmFocused()

        val stored = runBlocking { repository.getNote(id) }!!
        assertEquals("the kind must now be CHECKLIST", "CHECKLIST", stored.note.kind.name)
        assertEquals("the body lines became items", listOf("Call Mum"), stored.activeItems.map { it.text })
    }

    // ----------------------------------------------------------------- hint taps

    /**
     * Deleting through the menu's confirmation is the path a user takes, and it
     * must run the cleanup the direct-call test in `ReminderAlarmFlowTest` only
     * proves exists: the note's and its items' alarms leave the platform and the
     * posted reminder is cancelled.
     */
    @Test
    fun `deleting a note through the menu confirmation disarms its alarms and notification`() {
        val id = notes().single().id
        val itemId = runBlocking { repository.appendItems(id, listOf("Return the bottles"))[0] }
        val noteAt = System.currentTimeMillis() + 3_600_000
        val itemAt = System.currentTimeMillis() + 60_000
        runBlocking {
            repository.setNoteReminder(id, noteAt)
            repository.setItemReminder(itemId, itemAt)
        }
        runBlocking { scheduler.rescheduleAll() }
        assertEquals("the note and the item are both armed", 2, scheduledAlarms().size)
        runBlocking { notifications.show(id, null, noteAt, "Call Mum", "Call Mum") }
        assertTrue(
            "precondition: a reminder notification is posted",
            postedNotifications().isNotEmpty(),
        )

        openNote()
        app.note.openMore()
        app.composeRule.onNodeWithText("Delete note", substring = true).assertExists()
        // The appended item makes the menu item-scoped: Remind, Edit item,
        // Delete item, Pin, Turn into checklist, Edit note, Delete note — row 7,
        // selected by its number so the row set cannot shift the choice.
        app.more.deleteNoteByShortcut()
        app.more.awaitDeleteNoteDialog()
        app.more.confirmDeleteDialog()

        app.await(timeoutMillis = 5_000) { scheduledAlarms().isEmpty() }
        assertTrue(
            "the note's and items' alarms must all be disarmed",
            scheduledAlarms().isEmpty(),
        )
        app.await(timeoutMillis = 5_000) { postedNotifications().isEmpty() }
        assertTrue("and its posted reminder must be cancelled", postedNotifications().isEmpty())
        assertTrue(
            "the note must be deleted",
            runBlocking { repository.observeNotes().first() }.isEmpty(),
        )
    }

    /** Once focus leaves the Find field, obvious OK/Back hints hide while OK opens the focused result. */
    @Test
    fun `Find results hide obvious hints and OK opens the focused result`() {
        runBlocking { repository.createTextNote("Wifi password is hunter2") }
        app.list.openFind()
        app.find.typeQuery("hunter2")
        app.find.focusFirstResult()

        app.find.assertHintBarHidden()
        app.find.openFocusedResult()

        assertTrue("the selected hit must open", onScreen("Wifi password is hunter2"))
        assertFalse("and Find must be gone", onScreen("Find:"))
    }

    /** Remind hides obvious OK/Back hints while OK still applies the focused preset. */
    @Test
    fun `Remind hides obvious hints and OK applies the focused preset`() {
        openRemindScreen()

        app.remind.assertHintBarHidden()
        app.remind.selectInOneHour()

        app.await(timeoutMillis = 5_000) { scheduledAlarms().size == 1 }
        assertTrue("the focused preset must have been applied", scheduledAlarms().isNotEmpty())
    }

    /** Settings shows Adjust on adjustable rows, hides hints on action rows, and OK cycles the focused row. */
    @Test
    fun `Settings hides obvious hints and OK cycles the focused row`() {
        app.settings.openFromListViaDpad()

        app.settings.assertAdjustHintShown()
        app.settings.cycleFocused()

        app.settings.awaitTheme("Light")
        assertTrue("the focused row's action must have run", onScreen("Theme: Light"))

        // Action rows (row 2 is Notifications) have no Left/Right adjust and hide obvious OK/Back hints.
        app.settings.focusRow(2)
        app.settings.assertHintBarHidden()
    }

    /** Licences hides obvious OK/Back hints while OK still opens the focused row's full text. */
    @Test
    fun `Licences hides obvious hints and OK opens the focused row`() {
        app.settings.openFromListViaDpad()
        app.settings.openLicences()
        assertTrue("the first row is a full-text licence", onScreen("Apache License 2.0"))

        app.settings.assertHintBarHidden()
        app.settings.openFirstLicence()

        app.settings.awaitLicenceText("TERMS AND CONDITIONS")
    }

    // -------------------------------------------------------------------- find

    @Test
    fun `Find searches the real database and opens a hit`() {
        runBlocking {
            repository.createTextNote("Unrelated")
            delay(10)
            repository.createTextNote("Wifi password is hunter2")
        }
        app.list.openFind()
        assertTrue("the query field must be on screen", onScreen("Find:"))

        app.find.typeQuery("hunter2")

        app.composeRule.onNodeWithText("Wifi password is hunter2").assertExists()
        app.composeRule.onNodeWithText("Unrelated").assertDoesNotExist()

        // Down moves focus off the field into the results, then OK opens the hit.
        app.find.focusFirstResult()
        app.find.openFocusedResult()

        assertTrue("the hit must open", onScreen("Wifi password is hunter2"))
        assertFalse("and the unrelated note must not", onScreen("No notes yet"))
    }

    @Test
    fun `Find matches a checklist item and opens its note`() {
        runBlocking { repository.createChecklist("Shopping", listOf("Blue disposable masks")) }
        app.list.openFind()
        app.find.typeQuery("masks")

        app.composeRule.onNodeWithText("Shopping").assertExists()
        app.find.focusFirstResult()
        app.find.openFocusedResult()

        assertTrue("the checklist must open on its item", onScreen("Blue disposable masks"))
    }

    /**
     * An empty result pane must say so and must not advertise OK: with no hits
     * there is nothing for the Open hint to open. Both halves are asserted, so
     * a regression to a blank pane or to a still-present inert hint fails.
     * The database holds only the seeded "Call Mum", so "empty" matches nothing.
     */
    @Test
    fun `Find with no hits shows the empty message and hides the OK hint`() {
        app.list.openFind()
        assertTrue("the query field must be on screen", onScreen("Find:"))

        app.find.typeQuery("empty")

        app.find.awaitNoMatches()
        app.find.assertOpenHintHidden()
    }

    /**
     * Reopening Find must not resurrect the previous query: the FindViewModel is
     * activity-scoped while Find is pushed on the custom stack, so closing after
     * typing "milk" and reopening restored the stale query with its result already
     * attached, and the reopened field's caret at offset 0 let the first typed key
     * splice in front of it ("zzzmilk" -> No notes match). A reopened Find starts
     * from an empty field, so typed keys replace rather than prepend.
     */
    @Test
    fun `reopening find starts a fresh query so typed keys replace rather than prepend`() {
        runBlocking { repository.createTextNote("Milk") }
        app.list.openFind()
        assertTrue("the query field must be on screen", onScreen("Find:"))

        app.find.typeQuery("milk")
        app.await(timeoutMillis = 5_000) { onScreen("Milk") }

        returnToList()

        app.list.openFind()
        assertTrue("Find must be back up", onScreen("Find:"))

        app.find.typeQuery("zzz")
        app.find.assertQueryEquals("zzz")
    }

    // ---------------------------------------------------------------- settings

    @Test
    fun `Settings is reachable from More and Back returns to the list`() {
        app.settings.openFromListViaDpad()

        app.composeRule.onNodeWithText("Theme: ", substring = true).assertExists()
        assertTrue("the export rows are here too", onScreen("Export JSON"))

        app.back()
        assertTrue("Back returns to the list", onScreen("Notes"))
    }

    @Test
    fun `the hint bar setting can be cycled with OK`() {
        app.settings.openFromListViaDpad()
        assertTrue("the full hint bar is the default", onScreen("Hint bar: Full"))

        // Row 0 is Theme; the hint bar style is row 1.
        app.settings.focusRow(1)
        app.settings.cycleFocused()
        app.settings.awaitHintBar("Compact")
        assertFalse(onScreen("Hint bar: Full"))
    }

    // ---------------------------------------------------------------- licences

    @Test
    fun `the licence list opens a licence and reads its text off disk`() {
        app.settings.openFromListViaDpad()
        app.settings.openLicences()

        app.composeRule.onNodeWithText("Licences", substring = true).assertExists()
        // The header's subtitle counts the libraries, with its two leading
        // spaces, so match it as a substring.
        app.composeRule.onNodeWithText("libraries", substring = true).assertExists()
        assertTrue("the first row is the Apache licence", onScreen("Apache License 2.0"))

        app.settings.openFirstLicence() // row 0 is a full-text licence, so this opens its text
        assertTrue("the licence screen opened", onScreen("Apache License 2.0"))
        assertFalse(
            "and it did not fall back to the unavailable message",
            onScreen("Licence text unavailable"),
        )
        // The asset is read on a background dispatcher, so poll for the text
        // rather than asserting against a single idle frame.
        app.settings.awaitLicenceText("TERMS AND CONDITIONS")

        app.back()
        assertTrue("Back returns to the licence list", onScreen("libraries"))
    }

    // -------------------------------------------------------- read-only screen tails

    /**
     * Back off Licences has to land on Settings, not skip it: Licences is pushed
     * from Settings and the user came through More, so a pop-to-root here would
     * lose both steps.
     */
    @Test
    fun `Back on Licences returns to Settings and a second Back to the list`() {
        app.settings.openFromListViaDpad()
        app.settings.openLicences()
        assertTrue("Licences must be open", onScreen("libraries"))

        app.back()
        assertTrue("Back must return to Settings", onScreen("Theme: "))

        app.back()
        assertTrue("a second Back returns to the list", onScreen("Notes"))
    }

    /**
     * A licence paragraph is a read-only row: OK does nothing, the rows exist so
     * Up/Down scrolls. The assertion separates "still on the text" from the two
     * wrong outcomes — popping to the licence list or popping further to the app
     * list.
     */
    @Test
    fun `OK on a licence paragraph is a no-op`() {
        app.settings.openFromListViaDpad()
        app.settings.openLicences()
        app.settings.openFirstLicence() // row 0 is a full-text licence; the asset loads on a background dispatcher
        app.settings.awaitLicenceText("TERMS AND CONDITIONS")

        app.press(KeyEvent.KEYCODE_DPAD_DOWN)
        app.press(KeyEvent.KEYCODE_DPAD_CENTER)

        assertTrue("the licence text must still be open", onScreen("Apache License 2.0"))
        assertFalse("OK must not pop back to the licence list", onScreen("Full text"))
        assertFalse("nor to the app list", onScreen("No notes yet"))
    }

    /**
     * The About row has no action, but it does have to show the version the
     * package manager reports — the one fact a user checks before reporting a bug.
     */
    @Test
    fun `the About row shows the app version`() {
        app.settings.openFromListViaDpad()
        // Settings rows: Theme, Hint bar, Notifications, Exact alarms, Export
        // JSON, Export Markdown, Licences, About.
        app.settings.focusRow(7)
        val versionName = app.activity.packageManager
            .getPackageInfo(app.activity.packageName, 0)
            .versionName

        app.composeRule.onNodeWithText("Notes v$versionName").assertExists()
    }

    // ------------------------------------------------------------------ helpers

    private fun formatTimeInDefaultZone(atMillis: Long): String =
        java.time.Instant.ofEpochMilli(atMillis)
            .atZone(java.time.ZoneId.systemDefault())
            .format(REMINDER_FORMAT)

    /** Consumes every started intent, so a later wait can only see new launches. */
    private fun drainStartedIntents() {
        app.waitForIdle()
        while (app.activity.nextStartedIntent() != null) {
            // drain plain starts
        }
        while (shadowOf(app.activity).nextStartedActivityForResult != null) {
            // drain for-result starts
        }
    }

    /**
     * Waits for a launch with [action] in either slot. Robolectric consumes an
     * intent on read and files launcher-driven starts under the for-result kind,
     * so a wait that checks one slot only can go vacuous or time out on the wrong
     * one; this reads both and keeps the copy the assertion needs.
     */
    private fun awaitStarted(action: String): Intent {
        var found: Intent? = null
        app.await(timeoutMillis = 10_000) {
            app.activity.nextStartedIntent()?.let {
                if (it.action == action) found = it
            }
            shadowOf(app.activity).nextStartedActivityForResult?.intent?.let {
                if (it.action == action) found = it
            }
            found != null
        }
        return found!!
    }

    private companion object {
        /** Mirrors the screen's own formatter; see ui/screens/note/ReminderTime.kt. */
        val REMINDER_FORMAT: java.time.format.DateTimeFormatter =
            java.time.format.DateTimeFormatter.ofPattern(
                "EEE d MMM yyyy, HH:mm",
                java.util.Locale.ENGLISH,
            )

        /** The platform action behind `ActivityResultContracts.RequestPermission`. */
        const val REQUEST_PERMISSIONS = "android.content.pm.action.REQUEST_PERMISSIONS"

        /** The platform extra carrying the requested permission names. */
        const val PERMISSIONS_EXTRA = "android.content.pm.extra.REQUEST_PERMISSIONS_NAMES"
    }
}
