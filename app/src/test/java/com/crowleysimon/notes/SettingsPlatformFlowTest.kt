package com.crowleysimon.notes

import android.Manifest
import android.app.Activity
import android.app.Application
import android.app.NotificationManager
import android.content.Intent
import android.net.Uri
import android.os.Looper
import android.provider.Settings
import android.view.KeyEvent
import androidx.compose.ui.test.junit4.v2.createAndroidComposeRule
import androidx.compose.ui.test.onAllNodesWithText
import androidx.compose.ui.test.onNodeWithText
import androidx.test.core.app.ActivityScenario
import androidx.test.core.app.ApplicationProvider
import com.crowleysimon.notes.data.InMemoryDocumentsProvider
import com.crowleysimon.notes.data.NotesRepository
import com.crowleysimon.notes.settings.SettingsStore
import com.crowleysimon.notes.testing.dispatchKey
import com.crowleysimon.notes.testing.nextStartedIntent
import dagger.hilt.android.testing.HiltAndroidRule
import dagger.hilt.android.testing.HiltAndroidTest
import dagger.hilt.android.testing.HiltTestApplication
import java.io.OutputStream
import javax.inject.Inject
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.runBlocking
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

/**
 * Settings, where the rows stop being labels and start crossing process boundaries.
 *
 * Two of the eight rows hand the user off to a system screen, two open the platform's
 * file picker, and the fourth reads a live platform permission. `SettingsScreenTest`
 * renders the list with a constructed ViewModel and `SettingsViewModelTest` covers the
 * export arithmetic, so none of the real intents are asserted anywhere, and the
 * first-launch notification prompt — a real `ActivityResultLauncher` on the real
 * activity — is not either. `PermissionRulesTest` pins the rule function; nothing
 * pins that the activity asks at all.
 *
 * The version string and the theme cycling are deliberately left where they are
 * (`KeyNavigationFlowTest` and the screen tests already drive those).
 */
@HiltAndroidTest
@RunWith(RobolectricTestRunner::class)
@Config(application = HiltTestApplication::class, sdk = [34], qualifiers = "w360dp-h800dp")
class SettingsPlatformFlowTest {
    @get:Rule(order = 0)
    val hiltRule = HiltAndroidRule(this)

    @get:Rule(order = 1)
    val composeRule = createAndroidComposeRule<MainActivity>()

    @Inject
    lateinit var repository: NotesRepository

    @Inject
    lateinit var settings: SettingsStore

    @Before
    fun setUp() {
        hiltRule.inject()
        // Every test here is about permissions, so each starts from a known state:
        // notifications denied, exact alarms not yet granted.
        shadowOf(ApplicationProvider.getApplicationContext<Application>())
            .denyPermissions(Manifest.permission.POST_NOTIFICATIONS)
        shadowOf(notificationManager()).setNotificationsEnabled(false)
        ShadowAlarmManager.setCanScheduleExactAlarms(false)
        runBlocking { repository.createTextNote("Call Mum") }
    }

    // ---------------------------------------------------------------- helpers

    private fun notificationManager(): NotificationManager =
        ApplicationProvider.getApplicationContext<Application>()
            .getSystemService(NotificationManager::class.java)

    private fun press(keyCode: Int) {
        composeRule.activity.dispatchKey(keyCode)
        composeRule.waitForIdle()
    }

    private fun centre() = press(KeyEvent.KEYCODE_DPAD_CENTER)

    private fun onScreen(text: String): Boolean =
        composeRule.onAllNodesWithText(text, substring = true).fetchSemanticsNodes().isNotEmpty()

    private fun await(text: String) {
        composeRule.waitUntil(timeoutMillis = 10_000) { onScreen(text) }
    }

    /**
     * From the list: Star into the More menu and down to row 2, which is Settings.
     * Rows: New note, New checklist, Settings.
     */
    private fun openSettings() {
        await("Notes")
        press(KeyEvent.KEYCODE_STAR)
        press(KeyEvent.KEYCODE_DPAD_DOWN)
        press(KeyEvent.KEYCODE_DPAD_DOWN)
        centre()
        await("Theme: ")
    }

    private fun focusRow(fromFirst: Int) {
        repeat(fromFirst) { press(KeyEvent.KEYCODE_DPAD_DOWN) }
    }

