package com.crowleysimon.notes

import android.app.Application
import android.content.Intent
import android.net.Uri
import androidx.test.core.app.ApplicationProvider
import java.io.ByteArrayInputStream
import java.io.File
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertThrows
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.Shadows.shadowOf
import org.robolectric.annotation.Config

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34])
class IncomingNoteIntentTest {
    @get:Rule
    val tempFolder = TemporaryFolder()

    private val contentResolver
        get() = ApplicationProvider.getApplicationContext<Application>().contentResolver

    // -------------------------------------------------------------- ACTION_SEND

    @Test
    fun `ACTION_SEND with subject and text produces title and body`() {
        val intent = Intent(Intent.ACTION_SEND).apply {
            type = "text/plain"
            putExtra(Intent.EXTRA_SUBJECT, "Interesting article")
            putExtra(Intent.EXTRA_TEXT, "https://example.com/post")
        }

        val draft = IncomingNoteIntent.parse(contentResolver, intent)

        assertEquals(
            IncomingNoteDraft(title = "Interesting article", body = "https://example.com/post"),
            draft,
        )
        assertEquals("Interesting article\nhttps://example.com/post", draft!!.toNoteBody())
    }

    @Test
    fun `ACTION_SEND with text only leaves title null`() {
        val intent = Intent(Intent.ACTION_SEND).apply {
            type = "text/plain; charset=utf-8"
            putExtra(Intent.EXTRA_TEXT, "  https://example.com/episode  ")
        }

        val draft = IncomingNoteIntent.parse(contentResolver, intent)

        assertEquals(IncomingNoteDraft(title = null, body = "https://example.com/episode"), draft)
        assertEquals("https://example.com/episode", draft!!.toNoteBody())
    }

    @Test
    fun `ACTION_SEND with subject only still produces a note body`() {
        val intent = Intent(Intent.ACTION_SEND).apply {
            type = "text/plain"
            putExtra(Intent.EXTRA_SUBJECT, "Quick reminder")
        }

        val draft = IncomingNoteIntent.parse(contentResolver, intent)

        assertEquals(IncomingNoteDraft(title = "Quick reminder", body = ""), draft)
        assertEquals("Quick reminder", draft!!.toNoteBody())
    }

    @Test
    fun `ACTION_SEND does not duplicate title when body already starts with subject`() {
        val intent = Intent(Intent.ACTION_SEND).apply {
            type = "text/plain"
            putExtra(Intent.EXTRA_SUBJECT, "Weekly Sync")
            putExtra(Intent.EXTRA_TEXT, "Weekly Sync\nDiscuss roadmap")
        }

        val draft = IncomingNoteIntent.parse(contentResolver, intent)

        assertEquals("Weekly Sync\nDiscuss roadmap", draft!!.toNoteBody())
    }

    @Test
    fun `ACTION_SEND with blank or missing extras returns null`() {
        val blank = Intent(Intent.ACTION_SEND).apply {
            type = "text/plain"
            putExtra(Intent.EXTRA_SUBJECT, "   ")
            putExtra(Intent.EXTRA_TEXT, "\n\t ")
        }
        val empty = Intent(Intent.ACTION_SEND).apply { type = "text/plain" }

        assertNull(IncomingNoteIntent.parse(contentResolver, blank))
        assertNull(IncomingNoteIntent.parse(contentResolver, empty))
    }

    @Test
    fun `ACTION_SEND with unsupported mime type returns null`() {
        val intent = Intent(Intent.ACTION_SEND).apply {
            type = "image/png"
            putExtra(Intent.EXTRA_TEXT, "ignored")
        }

        assertNull(IncomingNoteIntent.parse(contentResolver, intent))
    }

    // -------------------------------------------------------------- ACTION_VIEW

    @Test
    fun `ACTION_VIEW with markdown heading derives title from heading without duplicating it`() {
        val uri = Uri.parse("content://com.crowleysimon.files.provider/docs/meeting-notes.md")
        val markdown = "# Weekly Sync\n\n- Review budget\n- Ship release"
        shadowOf(contentResolver).registerInputStream(
            uri,
            ByteArrayInputStream(markdown.toByteArray(Charsets.UTF_8)),
        )
        val intent = Intent(Intent.ACTION_VIEW).setDataAndType(uri, "text/markdown")

        val draft = IncomingNoteIntent.parse(contentResolver, intent)

        assertEquals(IncomingNoteDraft(title = "Weekly Sync", body = markdown), draft)
        assertEquals(markdown, draft!!.toNoteBody())
    }

