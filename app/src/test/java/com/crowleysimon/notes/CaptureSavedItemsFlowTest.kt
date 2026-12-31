package com.crowleysimon.notes

import android.Manifest
import android.app.Application
import android.content.Intent
import android.content.pm.PackageManager
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.onAllNodesWithText
import androidx.compose.ui.test.onNodeWithText
import androidx.test.core.app.ApplicationProvider
import com.crowleysimon.notes.data.NotesDatabase
import com.crowleysimon.notes.data.NotesRepository
import com.crowleysimon.notes.di.RecordingVoiceCapture
import com.crowleysimon.notes.testing.GrantPostNotificationsRule
import com.crowleysimon.notes.testing.robots.NotesAppRobot
import com.crowleysimon.notes.voice.VoiceCapture
import com.crowleysimon.notes.voice.VoiceError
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
 * The capture flow driven by keypad only: start dictation, save, act on the
 * saved-items row, and confirm the notes landed in the real database.
 *
 * The saved screen is a three-way action row (Undo / Edit / Done) navigated with
 * Left and Right and activated with OK, so it is a keypad surface with no
 * analogue to `performClick`: reaching "Done" means pressing Right, then OK.
 * Every assertion here is also read back out of Room, because "Saved" on
 * screen is a statement the screen makes about itself.
 *
 * See `family/guidelines.md` §6, layer 4.
 */
@HiltAndroidTest
@RunWith(RobolectricTestRunner::class)
@Config(application = HiltTestApplication::class, sdk = [34], qualifiers = "w360dp-h800dp")
class CaptureSavedItemsFlowTest {
    /** Before the activity launches, so its first-launch ask cannot block the screen's. */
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
    lateinit var voiceCapture: VoiceCapture

    @Before
    fun setUp() {
        hiltRule.inject()
        shadowOf(ApplicationProvider.getApplicationContext<Application>())
            .grantPermissions(Manifest.permission.RECORD_AUDIO, Manifest.permission.POST_NOTIFICATIONS)
        (voiceCapture as RecordingVoiceCapture).reset()
        runBlocking { database.clearAllTables() }
    }

    private fun onScreen(text: String): Boolean =
        app.composeRule.onAllNodesWithText(text, substring = true).fetchSemanticsNodes().isNotEmpty()

    private fun notes() = runBlocking { repository.observeNotes().first() }

    private fun emit(text: String) {
        app.runOnIdle { (voiceCapture as RecordingVoiceCapture).emit(text) }
        app.waitForIdle()
    }

    // ------------------------------------------------------- a note from the mic

    @Test
    fun `the live transcript is rendered while listening`() {
        app.capture.start()
        app.capture.assertListening()

        emit("The words arrive live")

        // The transcript is the screen's live feedback; it must be on screen
        // before the user stops, and it must not have created a note yet.
        app.await(timeoutMillis = 5_000) { onScreen("The words arrive live") }
        assertTrue("we must still be listening", onScreen("Listening"))
        assertTrue("no note may exist before OK", notes().isEmpty())
    }

    @Test
    fun `Call starts dictation and OK saves a new note into the database`() {
        app.composeRule.onNodeWithText("No notes yet").assertExists()

        app.capture.start()
        app.capture.assertListening()

        emit("Call Mum tomorrow")
        app.capture.stop()

        app.capture.assertSaved()
        assertEquals("one note was created by the capture", 1, notes().size)
        assertEquals("Call Mum tomorrow", notes().single().title)
    }

    @Test
    fun `a held OK stops dictation once and does not save repeatedly`() {
        app.capture.start()
        app.capture.assertListening()
        emit("Only one note")

        app.capture.stop()
        app.capture.assertSaved()
        // A hold delivers a stream of KeyDown events. Each additional event must
        // not re-enter stopAndSave, which would restart listening and leave the
        // saved state behind.
        repeat(3) { index -> app.capture.repeatStopPress(repeatCount = index + 1) }

        assertEquals("a held OK must save exactly one note", 1, notes().size)
        app.capture.assertSaved()
    }