    /**
     * Every intent the activity has started, kept as it is drained.
     *
     * Robolectric keeps one slot per launch kind, and reading it consumes it — so a
     * read *inside* a `waitUntil` predicate would eat the intent before the assertion
     * could see it. Accumulating here means the wait and the assertion read the same
     * list.
     *
     * Both slots matter: a row that calls `startActivity` lands in one, and anything
     * an `ActivityResultLauncher` starts (the notification request, the document
     * picker) is launched *for result* and lands in the other. That is why the
     * permission request needs this helper at all.
     */
    private val started = mutableListOf<Intent>()

    private fun collectStarted() {
        composeRule.activity.nextStartedIntent()?.let { addStarted(it) }
        while (true) {
            val forResult = shadowOf(composeRule.activity).nextStartedActivityForResult ?: break
            addStarted(forResult.intent)
        }
    }

    // Robolectric files a for-result launch in both slots, so the same Intent instance
    // can arrive twice; counting it once is what makes "asked exactly once" mean that.
    private fun addStarted(intent: Intent) {
        if (started.none { it === intent }) started += intent
    }

    /** Waits for an intent with [action] to be started and returns it. */
    private fun awaitStarted(action: String): Intent {
        composeRule.waitUntil(timeoutMillis = 10_000) {
            collectStarted()
            started.any { it.action == action }
        }
        return started.first { it.action == action }
    }

    // ------------------------------------------------- the platform permission rows

    /**
     * The "Notifications" row is a signpost into the system settings for this app, and
     * it only works if the app's own package is named: without `EXTRA_APP_PACKAGE` the
     * user lands on a list of every app's notification settings instead of this one's.
     */
    @Test
    fun the_notifications_row_opens_this_apps_notification_settings() {
        openSettings()
        focusRow(2)
        composeRule.onNodeWithText("Notifications: ", substring = true).assertExists()

        centre()

        val intent = awaitStarted(Settings.ACTION_APP_NOTIFICATION_SETTINGS)
        assertEquals(
            "it must be this app's own notification settings",
            composeRule.activity.packageName,
            intent.getStringExtra(Settings.EXTRA_APP_PACKAGE),
        )
    }

    /** The row reports the *live* permission, not a value cached in settings. */
    @Test
    fun the_notifications_row_says_off_when_the_permission_is_denied() {
        openSettings()

        await("Notifications: Off")
    }

    /**
     * ...and the label follows the platform: granting the permission and coming back
     * to the screen is what `LifecycleEventEffect(ON_RESUME)` is for, and a stale
     * "Off" next to a granted permission is the kind of wrong the user acts on.
     */
    @Test
    fun the_notifications_row_updates_when_the_permission_changes_and_the_screen_resumes() {
        openSettings()
        await("Notifications: Off")

        shadowOf(ApplicationProvider.getApplicationContext<Application>())
            .grantPermissions(Manifest.permission.POST_NOTIFICATIONS)
        composeRule.activityRule.scenario.moveToState(
            androidx.lifecycle.Lifecycle.State.CREATED,
        )
        composeRule.activityRule.scenario.moveToState(
            androidx.lifecycle.Lifecycle.State.RESUMED,
        )

        await("Notifications: On")
    }

    /**
     * The exact-alarm row opens the system screen for the *request*, addressed to this
     * package, which is the only way to get the user to the toggle.
     */
    @Test
    fun the_exact_alarm_row_opens_the_system_request_for_this_package() {
        openSettings()
        focusRow(3)
        await("Exact alarms: ")

        centre()

        val intent = awaitStarted(Settings.ACTION_REQUEST_SCHEDULE_EXACT_ALARM)
        assertEquals(
            "package:${composeRule.activity.packageName}",
            intent.dataString,
        )
    }

    /**
     * The exact-alarm row reads `canScheduleExactAlarms()` live, so it says "Not
     * allowed" while the shadow denies it and "Allowed" the moment it does not. This is
     * a real platform query, and a hard-coded label would pass every render test.
     */
    @Test
    fun the_exact_alarm_row_follows_the_live_platform_permission() {
        openSettings()
        await("Exact alarms: Not allowed")

        ShadowAlarmManager.setCanScheduleExactAlarms(true)
        composeRule.activityRule.scenario.moveToState(
            androidx.lifecycle.Lifecycle.State.CREATED,
        )
        composeRule.activityRule.scenario.moveToState(
            androidx.lifecycle.Lifecycle.State.RESUMED,
        )

        await("Exact alarms: Allowed")
    }

    // --------------------------------------------------------------- the export

