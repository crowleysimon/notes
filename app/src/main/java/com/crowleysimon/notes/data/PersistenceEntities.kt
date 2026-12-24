package com.crowleysimon.notes.data

import androidx.room.Entity
import androidx.room.Index
import androidx.room.PrimaryKey

/** A durable client attempt token. It is never a user-visible note identifier. */
@Entity(tableName = "write_operations")
data class WriteOperationEntity(
    @PrimaryKey val operationId: String,
    val noteId: String,
    val itemIds: String = "",
    val createdAt: Long,
)

/** Revisioned desired state; keeping cleared targets is how stale OS alarms are cancelled. */
@Entity(tableName = "reminder_operations")
data class ReminderOperationEntity(
    @PrimaryKey val targetKey: String,
    val noteId: String,
    val itemId: String?,
    val reminderAt: Long?,
    val revision: Long,
    val appliedRevision: Long = 0,
    val requestCode: Int,
    val notificationId: Int,
    val error: String? = null,
)

fun ReminderOperationEntity.target(): ReminderTarget = ReminderTarget(noteId, itemId, "", "")

fun ReminderTarget.key(): String = if (itemId == null) "n:$noteId" else "i:$itemId"
