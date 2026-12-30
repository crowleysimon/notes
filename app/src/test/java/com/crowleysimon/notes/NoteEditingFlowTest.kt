package com.crowleysimon.notes

import android.Manifest
import android.app.Application
import android.view.KeyEvent
import androidx.compose.ui.input.InputMode
import androidx.compose.ui.semantics.SemanticsProperties
import androidx.compose.ui.state.ToggleableState
import androidx.compose.ui.test.ComposeUiTestConfig
import androidx.compose.ui.test.SemanticsMatcher
import androidx.compose.ui.test.assertIsFocused
import androidx.compose.ui.test.hasSetTextAction
import androidx.compose.ui.test.hasText
import androidx.compose.ui.test.junit4.v2.createAndroidComposeRule
import androidx.compose.ui.test.onAllNodesWithText
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performTextClearance
import androidx.compose.ui.test.performTextInput
import androidx.compose.ui.test.performTextReplacement
import androidx.test.core.app.ApplicationProvider
import com.crowleysimon.notes.data.NoteKind
import com.crowleysimon.notes.data.NotesDatabase
import com.crowleysimon.notes.data.NotesRepository
import com.crowleysimon.notes.testing.dispatchKey
import dagger.hilt.android.testing.HiltAndroidRule
import dagger.hilt.android.testing.HiltAndroidTest
import dagger.hilt.android.testing.HiltTestApplication
import javax.inject.Inject
import kotlin.time.Duration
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
 * Creating, editing and ticking through the real UI, then reading the result back
 * out of the real Room database.
 *
 * The point of this tier is the wire, not the pixels. Every assertion that the
 * note "was created" or the item "was ticked" is checked twice: once on screen
 * and once against [NotesRepository] reading the database the screen itself
 * wrote to. A rendering bug and a persistence bug are different bugs, and a
 * screen test can only see the first.
 *
 * Entry is by real key events, so these are also the keypad paths through
 * [com.crowleysimon.notes.ui.screens.edit.EditScreen] and the checklist list.
 *
 * Keyboard input mode is load-bearing for the editor's Up-to-Save path, as in
 * HintBarFocusTest: the Save button is a `clickable`, whose
 * `Focusability.SystemDefined` only grants focus outside touch mode, and a real
 * D-pad press leaves touch mode before the app sees the key.
 *
 * See `family/guidelines.md` §6, layer 4.
 */
@HiltAndroidTest
@RunWith(RobolectricTestRunner::class)
@Config(application = HiltTestApplication::class, sdk = [34], qualifiers = "w360dp-h800dp")
class NoteEditingFlowTest {
    @get:Rule(order = 0)
    val hiltRule = HiltAndroidRule(this)

    @get:Rule(order = 1)
    val composeRule = createAndroidComposeRule<MainActivity>(
        ComposeUiTestConfig(inputMode = InputMode.Keyboard, testTimeout = Duration.INFINITE),
    )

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

    private fun press(keyCode: Int, repeatCount: Int = 0) {
        composeRule.runOnUiThread { composeRule.activity.dispatchKey(keyCode, repeatCount) }
        composeRule.waitForIdle()
    }

    private fun centre(repeatCount: Int = 0) = press(KeyEvent.KEYCODE_DPAD_CENTER, repeatCount)

    private fun onScreen(text: String): Boolean =
        composeRule.onAllNodesWithText(text, substring = true).fetchSemanticsNodes().isNotEmpty()

    private fun notes() = runBlocking { repository.observeNotes().first() }

    private fun seedChecklist(title: String, items: List<String>): String {
        val id = runBlocking { repository.createChecklist(title, items) }
        runBlocking { delay(10) }
        return id
    }

    private fun seedTextNote(body: String): String {
        val id = runBlocking { repository.createTextNote(body) }
        runBlocking { delay(10) }
        return id
    }

    /**
     * Assert the editor is really up before typing into it.
     *
     * "Edit" on its own proves nothing: the note screen's hint bar labels both
     * OK and Call "Edit", so a passing `onNodeWithText("Edit")` there would
     * happily report success while the field is 200 lines away. The editor has
     * its own header and its own hint text, and the note screen has neither.
     */
    private fun assertInEditor(item: Boolean = false) {
        val title = if (item) "Edit item" else "Edit"
        composeRule.onNodeWithText(title).assertExists()
        assertTrue(
            "the editor's Save hint must be showing",
            onScreen("Save · changes are kept"),
        )
        assertTrue("the editor must have a text field", onScreenField())
    }

    private fun onScreenField(): Boolean =
        composeRule.onAllNodes(hasSetTextAction()).fetchSemanticsNodes().isNotEmpty()

