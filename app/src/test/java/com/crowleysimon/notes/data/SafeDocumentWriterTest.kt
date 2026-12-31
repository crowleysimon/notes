package com.crowleysimon.notes.data

import android.content.ContentResolver
import android.content.Context
import android.net.Uri
import android.provider.DocumentsContract
import androidx.test.core.app.ApplicationProvider
import java.io.IOException
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.Shadows.shadowOf

@RunWith(RobolectricTestRunner::class)
class SafeDocumentWriterTest {
    private val resolver = ApplicationProvider.getApplicationContext<Context>().contentResolver
    private val directory = Uri.parse("content://com.crowleysimon.notes.export-test/tree/folder")
    private val previousVersion = Uri.parse("content://com.crowleysimon.notes.export-test/document/last-good")
    private lateinit var provider: InMemoryDocumentsProvider

    @Before fun setUp() {
        provider = InMemoryDocumentsProvider.register(resolver)
        provider.documents[previousVersion] = "last good".toByteArray()
    }

    @Test fun newExportIsCreatedBeforeBeingWritten() {
        val output = provider.documentUri(directory)
        shadowOf(resolver).registerOutputStream(output, provider.output(output))
        val result = SafeDocumentWriter().createInDirectory(
            resolver, directory, "application/json", "backup.json", "new export".toByteArray(),
        )

        assertEquals("new export", provider.documents[result]!!.decodeToString())
        assertEquals("last good", provider.documents[previousVersion]!!.decodeToString())
        assertEquals("folder", DocumentsContract.getTreeDocumentId(provider.created.single().uri))
        assertEquals("backup.json", provider.created.single().displayName)
        assertFalse(provider.deletions.contains(previousVersion))
        assertFalse(provider.deletions.contains(directory))
    }

    @Test fun partialWriteAndCleanupFailurePreserveTheLastGoodDocument() {
        val created = provider.documentUri(directory)
        shadowOf(resolver).registerOutputStream(
            created,
            provider.output(created, failAfterPartialWrite = true),
        )
        provider.failDeletion = true

        val error = runCatching {
            SafeDocumentWriter().createInDirectory(
                resolver, directory, "application/json", "backup.json", "replacement".toByteArray(),
            )
        }.exceptionOrNull()

        val failure = requireNotNull(error)
        assertTrue(failure is IOException)
        assertTrue("cleanup failure must be suppressed: ${failure.suppressed.toList()}", failure.suppressed.single() is IOException)
        assertEquals(listOf(created), provider.writes)
        assertEquals("the new document really contains a partial write", 1, provider.documents[created]!!.size)
        assertEquals("last good", provider.documents[previousVersion]!!.decodeToString())
        assertEquals(listOf(created), provider.deletions)
        assertFalse(provider.deletions.contains(previousVersion))
        assertFalse(provider.deletions.contains(directory))
    }

    @Test fun noCreateMeansNoOutputTouch() {
        val error = runCatching {
            SafeDocumentWriter().createInDirectory(
                resolver, Uri.parse("file:///not-a-directory"), "text/plain", "bad", "oops".toByteArray(),
            )
        }.exceptionOrNull()
        assertTrue(error is IllegalStateException)
        assertTrue(provider.created.isEmpty())
        assertTrue(provider.deletions.isEmpty())
        assertEquals("last good", provider.documents[previousVersion]!!.decodeToString())
    }

    @Test fun regularFileStillUsesTemporaryAtomicReplacement() {
        val folder = java.nio.file.Files.createTempDirectory("notes-export-test").toFile()
        try {
            val target = folder.resolve("backup.json").apply { writeText("last good") }
            replaceFileAtomically(target, "replacement".toByteArray())
            assertEquals("replacement", target.readText())
            assertEquals(listOf("backup.json"), folder.listFiles()!!.map { it.name })
        } finally {
            folder.deleteRecursively()
        }
    }
}
