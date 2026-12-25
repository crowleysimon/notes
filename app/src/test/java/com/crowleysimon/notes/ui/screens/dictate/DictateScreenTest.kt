package com.crowleysimon.notes.ui.screens.dictate

import android.Manifest
import android.app.Application
import android.content.Context
import android.content.pm.PackageManager
import android.net.Uri
import android.provider.Settings
import androidx.activity.ComponentActivity
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.width
import androidx.compose.material3.Text
import androidx.compose.runtime.mutableStateOf
import androidx.compose.ui.Modifier
import androidx.compose.ui.input.key.Key
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.SavedStateHandle
import androidx.lifecycle.viewModelScope
import androidx.room.Room
import androidx.test.core.app.ApplicationProvider
import com.crowleysimon.notes.R
import com.crowleysimon.notes.data.NotesDatabase
import com.crowleysimon.notes.data.NotesRepository
import com.crowleysimon.notes.reminders.ReminderCleanup
import com.crowleysimon.notes.reminders.ReminderNotifications
import com.crowleysimon.notes.testing.FakeReminderScheduler
import com.crowleysimon.notes.testing.FakeVoiceCapture
import com.crowleysimon.notes.testing.robots.ActivityRobotHost
import com.crowleysimon.notes.testing.robots.DictateScreenRobot
import com.crowleysimon.notes.voice.VoiceError
import com.crowleysimon.notes.voice.VoiceState
import java.time.Clock
import java.time.Instant
import java.time.ZoneId
import java.util.concurrent.atomic.AtomicReference
import kotlinx.coroutines.cancel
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
import org.robolectric.shadows.ShadowLooper

/**
 * The whole-app dictation flow tests drive this screen through Hilt, so a change to
 * what it actually draws was only ever caught by an end-to-end pass. These render it
 * directly with the same fakes the ViewModel tests use.
 */
@RunWith(RobolectricTestRunner::class)
class DictateScreenTest {
    // Keyboard input mode models the D-pad handset: a physical D-pad press
    // leaves touch mode before the key reaches the app, and only then do the
    // fallback's rows (`Focusability.SystemDefined`) accept focus.
    // See EditScreenTest for the same harness requirement.
    @get:Rule
    val host = ActivityRobotHost.keyboard<ComponentActivity>()
    private val robot = DictateScreenRobot(host)

    private val context: Context = ApplicationProvider.getApplicationContext()

    private lateinit var database: NotesDatabase
    private lateinit var repository: NotesRepository
    private lateinit var voice: FakeVoiceCapture
    private lateinit var viewModel: DictateViewModel
    private val viewModels = mutableListOf<DictateViewModel>()

    private val clock = Clock.fixed(Instant.parse("2026-09-11T10:00:00Z"), ZoneId.of("UTC"))

    private fun str(id: Int) = context.getString(id)

    @Before
    fun setUp() {
        // Granted so the screen starts listening on entry rather than leaving the
        // UI waiting behind the permission dialog.
        shadowOf(context as Application).grantPermissions(Manifest.permission.RECORD_AUDIO)
        database = Room.inMemoryDatabaseBuilder(context, NotesDatabase::class.java)
            .allowMainThreadQueries()
            .setQueryExecutor { it.run() }
            .build()
        repository = NotesRepository(database.notesDao(), clock)
        voice = FakeVoiceCapture()
        viewModel = DictateViewModel(
            repository,
            voice,
            ReminderCleanup(repository, FakeReminderScheduler(), ReminderNotifications(context, repository)),
            SavedStateHandle(),
        ).also { viewModels += it }
    }

    @After
    fun tearDown() {
        // Joining a cancelled scope deadlocks when its last continuation is
        // queued on Main: this runs on Main, so join blocks the very thread
        // that would finish the child. Cancel, drain, then close.
        viewModels.forEach { it.viewModelScope.cancel() }
        ShadowLooper.idleMainLooper()
        database.close()
    }