    /** Replaces the editor field's contents, then waits for the draft to land. */
    private fun typeIntoField(text: String) {
        composeRule.onNode(hasSetTextAction()).performTextReplacement(text)
        composeRule.waitForIdle()
    }

    // ---------------------------------------------------------- creating a note

    @Test
    fun `a text note typed in the editor is in the database when the editor closes`() {
        composeRule.onNodeWithText("No notes yet").assertExists()

        // More -> New text note lands in the editor for a brand new note. The
        // More rows carry a number prefix, so match the label as a substring.
        press(KeyEvent.KEYCODE_STAR)
        composeRule.onNodeWithText("New text note", substring = true).assertExists()
        press(KeyEvent.KEYCODE_1)
        assertInEditor()

        typeIntoField("Milk\nBuy bread")

        // Back is the editor's save-and-close.
        press(KeyEvent.KEYCODE_BACK)
        composeRule.onNodeWithText("No notes yet").assertDoesNotExist()

        val stored = notes().single()
        assertEquals("the title is the note's first line", "Milk", stored.title)
        assertEquals("the snippet is the rest of the body", "Buy bread", stored.snippet)
        assertEquals("it is a text note", NoteKind.TEXT, stored.kind)
        assertEquals(
            "the body is what was typed, not just the title",
            "Milk\nBuy bread",
            runBlocking { repository.getNote(stored.id) }!!.note.body,
        )
    }

    @Test
    fun `an empty note abandoned from the editor is not saved`() {
        press(KeyEvent.KEYCODE_STAR)
        press(KeyEvent.KEYCODE_1)
        assertInEditor()

        // Back with a blank body on a blank text note deletes it rather than
        // leaving a "(Empty note)" behind.
        press(KeyEvent.KEYCODE_BACK)

        assertTrue("an abandoned empty note must not be stored", notes().isEmpty())
        composeRule.onNodeWithText("No notes yet").assertExists()
    }

    /**
     * The editor owns the keypad while it is up: the field takes focus on entry
     * and the AppController's hardware shortcuts are disabled until the screen
     * disposes. The gate is observable through consumption — while disabled the
     * activity leaves Call to the platform, and after Back the note screen
     * consumes it again and reaches Edit.
     */
    @Test
    fun `the editor takes field focus and disables hardware shortcuts until dispose`() {
        seedTextNote("Old title")
        composeRule.onNodeWithText("Old title").performClick()
        composeRule.waitForIdle()
        press(KeyEvent.KEYCODE_CALL)
        assertInEditor()

        composeRule.onNode(hasSetTextAction()).assertIsFocused()
        assertFalse(
            "the editor's gate must disable hardware shortcuts while editing",
            composeRule.activity.controller!!.hardwareShortcutsEnabled,
        )
        assertTrue(
            "Call is consumed even while editing so the system dialer never launches",
            keyConsumed(KeyEvent.KEYCODE_CALL),
        )
        assertTrue("and stay in the editor", onScreen("Save · changes are kept"))

        press(KeyEvent.KEYCODE_BACK)
        assertTrue("the note screen must be back", onScreen("Edit"))
        assertTrue(
            "the note screen must consume Call again once the gate is restored",
            keyConsumed(KeyEvent.KEYCODE_CALL),
        )
        assertTrue("and Call opens the editor", onScreen("Save · changes are kept"))
    }

    @Test
    fun `held Call in Find is consumed unconditionally without launching dialer`() {
        seedTextNote("Shopping list")
        press(KeyEvent.KEYCODE_POUND)
        assertTrue("Find screen opened", onScreen("Find:"))

        var downConsumed = false
        var heldConsumed = false
        composeRule.runOnUiThread {
            downConsumed = composeRule.activity.onKeyDown(
                KeyEvent.KEYCODE_CALL,
                KeyEvent(0L, 0L, KeyEvent.ACTION_DOWN, KeyEvent.KEYCODE_CALL, 0),
            )
            heldConsumed = composeRule.activity.onKeyDown(
                KeyEvent.KEYCODE_CALL,
                KeyEvent(0L, 0L, KeyEvent.ACTION_DOWN, KeyEvent.KEYCODE_CALL, 2),
            )
        }
        composeRule.waitForIdle()
        assertTrue("initial Call in Find must be consumed", downConsumed)
        assertTrue("held Call in Find must be consumed", heldConsumed)
        assertTrue("still on Find screen", onScreen("Find:"))
    }

    /** Dispatches a press and reports whether the app consumed the ACTION_DOWN. */
    private fun keyConsumed(keyCode: Int): Boolean {
        var consumed = false
        composeRule.runOnUiThread { consumed = composeRule.activity.dispatchKey(keyCode) }
        composeRule.waitForIdle()
        return consumed
    }

