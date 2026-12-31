package com.crowleysimon.notes.status

import android.content.ContentProvider
import android.content.ContentValues
import android.content.UriMatcher
import android.database.Cursor
import android.database.MatrixCursor
import android.net.Uri
import com.crowleysimon.family.ui.status.FamilyStatusContract

internal var notesStatusPermissionCheck: (android.content.Context) -> Int = {
    it.checkCallingPermission(NotesStatusProvider.READ_STATUS_PERMISSION)
}

/**
 * Exported read-only ContentProvider exposing Notes' next active or overdue
 * reminder for the Launcher glanceable status strip.
 */
class NotesStatusProvider : ContentProvider() {

    private val uriMatcher = UriMatcher(UriMatcher.NO_MATCH).apply {
        addURI(
            FamilyStatusContract.Notes.AUTHORITY,
            FamilyStatusContract.PATH_SUMMARY,
            CODE_SUMMARY,
        )
    }

    override fun onCreate(): Boolean = true

    override fun query(
        uri: Uri,
        projection: Array<out String>?,
        selection: String?,
        selectionArgs: Array<out String>?,
        sortOrder: String?,
    ): Cursor {
        val callingContext = context ?: throw SecurityException("Notes provider is not attached")
        if (notesStatusPermissionCheck(callingContext) !=
            android.content.pm.PackageManager.PERMISSION_GRANTED
        ) {
            throw SecurityException("READ_STATUS is required to read Notes reminders")
        }
        val columns = projection?.takeIf { it.isNotEmpty() } ?: FamilyStatusContract.Notes.PROJECTION
        val cursor = MatrixCursor(columns)
        if (uriMatcher.match(uri) != CODE_SUMMARY) {
            return cursor
        }
        val ctx = context ?: return cursor
        val snapshot = NotesStatusStore.read(ctx)
        if (snapshot != null) {
            val row = Array<Any?>(columns.size) { index ->
                when (columns[index]) {
                    FamilyStatusContract.COL_TEXT -> snapshot.text
                    FamilyStatusContract.Notes.COL_DUE_EPOCH_MS -> snapshot.dueEpochMs
                    FamilyStatusContract.Notes.COL_TITLE -> snapshot.title
                    else -> null
                }
            }
            cursor.addRow(row)
        }
        cursor.setNotificationUri(ctx.contentResolver, FamilyStatusContract.Notes.CONTENT_URI)
        return cursor
    }

    override fun getType(uri: Uri): String? =
        if (uriMatcher.match(uri) == CODE_SUMMARY) {
            "vnd.android.cursor.item/vnd.${FamilyStatusContract.Notes.AUTHORITY}.${FamilyStatusContract.PATH_SUMMARY}"
        } else {
            null
        }

    override fun insert(uri: Uri, values: ContentValues?): Uri? {
        throw UnsupportedOperationException("NotesStatusProvider is read-only")
    }

    override fun delete(uri: Uri, selection: String?, selectionArgs: Array<out String>?): Int {
        throw UnsupportedOperationException("NotesStatusProvider is read-only")
    }

    override fun update(
        uri: Uri,
        values: ContentValues?,
        selection: String?,
        selectionArgs: Array<out String>?,
    ): Int {
        throw UnsupportedOperationException("NotesStatusProvider is read-only")
    }

    companion object {
        const val READ_STATUS_PERMISSION = "com.crowleysimon.family.permission.READ_STATUS"
        private const val CODE_SUMMARY = 1
    }
}
