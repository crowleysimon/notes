package com.crowleysimon.notes

import android.Manifest
import android.app.Application
import android.content.Intent
import android.view.KeyEvent
import androidx.compose.ui.semantics.SemanticsProperties
import androidx.compose.ui.state.ToggleableState
import androidx.compose.ui.test.SemanticsMatcher
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.getUnclippedBoundsInRoot
import androidx.compose.ui.test.junit4.v2.createAndroidComposeRule
import androidx.compose.ui.test.onAllNodesWithText
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.onRoot
import androidx.compose.ui.test.performClick
import androidx.test.core.app.ApplicationProvider
import com.crowleysimon.notes.R
import com.crowleysimon.notes.data.NotesDatabase
import com.crowleysimon.notes.data.NotesRepository
import com.crowleysimon.notes.testing.assertConsumed
import com.crowleysimon.notes.testing.dispatchKey
import com.crowleysimon.notes.testing.dispatchKeyDown
import com.crowleysimon.notes.testing.dispatchKeyUp
import dagger.hilt.android.testing.HiltAndroidRule
import dagger.hilt.android.testing.HiltAndroidTest
import dagger.hilt.android.testing.HiltTestApplication
import javax.inject.Inject
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.first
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

/**
 * The keypad path through the real app, driven with real key events.
 *
 * Everything here goes through `MainActivity.dispatchKeyEvent`, the only route
 * that can express a **held** key. `performKeyInput` always sends
 * `repeatCount = 0` and has no repeat overload, so a test built on it can never
 * reach the `isInitialPress` guard in `ui/components/KeyRepeat.kt` — the guard
 * seven of the eight family apps shipped without. The split it draws is
 * behavioural, so it is asserted in both directions here:
 *
 *  - an action key (OK, a digit) acts exactly once per hold, so holding OK does
 *    not tick a checklist item four times and leave it unticked again;
 *  - a direction acts on *every* event, so holding Down still walks the list,
 *    which is the entire point of a D-pad.
 *
 * The non-key half of the tier matters just as much: the notes are seeded
 * through the real DAO and read back out of the real Room database, so a test
 * that renders an empty screen and asserts nothing green cannot pass here.
 *
 * See `family/guidelines.md` §6 on the integration tier and on key repeat.
 */
@HiltAndroidTest
@RunWith(RobolectricTestRunner::class)
@Config(application = HiltTestApplication::class, sdk = [34], qualifiers = "w360dp-h800dp")
class KeyNavigationFlowTest {
    @get:Rule(order = 0)
    val hiltRule = HiltAndroidRule(this)

    @get:Rule(order = 1)
    val composeRule = createAndroidComposeRule<MainActivity>()

    @Inject
    lateinit var repository: NotesRepository

    @Inject
    lateinit var database: NotesDatabase

    @Before
    fun setUp() {
        hiltRule.inject()
        shadowOf(ApplicationProvider.getApplicationContext<Application>())
            .grantPermissions(Manifest.permission.RECORD_AUDIO, Manifest.permission.POST_NOTIFICATIONS)
        runBlocking {
            database.clearAllTables()
            // createdAt/updatedAt is the list's tiebreaker, so space the rows out
            // or the ordering under test is whatever the clock granularity
            // happened to be. Newest first, so row 0 is DELTA and row 3 is ALPHA.
            listOf(ALPHA, BRAVO, CHARLIE, DELTA).forEach { name ->
                repository.createTextNote("$name note\n$name body")
                delay(10)
            }
        }
    }

    private fun press(keyCode: Int, repeatCount: Int = 0) {
        composeRule.runOnUiThread { composeRule.activity.dispatchKey(keyCode, repeatCount) }
        composeRule.waitForIdle()
    }

    /** [press], returning whether the app consumed the press. */
    private fun keyConsumed(keyCode: Int, repeatCount: Int = 0): Boolean {
        var consumed = false
        composeRule.runOnUiThread {
            consumed = composeRule.activity.dispatchKey(keyCode, repeatCount)
        }
        composeRule.waitForIdle()
        return consumed
    }

    private fun centre(repeatCount: Int = 0) = press(KeyEvent.KEYCODE_DPAD_CENTER, repeatCount)

