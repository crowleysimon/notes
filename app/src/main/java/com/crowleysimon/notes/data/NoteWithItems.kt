package com.crowleysimon.notes.data

import androidx.room.Embedded
import androidx.room.Relation

data class NoteWithItems(
    @Embedded val note: NoteEntity,
    @Relation(parentColumn = "id", entityColumn = "noteId")
    val items: List<ChecklistItemEntity>,
) {
    val activeItems: List<ChecklistItemEntity>
        get() = items.filter { it.deletedAt == null }.sortedBy { it.position }
}