    @Test
    fun `the saved-items row is reached with Right and Done returns to the list`() {
        app.capture.start()
        emit("Buy stamps")
        app.capture.stop()
        app.capture.assertSavedExists()

        // The row opens on Edit (index 1) of Undo / Edit / Done, so one Right
        // puts Done under the cursor.
        app.capture.done()

        app.list.assertShown()
        app.composeRule.onNodeWithText("Buy stamps", substring = true).assertIsDisplayed()
        assertEquals(1, notes().size)
    }

    @Test
    fun `Left then OK on the saved-items row undoes the capture`() {
        app.capture.start()
        emit("Regrettable thought")
        app.capture.stop()
        app.capture.assertSavedExists()
        assertEquals(1, notes().size)

        // Undo is index 0, so one Left reaches it from the default Edit.
        app.capture.undo()

        assertTrue("undo must delete the note it created", notes().isEmpty())
        // Undo returns to listening rather than closing the capture screen: the
        // user has not committed to leaving, they have taken it back.
        app.capture.assertListening()
        app.capture.assertSavedGone()
    }

    /**
     * The saved row shows visible action buttons (Undo / Edit / Done) without an
     * obvious hint bar; tapping Edit opens the editor for the captured note.
     */
    @Test
    fun `the saved row hides obvious hints and tapping Edit opens the editor`() {
        app.capture.start()
        emit("Rough draft")
        app.capture.stop()
        app.capture.assertSavedExists()

        app.composeRule.onNodeWithText("Select").assertDoesNotExist()
        app.capture.tapEditSaved()

        assertTrue("tapping Edit must open the editor", onScreen("Save · changes are kept"))
        assertEquals("Rough draft", notes().single().title)
    }

    @Test
    fun `Edit on the saved-items row opens the new note in the editor`() {
        app.capture.start()
        emit("Rough draft")
        app.capture.stop()
        app.capture.assertSavedExists()

        // Edit is index 1, which is where the row opens.
        app.capture.editSaved()
        // The editor's hint, and not the Dictate screen's "Edit" row label.
        assertTrue("the editor must be open", onScreen("Save · changes are kept"))
        assertFalse("and the saved row must be gone", onScreen("Saved"))

        // The captured note is the one being edited.
        app.back()
        app.composeRule.onNodeWithText("Rough draft", substring = true).assertIsDisplayed()
        assertEquals("Rough draft", notes().single().title)
    }

    // ----------------------------------------------- dictating into a checklist

    @Test
    fun `several utterances in one capture append one item each`() {
        runBlocking { repository.createChecklist("Chores", listOf("Bins")) }
        app.list.openNote("Chores")

        app.capture.start()
        app.capture.assertListening()
        app.runOnIdle {
            (voiceCapture as RecordingVoiceCapture)
                .emitUtterances("Wash the car", "Buy milk")
        }
        app.capture.stop()

        // One utterance, one item: two utterances must append two rows, not one
        // joined item.
        app.capture.assertItemsAdded(2)
        val note = notes().single()
        assertEquals(
            listOf("Bins", "Wash the car", "Buy milk"),
            runBlocking { repository.getNote(note.id) }!!.activeItems.map { it.text },
        )
    }

    @Test
    fun `a voice error swaps the status for the typed fallback`() {
        app.capture.start()
        app.capture.assertListening()

        app.runOnIdle {
            (voiceCapture as RecordingVoiceCapture).fail(VoiceError.Network)
        }

        app.await(timeoutMillis = 5_000) {
            onScreen("Voice input needs a connection.")
        }
        assertFalse("the listening status must be gone", onScreen("Listening"))
        app.composeRule.onAllNodesWithText("Type instead")[0].assertIsDisplayed()
        assertFalse("the Stop action must not be offered on error", onScreen("Stop"))
    }