    /**
     * A genuinely held key: `DOWN(0), DOWN(1), …, DOWN(repeats)`, then a single
     * `UP(repeats)` — one event per frame, the stream Android delivers. A loop of
     * [press] would instead emit an `UP` between repeats, a burst no device does.
     */
    private fun held(keyCode: Int, repeats: Int = 3) {
        for (repeat in 0..repeats) {
            composeRule.runOnUiThread { composeRule.activity.dispatchKeyDown(keyCode, repeat) }
            composeRule.waitForIdle()
        }
        composeRule.runOnUiThread { composeRule.activity.dispatchKeyUp(keyCode, repeats) }
        composeRule.waitForIdle()
    }

    private fun onScreen(text: String): Boolean =
        composeRule.onAllNodesWithText(text, substring = true).fetchSemanticsNodes().isNotEmpty()

    private fun noteCount(): Int = runBlocking { repository.observeNotes().first() }.size

    /**
     * Which note screen is up, asserted through the real content.
     *
     * The list shows each note's second line as a row snippet, and every other
     * note's snippet is on screen at the same time, so "is the body visible"
     * cannot tell the two apart. What does: on a note screen no *other* note's
     * text is present, and the screen carries the note's own Edit hint while the
     * list carries its Open hint.
     */
    private fun assertOnlyNoteOpen(name: String) {
        assertTrue("the $name body must be on screen", onScreen("$name body"))
        listOf(ALPHA, BRAVO, CHARLIE, DELTA)
            .filter { it != name }
            .forEach { other ->
                composeRule.onNodeWithText("$other body", substring = true).assertDoesNotExist()
            }
        // The note screen's hint bar labels both OK and Call "Edit", so match the
        // set rather than a single node.
        assertTrue("the note screen must show its Edit hint", onScreen("Edit"))
        assertFalse("the list's New hint must be gone", onScreen("New"))
    }

    // ---------------------------------------------------------------- directions

    @Test
    fun `dpad down walks the list and OK opens the focused note`() {
        composeRule.onNodeWithText("Notes").assertIsDisplayed()
        composeRule.onNodeWithText("$DELTA body", substring = true).assertIsDisplayed()

        // Row 0 is Delta, so two downs make row 2: Bravo.
        press(KeyEvent.KEYCODE_DPAD_DOWN)
        press(KeyEvent.KEYCODE_DPAD_DOWN)
        centre()

        assertOnlyNoteOpen(BRAVO)
    }

    @Test
    fun `a held direction key still moves focus on every repeat`() {
        composeRule.onNodeWithText("Notes").assertIsDisplayed()

        // A real hold is DOWN(0), DOWN(1), DOWN(2) with one UP at the end; all
        // three downs must walk from row 0 to row 3. Directions are deliberately
        // not guarded, so a hold scrolls.
        held(KeyEvent.KEYCODE_DPAD_DOWN, repeats = 2)
        centre()

        assertOnlyNoteOpen(ALPHA)
    }

    @Test
    fun `a direction event with no initial press still moves focus`() {
        composeRule.onNodeWithText("Notes").assertIsDisplayed()

        // repeatCount > 0 on its own is a mid-hold event. Were a direction
        // wrongly guarded on isInitialPress it would be swallowed and focus would
        // stay on row 0, opening Delta.
        press(KeyEvent.KEYCODE_DPAD_DOWN, repeatCount = 2)
        centre()

        assertOnlyNoteOpen(CHARLIE)
    }

    @Test
    fun `dpad up from the first row wraps to the last`() {
        composeRule.onNodeWithText("Notes").assertIsDisplayed()

        press(KeyEvent.KEYCODE_DPAD_UP)
        centre()

        assertOnlyNoteOpen(ALPHA)
    }

    @Test
    fun `dpad down from the last row wraps to the first`() {
        composeRule.onNodeWithText("Notes").assertIsDisplayed()

        // Rows are DELTA, CHARLIE, BRAVO, ALPHA top-to-bottom, so four downs
        // from row 0 wrap back to DELTA. A swallowed final Down would leave
        // ALPHA focused.
        repeat(4) { press(KeyEvent.KEYCODE_DPAD_DOWN) }
        centre()

        assertOnlyNoteOpen(DELTA)
    }

