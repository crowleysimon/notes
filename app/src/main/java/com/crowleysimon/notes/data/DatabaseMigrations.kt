package com.crowleysimon.notes.data

import androidx.room.migration.Migration
import androidx.sqlite.db.SupportSQLiteDatabase
import kotlin.random.Random

/** Backfills durable desired state, including cancellation records for every known target. */
val MIGRATION_1_2 = object : Migration(1, 2) {
    override fun migrate(db: SupportSQLiteDatabase) {
        db.execSQL("ALTER TABLE notes ADD COLUMN revision INTEGER NOT NULL DEFAULT 1")
        listOf("deletedAt", "pinned", "reminderAt").forEach { column ->
            db.execSQL("CREATE INDEX IF NOT EXISTS index_notes_$column ON notes($column)")
        }
        listOf("noteId", "reminderAt").forEach { column ->
            db.execSQL("CREATE INDEX IF NOT EXISTS index_checklist_items_$column ON checklist_items($column)")
        }
        db.execSQL("CREATE INDEX IF NOT EXISTS index_checklist_items_noteId_deletedAt_position ON checklist_items(noteId, deletedAt, position)")
        db.execSQL(
            "CREATE TABLE IF NOT EXISTS write_operations (" +
                "operationId TEXT NOT NULL, noteId TEXT NOT NULL, itemIds TEXT NOT NULL, " +
                "createdAt INTEGER NOT NULL, PRIMARY KEY(operationId))",
        )
        db.execSQL(
            "CREATE TABLE IF NOT EXISTS reminder_operations (" +
                "targetKey TEXT NOT NULL, noteId TEXT NOT NULL, itemId TEXT, reminderAt INTEGER, " +
                "revision INTEGER NOT NULL, appliedRevision INTEGER NOT NULL, " +
                "requestCode INTEGER NOT NULL, notificationId INTEGER NOT NULL, error TEXT, " +
                "PRIMARY KEY(targetKey))",
        )
        val usedRequestCodes = mutableSetOf<Int>()
        val usedNotificationIds = mutableSetOf<Int>()
        db.query("SELECT id, reminderAt, deletedAt FROM notes").use { notes ->
            while (notes.moveToNext()) {
                val id = notes.getString(0)
                val at = if (notes.isNull(1)) null else notes.getLong(1)
                val deleted = !notes.isNull(2)
                insertOperation(db, "n:$id", id, null, if (deleted) null else at, usedRequestCodes, usedNotificationIds)
            }
        }
        db.query("SELECT id, noteId, reminderAt, deletedAt FROM checklist_items").use { items ->
            while (items.moveToNext()) {
                val id = items.getString(0)
                val at = if (items.isNull(2)) null else items.getLong(2)
                val deleted = !items.isNull(3)
                insertOperation(db, "i:$id", items.getString(1), id, if (deleted) null else at, usedRequestCodes, usedNotificationIds)
            }
        }
    }

    private fun uniqueInt(used: MutableSet<Int>): Int = generateSequence { Random.nextInt(1, Int.MAX_VALUE) }
        .first(used::add)

    private fun insertOperation(
        db: SupportSQLiteDatabase,
        key: String,
        noteId: String,
        itemId: String?,
        at: Long?,
        requestCodes: MutableSet<Int>,
        notificationIds: MutableSet<Int>,
    ) {
        db.execSQL(
            "INSERT INTO reminder_operations(targetKey, noteId, itemId, reminderAt, revision, " +
                "appliedRevision, requestCode, notificationId, error) VALUES (?, ?, ?, ?, 1, 0, ?, ?, NULL)",
            arrayOf<Any?>(key, noteId, itemId, at, uniqueInt(requestCodes), uniqueInt(notificationIds)),
        )
    }
}
