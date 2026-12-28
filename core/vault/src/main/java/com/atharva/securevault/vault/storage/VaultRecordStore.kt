package com.atharva.securevault.vault.storage

import android.content.ContentValues
import android.content.Context
import android.database.sqlite.SQLiteDatabase
import android.database.sqlite.SQLiteOpenHelper
import com.atharva.securevault.vault.model.EncryptedVaultRecord
import com.atharva.securevault.vault.model.VaultCategory

/**
 * Low-level storage contract for encrypted vault rows.
 */
interface VaultRecordStore {
    fun getAll(): List<EncryptedVaultRecord>
    fun upsert(record: EncryptedVaultRecord)
    fun deleteById(id: String): Boolean
    fun count(): Int
}

/**
 * SQLite-backed encrypted record store. Only opaque AES-256-GCM blobs and non-secret
 * structural columns (id, category, timestamps) are persisted.
 */
class SqliteVaultRecordStore(context: Context) :
    SQLiteOpenHelper(context.applicationContext, DB_NAME, null, DB_VERSION),
    VaultRecordStore {

    companion object {
        private const val DB_NAME = "secure_vault_items.db"
        private const val DB_VERSION = 1

        private const val TABLE_ITEMS = "vault_items"
        private const val COL_ID = "id"
        private const val COL_CATEGORY = "category"
        private const val COL_PAYLOAD = "encrypted_payload"
        private const val COL_CREATED_AT = "created_at_ms"
        private const val COL_UPDATED_AT = "updated_at_ms"
    }

    override fun onCreate(db: SQLiteDatabase) {
        db.execSQL(
            """
            CREATE TABLE $TABLE_ITEMS (
                $COL_ID TEXT PRIMARY KEY NOT NULL,
                $COL_CATEGORY TEXT NOT NULL,
                $COL_PAYLOAD BLOB NOT NULL,
                $COL_CREATED_AT INTEGER NOT NULL,
                $COL_UPDATED_AT INTEGER NOT NULL
            )
            """.trimIndent()
        )
    }

    override fun onUpgrade(db: SQLiteDatabase, oldVersion: Int, newVersion: Int) {
        // Future schema migrations go here without dropping user secrets.
    }

    override fun getAll(): List<EncryptedVaultRecord> {
        val records = mutableListOf<EncryptedVaultRecord>()
        readableDatabase.query(
            TABLE_ITEMS,
            arrayOf(COL_ID, COL_CATEGORY, COL_PAYLOAD, COL_CREATED_AT, COL_UPDATED_AT),
            null,
            null,
            null,
            null,
            "$COL_UPDATED_AT DESC"
        ).use { cursor ->
            while (cursor.moveToNext()) {
                val id = cursor.getString(0)
                val catName = cursor.getString(1)
                val payload = cursor.getBlob(2)
                val createdAt = cursor.getLong(3)
                val updatedAt = cursor.getLong(4)

                val category = runCatching { VaultCategory.valueOf(catName) }
                    .getOrDefault(VaultCategory.NOTE)

                records.add(
                    EncryptedVaultRecord(
                        id = id,
                        category = category,
                        encryptedPayload = payload,
                        createdAtMs = createdAt,
                        updatedAtMs = updatedAt
                    )
                )
            }
        }
        return records
    }

    override fun upsert(record: EncryptedVaultRecord) {
        val values = ContentValues().apply {
            put(COL_ID, record.id)
            put(COL_CATEGORY, record.category.name)
            put(COL_PAYLOAD, record.encryptedPayload)
            put(COL_CREATED_AT, record.createdAtMs)
            put(COL_UPDATED_AT, record.updatedAtMs)
        }
        writableDatabase.insertWithOnConflict(
            TABLE_ITEMS,
            null,
            values,
            SQLiteDatabase.CONFLICT_REPLACE
        )
    }

    override fun deleteById(id: String): Boolean {
        val deleted = writableDatabase.delete(TABLE_ITEMS, "$COL_ID = ?", arrayOf(id))
        return deleted > 0
    }

    override fun count(): Int {
        readableDatabase.rawQuery("SELECT COUNT(*) FROM $TABLE_ITEMS", null).use { cursor ->
            return if (cursor.moveToFirst()) cursor.getInt(0) else 0
        }
    }
}
