package com.crowleysimon.notes.data

import android.content.ContentResolver
import android.net.Uri
import android.provider.DocumentsContract
import java.io.File
import java.io.FileNotFoundException
import java.io.FileOutputStream
import java.io.IOException
import java.nio.file.AtomicMoveNotSupportedException
import java.nio.file.Files
import java.nio.file.StandardCopyOption

/** Writes only a new document or the final stage of a same-directory regular-file replacement. */
class SafeDocumentWriter @javax.inject.Inject constructor() {
    /**
     * A containing tree URI is never an output file. The Documents Provider creation API returns
     * a new URI with read/write access; only this returned, not-yet-existing document can be
     * removed after a failed write. SAF gives no atomic stream-replacement guarantee. Callers
     * must retain the last completed backup separately; success is reported only after close.
     */
    fun createInDirectory(
        resolver: ContentResolver,
        directory: Uri,
        mimeType: String,
        name: String,
        bytes: ByteArray,
    ): Uri {
        check(DocumentsContract.isTreeUri(directory)) { "A storage directory is required" }
        val selectedTree = DocumentsContract.getTreeDocumentId(directory)
        val parent = DocumentsContract.buildDocumentUriUsingTree(directory, selectedTree)
        val output = DocumentsContract.createDocument(resolver, parent, mimeType, name)
            ?: throw FileNotFoundException(
                "Could not create a new export document. Previous files were not changed.",
            )
        return try {
            (resolver.openOutputStream(output)
                ?: throw FileNotFoundException("The newly created export cannot be opened")).use { stream ->
                stream.write(bytes)
                stream.flush()
            }
            output
        } catch (first: Throwable) {
            try {
                // createDocument, not a caller-supplied output URI, is the ownership proof here.
                if (!DocumentsContract.deleteDocument(resolver, output)) {
                    first.addSuppressed(FileNotFoundException("Provider could not remove failed export"))
                }
            } catch (second: Throwable) {
                first.addSuppressed(second)
            }
            throw first
        }
    }
}

internal fun replaceFileAtomically(target: java.io.File, bytes: ByteArray) {
    val directory = target.absoluteFile.parentFile
        ?: throw IOException("The export must have a containing directory")
    check(directory.isDirectory) { "The export location is not a directory" }
    val temporary = File.createTempFile(".${target.name}.", ".tmp", directory)
    try {
        FileOutputStream(temporary).use { it.write(bytes) }
        try {
            Files.move(temporary.toPath(), target.toPath(), StandardCopyOption.ATOMIC_MOVE)
        } catch (_: AtomicMoveNotSupportedException) {
            // Only this already-serialized same-directory temporary file is a fallback input.
            Files.move(temporary.toPath(), target.toPath(), StandardCopyOption.REPLACE_EXISTING)
        }
    } finally {
        if (temporary.exists()) check(temporary.delete()) { "Could not remove export temporary file" }
    }
}