    @Test
    fun `editing a note body through the editor updates the stored row`() {
        val id = seedTextNote("Old title")

        composeRule.onNodeWithText("Old title").performClick()
        composeRule.waitForIdle()
        press(KeyEvent.KEYCODE_CALL)
        assertInEditor()

        // The field is seeded with the stored body, so a fresh text input
        // replaces it.
        typeIntoField("New title\nNew body")
        press(KeyEvent.KEYCODE_BACK)

        val stored = notes().single()
        assertEquals("New title", stored.title)
        assertEquals("New body", stored.snippet)
        assertEquals("New title\nNew body", runBlocking { repository.getNote(id) }!!.note.body)
    }

    /**
     * The save path a no-touch handset needs. TT9 consumes hardware Back as
     * backspace inside the field (probe 0003 deleted the last character) and
     * swallows Up, so neither can be the commit key. Down hands focus from
     * the multi-line field to Save — the key Podcasts' AddUrl screen uses for
     * the same hop; OK on it must write the body through the real Room
     * database, which is what "changes are kept" promises.
     */
    @Test
    fun `Down focuses Save and OK commits the typed body without Back`() {
        val id = seedTextNote("Old title")

        composeRule.onNodeWithText("Old title").performClick()
        composeRule.waitForIdle()
        press(KeyEvent.KEYCODE_CALL)
        assertInEditor()

        typeIntoField("alpha")
        composeRule.onNode(hasSetTextAction()).assertIsFocused()

        press(KeyEvent.KEYCODE_DPAD_DOWN)
        composeRule.onNodeWithTag("edit-save").assertIsFocused()

        centre()

        composeRule.waitUntil(timeoutMillis = 5_000) { !onScreenField() }
        assertEquals(
            "OK on Save must commit the typed body",
            "alpha",
            runBlocking { repository.getNote(id) }!!.note.body,
        )
    }

    @Test
    fun `an edited note comes back in the right list position after a reload`() {
        // The edited note is seeded FIRST, so it starts as the OLDEST of three. It is
        // only at the top afterwards if updateBody really bumped updatedAt; seeding it
        // newest, as this test used to, made the ordering claim undetectable.
        val edited = seedTextNote("Target note")
        seedTextNote("Middle note")
        seedTextNote("Newest note")

        composeRule.onNodeWithText("Target note").performClick()
        composeRule.waitForIdle()
        press(KeyEvent.KEYCODE_CALL)
        assertInEditor()
        typeIntoField("Rewritten\nBody")
        // The editor's Back saves and pops to the note; a second Back returns to the
        // list, which is where the ordering claim has to be read.
        press(KeyEvent.KEYCODE_BACK)
        press(KeyEvent.KEYCODE_BACK)

        // Row 0 was "Newest note" before the edit and is what OK opens, so landing
        // on "Rewritten" proves the ordering, not merely the presence of the text.
        composeRule.onNodeWithText("Newest note").assertExists()
        press(KeyEvent.KEYCODE_DPAD_DOWN)
        press(KeyEvent.KEYCODE_DPAD_UP)
        centre()
        assertTrue("the edited note should be row 0", onScreen("Rewritten"))
        assertEquals("Rewritten", notes().first().title)
        assertEquals(edited, notes().first().id)
    }

    // -------------------------------------------------------------- checklist

    @Test
    fun `ticking a checklist item persists in the database`() {
        val id = seedChecklist("Chores", listOf("Bins", "Wash"))

        composeRule.onNodeWithText("Chores").performClick()
        composeRule.waitForIdle()
        composeRule.onNode(
            hasText("Bins") and SemanticsMatcher.expectValue(SemanticsProperties.ToggleableState, ToggleableState.Off),
        ).assertExists()

        centre()
        composeRule.waitForIdle()

        composeRule.onNode(
            hasText("Bins") and SemanticsMatcher.expectValue(SemanticsProperties.ToggleableState, ToggleableState.On),
        ).assertExists()
        val item = runBlocking { repository.getNote(id) }!!.activeItems.single { it.text == "Bins" }
        assertTrue("the tick must be persisted, not just rendered", item.checked)
        assertEquals("one of two items is done", 1, notes().single().checkedCount)
        assertEquals(2, notes().single().itemCount)
    }

