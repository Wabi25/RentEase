package com.wabi25.rentease.core.database

import androidx.room.Dao
import androidx.room.Insert
import androidx.room.OnConflictStrategy
import androidx.room.Query
import kotlinx.coroutines.flow.Flow

@Dao
interface InvoiceDao {
    @Query(
        "SELECT * FROM invoices WHERE propertyId = :propertyId AND tenancyId = :tenancyId " +
            "AND deleted = 0 ORDER BY dueDate DESC, createdAtEpochMillis DESC",
    )
    fun observeForTenancy(propertyId: String, tenancyId: String): Flow<List<InvoiceEntity>>

    @Query("SELECT * FROM invoices WHERE propertyId = :propertyId AND deleted = 0")
    suspend fun getForProperty(propertyId: String): List<InvoiceEntity>

    @Query("SELECT * FROM invoices WHERE id = :invoiceId")
    suspend fun getById(invoiceId: String): InvoiceEntity?

    @Query("SELECT * FROM invoices WHERE propertyId = :propertyId")
    suspend fun getAllForProperty(propertyId: String): List<InvoiceEntity>

    @Query("SELECT * FROM invoices WHERE generationKey = :generationKey AND deleted = 0 LIMIT 1")
    suspend fun getByGenerationKey(generationKey: String): InvoiceEntity?

    @Insert(onConflict = OnConflictStrategy.REPLACE)
    suspend fun upsert(invoice: InvoiceEntity)

    @Insert(onConflict = OnConflictStrategy.REPLACE)
    suspend fun upsertAll(invoices: List<InvoiceEntity>)
}

@Dao
interface InvoiceLineDao {
    @Query("SELECT * FROM invoice_lines WHERE invoiceId = :invoiceId ORDER BY id")
    fun observeForInvoice(invoiceId: String): Flow<List<InvoiceLineEntity>>

    @Query("SELECT * FROM invoice_lines WHERE invoiceId = :invoiceId")
    suspend fun getForInvoice(invoiceId: String): List<InvoiceLineEntity>

    @Query("SELECT * FROM invoice_lines WHERE invoiceId IN (:invoiceIds)")
    suspend fun getForInvoices(invoiceIds: List<String>): List<InvoiceLineEntity>

    @Query(
        """
        SELECT invoice_lines.* FROM invoice_lines
        INNER JOIN invoices ON invoices.id = invoice_lines.invoiceId
        WHERE invoices.propertyId = :propertyId
          AND invoices.status IN ('DRAFT', 'ISSUED')
          AND invoices.deleted = 0
          AND invoice_lines.deleted = 0
        """,
    )
    suspend fun getActiveForProperty(propertyId: String): List<InvoiceLineEntity>

    @Query(
        """
        SELECT invoice_lines.* FROM invoice_lines
        INNER JOIN invoices ON invoices.id = invoice_lines.invoiceId
        WHERE invoices.propertyId = :propertyId
          AND invoices.status IN ('DRAFT', 'ISSUED')
          AND invoices.deleted = 0
          AND invoice_lines.deleted = 0
        """,
    )
    fun observeActiveForProperty(propertyId: String): Flow<List<InvoiceLineEntity>>

    @Insert(onConflict = OnConflictStrategy.REPLACE)
    suspend fun upsertAll(lines: List<InvoiceLineEntity>)
}

@Dao
interface InvoiceSettingsDao {
    @Query("SELECT * FROM invoice_settings WHERE propertyId = :propertyId")
    fun observe(propertyId: String): Flow<InvoiceSettingsEntity?>

    @Query("SELECT * FROM invoice_settings WHERE propertyId = :propertyId")
    suspend fun get(propertyId: String): InvoiceSettingsEntity?

    @Insert(onConflict = OnConflictStrategy.REPLACE)
    suspend fun upsert(settings: InvoiceSettingsEntity)
}

@Dao
interface InvoiceSyncCursorDao {
    @Query("SELECT * FROM invoice_sync_cursors WHERE propertyId = :propertyId")
    suspend fun get(propertyId: String): InvoiceSyncCursorEntity?

    @Insert(onConflict = OnConflictStrategy.REPLACE)
    suspend fun upsert(cursor: InvoiceSyncCursorEntity)
}

@Dao
interface InvoiceAssetDao {
    @Query("SELECT * FROM invoice_assets WHERE propertyId = :propertyId AND assetId = :assetId")
    suspend fun get(propertyId: String, assetId: String): InvoiceAssetEntity?

    @Insert(onConflict = OnConflictStrategy.REPLACE)
    suspend fun upsert(asset: InvoiceAssetEntity)
}
