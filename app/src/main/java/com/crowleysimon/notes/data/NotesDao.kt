package com.crowleysimon.notes.data

import androidx.room.Dao
import androidx.room.Insert
import androidx.room.OnConflictStrategy
import androidx.room.Query
import androidx.room.Transaction
import androidx.room.Upsert
import java.util.UUID
import kotlin.random.Random
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.combine

@Dao
interface NotesDao {
    @Query("SELECT * FROM notes WHERE deletedAt IS NULL ORDER BY pinned DESC, updatedAt DESC, createdAt DESC, id DESC")
    fun observeActiveNoteEntities(): Flow<List<NoteEntity>>

    @Query("SELECT * FROM checklist_items WHERE deletedAt IS NULL ORDER BY noteId, position, id")
    fun observeAllActiveItems(): Flow<List<ChecklistItemEntity>>

    fun observeNotes(): Flow<List<NoteWithItems>> = combine(
        observeActiveNoteEntities(), observeAllActiveItems(),
    ) { notes, items ->
        val children = items.groupBy(ChecklistItemEntity::noteId)
        notes.map { NoteWithItems(it, children[it.id].orEmpty()) }
    }

    fun observeNote(id: String): Flow<NoteWithItems?> = combine(
        observeNoteEntity(id), observeActiveItems(id),
    ) { note, items -> note?.let { NoteWithItems(it, items) } }

    @Query("SELECT * FROM notes WHERE id = :id AND deletedAt IS NULL")
    fun observeNoteEntity(id: String): Flow<NoteEntity?>

    @Query("SELECT * FROM notes WHERE id = :id")
    suspend fun getNoteIncludingDeleted(id: String): NoteEntity?

    @Query("SELECT * FROM checklist_items WHERE noteId = :noteId AND deletedAt IS NULL ORDER BY position, id")
    fun observeActiveItems(noteId: String): Flow<List<ChecklistItemEntity>>

    @Query("SELECT * FROM notes WHERE id = :id AND deletedAt IS NULL")
    suspend fun getNoteEntity(id: String): NoteEntity?

    @Query("SELECT * FROM checklist_items WHERE id = :id AND deletedAt IS NULL")
    suspend fun getItem(id: String): ChecklistItemEntity?

    @Query("SELECT * FROM checklist_items WHERE id = :id")
    suspend fun getItemIncludingDeleted(id: String): ChecklistItemEntity?

    @Transaction
    open suspend fun reminderTarget(noteId: String, itemId: String?, expectedAt: Long?): ReminderTarget? {
        val note = getNoteEntity(noteId) ?: return null
        if (note.deletedAt != null) return null
        if (itemId == null) {
            if (expectedAt != null && note.reminderAt != expectedAt) return null
            return ReminderTarget(noteId, null, note.body, note.body)
        }
        val item = getItem(itemId) ?: return null
        if (item.noteId != noteId || (expectedAt != null && item.reminderAt != expectedAt)) return null
        return ReminderTarget(noteId, itemId, item.text, note.body)
    }


    @Transaction
    suspend fun getNote(id: String): NoteWithItems? = getNoteEntity(id)?.let {
        NoteWithItems(it, activeItemsForNote(it.id))
    }

    @Transaction
    suspend fun consumeReminder(
        noteId: String,
        itemId: String?,
        expectedAt: Long,
        markDone: Boolean,
        at: Long,
    ): ReminderTarget? {
        val note = getNoteEntity(noteId) ?: return null
        if (note.deletedAt != null) return null
        val item = itemId?.let { id -> getItem(id)?.takeIf { it.noteId == noteId && it.deletedAt == null } }
        if (itemId != null && item == null) return null
        // Note reminders are deliberately not mirrored into checklist items.
        val currentAt = item?.reminderAt ?: note.reminderAt
        if (currentAt != expectedAt) return null
        val target = ReminderTarget(
            noteId, itemId, item?.text ?: note.body.ifBlank { "Note" }, note.body.ifBlank { "Checklist" },
        )
        if (markDone) {
            if (itemId == null) {
                // Marking a note reminder done dismisses only the reminder; the note remains editable.
                updateNoteReminder(noteId, null, at)
            } else {
                setItemChecked(itemId, true, at)
                updateItemReminder(itemId, null, at)
            }
            enqueueReminderState(target, null, at)
        }
        return target
    }