    private fun setScreen(
        appendToNoteId: String? = null,
        width: Dp? = null,
        onOpenEdit: (String) -> Unit = {},
    ) {
        robot.setContent {
            Box(
                modifier = if (width != null) Modifier.width(width) else Modifier.fillMaxSize(),
            ) {
                DictateScreen(
                    appendToNoteId = appendToNoteId,
                    onDone = {},
                    onOpenEdit = onOpenEdit,
                    onBack = {},
                    viewModel = viewModel,
                )
            }
        }
    }

    private fun ok() {
        robot.pressKey(Key.DirectionCenter)
    }

    /** Some labels appear twice: as an action button and again in the hint bar. */
    private fun assertSomeDisplayed(text: String) {
        robot.onAllNodesWithText(text)[0].assertIsDisplayed()
    }

    @Test
    fun `while listening the live transcript and the stop hint are shown`() {
        setScreen()

        robot.onNodeWithText(str(R.string.dictate_listening)).assertIsDisplayed()
        robot.onNodeWithText(str(R.string.dictate_stop)).assertIsDisplayed()
        robot.onNodeWithText(str(R.string.common_cancel)).assertDoesNotExist()

        robot.runOnIdle { voice.emit("Call Mum about the shed") }
        robot.waitUntil(timeoutMillis = 5_000) {
            robot.onAllNodesWithText("Call Mum about the shed")
                .fetchSemanticsNodes().isNotEmpty()
        }
    }

    @Test
    fun microphonePermissionRequestHidesListeningAndMeterUntilGranted() {
        shadowOf(context as Application).denyPermissions(Manifest.permission.RECORD_AUDIO)

        setScreen()

        // Leave the platform request unanswered first: this is the state the system
        // dialog puts the screen in, not a denied permission.
        var requestCode = -1
        var requestedPermissions: Array<String>? = null
        robot.waitUntil(timeoutMillis = 5_000) {
            val started = shadowOf(robot.activity).nextStartedActivityForResult
            if (started != null) {
                requestCode = started.requestCode
                requestedPermissions = started.intent.getStringArrayExtra(PERMISSIONS_EXTRA)
            }
            started?.intent?.action == REQUEST_PERMISSIONS
        }
        assertTrue(
            "the pending launcher must ask for the microphone",
            requestedPermissions?.contains(Manifest.permission.RECORD_AUDIO) == true,
        )

        robot.onNodeWithText(WAITING_FOR_PERMISSION).assertIsDisplayed()
        robot.onNodeWithText(str(R.string.dictate_listening)).assertDoesNotExist()
        robot.onNodeWithTag(LEVEL_METER_TAG).assertDoesNotExist()

        shadowOf(context as Application).grantPermissions(Manifest.permission.RECORD_AUDIO)
        robot.runOnUiThread {
            robot.activity.onRequestPermissionsResult(
                requestCode,
                arrayOf(Manifest.permission.RECORD_AUDIO),
                intArrayOf(PackageManager.PERMISSION_GRANTED),
            )
        }
        robot.waitForIdle()

        robot.onNodeWithText(str(R.string.dictate_listening)).assertIsDisplayed()
        robot.onNodeWithTag(LEVEL_METER_TAG).assertIsDisplayed()
    }

    @Test
    fun `stopping stores the note and offers undo, edit and done`() {
        setScreen()
        robot.runOnIdle { voice.emit("Call Mum about the shed") }
        robot.waitUntil(timeoutMillis = 5_000) {
            robot.onAllNodesWithText("Call Mum about the shed")
                .fetchSemanticsNodes().isNotEmpty()
        }

        ok()

        robot.waitUntil(timeoutMillis = 5_000) {
            robot.onAllNodesWithText(str(R.string.dictate_saved))
                .fetchSemanticsNodes().isNotEmpty()
        }
        // The confirmation replaces the listening status, it does not sit under it.
        robot.onNodeWithText(str(R.string.dictate_listening)).assertDoesNotExist()
        robot.onNodeWithText(str(R.string.dictate_undo)).assertIsDisplayed()
        robot.onNodeWithText(str(R.string.common_edit)).assertIsDisplayed()
        assertSomeDisplayed(str(R.string.common_done))

        // The row selection is what the keypad drives, so it must be exposed
        // (and not colour-only) as well as drawn.
        robot.onNodeWithText(str(R.string.common_edit)).assertIsSelected()
        robot.onNodeWithText(str(R.string.dictate_undo)).assertIsNotSelected()

        assertEquals(
            "Call Mum about the shed",
            runBlocking { repository.observeNotes().first() }.single().title,
        )
    }

