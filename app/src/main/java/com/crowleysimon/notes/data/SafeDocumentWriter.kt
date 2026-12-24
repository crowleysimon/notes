package com.crowleysimon.notes.data

import android.content.ContentResolver
import android.content.Context
import android.net.Uri
import java.io.File
import java.io.FileNotFoundException
import java.io.IOException
import java.io.InputStream
import java.nio.file.Files
import java.nio.file.StandardCopyOption
import javax.inject.Inject

/** Never deletes a user-selected document. Generic SAF destinations retain a bounded rollback image. */
class SafeDocumentWriter @Inject constructor(
    @dagger.hilt.android.qualifiers.ApplicationContext private val context: Context,
) {
    fun replace(resolver: ContentResolver, uri: Uri, bytes: ByteArray) {
        if (uri.scheme == ContentResolver.SCHEME_FILE) {
            replaceFileAtomically(File(requireNotNull(uri.path)), bytes)
        } else {
            replaceStream(resolver, uri, bytes)
        }
    }

    private fun replaceStream(resolver: ContentResolver, uri: Uri, bytes: ByteArray) {
        writeWithRollback(
            bytes = bytes,
            readPrevious = {
                try {
                    resolver.openInputStream(uri)?.use { stream ->
                        val previous = readBounded(stream, MAX_ROLLBACK_BYTES + 1L)
                        if (previous.size > MAX_ROLLBACK_BYTES) throw IOException("Existing export is too large to protect")
                        previous
                    }
                } catch (_: FileNotFoundException) {
                    null
                }
            },
            write = { next ->
                resolver.openOutputStream(uri, "rwt")?.use { output -> output.write(next) }
                    ?: throw IOException("Could not open the selected document")
            }
        )
    }

    private companion object { const val MAX_ROLLBACK_BYTES = 16L * 1024L * 1024L }
}

internal fun replaceFileAtomically(file: File, bytes: ByteArray) {
    val parent = file.parentFile ?: throw IOException("No destination directory")
    if (!parent.isDirectory) throw IOException("No destination directory")
    val temporary = File.createTempFile(".${file.name}.", ".pending", parent)
    try {
        temporary.writeBytes(bytes)
        Files.move(temporary.toPath(), file.toPath(), StandardCopyOption.REPLACE_EXISTING, StandardCopyOption.ATOMIC_MOVE)
    } finally {
        if (temporary.exists() && !temporary.delete()) {
            // Only Notes' freshly created pending file, never the chosen destination.
        }
    }
}

private fun readBounded(input: InputStream, limit: Long): ByteArray {
    val buffer = java.io.ByteArrayOutputStream()
    val chunk = ByteArray(8192)
    var total = 0L
    while (true) {
        val read = input.read(chunk)
        if (read < 0) break
        total += read
        if (total > limit) throw IOException("Document exceeds rollback limit")
        buffer.write(chunk, 0, read)
    }
    return buffer.toByteArray()
}

/** This routine is used by the Android stream path and is directly fault-injectable on the JVM. */
internal fun writeWithRollback(bytes: ByteArray, readPrevious: () -> ByteArray?, write: (ByteArray) -> Unit) {
    val previous = readPrevious()
    if (previous != null && previous.size > 16L * 1024L * 1024L) throw IOException("Existing export is too large to protect")
    try {
        write(bytes)
    } catch (error: Exception) {
        if (previous != null) {
            try {
                write(previous)
            } catch (rollback: Exception) {
                error.addSuppressed(rollback)
            }
        }
        throw error
    }
}