    @Query("SELECT * FROM notes WHERE deletedAt IS NULL ORDER BY createdAt, id")
    suspend fun activeNotesInExportOrder(): List<NoteEntity>

    @Query("SELECT * FROM notes WHERE deletedAt IS NULL")
    suspend fun activeNotes(): List<NoteEntity>

    @Query("SELECT * FROM checklist_items WHERE noteId = :noteId AND deletedAt IS NULL ORDER BY position, id")
    suspend fun activeItemsForNote(noteId: String): List<ChecklistItemEntity>

    @Query("SELECT * FROM checklist_items WHERE noteId = :noteId ORDER BY position, id")
    suspend fun getItems(noteId: String): List<ChecklistItemEntity>

    @Transaction
    suspend fun exportNotes(): List<NoteWithItems> = activeNotesInExportOrder().map {
        NoteWithItems(it, activeItemsForNote(it.id))
    }

    @Upsert suspend fun upsertNote(note: NoteEntity)
    @Upsert suspend fun upsertItems(items: List<ChecklistItemEntity>)

    @Query("SELECT * FROM write_operations WHERE operationId = :operationId")
    suspend fun findWriteOperation(operationId: String): WriteOperationEntity?

    @Insert(onConflict = OnConflictStrategy.ABORT)
    suspend fun insertWriteOperation(operation: WriteOperationEntity)

    @Transaction
    suspend fun createNoteOnce(note: NoteEntity, texts: List<String>, operationId: String): WriteOperationEntity {
        findWriteOperation(operationId)?.let { return it }
        upsertNote(note)
        val inserted = if (texts.isEmpty()) emptyList() else appendItems(note.id, texts, note.createdAt)
        return WriteOperationEntity(
            operationId, note.id, inserted.joinToString(",") { it.id }, note.createdAt,
        ).also { insertWriteOperation(it) }
    }

    @Transaction
    suspend fun appendItemsOnce(noteId: String, texts: List<String>, at: Long, operationId: String): WriteOperationEntity {
        findWriteOperation(operationId)?.let { return it }
        if (getNoteEntity(noteId).let { it == null || it.deletedAt != null }) {
            return WriteOperationEntity(operationId, "", "", at)
        }
        val inserted = appendItems(noteId, texts, at)
        return WriteOperationEntity(
            operationId, noteId, inserted.joinToString(",") { it.id }, at,
        ).also { insertWriteOperation(it) }
    }

    @Transaction
    suspend fun appendItems(noteId: String, texts: List<String>, at: Long): List<ChecklistItemEntity> {
        if (getNoteEntity(noteId).let { it == null || it.deletedAt != null }) return emptyList()
        var position = (activeItemsForNote(noteId).maxOfOrNull { it.position } ?: -1) + 1
        val inserted = texts.mapIndexed { index, text ->
            ChecklistItemEntity(
                id = UUID.randomUUID().toString(), noteId = noteId, text = text, checked = false,
                position = position + index, reminderAt = null, createdAt = at, updatedAt = at, deletedAt = null,
            )
        }
        upsertItems(inserted)
        touchNote(noteId, at)
        return inserted
    }

    // Stable raw operation names support the existing controllable test double.
    @Transaction
    open suspend fun createTextNote(id: String, body: String, createdAt: Long, updatedAt: Long, operationId: String): String =
        createNoteOnce(NoteEntity(id, NoteKind.TEXT, body, false, null, createdAt, updatedAt), emptyList(), operationId).noteId

    @Transaction
    open suspend fun addChecklistItems(noteId: String, texts: List<String>, updatedAt: Long, operationId: String): List<String> =
        appendItemsOnce(noteId, texts, updatedAt, operationId).itemIds.split(',').filter { it.isNotEmpty() }

    @Query("UPDATE notes SET body = :body, updatedAt = :at, revision = revision + 1 WHERE id = :id AND deletedAt IS NULL")
    suspend fun updateText(id: String, body: String, at: Long)

    @Query("UPDATE notes SET body = :body, updatedAt = :at, revision = revision + 1 WHERE id = :id AND deletedAt IS NULL AND revision = :expectedRevision")
    suspend fun updateTextIfUnchanged(id: String, body: String, at: Long, expectedRevision: Long): Int