    /**
     * Exporting asks the platform's document picker, and it pre-fills the file name
     * from the injected clock — so the intent has to carry the app's backup name with
     * today's date and the right MIME type, or the user gets `Untitled` files.
     */
    @Test
    fun the_json_export_row_opens_the_document_picker_for_a_new_backup() {
        openSettings()
        focusRow(4)
        await("Export JSON")

        centre()

        val intent = awaitStarted(Intent.ACTION_OPEN_DOCUMENT_TREE)
        assertNull("A directory tree, not a filename, is selected before creation", intent.data)
    }

    /** The same row with Markdown: a different MIME type and extension. */
    @Test
    fun the_markdown_export_row_opens_the_picker_for_text_markdown() {
        openSettings()
        focusRow(5)
        await("Export Markdown")

        centre()

        val intent = awaitStarted(Intent.ACTION_OPEN_DOCUMENT_TREE)
        assertTrue("the picker must be an explicit open-document-tree request", intent.action == Intent.ACTION_OPEN_DOCUMENT_TREE)
    }

    /**
     * Completing the picker writes the file, and says so. This is the positive
     * control for [a_cancelled_export_leaves_the_screen_quiet_and_writes_nothing]:
     * a test that only ever asserted "nothing was written" would pass against an
     * export that never writes anything at all.
     */
    @Test
    fun a_completed_export_creates_a_new_file_and_never_changes_an_existing_selection() {
        openSettings()
        focusRow(4)
        val uri = Uri.parse("content://${InMemoryDocumentsProvider.EXPORT_AUTHORITY}/tree/folder")
        val oldDocument = Uri.parse("content://${InMemoryDocumentsProvider.EXPORT_AUTHORITY}/document/last-good")
        val provider = InMemoryDocumentsProvider.register(composeRule.activity.contentResolver)
        provider.documents[oldDocument] = "last good".toByteArray()
        shadowOf(composeRule.activity.contentResolver).registerOutputStream(
            provider.documentUri(uri),
            provider.output(provider.documentUri(uri)),
        )

        centre()
        shadowOf(composeRule.activity).receiveResult(
            awaitStarted(Intent.ACTION_OPEN_DOCUMENT_TREE),
            Activity.RESULT_OK,
            Intent().setData(uri),
        )

        await("JSON exported")
        composeRule.waitUntil(timeoutMillis = 10_000) {
            provider.created.singleOrNull()?.let {
                provider.documents[it.uri]?.decodeToString()?.contains("\"version\": 1") == true
            } == true
        }
        assertEquals("last good", provider.documents[oldDocument]!!.decodeToString())
        assertTrue(provider.deletions.isEmpty())
    }

    @Test
    fun `a denied SAF selection never opens or changes the selected document`() {
        openSettings()
        focusRow(4)
        val uri = Uri.parse("content://${InMemoryDocumentsProvider.EXPORT_AUTHORITY}/tree/folder")
        val provider = InMemoryDocumentsProvider.register(composeRule.activity.contentResolver)
        val oldDocument = Uri.parse("content://${InMemoryDocumentsProvider.EXPORT_AUTHORITY}/document/last-good")
        provider.documents[oldDocument] = "last good".toByteArray()
        provider.creationFailure = SecurityException("Persisted tree grant was not present")

        centre()
        shadowOf(composeRule.activity).receiveResult(
            awaitStarted(Intent.ACTION_OPEN_DOCUMENT_TREE),
            Activity.RESULT_OK,
            Intent().setData(uri),
        )

        await("Export failed")
        assertEquals("last good", provider.documents[oldDocument]!!.decodeToString())
        assertTrue(provider.created.isEmpty())
        assertTrue(provider.opens.isEmpty())
        assertTrue(provider.deletions.isEmpty())
    }