    /**
     * OK on a silent capture used to restart listening immediately, so the stop
     * the user asked for never happened and the microphone stayed lit. The stop
     * must end capture and offer an explicit way back in.
     */
    @Test
    fun `OK on a silent capture stops listening and leaves the microphone off`() {
        setScreen()
        robot.waitForIdle()
        val startsAfterEntry = voice.startCount

        ok()

        robot.waitUntil(timeoutMillis = 5_000) {
            robot.onAllNodesWithText("Nothing heard").fetchSemanticsNodes().isNotEmpty()
        }
        robot.onNodeWithText(str(R.string.dictate_listening)).assertDoesNotExist()
        robot.onNodeWithTag(LEVEL_METER_TAG).assertDoesNotExist()
        assertSomeDisplayed(str(R.string.dictate_type_instead))
        robot.onNodeWithText("Try again").assertIsDisplayed()
        assertEquals(startsAfterEntry, voice.startCount)
        assertEquals(VoiceState.Idle, voice.state.value)
    }

    /**
     * "Nothing heard" has a typed fallback row, and Down hands it focus. That
     * row consumes OK and runs "Type instead", so the bar must stop advertising
     * "Try again" (and the dead Down hint) once the row owns focus — otherwise
     * the key and the tappable hint run different actions.
     */
    @Test
    fun `nothing heard hint follows the focused type instead row`() {
        val openedNoteId = AtomicReference<String?>(null)
        setScreen(onOpenEdit = { openedNoteId.set(it) })
        robot.waitForIdle()
        val startsAfterEntry = voice.startCount

        ok()
        robot.waitUntil(timeoutMillis = 5_000) {
            robot.onAllNodesWithText("Nothing heard").fetchSemanticsNodes().isNotEmpty()
        }

        val tryLabel = str(R.string.dictate_try_again)
        val typeLabel = str(R.string.dictate_type_instead)
        val hintOk = robot.hasTestTag("hint-OK")

        // The Box owns focus: OK is Try again and Down is the typed escape.
        robot.onNode(hintOk and robot.hasText(tryLabel)).assertExists()
        robot.onNode(robot.hasTestTag("hint-▼") and robot.hasText(typeLabel)).assertExists()

        robot.pressKey(Key.DirectionDown)
        robot.onNodeWithTag(NOTHING_HEARD_ROW_TAG)
            .assertIsFocused()
            .assertIsSelected()

        // The row now owns OK: the bar names its action and drops the keys the
        // row does not honour.
        robot.onNode(hintOk and robot.hasText(typeLabel)).assertExists()
        robot.onNode(hintOk and robot.hasText(tryLabel)).assertDoesNotExist()
        robot.onNode(robot.hasTestTag("hint-▼")).assertDoesNotExist()

        // OK runs the action the bar now names, not "Try again". The save
        // continuation is queued on Main, so idle the looper from the poll.
        robot.pressKey(Key.DirectionCenter)
        robot.waitUntil(timeoutMillis = 5_000) {
            ShadowLooper.idleMainLooper()
            openedNoteId.get() != null
        }
        robot.waitForIdle()
        assertEquals(
            "OK on the focused row must type instead, not restart listening",
            startsAfterEntry,
            voice.startCount,
        )
    }