    @Query("SELECT revision FROM notes WHERE id = :id AND deletedAt IS NULL")
    suspend fun noteRevision(id: String): Long?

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

    @Query("UPDATE notes SET body = :body, updatedAt = :at, revision = revision + 1 WHERE id = :id AND deletedAt IS NULL")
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
    suspend fun updateNoteReminder(id: String, reminderAt: Long?, at: Long)

    @Query("UPDATE checklist_items SET reminderAt = :reminderAt, updatedAt = :at WHERE id = :id")
    suspend fun updateItemReminder(id: String, reminderAt: Long?, at: Long)

    @Transaction
    suspend fun deleteNote(noteId: String, at: Long) {
        softDeleteItemsForNote(noteId, at)
        softDeleteNote(noteId, at)
        enqueueReminderState(ReminderTarget(noteId, null, "", ""), null, at)
    }

    @Transaction
    suspend fun undoDeleteNote(noteId: String, at: Long) {
        restoreNote(noteId, at)
        restoreItemsForNote(noteId, at)
    }

    @Transaction
    suspend fun deleteItem(id: String, at: Long) {
        softDeleteItem(id, at)
        getItemIncludingDeleted(id)?.let { enqueueReminderState(ReminderTarget(it.noteId, id, "", ""), null, at) }
    }

    @Transaction
    suspend fun convertToChecklist(noteId: String, texts: List<String>, at: Long) {
        updateKind(noteId, NoteKind.CHECKLIST, at)
        updateBody(noteId, "", at)
        appendItems(noteId, texts, at)
    }

    @Transaction
    suspend fun setNoteReminder(id: String, reminderAt: Long?, at: Long) {
        updateNoteReminder(id, reminderAt, at)
        val note = getNoteEntity(id) ?: return
        enqueueReminderState(ReminderTarget(id, null, "", ""), if (note.deletedAt == null) reminderAt else null, at)
    }

    @Transaction
    suspend fun setItemReminder(id: String, reminderAt: Long?, at: Long) {
        updateItemReminder(id, reminderAt, at)
        val item = getItemIncludingDeleted(id) ?: return
        val active = item.deletedAt == null && getNoteEntity(item.noteId) != null
        enqueueReminderState(ReminderTarget(item.noteId, id, "", ""), if (active) reminderAt else null, at)
    }

    @Query("SELECT * FROM write_operations WHERE operationId = :operationId")
    suspend fun findOperationForDiagnostic(operationId: String): WriteOperationEntity?

    @Transaction
    open suspend fun snoozeReminder(
        noteId: String,
        itemId: String?,
        expectedAt: Long,
        at: Long,
        now: Long,
    ): ReminderTarget? {
        val target = reminderTarget(noteId, itemId, expectedAt) ?: return null
        if (itemId == null) setNoteReminder(noteId, at, now) else setItemReminder(itemId, at, now)
        return target
    }

    @Query("SELECT * FROM reminder_operations WHERE targetKey = :key")
    suspend fun reminderOperation(key: String): ReminderOperationEntity?

    @Query("SELECT * FROM reminder_operations ORDER BY targetKey")
    suspend fun reminderOperations(): List<ReminderOperationEntity>

    @Query("SELECT EXISTS(SELECT 1 FROM reminder_operations WHERE requestCode = :id)")
    fun requestCodeExists(id: Int): Boolean

    @Query("SELECT EXISTS(SELECT 1 FROM reminder_operations WHERE notificationId = :id)")
    fun notificationIdExists(id: Int): Boolean

    fun uniqueReminderCodes(): Pair<Int, Int> {
        var request: Int
        var notification: Int
        do { request = Random.nextInt(1, Int.MAX_VALUE) } while (requestCodeExists(request))
        do { notification = Random.nextInt(1, Int.MAX_VALUE) } while (notificationIdExists(notification))
        return request to notification
    }

    @Insert(onConflict = OnConflictStrategy.ABORT)
    suspend fun insertReminderOperation(operation: ReminderOperationEntity)

    @Query("UPDATE reminder_operations SET reminderAt = :reminderAt, revision = :revision, error = NULL WHERE targetKey = :key")
    suspend fun updateReminderDesired(key: String, reminderAt: Long?, revision: Long)