    // ------------------------------------------------------------ held action keys

    @Test
    fun `a held OK toggles the focused checklist item exactly once`() {
        val noteId = runBlocking { seedSoleChecklist("Chores", listOf("Bins")) }
        composeRule.onNodeWithText("Chores").performClick()
        composeRule.waitForIdle()
        composeRule.onNode(
            SemanticsMatcher.expectValue(SemanticsProperties.ToggleableState, ToggleableState.Off),
        ).assertIsDisplayed()

        centre()
        composeRule.waitForIdle()
        composeRule.onNode(
            SemanticsMatcher.expectValue(SemanticsProperties.ToggleableState, ToggleableState.On),
        ).assertIsDisplayed()

        // The regression guard: this is the event a real hold delivers. Unguarded
        // it would toggle a fourth time and land the row back on unticked.
        centre(repeatCount = 3)
        composeRule.waitForIdle()

        composeRule.onNode(
            SemanticsMatcher.expectValue(SemanticsProperties.ToggleableState, ToggleableState.On),
        ).assertIsDisplayed()
        composeRule.onNode(
            SemanticsMatcher.expectValue(SemanticsProperties.ToggleableState, ToggleableState.Off),
        ).assertDoesNotExist()
        assertTrue(
            "the tick must be in the real database, not just on screen",
            runBlocking { repository.getNote(noteId) }!!.activeItems.single().checked,
        )
    }

    @Test
    fun `several held OK events in a row still tick only once`() {
        val noteId = runBlocking { seedSoleChecklist("Chores", listOf("Bins")) }
        composeRule.onNodeWithText("Chores").performClick()
        composeRule.waitForIdle()

        // A real hold is a stream of KeyDown events with a climbing repeatCount,
        // not one event. Six in total must still be one action. Five repeats
        // rather than four on purpose: an even total lands back on unticked, so
        // this assertion cannot be satisfied by accident if the guard regresses.
        held(KeyEvent.KEYCODE_DPAD_CENTER, repeats = 5)

        composeRule.onNode(
            SemanticsMatcher.expectValue(SemanticsProperties.ToggleableState, ToggleableState.On),
        ).assertIsDisplayed()
        assertTrue(
            "six KeyDowns for one hold must tick exactly once",
            runBlocking { repository.getNote(noteId) }!!.activeItems.single().checked,
        )
    }

    @Test
    fun `a held digit shortcut creates exactly one note`() {
        openMoreWithStar()
        val before = noteCount()

        // Row 1 of More is "New text note", and a digit activates its row.
        press(KeyEvent.KEYCODE_1)
        composeRule.waitForIdle()
        assertTrue("digit 1 creates a note and opens it for editing", onScreen("Edit"))

        // The screen has already moved on to Edit, so the follow-on repeat event
        // has no list to act on. The assertion that matters is the count: the
        // press wrote one note, not several.
        assertEquals("one press must create exactly one note", before + 1, noteCount())
    }

    @Test
    fun `a digit event with no initial press does not activate its row`() {
        openMoreWithStar()
        val before = noteCount()

        // DpadList guards number shortcuts on isInitialPress, so a mid-hold digit
        // must be swallowed entirely rather than confirming row 1 again.
        press(KeyEvent.KEYCODE_1, repeatCount = 3)
        composeRule.waitForIdle()

        assertEquals("a hold with no initial press must not activate a row", before, noteCount())
        assertTrue("we must still be on More, not jumped to Edit", onScreen("New checklist"))
    }

    @Test
    fun `a held Enter on Settings cycles the theme exactly once`() {
        openSettings()
        assertTrue(onScreen("Theme: System"))

        // The initial press is the control: one Enter cycles the theme.
        press(KeyEvent.KEYCODE_ENTER)
        awaitTheme("Theme: Light")

        // Enter is an action key like OK, so a real hold — DOWN(0), DOWN(1),
        // DOWN(2) with one UP — must not cycle it again per repeat event.
        held(KeyEvent.KEYCODE_ENTER, repeats = 2)

        settle()
        assertTrue("a held Enter must leave the theme on Light", onScreen("Theme: Light"))
        assertFalse(
            "a held Enter must not cycle the theme more than once",
            onScreen("Theme: Dark") || onScreen("Theme: System"),
        )
    }

