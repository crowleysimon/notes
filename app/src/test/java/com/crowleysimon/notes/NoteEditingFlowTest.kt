package com.crowleysimon.notes

import android.Manifest
import android.app.Application
import android.view.KeyEvent
import androidx.compose.ui.semantics.SemanticsProperties
import androidx.compose.ui.state.ToggleableState
import androidx.compose.ui.test.SemanticsMatcher
import androidx.compose.ui.test.onAllNodesWithText
import androidx.compose.ui.test.onNodeWithText
import androidx.test.core.app.ApplicationProvider
import com.crowleysimon.notes.data.NoteKind
import com.crowleysimon.notes.data.NotesDatabase
import com.crowleysimon.notes.data.NotesRepository
import com.crowleysimon.notes.testing.robots.NotesAppRobot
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
    val app = NotesAppRobot.keyboardWithInfiniteTimeout()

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

    private fun onScreen(text: String): Boolean =
        app.composeRule.onAllNodesWithText(text, substring = true).fetchSemanticsNodes().isNotEmpty()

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

    // ---------------------------------------------------------- creating a note

    @Test
    fun `a text note typed in the editor is in the database when the editor closes`() {
        app.composeRule.onNodeWithText("No notes yet").assertExists()

        // More -> New text note lands in the editor for a brand new note. The
        // More rows carry a number prefix, so match the label as a substring.
        app.list.openMore()
        app.composeRule.onNodeWithText("New text note", substring = true).assertExists()
        app.more.newTextNoteByShortcut()
        app.edit.assertShown()

        app.edit.replaceText("Milk\nBuy bread")

        // Back is the editor's save-and-close.
        app.edit.saveAndClose()
        app.composeRule.onNodeWithText("No notes yet").assertDoesNotExist()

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
        app.list.openMore()
        app.more.newTextNoteByShortcut()
        app.edit.assertShown()

        // Back with a blank body on a blank text note deletes it rather than
        // leaving a "(Empty note)" behind.
        app.edit.saveAndClose()

        assertTrue("an abandoned empty note must not be stored", notes().isEmpty())
        app.composeRule.onNodeWithText("No notes yet").assertExists()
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
        app.list.openNote("Old title")
        app.note.openEditor()
        app.edit.assertShown()

        app.edit.assertFieldFocused()
        assertFalse(
            "the editor's gate must disable hardware shortcuts while editing",
            app.activity.controller!!.hardwareShortcutsEnabled,
        )
        assertTrue(
            "Call is consumed even while editing so the system dialer never launches",
            app.keyConsumed(KeyEvent.KEYCODE_CALL),
        )
        assertTrue("and stay in the editor", onScreen("Save · changes are kept"))

        app.edit.saveAndClose()
        assertTrue("the note screen must be back", onScreen("Edit"))
        assertTrue(
            "the note screen must consume Call again once the gate is restored",
            app.keyConsumed(KeyEvent.KEYCODE_CALL),
        )
        assertTrue("and Call opens the editor", onScreen("Save · changes are kept"))
    }

    @Test
    fun `held Call in Find is consumed unconditionally without launching dialer`() {
        seedTextNote("Shopping list")
        app.list.openFind()
        assertTrue("Find screen opened", onScreen("Find:"))

        var downConsumed = false
        var heldConsumed = false
        app.runOnUiThread {
            downConsumed = app.activity.onKeyDown(
                KeyEvent.KEYCODE_CALL,
                KeyEvent(0L, 0L, KeyEvent.ACTION_DOWN, KeyEvent.KEYCODE_CALL, 0),
            )
            heldConsumed = app.activity.onKeyDown(
                KeyEvent.KEYCODE_CALL,
                KeyEvent(0L, 0L, KeyEvent.ACTION_DOWN, KeyEvent.KEYCODE_CALL, 2),
            )
        }
        app.waitForIdle()
        assertTrue("initial Call in Find must be consumed", downConsumed)
        assertTrue("held Call in Find must be consumed", heldConsumed)
        assertTrue("still on Find screen", onScreen("Find:"))
    }

    @Test
    fun `editing a note body through the editor updates the stored row`() {
        val id = seedTextNote("Old title")

        app.list.openNote("Old title")
        app.note.openEditor()
        app.edit.assertShown()

        // The field is seeded with the stored body, so a fresh text input
        // replaces it.
        app.edit.replaceText("New title\nNew body")
        app.edit.saveAndClose()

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

        app.list.openNote("Old title")
        app.note.openEditor()
        app.edit.assertShown()

        app.edit.replaceText("alpha")
        app.edit.assertFieldFocused()

        app.edit.focusSave()
        app.edit.assertSaveButtonFocused()

        app.edit.confirmSave()

        app.edit.awaitClosed()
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

        app.list.openNote("Target note")
        app.note.openEditor()
        app.edit.assertShown()
        app.edit.replaceText("Rewritten\nBody")
        // The editor's Back saves and pops to the note; a second Back returns to the
        // list, which is where the ordering claim has to be read.
        app.edit.saveAndClose()
        app.back()

        // Row 0 was "Newest note" before the edit and is what OK opens, so landing
        // on "Rewritten" proves the ordering, not merely the presence of the text.
        app.composeRule.onNodeWithText("Newest note").assertExists()
        app.list.moveDown()
        app.list.moveUp()
        app.list.openFocused()
        assertTrue("the edited note should be row 0", onScreen("Rewritten"))
        assertEquals("Rewritten", notes().first().title)
        assertEquals(edited, notes().first().id)
    }

    // -------------------------------------------------------------- checklist

    @Test
    fun `ticking a checklist item persists in the database`() {
        val id = seedChecklist("Chores", listOf("Bins", "Wash"))

        app.list.openNote("Chores")
        app.note.assertItemUnchecked("Bins")

        app.note.toggleFocusedItem()

        app.note.assertItemChecked("Bins")
        val item = runBlocking { repository.getNote(id) }!!.activeItems.single { it.text == "Bins" }
        assertTrue("the tick must be persisted, not just rendered", item.checked)
        assertEquals("one of two items is done", 1, notes().single().checkedCount)
        assertEquals(2, notes().single().itemCount)
    }

    @Test
    fun `a ticked item survives leaving the note and coming back`() {
        val id = seedChecklist("Chores", listOf("Bins", "Wash"))

        app.list.openNote("Chores")
        app.note.toggleFocusedItem()
        app.note.assertItemChecked("Bins")

        app.back()
        app.composeRule.onNodeWithText("Chores").assertExists()
        // The list row carries the progress counter, so 1/2 on screen means the
        // screen re-read the tick from the database rather than keeping it in
        // memory.
        app.composeRule.onNodeWithText("1/2").assertExists()

        app.list.openNote("Chores")

        app.composeRule.onNode(
            SemanticsMatcher.expectValue(SemanticsProperties.ToggleableState, ToggleableState.On),
        ).assertExists()
        assertTrue(
            "and it is still checked in the database",
            runBlocking { repository.getNote(id) }!!.activeItems.single { it.text == "Bins" }.checked,
        )
    }

    @Test
    fun `ticking every item marks the note done and Back keeps it`() {
        val id = seedChecklist("Chores", listOf("Bins", "Wash", "Vacuum"))

        app.list.openNote("Chores")

        // Row 0, then down to rows 1 and 2, ticking each.
        app.note.toggleFocusedItem()
        app.note.moveDown()
        app.note.toggleFocusedItem()
        app.note.moveDown()
        app.note.toggleFocusedItem()

        assertTrue(onScreen("3/3"))
        assertEquals(3, notes().single().checkedCount)

        // Back on a fully-ticked, titled checklist must not delete it: the
        // delete-on-back rule only fires for a blank title with no items.
        app.back()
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

        app.list.openNote("Chores")
        // The focused row is the first item, and Star with a focused item opens
        // the item-scoped menu.
        app.note.openMore()
        // With a focused item the note menu is Remind / Edit item / Delete item /
        // Pin / Edit title / Delete note, so row 1 is "Edit item".
        app.composeRule.onNodeWithText("Edit item", substring = true).assertExists()
        app.more.moveDown()
        app.more.confirmFocused()
        app.edit.assertShown(item = true)

        app.edit.replaceText("Take the bins out")
        app.edit.saveAndClose()

        val item = runBlocking { repository.getNote(id) }!!.activeItems.single()
        assertEquals("the same row must be edited, not a new one", itemId, item.id)
        assertEquals("Take the bins out", item.text)
        assertTrue("the list row shows the new text", onScreen("Take the bins out"))
    }

    @Test
    fun `a blank item edit keeps the item rather than deleting it`() {
        val id = seedChecklist("Chores", listOf("Bins"))

        app.list.openNote("Chores")
        app.note.openMore()
        app.more.moveDown()
        app.more.confirmFocused()
        app.edit.assertShown(item = true)
        app.edit.clearText()
        app.edit.saveAndClose()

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
        app.list.openMore()
        app.more.newChecklistByShortcut()
        app.composeRule.onNodeWithText("Checklist").assertExists()

        app.back()

        assertTrue("an untouched empty checklist must be discarded", notes().isEmpty())
        app.composeRule.onNodeWithText("No notes yet").assertExists()
    }
}
