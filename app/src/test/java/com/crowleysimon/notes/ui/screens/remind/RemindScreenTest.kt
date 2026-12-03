package com.crowleysimon.notes.ui.screens.remind

import android.Manifest
import android.app.Application
import android.app.DatePickerDialog
import android.app.TimePickerDialog
import android.content.Context
import android.content.DialogInterface
import android.os.Looper.getMainLooper
import android.provider.Settings
import androidx.compose.ui.input.key.Key
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.hasText
import androidx.compose.ui.test.junit4.v2.createComposeRule
import androidx.compose.ui.test.onAllNodesWithText
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.onRoot
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performKeyInput
import androidx.compose.ui.test.pressKey
import androidx.datastore.preferences.core.PreferenceDataStoreFactory
import androidx.lifecycle.viewModelScope
import androidx.room.Room
import androidx.test.core.app.ApplicationProvider
import com.crowleysimon.notes.R
import com.crowleysimon.notes.data.NotesDatabase
import com.crowleysimon.notes.data.NotesRepository
import com.crowleysimon.notes.settings.SettingsStore
import com.crowleysimon.notes.testing.FakeReminderScheduler
import com.crowleysimon.notes.testing.grantPostNotifications
import java.io.File
import java.time.Clock
import java.time.Instant
import java.time.ZoneId
import java.util.TimeZone
import java.util.UUID
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.runBlocking
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.Shadows.shadowOf
import org.robolectric.shadows.ShadowAlarmManager
import org.robolectric.shadows.ShadowDialog

/**
 * RemindViewModelTest checked the presets arithmetic, but the screen itself was never
 * rendered: the overdue wording on the current-reminder line comes from the screen and
 * depends on the injected Clock, so it is exactly the thing that had no coverage.
 */
@RunWith(RobolectricTestRunner::class)
class RemindScreenTest {
    @get:Rule
    val composeRule = createComposeRule()

    private val context: Context = ApplicationProvider.getApplicationContext()
    private val settingsScope = CoroutineScope(SupervisorJob() + Dispatchers.IO)

    private lateinit var database: NotesDatabase
    private lateinit var repository: NotesRepository
    private lateinit var scheduler: FakeReminderScheduler
    private lateinit var viewModel: RemindViewModel
    private val viewModels = mutableListOf<RemindViewModel>()
    private var closed = 0

    private val clock = Clock.fixed(Instant.parse("2026-09-11T10:00:00Z"), ZoneId.of("UTC"))

    private fun str(id: Int, vararg args: Any) = context.getString(id, *args)

    // The screen formats the current-reminder time in the device zone, so pin it
    // rather than letting the machine's zone decide the expected string.
    private val defaultZone: TimeZone = TimeZone.getDefault()

    @Before
    fun setUp() {
        TimeZone.setDefault(TimeZone.getTimeZone("UTC"))
        grantPostNotifications()
        database = Room.inMemoryDatabaseBuilder(context, NotesDatabase::class.java)
            .allowMainThreadQueries()
            .setQueryExecutor { it.run() }
            .build()
        repository = NotesRepository(database.notesDao(), clock)
        scheduler = FakeReminderScheduler()
        viewModel = RemindViewModel(
            repository,
            scheduler,
            clock,
            SettingsStore(
                PreferenceDataStoreFactory.create(scope = settingsScope) {
                    File(context.cacheDir, "settings-${UUID.randomUUID()}.preferences_pb")
                },
            ),
        )
    }

    @After
    fun tearDown() {
        runBlocking {
            viewModels.forEach { vm ->
                vm.viewModelScope.cancel()
                vm.viewModelScope.coroutineContext[Job]?.join()
            }
        }
        settingsScope.cancel()
        TimeZone.setDefault(defaultZone)
        // Exact-alarm availability is static Robolectric state; leaving it denied
        // shifts the preset rows in later flow tests that assume In 1 hour is first.
        ShadowAlarmManager.setCanScheduleExactAlarms(true)
        database.close()
    }

    private fun createViewModel(clock: Clock): RemindViewModel = RemindViewModel(
        repository,
        scheduler,
        clock,
        SettingsStore(
            PreferenceDataStoreFactory.create(scope = settingsScope) {
                File(context.cacheDir, "settings-${UUID.randomUUID()}.preferences_pb")
            },
        ),
    )