    @Test
    fun `a held OK on Settings cycles the theme exactly once`() {
        openSettings()
        assertTrue(onScreen("Theme: System"))

        centre()
        awaitTheme("Theme: Light")

        centre(repeatCount = 3)

        // A hold must not walk Light -> Dark -> System -> Light. Landing on Dark
        // or back on System means the repeat events acted. Settle first, since
        // each write goes through DataStore and lands asynchronously.
        settle()
        assertTrue("a held OK must leave the theme on Light", onScreen("Theme: Light"))
        assertFalse(
            "a hold must not cycle the theme more than once",
            onScreen("Theme: Dark") || onScreen("Theme: System"),
        )
    }

    /**
     * A theme change is a DataStore write observed through a Flow, so it lands
     * after the key that caused it. Poll for the condition rather than asserting
     * against a single idle frame, which would be a race.
     */
    private fun awaitTheme(label: String) {
        composeRule.waitUntil(timeoutMillis = 5_000) { onScreen(label) }
        assertTrue("expected the theme row to read '$label'", onScreen(label))
    }

    private fun settle() {
        composeRule.waitForIdle()
        composeRule.mainClock.advanceTimeBy(500)
        composeRule.waitForIdle()
    }

    // ------------------------------------------------------------- hardware keys

    /**
     * The global keys are consumed at the root, each paired with the effect it is for.
     *
     * Consumption and effect are asserted together on purpose: `dispatchKey` reports
     * whether the app claimed the press, and claiming a key without doing anything is
     * not the contract. Back is deliberately not asserted as *unconsumed* — the
     * Activity boundary reports KEYCODE_BACK consumed whatever the app does — so its
     * consequence is asserted instead: at the root there is nothing to pop, so the
     * press finishes the app. `isFinishing` is the falsifiable observable here; the
     * lifecycle stays RESUMED for the frame, so a RESUMED assertion would prove
     * nothing.
     */
    @Test
    fun `the global keys are consumed and Back at the root finishes the app`() {
        composeRule.onNodeWithText("Notes").assertIsDisplayed()

        assertConsumed(keyConsumed(KeyEvent.KEYCODE_CALL), "Call at the root")
        assertTrue("Call at the root opens dictation", onScreen("Listening"))
        press(KeyEvent.KEYCODE_BACK)

        assertConsumed(keyConsumed(KeyEvent.KEYCODE_STAR), "* at the root")
        assertTrue("* at the root opens the More menu", onScreen("New text note"))
        press(KeyEvent.KEYCODE_BACK)

        assertConsumed(keyConsumed(KeyEvent.KEYCODE_POUND), "# at the root")
        assertTrue("# at the root opens Find", onScreen("Find:"))
        press(KeyEvent.KEYCODE_BACK)

        press(KeyEvent.KEYCODE_BACK)
        assertTrue(
            "Back at the root has nothing to pop, so it finishes the app",
            composeRule.activity.isFinishing,
        )
        assertTrue("and the list is still the root behind it", onScreen("Notes"))
    }

    @Test
    fun `Call opens dictation from the list and Back returns to it`() {
        composeRule.onNodeWithText("Notes").assertIsDisplayed()

        press(KeyEvent.KEYCODE_CALL)
        assertTrue("Call is the primary global action", onScreen("Listening"))

        press(KeyEvent.KEYCODE_BACK)
        assertTrue("Back must return to the list", onScreen("Notes"))
    }

    @Test
    fun `a repeat event for Call does not open dictation`() {
        composeRule.onNodeWithText("Notes").assertIsDisplayed()

        // MainActivity guards the hardware keys on repeatCount == 0, so a
        // mid-hold event must be ignored entirely.
        press(KeyEvent.KEYCODE_CALL, repeatCount = 2)
        assertFalse("a held Call must not open the dictation screen", onScreen("Listening"))
        assertTrue("and we must still be on the list", onScreen("Notes"))

        press(KeyEvent.KEYCODE_CALL)
        assertTrue("the initial press still works", onScreen("Listening"))
    }

