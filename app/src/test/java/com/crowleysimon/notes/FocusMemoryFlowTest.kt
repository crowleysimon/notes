package com.crowleysimon.notes

import android.Manifest
import android.app.Application
import android.content.Intent
import android.provider.Settings
import androidx.compose.ui.test.onAllNodesWithText
import androidx.test.core.app.ApplicationProvider
import com.crowleysimon.notes.data.NoteKind
import com.crowleysimon.notes.data.NotesDatabase
import com.crowleysimon.notes.data.NotesRepository
import com.crowleysimon.notes.testing.GrantPostNotificationsRule
import com.crowleysimon.notes.testing.nextStartedIntent
import com.crowleysimon.notes.testing.robots.NotesAppRobot
import dagger.hilt.android.testing.HiltAndroidRule
import dagger.hilt.android.testing.HiltAndroidTest
import dagger.hilt.android.testing.HiltTestApplication
import javax.inject.Inject
import kotlinx.coroutines.flow.first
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
 * Focus memory (guidelines §1): a screen restores its previously focused row when
 * revisited. `NotesRoot` keeps each screen in a `SaveableStateHolder` keyed by
 * `Screen.saveKey()`, which is what lets the screens' `rememberSaveable(saveKey)`
 * selections survive the screen leaving composition; without the holder the state
 * is dropped and a revisit silently lands on row 0 (found by this test on
 * 2026-10-02).
 *
 * The assertions are consequences, not focus internals: on More, row 0 creates a
 * text note and row 1 a checklist, so the kind written to Room says which row OK
 * hit; on Settings, row 2 (Notifications) opens a system intent while row 0
 * (Theme) only cycles a value.
 */
@HiltAndroidTest
@RunWith(RobolectricTestRunner::class)
@Config(application = HiltTestApplication::class, sdk = [34], qualifiers = "w360dp-h800dp")
class FocusMemoryFlowTest {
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

    @Before
    fun setUp() {
        hiltRule.inject()
        shadowOf(ApplicationProvider.getApplicationContext<Application>())
            .grantPermissions(Manifest.permission.RECORD_AUDIO, Manifest.permission.POST_NOTIFICATIONS)
        runBlocking { database.clearAllTables() }
    }

    @After
    fun tearDown() {
        // The exact-alarm switch is static shadow state; leave it as found.
        org.robolectric.shadows.ShadowAlarmManager.setCanScheduleExactAlarms(true)
    }

    private fun onScreen(text: String): Boolean =
        app.composeRule.onAllNodesWithText(text, substring = true).fetchSemanticsNodes().isNotEmpty()

    private fun openMoreWithStar() {
        app.list.assertShown()
        app.list.openMore()
        assertTrue("Star opens the list-context More menu", onScreen("New text note"))
    }

    private fun openSettings() {
        openMoreWithStar()
        // Digit 3 is Settings, independent of where More's own memory sits.
        app.more.openSettingsByShortcut()
        assertTrue("we must be on Settings", onScreen("Theme: "))
    }

    private fun awaitStarted(action: String): Intent {
        var found: Intent? = null
        app.await(timeoutMillis = 10_000) {
            app.activity.nextStartedIntent()?.let { if (it.action == action) found = it }
            found != null
        }
        return found!!
    }

    @Test
    fun `the focused More row is restored on revisit`() {
        openMoreWithStar()
        app.more.moveDown()
        app.back()
        app.list.assertShown()

        app.list.openMore()
        app.more.confirmFocused()

        // Row 1 (New checklist) was focused before leaving, so OK must land there
        // and write a CHECKLIST; a lost selection lands on row 0 and writes TEXT.
        assertTrue("row 1 must have been restored", onScreen("Checklist"))
        assertEquals(
            NoteKind.CHECKLIST,
            runBlocking { repository.observeNotes().first() }.single().kind,
        )
    }

    @Test
    fun `the focused Settings row is restored on revisit`() {
        openSettings()
        // Row 2 is Notifications (Theme, Hint bar, Notifications).
        app.settings.focusRow(2)
        app.back()
        assertTrue("Back must return to the list", onScreen("Notes"))

        openSettings()
        app.settings.cycleFocused()

        val intent = awaitStarted(Settings.ACTION_APP_NOTIFICATION_SETTINGS)
        assertEquals(
            "the restored row must be Notifications, not Theme",
            app.activity.packageName,
            intent.getStringExtra(Settings.EXTRA_APP_PACKAGE),
        )
        assertTrue("Theme must not have cycled", onScreen("Theme: System"))
    }
}