    private fun setScreen(
        noteId: String,
        itemId: String? = null,
        screenViewModel: RemindViewModel = viewModel,
    ) {
        closed = 0
        viewModels += screenViewModel
        composeRule.setContent {
            RemindScreen(
                noteId = noteId,
                itemId = itemId,
                onClose = { closed++ },
                viewModel = screenViewModel,
            )
        }
    }

    private fun awaitText(text: String) {
        composeRule.waitUntil(timeoutMillis = 5_000) {
            composeRule.onAllNodesWithText(text).fetchSemanticsNodes().isNotEmpty()
        }
    }

    @Test
    fun `every preset and the clear action are offered`() {
        val noteId = runBlocking { repository.createTextNote("Call Mum") }
        setScreen(noteId)

        composeRule.onNodeWithText(str(R.string.title_remind)).assertIsDisplayed()
        composeRule.onNodeWithText(str(R.string.preset_in_one_hour)).assertIsDisplayed()
        composeRule.onNodeWithText(str(R.string.preset_tonight)).assertIsDisplayed()
        composeRule.onNodeWithText(str(R.string.preset_tomorrow)).assertIsDisplayed()
        composeRule.onNodeWithText(str(R.string.preset_custom)).assertIsDisplayed()
        composeRule.onNodeWithText(str(R.string.remind_clear)).assertIsDisplayed()
    }

    @Test
    fun tonightPresetIsRelabelledTomorrowAfterSixAndSchedulesTomorrow() {
        val eveningClock = Clock.fixed(Instant.parse("2026-09-11T19:00:00Z"), ZoneId.of("UTC"))
        val eveningViewModel = createViewModel(eveningClock)
        val noteId = runBlocking { repository.createTextNote("Call Mum") }
        setScreen(noteId, screenViewModel = eveningViewModel)

        composeRule.onNodeWithText("Tomorrow 6:00pm").assertIsDisplayed()
        composeRule.onNodeWithText("Tonight 6:00pm").assertDoesNotExist()

        composeRule.onNodeWithText("Tomorrow 6:00pm").performClick()

        composeRule.waitUntil(timeoutMillis = 5_000) { scheduler.scheduled.size == 1 }
        assertEquals(
            Instant.parse("2026-09-12T18:00:00Z").toEpochMilli(),
            scheduler.scheduled.single().second,
        )
    }

    @Test
    fun tonightPresetStaysTonightBeforeSix() {
        val afternoonClock = Clock.fixed(Instant.parse("2026-09-11T15:30:00Z"), ZoneId.of("UTC"))
        val afternoonViewModel = createViewModel(afternoonClock)
        val noteId = runBlocking { repository.createTextNote("Call Mum") }
        setScreen(noteId, screenViewModel = afternoonViewModel)

        composeRule.onNodeWithText("Tonight 6:00pm").assertIsDisplayed()
        composeRule.onNodeWithText("Tomorrow 6:00pm").assertDoesNotExist()
    }

    @Test
    fun `a reminder in the past is labelled overdue`() {
        val noteId = runBlocking { repository.createTextNote("Call Mum") }
        // A minute before the fixed "now", so overdue by construction.
        val overdueAt = clock.millis() - 60_000
        runBlocking { repository.setNoteReminder(noteId, overdueAt) }
        setScreen(noteId)

        val expected = str(R.string.remind_current, "Fri 11 Sep 2026, 09:59") +
            str(R.string.remind_overdue_suffix)
        awaitText(expected)
        // A current reminder that is not overdue must not carry the suffix.
        composeRule.onNodeWithText(
            str(R.string.remind_current, "Fri 11 Sep 2026, 10:59") +
                str(R.string.remind_overdue_suffix),
        ).assertDoesNotExist()
    }

    @Test
    fun `a reminder in the future is shown without the overdue suffix`() {
        val noteId = runBlocking { repository.createTextNote("Call Mum") }
        val futureAt = clock.millis() + 60 * 60_000
        runBlocking { repository.setNoteReminder(noteId, futureAt) }
        setScreen(noteId)

        awaitText(str(R.string.remind_current, "Fri 11 Sep 2026, 11:00"))
        composeRule.onNodeWithText(
            str(R.string.remind_current, "Fri 11 Sep 2026, 11:00") +
                str(R.string.remind_overdue_suffix),
        ).assertDoesNotExist()
    }