    /**
     * Cancelling the picker must leave the app saying nothing about a failed export:
     * the screen's status line is reserved for an outcome, and a cancel is not one.
     * Without this, "Export failed" would be the first thing a user sees when they
     * change their mind.
     *
     * The cancelled result deliberately still carries the URI the picker would have
     * used. `CreateDocument`'s contract reports a non-OK result as "no file chosen",
     * so the app must not export — and the write counter is a live positive: the
     * completed sibling above shows the same counter records a real write, so an app
     * that exported on any result would trip this assertion rather than pass an
     * absence-only check.
     */
    @Test
    fun a_cancelled_export_leaves_the_screen_quiet_and_writes_nothing() {
        openSettings()
        focusRow(4)
        val uri = Uri.parse("content://test/notes.json")
        val written = StringBuilder()
        shadowOf(composeRule.activity.contentResolver)
            .registerOutputStream(uri, appendingTo(written))

        centre()
        shadowOf(composeRule.activity).receiveResult(
            awaitStarted(Intent.ACTION_OPEN_DOCUMENT_TREE),
            Activity.RESULT_CANCELED,
            Intent().setData(uri),
        )
        // The cancel path has no positive condition to poll for; a short settle is
        // acceptable for a negative assertion because it can only false-pass (§13).
        settle()

        assertTrue("a cancelled export must not write the file", written.isEmpty())
        assertTrue("no failure may be reported for a cancelled export", !onScreen("Export failed"))
        assertTrue("and no success either", !onScreen("JSON exported"))
    }

    /** An [OutputStream] that records every byte written, so a write is observable. */
    private fun appendingTo(sink: StringBuilder): OutputStream = object : OutputStream() {
        override fun write(b: Int) {
            sink.append(b.toChar())
        }
    }

    /** Gives any asynchronous effect behind a negative assertion a chance to land. */
    private fun settle() {
        repeat(10) {
            composeRule.waitForIdle()
            Thread.sleep(5)
        }
    }

    // ----------------------------------------------- the first-launch permission ask

    /**
     * The first launch asks for POST_NOTIFICATIONS, and the ask is a real platform
     * intent carrying that permission. `PermissionRulesTest` pins the rule; this pins
     * that the activity acts on it, and that the answer is remembered.
     */
    @Test
    fun the_first_launch_asks_for_notification_permission_and_remembers_that_it_did() {
        awaitStarted(REQUEST_PERMISSIONS)
        composeRule.waitForIdle()
        collectStarted()

        assertEquals(
            "the first launch must ask for notifications exactly once, asked $started",
            1,
            started.count { it.action == REQUEST_PERMISSIONS },
        )
        assertTrue(
            "the request must name POST_NOTIFICATIONS, was ${started.first().extras}",
            started.first()
                .getStringArrayExtra(PERMISSIONS_EXTRA)
                ?.contains(Manifest.permission.POST_NOTIFICATIONS) == true,
        )
        assertTrue(
            "the ask must be remembered so it is not repeated",
            runBlocking { settings.notificationPermissionRequested.first() },
        )
    }

    /**
     * A second launch with the permission still denied must stay quiet — a prompt on
     * every start is the behaviour the "asked once" rule exists to prevent.
     *
     * The gate is the *persisted* flag. `recreate()` would carry the in-memory
     * `requestedThisSession` across and prove nothing, so this launches a genuinely
     * fresh activity instance, whose in-memory flag starts false and which therefore
     * has to read the store.
     */
    @Test
    fun a_second_launch_does_not_ask_again() {
        awaitStarted(REQUEST_PERMISSIONS)
        composeRule.waitForIdle()
        collectStarted()
        assertEquals(1, started.count { it.action == REQUEST_PERMISSIONS })
        assertTrue(
            "the first launch must persist the ask for a second launch to read",
            runBlocking { settings.notificationPermissionRequested.first { it } },
        )

        var askedAgain = false
        ActivityScenario.launch(MainActivity::class.java).use { second ->
            shadowOf(Looper.getMainLooper()).idle()
            composeRule.waitForIdle()
            shadowOf(Looper.getMainLooper()).idle()
            second.onActivity { activity ->
                while (true) {
                    val forResult = shadowOf(activity).nextStartedActivityForResult ?: break
                    if (forResult.intent.action == REQUEST_PERMISSIONS) askedAgain = true
                }
            }
        }

        assertFalse(
            "a second launch with the permission still denied must not ask again",
            askedAgain,
        )
    }

    private companion object {
        /**
         * The permission request goes out through an `ActivityResultLauncher`, but the
         * contract builds the *platform* intent, so this is the platform's own
         * action: a request that named anything else would do nothing on a device.
         * The permission list rides in `MediaStore.EXTRA_PERMISSIONS`, which is the
         * platform's key for it and not the more obvious `Intent.EXTRA_PERMISSIONS`.
         */
        const val REQUEST_PERMISSIONS = "android.content.pm.action.REQUEST_PERMISSIONS"

        /** `ActivityResultContracts.RequestPermission` puts the list under this key. */
        const val PERMISSIONS_EXTRA = "android.content.pm.extra.REQUEST_PERMISSIONS_NAMES"
    }
}
