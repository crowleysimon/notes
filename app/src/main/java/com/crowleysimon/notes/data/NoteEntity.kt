package com.crowleysimon.notes.data

import androidx.room.Entity
import androidx.room.Index
import androidx.room.PrimaryKey

@Entity(
    tableName = "notes",
    indices = [Index("deletedAt"), Index("pinned"), Index("reminderAt")],
)
data class NoteEntity(
    @PrimaryKey val id: String,
    val kind: NoteKind,
    val body: String,
    val pinned: Boolean,
    val reminderAt: Long?,
    val createdAt: Long,
    val updatedAt: Long,
    val deletedAt: Long? = null,
    val revision: Long = 1,
)
