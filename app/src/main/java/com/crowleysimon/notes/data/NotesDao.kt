package com.crowleysimon.notes.data

import androidx.room.Dao
import androidx.room.Query
import androidx.room.Transaction
import androidx.room.Upsert
import java.util.UUID
import kotlinx.coroutines.flow.Flow

@Dao
interface NotesDao {
    @Transaction
    @Query("SELECT * FROM notes WHERE deletedAt IS NULL ORDER BY pinned DESC, updatedAt DESC, createdAt DESC, id DESC")
    fun observeNotes(): Flow<List<NoteWithItems>>

    @Transaction
    @Query("SELECT * FROM notes WHERE id = :id AND deletedAt IS NULL")
    fun observeNote(id: String): Flow<NoteWithItems?>

    @Transaction
    @Query("SELECT * FROM notes WHERE id = :id AND deletedAt IS NULL")
    suspend fun getNote(id: String): NoteWithItems?

    @Transaction
    @Query("SELECT * FROM notes WHERE deletedAt IS NULL ORDER BY createdAt")
    suspend fun exportNotes(): List<NoteWithItems>

    @Query("SELECT * FROM checklist_items WHERE id = :id")
    suspend fun getItem(id: String): ChecklistItemEntity?

    @Query("SELECT * FROM notes WHERE deletedAt IS NULL")
    suspend fun activeNotes(): List<NoteEntity>

    @Query("SELECT * FROM checklist_items WHERE noteId = :noteId AND deletedAt IS NULL ORDER BY position")
    suspend fun activeItemsForNote(noteId: String): List<ChecklistItemEntity>

    @Upsert
    suspend fun upsertNote(note: NoteEntity)

    @Upsert
    suspend fun upsertItems(items: List<ChecklistItemEntity>)

    @Transaction
    suspend fun createChecklist(note: NoteEntity, texts: List<String>, at: Long) {
        upsertNote(note)
        if (texts.isNotEmpty()) {
            appendItems(note.id, texts, at)
        }
    }

    @Transaction
    suspend fun appendItems(noteId: String, texts: List<String>, at: Long): List<ChecklistItemEntity> {
        val existing = activeItemsForNote(noteId)
        var position = (existing.maxOfOrNull { it.position } ?: -1) + 1
        val items = texts.map { text ->
            ChecklistItemEntity(
                id = UUID.randomUUID().toString(),
                noteId = noteId,
                text = text,
                checked = false,
                position = position++,
                reminderAt = null,
                createdAt = at,
                updatedAt = at,
                deletedAt = null,
            )
        }
        upsertItems(items)
        touchNote(noteId, at)
        return items
    }

    @Transaction
    suspend fun deleteNote(noteId: String, at: Long) {
        setNoteReminder(noteId, null, at)
        softDeleteItemsForNote(noteId, at)
        softDeleteNote(noteId, at)
    }

    @Transaction
    suspend fun undoDeleteNote(noteId: String, at: Long) {
        restoreNote(noteId, at)
        restoreItemsForNote(noteId, at)
    }

    @Transaction
    suspend fun convertToChecklist(noteId: String, texts: List<String>, at: Long) {
        updateKind(noteId, NoteKind.CHECKLIST, at)
        updateBody(noteId, "", at)
        appendItems(noteId, texts, at)
    }

    @Query("UPDATE notes SET deletedAt = :at, updatedAt = :at WHERE id = :id")
    suspend fun softDeleteNote(id: String, at: Long)

    @Query("UPDATE notes SET deletedAt = NULL, updatedAt = :at WHERE id = :id")
    suspend fun restoreNote(id: String, at: Long)

    @Query("UPDATE checklist_items SET deletedAt = :at, reminderAt = NULL, updatedAt = :at WHERE noteId = :noteId")
    suspend fun softDeleteItemsForNote(noteId: String, at: Long)

    @Query("UPDATE checklist_items SET deletedAt = NULL, updatedAt = :at WHERE noteId = :noteId")
    suspend fun restoreItemsForNote(noteId: String, at: Long)

    @Query("UPDATE checklist_items SET deletedAt = :at, reminderAt = NULL, updatedAt = :at WHERE id = :id")
    suspend fun softDeleteItem(id: String, at: Long)

    @Query("UPDATE notes SET body = :body, updatedAt = :at WHERE id = :id")
    suspend fun updateBody(id: String, body: String, at: Long)

    @Query("UPDATE checklist_items SET text = :text, updatedAt = :at WHERE id = :id")
    suspend fun updateItemText(id: String, text: String, at: Long)

    @Query("UPDATE notes SET updatedAt = :at WHERE id = :id")
    suspend fun touchNote(id: String, at: Long)

    @Query("UPDATE notes SET kind = :kind, updatedAt = :at WHERE id = :id")
    suspend fun updateKind(id: String, kind: NoteKind, at: Long)

    @Query("UPDATE notes SET pinned = :pinned, updatedAt = :at WHERE id = :id")
    suspend fun setPinned(id: String, pinned: Boolean, at: Long)

    @Query("UPDATE checklist_items SET checked = :checked, updatedAt = :at WHERE id = :id")
    suspend fun setItemChecked(id: String, checked: Boolean, at: Long)

    @Query("UPDATE notes SET reminderAt = :reminderAt, updatedAt = :at WHERE id = :id")
    suspend fun setNoteReminder(id: String, reminderAt: Long?, at: Long)

    @Query("UPDATE checklist_items SET reminderAt = :reminderAt, updatedAt = :at WHERE id = :id")
    suspend fun setItemReminder(id: String, reminderAt: Long?, at: Long)

    @Transaction
    @Query(
        "SELECT * FROM notes WHERE deletedAt IS NULL AND (" +
            "body LIKE '%' || :query || '%' ESCAPE '\\' OR " +
            "(body = '' AND (" +
            "(kind = 'TEXT' AND :emptyNoteFallback LIKE '%' || :query || '%' ESCAPE '\\') OR " +
            "(kind = 'CHECKLIST' AND :checklistFallback LIKE '%' || :query || '%' ESCAPE '\\')" +
            "))) " +
            "ORDER BY updatedAt DESC, createdAt DESC, id DESC",
    )
    fun searchNotes(
        query: String,
        emptyNoteFallback: String,
        checklistFallback: String,
    ): Flow<List<NoteWithItems>>

    @Query(
        "SELECT DISTINCT noteId FROM checklist_items WHERE deletedAt IS NULL AND " +
            "text LIKE '%' || :query || '%' ESCAPE '\\'",
    )
    fun searchItemNoteIds(query: String): Flow<List<String>>

    @Query("SELECT * FROM notes WHERE deletedAt IS NULL AND reminderAt IS NOT NULL")
    suspend fun notesWithReminders(): List<NoteEntity>

    @Query("SELECT * FROM checklist_items WHERE deletedAt IS NULL AND reminderAt IS NOT NULL")
    suspend fun itemsWithReminders(): List<ChecklistItemEntity>
}