    @Test
    fun `with no reminder there is no current reminder line at all`() {
        val noteId = runBlocking { repository.createTextNote("Call Mum") }
        setScreen(noteId)

        awaitText(str(R.string.preset_in_one_hour))
        assertEquals(
            "a note with no reminder should show no current-reminder line",
            0,
            composeRule.onAllNodes(
                // "Current: %1$s" is a format string, so match its literal prefix.
                hasText("Current: ", substring = true),
            ).fetchSemanticsNodes().size,
        )
    }

    @Test
    fun `choosing a preset with notifications granted schedules it and closes`() {
        ShadowAlarmManager.setCanScheduleExactAlarms(true)
        val noteId = runBlocking { repository.createTextNote("Call Mum") }
        setScreen(noteId)
        awaitText(str(R.string.preset_in_one_hour))

        // With no warnings, the first preset is the initial focus.
        composeRule.onRoot().performKeyInput { pressKey(Key.DirectionCenter) }

        composeRule.waitUntil(timeoutMillis = 5_000) { closed == 1 }
        composeRule.waitUntil(timeoutMillis = 5_000) { scheduler.scheduled.size == 1 }
        // 10:00 UTC plus an hour, from the fixed clock rather than the wall clock.
        assertEquals(clock.millis() + 60 * 60_000, scheduler.scheduled.single().second)
        assertEquals(noteId, scheduler.scheduled.single().first.noteId)
    }

    @Test
    fun choosingPresetWithNotificationsDeniedKeepsScreenOpenAndSaysSaved() {
        shadowOf(context as Application)
            .denyPermissions(Manifest.permission.POST_NOTIFICATIONS)
        val noteId = runBlocking { repository.createTextNote("Call Mum") }
        setScreen(noteId)
        awaitText(str(R.string.preset_in_one_hour))

        composeRule.onNodeWithText(str(R.string.preset_in_one_hour)).performClick()

        composeRule.waitUntil(timeoutMillis = 5_000) { scheduler.scheduled.size == 1 }
        composeRule.onNodeWithText("Reminder saved — notifications are off").assertIsDisplayed()
        composeRule.onNodeWithText(str(R.string.title_remind)).assertIsDisplayed()
        assertEquals("the screen must stay open while notifications are off", 0, closed)
    }

    @Test
    fun `clearing an existing reminder cancels its alarm`() {
        val noteId = runBlocking { repository.createTextNote("Call Mum") }
        runBlocking { repository.setNoteReminder(noteId, clock.millis() + 60_000) }
        setScreen(noteId)
        awaitText(str(R.string.remind_clear))

        composeRule.onNodeWithText(str(R.string.remind_clear)).performClick()

        composeRule.waitUntil(timeoutMillis = 5_000) { closed == 1 }
        composeRule.waitUntil(timeoutMillis = 5_000) { scheduler.cancelled.isNotEmpty() }
        assertEquals(null, runBlocking { repository.observeNote(noteId).first() }!!.note.reminderAt)
    }