    @Test
    fun `OK on Type instead keeps the transcript as a note and opens the editor`() {
        app.capture.start()
        app.runOnIdle {
            (voiceCapture as RecordingVoiceCapture).fail(VoiceError.Network)
        }
        emit("The recognizer gave up but I did not")

        app.capture.awaitTypeInstead()
        app.capture.typeInstead() // the error branch's OK is "Type instead"

        assertTrue("the editor must open", onScreen("Save · changes are kept"))
        assertEquals(
            "the transcript must become the note, not an empty one",
            "The recognizer gave up but I did not",
            notes().single().title,
        )
    }

    @Test
    fun `dictating from a checklist appends an item and reports it`() {
        runBlocking { repository.createChecklist("Chores", listOf("Bins")) }
        app.list.openNote("Chores")

        // Call on a checklist is "add item", not "edit the note".
        app.note.addChecklistItem()
        app.capture.assertListening()
        emit("Wash the car")
        app.capture.stop()

        app.capture.assertItemAdded()
        app.capture.done()

        val note = notes().single()
        assertEquals(
            "the utterance is appended to the existing checklist",
            listOf("Bins", "Wash the car"),
            runBlocking { repository.getNote(note.id) }!!.activeItems.map { it.text },
        )
        app.composeRule.onNodeWithText("Wash the car", substring = true).assertIsDisplayed()
    }

    @Test
    fun `an appended item survives leaving the note and reopening it`() {
        runBlocking { repository.createChecklist("Chores", listOf("Bins")) }
        app.list.openNote("Chores")
        app.note.addChecklistItem()
        emit("Wash the car")
        app.capture.stop()
        app.capture.done()
        app.composeRule.onNodeWithText("Wash the car", substring = true).assertExists()

        app.back()
        app.composeRule.onNodeWithText("Chores").assertExists()
        // The list row's progress counter reads checked/total, so 0/2 over two
        // items proves the appended item is there and the row was re-read from
        // the database rather than kept in memory.
        app.composeRule.onNodeWithText("0/2").assertExists()

        app.list.openNote("Chores")
        app.composeRule.onNodeWithText("[ ] Wash the car", substring = true).assertExists()
    }

    @Test
    fun `undo on an appended item removes only the item just added`() {
        runBlocking { repository.createChecklist("Chores", listOf("Bins")) }
        app.list.openNote("Chores")
        app.note.addChecklistItem()
        emit("Wash the car")
        app.capture.stop()
        app.composeRule.onNodeWithText("Item added", substring = true).assertExists()

        app.capture.undo()

        // Undo of an append deletes the appended item, not the whole note.
        val note = notes().single()
        assertEquals(1, notes().size)
        assertEquals(
            listOf("Bins"),
            runBlocking { repository.getNote(note.id) }!!.activeItems.map { it.text },
        )
    }

    // ------------------------------------------------------------- cancellation

    @Test
    fun `Back with no speech cancels without creating a note`() {
        app.capture.start()
        app.capture.assertListening()

        // With a blank transcript there is nothing to confirm discarding, so Back
        // cancels outright.
        app.back()

        assertTrue("an empty capture must not create a note", notes().isEmpty())
        app.list.assertEmpty()
        assertTrue((voiceCapture as RecordingVoiceCapture).cancelled)
    }

    @Test
    fun `Back with captured speech asks first and the second Back discards`() {
        app.capture.start()
        emit("Something precious")
        app.composeRule.onNodeWithText("Something precious").assertIsDisplayed()

        // The first Back arms the confirmation; the capture stays put and the
        // transcript is still on screen. If it had discarded instead, the user
        // would lose speech to a single stray Back.
        app.back()
        app.capture.assertDiscardPromptShown()
        app.composeRule.onNodeWithText("Something precious").assertIsDisplayed()
        assertTrue("the armed confirmation must not save anything", notes().isEmpty())

        // The second Back is the confirmation.
        app.back()
        app.list.assertEmpty()
        assertTrue("a discarded capture must not create a note", notes().isEmpty())
        assertTrue((voiceCapture as RecordingVoiceCapture).cancelled)
    }