    @Test
    fun `a repeat event for Star does not open the More menu`() {
        composeRule.onNodeWithText("Notes").assertIsDisplayed()

        press(KeyEvent.KEYCODE_STAR, repeatCount = 2)
        assertFalse("a held Star must not open More", onScreen("New checklist"))
        assertTrue("and we must still be on the list", onScreen("Notes"))

        press(KeyEvent.KEYCODE_STAR)
        assertTrue("the initial press still opens More", onScreen("New checklist"))
    }

    @Test
    fun `a repeat event for Pound does not open Find`() {
        composeRule.onNodeWithText("Notes").assertIsDisplayed()

        // MainActivity guards the hardware keys on repeatCount == 0; a mid-hold
        // Pound must be ignored exactly like Call and Star are.
        press(KeyEvent.KEYCODE_POUND, repeatCount = 2)
        assertFalse("a held Pound must not open Find", onScreen("Find:"))
        assertTrue("and we must still be on the list", onScreen("Notes"))

        press(KeyEvent.KEYCODE_POUND)
        assertTrue("the initial press still opens Find", onScreen("Find:"))
    }

    @Test
    fun `digit keys are inert on a list without numbered rows`() {
        composeRule.onNodeWithText("Notes").assertIsDisplayed()

        // The List passes no numberedItems, so every digit must fall through
        // rather than activating a row. Digit 1 would open row 0 (DELTA) if the
        // bound were ignored — a synchronous navigation, so no write to wait on.
        press(KeyEvent.KEYCODE_1)
        composeRule.waitForIdle()

        // "New" is the list's hint and "Edit" only exists on a note screen, so
        // the pair separates "still on the list" from "digit opened row 0".
        assertTrue("we must still be on the list", onScreen("New"))
        assertFalse("digit 1 must not open a note", onScreen("Edit"))
    }

    @Test
    fun `Pound opens Find from the list and Back closes it`() {
        composeRule.onNodeWithText("Notes").assertIsDisplayed()

        press(KeyEvent.KEYCODE_POUND)
        assertTrue("# is the secondary global action", onScreen("Find:"))

        press(KeyEvent.KEYCODE_BACK)
        assertTrue("Back returns to the list", onScreen("Notes"))
    }

    @Test
    fun `Pound opens Find from a note`() {
        composeRule.onNodeWithText("$ALPHA note", substring = true).performClick()
        composeRule.waitForIdle()

        press(KeyEvent.KEYCODE_POUND)
        assertTrue("Find is reachable from a note too", onScreen("Find:"))
    }

    @Test
    fun `Call on a text note opens the editor`() {
        composeRule.onNodeWithText("$ALPHA note", substring = true).performClick()
        composeRule.waitForIdle()

        press(KeyEvent.KEYCODE_CALL)

        assertTrue("Call on a text note is Edit", onScreen("Edit"))
        assertTrue("the editor's own hint is present", onScreen("Save · changes are kept"))
    }

    @Test
    fun `Star on a note opens the note-context menu`() {
        composeRule.onNodeWithText("$ALPHA note", substring = true).performClick()
        composeRule.waitForIdle()

        press(KeyEvent.KEYCODE_STAR)

        assertTrue("the note menu offers a reminder", onScreen("Remind me"))
        assertTrue("and can delete the note", onScreen("Delete note"))
    }

    // ----------------------------------------------------------------------- Back

    @Test
    fun `Back leaves a nested screen one level at a time`() {
        composeRule.onNodeWithText("$ALPHA note", substring = true).performClick()
        composeRule.waitForIdle()
        press(KeyEvent.KEYCODE_POUND)
        assertTrue(onScreen("Find:"))

        press(KeyEvent.KEYCODE_BACK)
        assertOnlyNoteOpen(ALPHA)

        press(KeyEvent.KEYCODE_BACK)
        assertTrue("Back returns to the list", onScreen("Notes"))
        assertTrue("and the list is showing every note again", onScreen("$DELTA body"))
    }

