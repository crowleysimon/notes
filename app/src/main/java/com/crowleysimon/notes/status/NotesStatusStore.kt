package com.crowleysimon.notes.status

import android.content.Context
import android.content.SharedPreferences
import com.crowleysimon.family.ui.status.FamilyStatusContract
import dagger.hilt.android.qualifiers.ApplicationContext
import javax.inject.Inject
import javax.inject.Singleton

/** Sink for publishing status snapshots without requiring Android Context in unit tests. */
fun interface NotesStatusSink {
    fun update(snapshot: NotesStatusSnapshot?)

    companion object {
        val NoOp = NotesStatusSink { }
    }
}

/**
 * Lightweight SharedPreferences store holding the latest glanceable status
 * snapshot for [NotesStatusProvider]. Every snapshot change writes to
 * SharedPreferences and notifies [FamilyStatusContract.Notes.CONTENT_URI].
 */
@Singleton
class NotesStatusStore @Inject constructor(
    @ApplicationContext context: Context,
) : NotesStatusSink {

    private val appContext: Context = context.applicationContext

    override fun update(snapshot: NotesStatusSnapshot?) {
        if (read(appContext) == snapshot) return
        val prefs = prefs(appContext)
        if (snapshot == null) {
            prefs.edit().clear().apply()
        } else {
            prefs.edit()
                .putString(KEY_TEXT, snapshot.text)
                .putLong(KEY_DUE_EPOCH_MS, snapshot.dueEpochMs)
                .putString(KEY_TITLE, snapshot.title)
                .apply()
        }
        appContext.contentResolver.notifyChange(FamilyStatusContract.Notes.CONTENT_URI, null)
    }

    fun read(): NotesStatusSnapshot? = read(appContext)

    companion object {
        private const val PREFS_NAME = "notes_status_snapshot"
        private const val KEY_TEXT = "text"
        private const val KEY_DUE_EPOCH_MS = "due_epoch_ms"
        private const val KEY_TITLE = "title"

        private fun prefs(context: Context): SharedPreferences =
            context.applicationContext.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)

        fun read(context: Context): NotesStatusSnapshot? {
            val prefs = prefs(context)
            val text = prefs.getString(KEY_TEXT, null) ?: return null
            if (!prefs.contains(KEY_DUE_EPOCH_MS)) return null
            val dueEpochMs = prefs.getLong(KEY_DUE_EPOCH_MS, 0L)
            val title = prefs.getString(KEY_TITLE, "").orEmpty()
            return NotesStatusSnapshot(
                text = text,
                dueEpochMs = dueEpochMs,
                title = title,
            )
        }
    }
}