    @Test
    fun `Back while a save is in flight is a no-op and the save still lands`() {
        app.capture.start()
        emit("Do not lose me")

        // Hold the flush window open: stop() has not reached Idle, so the
        // ViewModel is inside stopAndSave's wait and the screen must show it.
        val capture = voiceCapture as RecordingVoiceCapture
        capture.holdStop()
        app.capture.stop()

        app.capture.assertSaving()

        app.back()

        // Back must not leave the screen while the save owns it, and nothing may
        // be written until the flush completes.
        app.capture.assertSaving()
        assertFalse("Back must not return to the list mid-save", onScreen("No notes yet"))
        assertEquals("no note may land before the flush completes", 0, notes().size)

        capture.releaseStop()
        app.capture.awaitSaved()
        assertEquals("the held save must land exactly once", 1, notes().size)
        assertEquals("Do not lose me", notes().single().title)
    }

    @Test
    fun `with the microphone denied the screen requests it and offers the typed fallback`() {
        val application = ApplicationProvider.getApplicationContext<Application>()
        shadowOf(application).denyPermissions(Manifest.permission.RECORD_AUDIO)

        app.capture.start()

        // The real launcher must put the platform's own permission request on the
        // wire, naming the microphone. A screen that quietly showed the fallback
        // without asking would pass a copy-only assertion. Robolectric consumes
        // the slot on read, so the predicate captures the launch and the
        // assertion reads the captured copy.
        var requestCode = -1
        var requestIntent: Intent? = null
        app.await(timeoutMillis = 5_000) {
            val started = shadowOf(app.activity).nextStartedActivityForResult
            if (started != null) {
                requestCode = started.requestCode
                requestIntent = started.intent
            }
            started?.intent?.action == REQUEST_PERMISSIONS
        }
        assertEquals(REQUEST_PERMISSIONS, requestIntent?.action)
        assertTrue(
            "the request must name RECORD_AUDIO, was ${requestIntent?.extras}",
            requestIntent
                ?.getStringArrayExtra(PERMISSIONS_EXTRA)
                ?.contains(Manifest.permission.RECORD_AUDIO) == true,
        )

        // The OS answers the request on the activity's real callback path.
        app.runOnUiThread {
            app.activity.onRequestPermissionsResult(
                requestCode,
                arrayOf(Manifest.permission.RECORD_AUDIO),
                intArrayOf(PackageManager.PERMISSION_DENIED),
            )
        }
        app.waitForIdle()

        app.composeRule.onNodeWithText("Microphone permission needed.").assertIsDisplayed()
        // "Type instead" is both the button label and the hint label.
        app.composeRule.onAllNodesWithText("Type instead")[0].assertIsDisplayed()
        assertTrue("a denied capture must not create a note", notes().isEmpty())
    }

    @Test
    fun `a note captured here is visible to the list it returns to`() {
        // Seed a note so the capture's note is not the only row, which would let
        // an empty list masquerade as a correct one.
        runBlocking {
            repository.createTextNote("Pre-existing")
            delay(10)
        }
        app.composeRule.onNodeWithText("Pre-existing", substring = true).assertExists()

        app.capture.start()
        emit("Second note")
        app.capture.stop()
        app.capture.done()

        assertEquals(2, notes().size)
        app.composeRule.onNodeWithText("Pre-existing", substring = true).assertExists()
        app.composeRule.onNodeWithText("Second note", substring = true).assertExists()
        assertFalse(
            "the capture must not have replaced the existing note",
            notes().map { it.title }.contains("Pre-existing").not(),
        )
    }

    private companion object {
        /** The platform action behind `ActivityResultContracts.RequestPermission`. */
        const val REQUEST_PERMISSIONS = "android.content.pm.action.REQUEST_PERMISSIONS"

        /** The platform extra carrying the requested permission names. */
        const val PERMISSIONS_EXTRA = "android.content.pm.extra.REQUEST_PERMISSIONS_NAMES"
    }
}