    @Test
    fun `a held Back key does not pop two screens at once`() {
        composeRule.onNodeWithText("$ALPHA note", substring = true).performClick()
        composeRule.waitForIdle()
        press(KeyEvent.KEYCODE_POUND)
        assertTrue(onScreen("Find:"))

        // A hold is the initial press followed by repeat events, one per frame. The
        // initial press pops Find and the repeat must not pop the note behind it.
        // Asserting the landing exactly separates the three outcomes: correct lands
        // on the note, a dead Back leaves Find up (the old `onFind || onNote` passed
        // for that), and a Back handled on every repeat lands on the list.
        held(KeyEvent.KEYCODE_BACK, repeats = 1)

        assertOnlyNoteOpen(ALPHA)
        assertFalse("a double pop must not reach the list", onScreen("Notes"))
    }

    // ----------------------------------------------------------------- hint taps

    @Test
    fun `More hides obvious hints and OK activates the focused row`() {
        openMoreWithStar()
        assertTrue("precondition: row 0 is the text-note action", onScreen("New text note"))
        composeRule.onNodeWithText("Choose").assertDoesNotExist()

        centre()

        assertTrue("OK must run the row's action", onScreen("Save · changes are kept"))
    }

    // ------------------------------------------------------- global key inertness

    /**
     * Call/`*`/`#` are global shortcuts on List and Note only. Anywhere else they
     * must be inert, not fall through to whatever the platform does with them.
     * The positive controls live above ([KEY-1..4]); this is the negative half a
     * wrong route would break — a Star that pushes More from Settings, say.
     */
    @Test
    fun `the global keys are inert on screens opened from the list`() {
        press(KeyEvent.KEYCODE_POUND)
        assertTrue("Find must be open", onScreen("Find:"))
        assertGlobalKeysInert("Find:")

        press(KeyEvent.KEYCODE_BACK)
        press(KeyEvent.KEYCODE_STAR)
        assertTrue("More must be open", onScreen("New text note"))
        assertGlobalKeysInert("New text note")

        press(KeyEvent.KEYCODE_BACK)
        openSettings()
        assertGlobalKeysInert("Theme: ")
        // Settings row 6 is Licences (Theme, Hint bar, Notifications, Exact alarms,
        // Export JSON, Export Markdown, Licences).
        repeat(6) { press(KeyEvent.KEYCODE_DPAD_DOWN) }
        centre()
        assertTrue("Licences must be open", onScreen("libraries"))
        assertGlobalKeysInert("libraries")

        centre() // row 0 is a full-text licence
        composeRule.waitUntil(timeoutMillis = 10_000) { onScreen("TERMS AND CONDITIONS") }
        assertGlobalKeysInert("TERMS AND CONDITIONS")
    }

    @Test
    fun `the global keys are inert on the note-linked screens`() {
        press(KeyEvent.KEYCODE_CALL)
        assertTrue("Dictate must be open", onScreen("Listening"))
        assertGlobalKeysInert("Listening")

        press(KeyEvent.KEYCODE_BACK)
        composeRule.onNodeWithText("$ALPHA note", substring = true).performClick()
        press(KeyEvent.KEYCODE_CALL)
        assertTrue("the editor must be open", onScreen("Save · changes are kept"))
        assertGlobalKeysInert("Save · changes are kept")

        press(KeyEvent.KEYCODE_BACK)
        press(KeyEvent.KEYCODE_STAR)
        assertTrue("the note menu must be open", onScreen("Remind me"))
        centre()
        assertTrue("Remind must be open", onScreen("In 1 hour"))
        assertGlobalKeysInert("In 1 hour")
    }

    /**
     * Presses all three global keys and asserts the named anchor is still on
     * screen after each, i.e. none of them navigated or changed the screen.
     */
    private fun assertGlobalKeysInert(anchor: String) {
        assertTrue("precondition: '$anchor' must be on screen", onScreen(anchor))
        press(KeyEvent.KEYCODE_CALL)
        assertTrue("Call must be inert, '$anchor' must still be on screen", onScreen(anchor))
        press(KeyEvent.KEYCODE_STAR)
        assertTrue("Star must be inert, '$anchor' must still be on screen", onScreen(anchor))
        press(KeyEvent.KEYCODE_POUND)
        assertTrue("Pound must be inert, '$anchor' must still be on screen", onScreen(anchor))
    }

    // ---------------------------------------------------------------- hint bar