    @Test
    fun `appending to a checklist reports how many items landed`() {
        val listId = runBlocking { repository.createChecklist("Shopping", listOf("Milk")) }
        setScreen(appendToNoteId = listId)
        robot.runOnIdle { voice.emitUtterances("Eggs", "Bread") }
        robot.waitUntil(timeoutMillis = 5_000) {
            robot.onAllNodesWithText("Eggs Bread").fetchSemanticsNodes().isNotEmpty()
        }

        ok()

        val expected = context.resources.getQuantityString(
            R.plurals.dictate_items_added,
            2,
            2,
        )
        robot.waitUntil(timeoutMillis = 5_000) {
            robot.onAllNodesWithText(expected).fetchSemanticsNodes().isNotEmpty()
        }
        // A new note would say "Saved"; appending must not claim that.
        robot.onNodeWithText(str(R.string.dictate_saved)).assertDoesNotExist()
        assertEquals(
            listOf("Milk", "Eggs", "Bread"),
            runBlocking { repository.observeNote(listId).first()!! }.activeItems.map { it.text },
        )
    }

    @Test
    fun `a voice error swaps the status for the typed fallback`() {
        setScreen()
        robot.onNodeWithText(str(R.string.dictate_listening)).assertIsDisplayed()

        robot.runOnIdle { voice.fail(VoiceError.Network) }

        robot.waitUntil(timeoutMillis = 5_000) {
            robot.onAllNodesWithText(str(R.string.voice_needs_connection))
                .fetchSemanticsNodes().isNotEmpty()
        }
        robot.onNodeWithText(str(R.string.dictate_listening)).assertDoesNotExist()
        assertSomeDisplayed(str(R.string.dictate_type_instead))
        // The error hint bar offers typing instead of stopping.
        robot.onNodeWithText(str(R.string.dictate_stop)).assertDoesNotExist()
    }

    @Test
    fun permissionDeniedOffersAnOpenSettingsButton() {
        setScreen()
        robot.runOnIdle { viewModel.onPermissionDenied() }

        robot.onNodeWithText(str(R.string.voice_permission_needed)).assertIsDisplayed()
        // The user must be able to reach the permission they denied (permanently
        // denied permission cannot be re-requested from the app).
        robot.onNodeWithText("Open settings").assertIsDisplayed().performClick()

        val started = shadowOf(context as Application).nextStartedActivity
        assertEquals(Settings.ACTION_APPLICATION_DETAILS_SETTINGS, started?.action)
        assertEquals(
            Uri.fromParts("package", context.packageName, null),
            started?.data,
        )
    }

    /**
     * "Open settings" is the documented way out of the permission error, so the
     * screen must notice the grant when the user comes back instead of leaving
     * them on the error until they leave and start dictation again.
     */
    @Test
    fun returningFromSettingsAfterGrantingTheMicrophoneStartsListening() {
        shadowOf(context as Application).denyPermissions(Manifest.permission.RECORD_AUDIO)
        setScreen()
        robot.runOnIdle { viewModel.onPermissionDenied() }

        robot.onNodeWithText(str(R.string.voice_permission_needed)).assertIsDisplayed()
        robot.onNodeWithText(str(R.string.dictate_listening)).assertDoesNotExist()

        shadowOf(context as Application).grantPermissions(Manifest.permission.RECORD_AUDIO)
        robot.scenario.moveToState(Lifecycle.State.CREATED)
        robot.scenario.moveToState(Lifecycle.State.RESUMED)

        robot.waitUntil(timeoutMillis = 5_000) {
            robot.onAllNodesWithText(str(R.string.dictate_listening))
                .fetchSemanticsNodes().isNotEmpty()
        }
        robot.onNodeWithTag(LEVEL_METER_TAG).assertIsDisplayed()
        assertEquals(1, voice.startCount)
    }

