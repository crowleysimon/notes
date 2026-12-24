package com.crowleysimon.notes.data

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

/** Exercises the same rollback routine used by ContentResolver destinations. */
class SafeDocumentWriterTest {
    @Test
    fun existingDocumentIsRestoredAfterWriteFailure() {
        var destination = "last good".toByteArray()
        val writes = mutableListOf<ByteArray>()
        val error = runCatching {
            writeWithRollback(
                bytes = "replacement".toByteArray(),
                readPrevious = { destination },
                write = {
                    writes += it
                    if (writes.size == 1) {
                        destination = "damaged".toByteArray()
                        throw java.io.IOException("injected short write")
                    }
                    destination = it
                },
            )
        }.exceptionOrNull()
        assertTrue(error is java.io.IOException)
        assertEquals("last good", destination.decodeToString())
        assertEquals(2, writes.size)
    }

    @Test
    fun fileReplacementReplacesExistingDocumentAndRemovesTemporaryFile() {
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