    /**
     * The custom preset opens the platform date picker, and its fields are seeded from
     * "now". That read used to come straight off the wall clock, so the defaults drifted
     * with the calendar and nothing could assert them: a seed that is a month or an hour
     * out would still look like a working picker, and the alarm would land at the wrong
     * moment. With the clock injected, a distinctive fixed time pins every seeded field
     * and the instant the whole flow finally schedules.
     *
     * The clock here is deliberately unlike the class's 2026 one: a date no test run is
     * likely to land on, so a regression to the wall clock cannot pass by coincidence.
     */
    @Test
    fun `the custom picker is seeded from the injected clock`() {
        val seedClock = Clock.fixed(Instant.parse("2003-07-09T06:07:00Z"), ZoneId.of("UTC"))
        val seededViewModel = RemindViewModel(
            repository,
            scheduler,
            seedClock,
            SettingsStore(
                PreferenceDataStoreFactory.create(scope = settingsScope) {
                    File(context.cacheDir, "settings-${UUID.randomUUID()}.preferences_pb")
                },
            ),
        )
        val noteId = runBlocking { repository.createTextNote("Call Mum") }
        viewModels += seededViewModel
        composeRule.setContent {
            RemindScreen(
                noteId = noteId,
                itemId = null,
                onClose = { closed++ },
                viewModel = seededViewModel,
            )
        }
        awaitText(str(R.string.preset_custom))

        composeRule.onNodeWithText(str(R.string.preset_custom)).performClick()

        val dateDialog = ShadowDialog.getLatestDialog()
        assertTrue("choosing custom should open a date picker", dateDialog is DatePickerDialog)
        val dateShadow = shadowOf(dateDialog as DatePickerDialog)
        assertEquals(2003, dateShadow.year)
        // The picker reports months 0-based, so September would be 8.
        assertEquals(6, dateShadow.monthOfYear)
        assertEquals(9, dateShadow.dayOfMonth)

        // Confirming the date opens the time picker, seeded from the same fixed instant.
        dateDialog.getButton(DialogInterface.BUTTON_POSITIVE).performClick()
        // DatePickerDialog hands the click to its listener through a Handler message,
        // so the nested dialog only appears once the main looper has drained.
        shadowOf(getMainLooper()).idle()
        val timeDialog = ShadowDialog.getLatestDialog()
        assertTrue("picking a date should open a time picker", timeDialog is TimePickerDialog)
        val timeShadow = shadowOf(timeDialog as TimePickerDialog)
        assertEquals(6, timeShadow.hourOfDay)
        assertEquals(7, timeShadow.minute)

        // And confirming that schedules exactly the seeded instant, not "today at 06:07".
        timeDialog.getButton(DialogInterface.BUTTON_POSITIVE).performClick()
        composeRule.waitUntil(timeoutMillis = 5_000) { scheduler.scheduled.size == 1 }
        assertEquals(seedClock.millis(), scheduler.scheduled.single().second)
    }

    @Test
    fun `with notifications denied the screen says reminders will not appear`() {
        shadowOf(context as Application).denyPermissions(android.Manifest.permission.POST_NOTIFICATIONS)
        val noteId = runBlocking { repository.createTextNote("Call Mum") }
        setScreen(noteId)

        composeRule.onNodeWithText(str(R.string.remind_notifications_off)).assertIsDisplayed()
    }

    @Test
    fun `warning labels are one-line in the Remind screen`() {
        // Arrange: deny notifications and exact alarms so both warnings appear
        shadowOf(context as Application).denyPermissions(Manifest.permission.POST_NOTIFICATIONS)
        ShadowAlarmManager.setCanScheduleExactAlarms(false)
        val noteId = runBlocking { repository.createTextNote("Call Mum") }
        setScreen(noteId)

        // Act & Assert: the screen should show the shortened one-line warning labels
        // (the old multi-line strings would push presets below the fold at 200dp)
        composeRule.onNodeWithText("Notifications off · OK to fix").assertIsDisplayed()
        composeRule.onNodeWithText("Exact alarms off · OK to allow").assertIsDisplayed()
    }

    @Test
    fun notificationsDeniedStartsFocusedOnFirstWarningAndOkOpensNotificationSettings() {
        val application = context as Application
        shadowOf(application).denyPermissions(Manifest.permission.POST_NOTIFICATIONS)
        ShadowAlarmManager.setCanScheduleExactAlarms(false)
        val noteId = runBlocking { repository.createTextNote("Call Mum") }
        setScreen(noteId)
        awaitText(str(R.string.preset_in_one_hour))
        composeRule.onNodeWithText(str(R.string.remind_notifications_off)).assertIsDisplayed()
        composeRule.onNodeWithText(str(R.string.remind_exact_alarm_hint)).assertIsDisplayed()

        // The first warning starts focused, so OK offers to fix it without any
        // navigation. OK on the second warning would open exact-alarm settings.
        composeRule.onRoot().performKeyInput { pressKey(Key.DirectionCenter) }

        val started = shadowOf(application).nextStartedActivity
        assertEquals(Settings.ACTION_APP_NOTIFICATION_SETTINGS, started?.action)
        assertEquals(
            context.packageName,
            started?.getStringExtra(Settings.EXTRA_APP_PACKAGE),
        )

        assertFalse(
            "the notifications warning must name the key, not a touch",
            str(R.string.remind_notifications_off).contains("Tap"),
        )
        assertFalse(
            "the exact-alarm warning must name the key, not a touch",
            str(R.string.remind_exact_alarm_hint).contains("Tap"),
        )
    }
}