    /**
     * The hardware path for the same button. The fallback's OK used to run
     * "Type instead" from the screen's preview handler even when the button
     * held focus, so a D-pad user on a unit with RECORD_AUDIO stuck denied
     * could never reach app settings.
     */
    @Test
    fun `down to Open settings then OK starts app settings`() {
        setScreen()
        robot.runOnIdle { viewModel.onPermissionDenied() }

        val label = str(R.string.voice_permission_open_settings)
        // While this row owns focus the OK hint carries the same label, so
        // target the row itself rather than the shared text.
        robot.onNode(robot.hasText(label) and robot.hasTestTag(OPEN_SETTINGS_TAG))
            .assertIsDisplayed()

        // Down walks the fallback's actions. Bounded so a missing focus move
        // fails on the assertion below instead of running away.
        var steps = 0
        while (
            robot.onAllNodes(robot.isFocused() and robot.hasText(label)).fetchSemanticsNodes().isEmpty() &&
            steps < 4
        ) {
            robot.pressKey(Key.DirectionDown)
            steps++
        }
        robot.onNode(robot.isFocused() and robot.hasText(label)).assertIsFocused()

        robot.pressKey(Key.DirectionCenter)

        val started = shadowOf(context as Application).nextStartedActivity
        assertEquals(Settings.ACTION_APPLICATION_DETAILS_SETTINGS, started?.action)
        assertEquals(
            Uri.fromParts("package", context.packageName, null),
            started?.data,
        )
    }

    /**
     * The error hint bar used to claim "OK Type instead" while "Open settings"
     * held focus, so OK opened App info under a label promising a different
     * action. The bar must name the row that actually owns OK, and pressing OK
     * must run the action the label names.
     */
    @Test
    @Config(qualifiers = "w360dp-h800dp")
    fun errorHintNamesTheFocusedFallbackRowAndOkRunsIt() {
        shadowOf(context as Application).denyPermissions(Manifest.permission.RECORD_AUDIO)
        setScreen()
        robot.runOnIdle { viewModel.onPermissionDenied() }

        val typeLabel = str(R.string.dictate_type_instead)
        val settingsLabel = str(R.string.voice_permission_open_settings)
        val hintOk = robot.hasTestTag("hint-OK")

        // The first fallback row, "Type instead", already owns OK on entry.
        robot.onNodeWithTag(FOCUSED_TAG).assert(robot.hasText(typeLabel)).assertIsFocused()
        robot.onNode(hintOk and robot.hasText(typeLabel)).assertExists()
        robot.onNode(hintOk and robot.hasText(settingsLabel)).assertDoesNotExist()

        // The second row, "Open settings", owns OK now. The bar must follow it
        // instead of still advertising the first row's action.
        robot.pressKey(Key.DirectionDown)
        robot.onNodeWithTag(FOCUSED_TAG).assert(robot.hasText(settingsLabel)).assertIsFocused()
        robot.onNode(hintOk and robot.hasText(settingsLabel)).assertExists()
        robot.onNode(hintOk and robot.hasText(typeLabel)).assertDoesNotExist()

        // OK does what the label just promised.
        robot.pressKey(Key.DirectionCenter)
        var started = shadowOf(context as Application).nextStartedActivity
        assertEquals(Settings.ACTION_APPLICATION_DETAILS_SETTINGS, started?.action)
        assertEquals(
            Uri.fromParts("package", context.packageName, null),
            started?.data,
        )

        // Tapping the hint runs the same named action too.
        robot.onNode(hintOk and robot.hasText(settingsLabel)).performClick()
        started = shadowOf(context as Application).nextStartedActivity
        assertEquals(Settings.ACTION_APPLICATION_DETAILS_SETTINGS, started?.action)
        assertEquals(
            Uri.fromParts("package", context.packageName, null),
            started?.data,
        )
    }

