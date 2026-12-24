package com.crowleysimon.notes.data

import android.content.ContentResolver
import android.content.Context
import android.content.pm.ProviderInfo
import android.database.Cursor
import android.database.MatrixCursor
import android.net.Uri
import android.os.CancellationSignal
import android.os.ParcelFileDescriptor
import android.provider.DocumentsContract
import android.provider.DocumentsProvider
import java.io.FileNotFoundException
import java.io.IOException
import org.robolectric.Robolectric

/** In-memory SAF provider used by the test content-resolver multiplexer. */
internal class InMemoryDocumentsProvider : DocumentsProvider() {
    data class Created(val mimeType: String, val displayName: String, val uri: Uri)

    val documents = mutableMapOf<Uri, ByteArray>()
    val writes = mutableListOf<Uri>()
    val deletions = mutableListOf<Uri>()
    val created = mutableListOf<Created>()
    val opens = mutableListOf<Uri>()
    var creationFailure: Exception? = null
    var failDeletion = false

    // The tree and the provider document IDs are exactly what DocumentsContract returns.
    fun documentUri(directory: Uri, id: Int = created.size + 1): Uri = DocumentsContract.buildDocumentUriUsingTree(
        directory,
        "${DocumentsContract.getTreeDocumentId(directory)}/new-$id",
    )

    override fun attachInfo(context: Context, info: ProviderInfo) {
        // Direct Robolectric provider controllers do not read the manifest. Mirror a real
        // DocumentsProvider: the system grants tree access on the user's explicit selection.
        info.javaClass.getField("exported").setBoolean(info, true)
        info.grantUriPermissions = true
        info.readPermission = "android.permission.MANAGE_DOCUMENTS"
        info.writePermission = "android.permission.MANAGE_DOCUMENTS"
        super.attachInfo(context, info)
    }

    override fun onCreate() = true

    override fun isChildDocument(parentDocumentId: String, documentId: String): Boolean =
        documentId.startsWith("$parentDocumentId/")

    override fun createDocument(parentDocumentId: String, mimeType: String, displayName: String): String {
        val id = "$parentDocumentId/new-${created.size + 1}"
        val uri = DocumentsContract.buildDocumentUriUsingTree(
            Uri.parse("content://$EXPORT_AUTHORITY/tree/$parentDocumentId"),
            id,
        )
        creationFailure?.let { throw it }
        created += Created(mimeType, displayName, uri)
        documents[uri] = ByteArray(0)
        return id
    }

    override fun deleteDocument(documentId: String) {
        if (failDeletion) {
            deletions += documents.keys.first { DocumentsContract.getDocumentId(it) == documentId }
            throw IOException("injected cleanup failure")
        }
        val uri = documents.keys.first { DocumentsContract.getDocumentId(it) == documentId }
        deletions += uri
        documents.remove(uri)
    }

    fun output(uri: Uri, failAfterPartialWrite: Boolean = false) = object : java.io.OutputStream() {
        var failed = false
        override fun write(b: Int) {
            writes += uri
            documents[uri] = (documents[uri] ?: ByteArray(0)) + byteArrayOf(b.toByte())
            if (failAfterPartialWrite && !failed) {
                failed = true
                throw IOException("injected short write")
            }
        }
    }

    override fun queryRoots(projection: Array<String>?): Cursor = MatrixCursor(projection ?: arrayOf())
    override fun queryDocument(documentId: String, projection: Array<String>?): Cursor =
        MatrixCursor(projection ?: arrayOf())
    override fun queryChildDocuments(parentDocumentId: String, projection: Array<String>?, sortOrder: String?): Cursor =
        MatrixCursor(projection ?: arrayOf())

    override fun openDocument(documentId: String, mode: String, signal: CancellationSignal?): ParcelFileDescriptor =
        throw FileNotFoundException("The test multiplexer provides the in-memory output stream")

    companion object {
        const val EXPORT_AUTHORITY = "com.crowleysimon.notes.export-test"

        fun register(resolver: ContentResolver): InMemoryDocumentsProvider =
            Robolectric.buildContentProvider(InMemoryDocumentsProvider::class.java)
                .create(EXPORT_AUTHORITY).get()
    }
}