    @Transaction
    suspend fun enqueueReminderState(target: ReminderTarget, reminderAt: Long?, at: Long) {
        val key = target.key()
        val current = reminderOperation(key)
        if (current != null) {
            updateReminderDesired(key, reminderAt, current.revision + 1)
        } else {
            val (request, notification) = uniqueReminderCodes()
            insertReminderOperation(ReminderOperationEntity(key, target.noteId, target.itemId, reminderAt, 1, 0, request, notification))
        }
    }

    @Query("SELECT * FROM reminder_operations WHERE error IS NOT NULL LIMIT 1")
    fun observeReminderError(): Flow<ReminderOperationEntity?>

    @Query("UPDATE reminder_operations SET appliedRevision = :revision, error = NULL WHERE targetKey = :key AND revision = :revision")
    suspend fun markReminderApplied(key: String, revision: Long): Int

    @Query("UPDATE reminder_operations SET error = :error WHERE targetKey = :key AND revision = :revision")
    suspend fun markReminderFailed(key: String, error: String, revision: Long): Int

    @Query("SELECT reminderAt FROM notes WHERE id = :noteId AND deletedAt IS NULL")
    suspend fun currentNoteReminder(noteId: String): Long?

    @Query("SELECT item.reminderAt FROM checklist_items item INNER JOIN notes note ON note.id = item.noteId WHERE item.id = :itemId AND item.noteId = :noteId AND item.deletedAt IS NULL AND item.checked = 0 AND note.deletedAt IS NULL")
    suspend fun currentItemReminder(noteId: String, itemId: String?): Long?

    @Query("SELECT id FROM checklist_items WHERE deletedAt IS NOT NULL AND deletedAt <= :before AND NOT EXISTS (SELECT 1 FROM notes note WHERE note.id = checklist_items.noteId AND note.deletedAt IS NULL)")
    suspend fun expiredItemsBefore(before: Long): List<String>

    @Query("DELETE FROM checklist_items WHERE deletedAt IS NOT NULL AND deletedAt <= :before AND NOT EXISTS (SELECT 1 FROM notes note WHERE note.id = checklist_items.noteId AND note.deletedAt IS NULL)")
    suspend fun purgeDeletedItems(before: Long): Int

    @Query("DELETE FROM notes WHERE deletedAt IS NOT NULL AND deletedAt <= :before AND NOT EXISTS (SELECT 1 FROM checklist_items item WHERE item.noteId = notes.id AND item.deletedAt IS NULL)")
    suspend fun purgeDeletedNotes(before: Long): Int

    @Query("DELETE FROM write_operations WHERE createdAt < :before")
    suspend fun pruneWriteOperations(before: Long): Int

    @Transaction
    suspend fun pruneExpired(before: Long, operationBefore: Long) {
        // Indexed predicates protect records while avoiding a relationship-wide collection.
        // Keep reminder identities, including cleared targets, so stale OS alarms can be cancelled.
        purgeDeletedItems(before)
        purgeDeletedNotes(before)
        pruneWriteOperations(operationBefore)
    }

    @Query("SELECT * FROM notes WHERE deletedAt IS NULL AND reminderAt IS NOT NULL")
    suspend fun notesWithReminders(): List<NoteEntity>

    @Query("SELECT item.* FROM checklist_items item INNER JOIN notes note ON note.id = item.noteId WHERE item.reminderAt IS NOT NULL AND item.deletedAt IS NULL AND note.deletedAt IS NULL")
    suspend fun reminderItemsWithActiveParents(): List<ChecklistItemEntity>

    @Query(
        "SELECT * FROM notes WHERE deletedAt IS NULL AND (" +
            "body LIKE '%' || :query || '%' ESCAPE '\\' OR " +
            "(body = '' AND ((kind = 'TEXT' AND :fallback LIKE '%' || :query || '%' ESCAPE '\\') OR " +
            "(kind = 'CHECKLIST' AND :checklistFallback LIKE '%' || :query || '%' ESCAPE '\\')))" +
            ") ORDER BY updatedAt DESC, createdAt DESC, id DESC",
    )
    fun searchNoteEntities(query: String, fallback: String, checklistFallback: String): Flow<List<NoteEntity>>

    @Query("SELECT DISTINCT noteId FROM checklist_items WHERE deletedAt IS NULL AND text LIKE '%' || :query || '%' ESCAPE '\\'")
    fun searchItemNoteIds(query: String): Flow<List<String>>
}