    /**
     * The permission fallback's two actions used to look identical whether or
     * not they held focus, so a keypad user could not tell which one OK would
     * run. Its focus state must move with Down/Up, and the two full-width rows
     * must stay stacked on the narrowest supported layout.
     */
    @Test
    fun fallbackFocusMovesFromTypeInsteadToOpenSettingsAt200dp() {
        shadowOf(context as Application).denyPermissions(Manifest.permission.RECORD_AUDIO)
        setScreen(width = 200.dp)
        robot.runOnIdle { viewModel.onPermissionDenied() }

        val typeLabel = str(R.string.dictate_type_instead)
        val settingsLabel = str(R.string.voice_permission_open_settings)
        val openSettings = robot.onNodeWithTag(OPEN_SETTINGS_TAG)
        openSettings.assertIsDisplayed()

        // The first frame after a denial must already show the ring on the
        // action OK runs, before any Down moves focus.
        robot.onNodeWithTag(FOCUSED_TAG)
            .assert(robot.hasText(typeLabel))
            .assertIsFocused()
            .assertIsSelected()
        openSettings.assertIsNotFocused().assertIsNotSelected()

        val typeBounds = robot.onNodeWithTag(FOCUSED_TAG).getBoundsInRoot()
        val settingsBounds = openSettings.getBoundsInRoot()
        assertTrue(
            "the fallback rows must stack vertically at 200dp, not sit side by side",
            settingsBounds.top >= typeBounds.bottom,
        )

        // Down hands the ring to the settings escape hatch.
        robot.pressKey(Key.DirectionDown)
        robot.onNodeWithTag(FOCUSED_TAG)
            .assert(robot.hasText(settingsLabel))
            .assertIsFocused()
            .assertIsSelected()
        robot.onNodeWithTag(TYPE_INSTEAD_TAG).assertIsNotFocused().assertIsNotSelected()

        // Up returns to the first action, so OK's target is predictable.
        robot.pressKey(Key.DirectionUp)
        robot.onNodeWithTag(FOCUSED_TAG)
            .assert(robot.hasText(typeLabel))
            .assertIsFocused()
            .assertIsSelected()
        openSettings.assertIsNotSelected()
    }

    /**
     * Back used to be dead on the permission-error screen while a fallback row
     * held focus: the press only cleared the row's focus, the screen's
     * BackHandler never ran, and leaving took a second press. Both rows are
     * checked because either can hold focus when the user presses Back.
     */
    @Test
    fun backOnEitherFocusedFallbackRowReturnsToTheList() {
        shadowOf(context as Application).denyPermissions(Manifest.permission.RECORD_AUDIO)
        val dictateVisible = mutableStateOf(true)
        robot.setContent {
            Box(modifier = Modifier.fillMaxSize()) {
                if (dictateVisible.value) {
                    DictateScreen(
                        appendToNoteId = null,
                        onDone = {},
                        onOpenEdit = {},
                        onBack = { dictateVisible.value = false },
                        viewModel = viewModel,
                    )
                } else {
                    Text(LIST_MARKER)
                }
            }
        }
        robot.runOnIdle { viewModel.onPermissionDenied() }
        robot.waitForIdle()

        // The first fallback row, "Type instead", owns focus on entry.
        robot.onNodeWithTag(FOCUSED_TAG)
            .assert(robot.hasText(str(R.string.dictate_type_instead)))
            .assertIsFocused()
        robot.pressKey(Key.Back)
        robot.onNodeWithText(LIST_MARKER).assertIsDisplayed()

        // The second fallback row, "Open settings", on a freshly shown screen.
        robot.runOnIdle { dictateVisible.value = true }
        robot.waitForIdle()
        robot.pressKey(Key.DirectionDown)
        robot.onNodeWithTag(FOCUSED_TAG)
            .assert(robot.hasText(str(R.string.voice_permission_open_settings)))
            .assertIsFocused()
        robot.pressKey(Key.Back)
        robot.onNodeWithText(LIST_MARKER).assertIsDisplayed()
    }

    private companion object {
        const val LIST_MARKER = "Notes list"
        const val WAITING_FOR_PERMISSION = "Waiting for microphone permission…"
        const val LEVEL_METER_TAG = "dictate_level_meter"
        const val TYPE_INSTEAD_TAG = "dictate_fallback_type_instead"
        const val NOTHING_HEARD_ROW_TAG = "dictate_nothing_heard_type_instead"
        const val OPEN_SETTINGS_TAG = "dictate_fallback_open_settings"
        const val FOCUSED_TAG = "dictate_fallback_focused"

        /** The platform action behind `ActivityResultContracts.RequestPermission`. */
        const val REQUEST_PERMISSIONS = "android.content.pm.action.REQUEST_PERMISSIONS"

        /** The platform extra carrying the requested permission names. */
        const val PERMISSIONS_EXTRA = "android.content.pm.extra.REQUEST_PERMISSIONS_NAMES"
    }
}