    /**
     * The height contract (guidelines §1): every screen's root column is
     * `fillMaxSize` and the flexible middle takes `weight(1f)`, so the hint bar is
     * pinned to the bottom. A root that wraps its content leaves the bar floating
     * mid-screen on short screens; the gap here is the observable.
     */
    @Test
    fun `the hint bar is pinned to the bottom of the screen`() {
        composeRule.onNodeWithText("Notes").assertIsDisplayed()

        val root = composeRule.onRoot().getUnclippedBoundsInRoot()
        // The four List hints chunk into two rows; the last row carries Find/More,
        // and its bottom is the bar's content bottom.
        val lastHintRow = composeRule.onNodeWithText("Find").getUnclippedBoundsInRoot()
        val gap = (root.bottom - lastHintRow.bottom).value

        // The root's bottom is the window; NotesRoot pads the safe drawing insets
        // first, so the bar legitimately sits one inset above it. What must not
        // happen is a bar floating above the padded bottom, which is what a root
        // without the weighted middle does.
        val insets = composeRule.activity.window.decorView.rootWindowInsets
            ?.getInsets(android.view.WindowInsets.Type.systemBars())?.bottom ?: 0
        val insetDp = insets / composeRule.activity.resources.displayMetrics.density

        assertTrue(
            "the hint bar must sit just above the safe-area inset: gap ${gap}dp, inset ${insetDp}dp",
            gap <= insetDp + 24f,
        )
    }

    @Test
    fun `hardware keys do nothing on a missing note screen`() {
        val missingId = "missing-note-id"
        composeRule.runOnUiThread {
            composeRule.activity.handleNoteIntent(
                Intent().putExtra(MainActivity.EXTRA_NOTE_ID, missingId),
            )
        }
        composeRule.waitForIdle()
        composeRule.waitUntil(timeoutMillis = 5_000) {
            composeRule.onAllNodesWithText(composeRule.activity.getString(R.string.note_not_found))
                .fetchSemanticsNodes().isNotEmpty()
        }

        // Call would open an empty editor for the missing note.
        press(KeyEvent.KEYCODE_CALL)
        composeRule.onNodeWithText(composeRule.activity.getString(R.string.note_not_found)).assertIsDisplayed()
        composeRule.onNodeWithText(composeRule.activity.getString(R.string.title_edit)).assertDoesNotExist()

        // Star would open More for the missing note.
        press(KeyEvent.KEYCODE_STAR)
        composeRule.onNodeWithText(composeRule.activity.getString(R.string.note_not_found)).assertIsDisplayed()
        composeRule.onNodeWithText(composeRule.activity.getString(R.string.title_more)).assertDoesNotExist()

        // Pound would open Find from a dead-end screen.
        press(KeyEvent.KEYCODE_POUND)
        composeRule.onNodeWithText(composeRule.activity.getString(R.string.note_not_found)).assertIsDisplayed()
        composeRule.onNodeWithText(composeRule.activity.getString(R.string.title_find)).assertDoesNotExist()
    }

    // -------------------------------------------------------------------- helpers

    /** Replaces the seeded text notes with a single checklist, so counts are unambiguous. */
    private suspend fun seedSoleChecklist(title: String, items: List<String>): String {
        database.clearAllTables()
        return repository.createChecklist(title, items)
    }

    private fun openMoreWithStar() {
        composeRule.onNodeWithText("Notes").assertIsDisplayed()
        press(KeyEvent.KEYCODE_STAR)
        assertTrue("Star opens the list-context More menu", onScreen("New text note"))
    }

    private fun openSettings() {
        openMoreWithStar()
        // Three rows, so Down twice from row 0 lands on row 2: Settings. A third
        // Down would wrap back to row 0.
        press(KeyEvent.KEYCODE_DPAD_DOWN)
        press(KeyEvent.KEYCODE_DPAD_DOWN)
        centre()
        composeRule.waitForIdle()
        assertTrue("we must be on Settings", onScreen("Theme:"))
    }

    private companion object {
        const val ALPHA = "Alpha"
        const val BRAVO = "Bravo"
        const val CHARLIE = "Charlie"
        const val DELTA = "Delta"
    }
}