    @Test
    fun `ACTION_VIEW with markdown without heading strips md extension for title`() {
        val uri = Uri.parse("content://com.crowleysimon.files.provider/docs/ideas.md")
        val content = "- First idea\n- Second idea"
        shadowOf(contentResolver).registerInputStream(
            uri,
            ByteArrayInputStream(content.toByteArray(Charsets.UTF_8)),
        )
        val intent = Intent(Intent.ACTION_VIEW).setDataAndType(uri, "text/markdown")

        val draft = IncomingNoteIntent.parse(contentResolver, intent)

        assertEquals(IncomingNoteDraft(title = "ideas", body = content), draft)
        assertEquals("ideas\n- First idea\n- Second idea", draft!!.toNoteBody())
    }

    @Test
    fun `ACTION_VIEW with txt file URI reads file and strips txt extension`() {
        val file: File = tempFolder.newFile("shopping-list.txt")
        file.writeText("Milk\r\nBread\r\nEggs", Charsets.UTF_8)
        val intent = Intent(Intent.ACTION_VIEW).setDataAndType(Uri.fromFile(file), "text/plain")

        val draft = IncomingNoteIntent.parse(contentResolver, intent)

        assertEquals(IncomingNoteDraft(title = "shopping-list", body = "Milk\nBread\nEggs"), draft)
        assertEquals("shopping-list\nMilk\nBread\nEggs", draft!!.toNoteBody())
    }

    @Test
    fun `ACTION_VIEW rejects stream on first byte beyond maxBytes`() {
        val uri = Uri.parse("content://com.crowleysimon.files.provider/docs/huge.txt")
        val huge = "A".repeat(2_000)
        shadowOf(contentResolver).registerInputStream(
            uri,
            ByteArrayInputStream(huge.toByteArray(Charsets.UTF_8)),
        )

        val error = org.junit.Assert.assertThrows(ImportTooLargeException::class.java) {
            IncomingNoteIntent.fromView(
                contentResolver = contentResolver,
                uri = uri,
                mimeType = "text/plain",
                maxBytes = 256,
            )
        }

        assertEquals(256, error.maxBytes)
    }

    @Test
    fun `ACTION_VIEW accepts exact byte limit including multibyte text`() {
        val uri = Uri.parse("content://com.crowleysimon.files.provider/docs/exact.txt")
        val content = "aé🙂"
        val bytes = content.toByteArray(Charsets.UTF_8)
        shadowOf(contentResolver).registerInputStream(uri, ByteArrayInputStream(bytes))

        val draft = IncomingNoteIntent.fromView(
            contentResolver = contentResolver,
            uri = uri,
            mimeType = "text/plain",
            maxBytes = bytes.size,
        )

        assertEquals(IncomingNoteDraft(title = "exact", body = content), draft)
    }

    @Test
    fun `ACTION_VIEW rejects final multibyte character beyond byte limit`() {
        val uri = Uri.parse("content://com.crowleysimon.files.provider/docs/multibyte.txt")
        val content = "a🙂"
        val bytes = content.toByteArray(Charsets.UTF_8)
        shadowOf(contentResolver).registerInputStream(uri, ByteArrayInputStream(bytes))

        assertThrows(ImportTooLargeException::class.java) {
            IncomingNoteIntent.fromView(
                contentResolver = contentResolver,
                uri = uri,
                mimeType = "text/plain",
                maxBytes = bytes.size - 1,
            )
        }
    }

    @Test
    fun `ACTION_VIEW with unreadable or missing URI returns null`() {
        val unreadable = Intent(Intent.ACTION_VIEW)
            .setDataAndType(Uri.parse("content://com.example.missing/nope.txt"), "text/plain")
        val noData = Intent(Intent.ACTION_VIEW).setType("text/plain")
        val missingFile = Intent(Intent.ACTION_VIEW)
            .setDataAndType(Uri.fromFile(File(tempFolder.root, "does-not-exist.md")), "text/markdown")

        assertNull(IncomingNoteIntent.parse(contentResolver, unreadable))
        assertNull(IncomingNoteIntent.parse(contentResolver, noData))
        assertNull(IncomingNoteIntent.parse(contentResolver, missingFile))
    }

    @Test
    fun `ACTION_VIEW with blank file content returns null`() {
        val uri = Uri.parse("content://com.crowleysimon.files.provider/docs/empty.txt")
        shadowOf(contentResolver).registerInputStream(
            uri,
            ByteArrayInputStream("   \n\n  ".toByteArray(Charsets.UTF_8)),
        )
        val intent = Intent(Intent.ACTION_VIEW).setDataAndType(uri, "text/plain")

        assertNull(IncomingNoteIntent.parse(contentResolver, intent))
    }

    @Test
    fun `null or unrelated intents return null`() {
        assertNull(IncomingNoteIntent.parse(contentResolver, null))
        assertNull(IncomingNoteIntent.parse(contentResolver, Intent(Intent.ACTION_MAIN)))
    }
}