    @Test
    fun `a ticked item survives leaving the note and coming back`() {
        val id = seedChecklist("Chores", listOf("Bins", "Wash"))

        composeRule.onNodeWithText("Chores").performClick()
        composeRule.waitForIdle()
        centre()
        composeRule.waitForIdle()
        composeRule.onNode(
            hasText("Bins") and SemanticsMatcher.expectValue(SemanticsProperties.ToggleableState, ToggleableState.On),
        ).assertExists()

        press(KeyEvent.KEYCODE_BACK)
        composeRule.onNodeWithText("Chores").assertExists()
        // The list row carries the progress counter, so 1/2 on screen means the
        // screen re-read the tick from the database rather than keeping it in
        // memory.
        composeRule.onNodeWithText("1/2").assertExists()

        composeRule.onNodeWithText("Chores").performClick()
        composeRule.waitForIdle()

        composeRule.onNode(
            hasText("Bins") and SemanticsMatcher.expectValue(SemanticsProperties.ToggleableState, ToggleableState.On),
        ).assertExists()
        assertTrue(
            "and it is still checked in the database",
            runBlocking { repository.getNote(id) }!!.activeItems.single { it.text == "Bins" }.checked,
        )
    }

    @Test
    fun `ticking every item marks the note done and Back keeps it`() {
        val id = seedChecklist("Chores", listOf("Bins", "Wash", "Vacuum"))

        composeRule.onNodeWithText("Chores").performClick()
        composeRule.waitForIdle()

        // Row 0, then down to rows 1 and 2, ticking each.
        centre()
        press(KeyEvent.KEYCODE_DPAD_DOWN)
        centre()
        press(KeyEvent.KEYCODE_DPAD_DOWN)
        centre()
        composeRule.waitForIdle()

        assertTrue(onScreen("3/3"))
        assertEquals(3, notes().single().checkedCount)

        // Back on a fully-ticked, titled checklist must not delete it: the
        // delete-on-back rule only fires for a blank title with no items.
        press(KeyEvent.KEYCODE_BACK)
        assertEquals("a titled checklist must survive Back", 1, notes().size)
        assertTrue(
            "with every tick still stored",
            runBlocking { repository.getNote(id) }!!.activeItems.all { it.checked },
        )
    }

    @Test
    fun `a checklist item edited in the editor is written back under its own id`() {
        val id = seedChecklist("Chores", listOf("Bins"))
        val itemId = runBlocking { repository.getNote(id) }!!.activeItems.single().id

        composeRule.onNodeWithText("Chores").performClick()
        composeRule.waitForIdle()
        // The focused row is the first item, and Star with a focused item opens
        // the item-scoped menu.
        press(KeyEvent.KEYCODE_STAR)
        // With a focused item the note menu is Remind / Edit item / Delete item /
        // Pin / Edit title / Delete note, so row 1 is "Edit item".
        composeRule.onNodeWithText("Edit item", substring = true).assertExists()
        press(KeyEvent.KEYCODE_DPAD_DOWN)
        centre()
        assertInEditor(item = true)

        typeIntoField("Take the bins out")
        press(KeyEvent.KEYCODE_BACK)

        val item = runBlocking { repository.getNote(id) }!!.activeItems.single()
        assertEquals("the same row must be edited, not a new one", itemId, item.id)
        assertEquals("Take the bins out", item.text)
        assertTrue("the list row shows the new text", onScreen("Take the bins out"))
    }

    @Test
    fun `a blank item edit keeps the item rather than deleting it`() {
        val id = seedChecklist("Chores", listOf("Bins"))

        composeRule.onNodeWithText("Chores").performClick()
        composeRule.waitForIdle()
        press(KeyEvent.KEYCODE_STAR)
        press(KeyEvent.KEYCODE_DPAD_DOWN)
        centre()
        assertInEditor(item = true)
        composeRule.onNode(hasSetTextAction()).performTextClearance()
        press(KeyEvent.KEYCODE_BACK)

        val items = runBlocking { repository.getNote(id) }!!.activeItems
        assertEquals("a blank edit must not delete the row", 1, items.size)
        assertEquals("Bins", items.single().text)
    }

    // ------------------------------------------------------------ empty states

    @Test
    fun `the list reports an empty database rather than rendering blank`() {
        assertTrue("no notes means the empty message, not an empty list", onScreen("No notes yet"))
        assertFalse(notes().isNotEmpty())
    }

    @Test
    fun `an empty checklist is discarded when you back out of it`() {
        // More -> New checklist creates a titled-less, item-less checklist and
        // opens it. Backing out of that must not leave a stub in the database.
        press(KeyEvent.KEYCODE_STAR)
        press(KeyEvent.KEYCODE_2)
        composeRule.onNodeWithText("Checklist").assertExists()

        press(KeyEvent.KEYCODE_BACK)

        assertTrue("an untouched empty checklist must be discarded", notes().isEmpty())
        composeRule.onNodeWithText("No notes yet").assertExists()
    }
}
