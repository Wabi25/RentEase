package com.wabi25.rentease.core.database

import androidx.room.Entity
import androidx.room.ForeignKey
import androidx.room.Index
import androidx.room.PrimaryKey

@Entity(
    tableName = "invoices",
    foreignKeys = [
        ForeignKey(
            entity = PropertyEntity::class,
            parentColumns = ["id"],
            childColumns = ["propertyId"],
            onDelete = ForeignKey.CASCADE,
        ),
        ForeignKey(
            entity = TenancyEntity::class,
            parentColumns = ["id"],
            childColumns = ["tenancyId"],
            onDelete = ForeignKey.RESTRICT,
        ),
        ForeignKey(
            entity = TenantEntity::class,
            parentColumns = ["id"],
            childColumns = ["tenantId"],
            onDelete = ForeignKey.RESTRICT,
        ),
    ],
    indices = [
        Index("propertyId"),
        Index("tenancyId"),
        Index("tenantId"),
        Index(value = ["propertyId", "invoiceNumber"], unique = true),
        Index(value = ["propertyId", "generationKey"]),
    ],
)
data class InvoiceEntity(
    @PrimaryKey val id: String,
    val propertyId: String,
    val tenancyId: String,
    val tenantId: String,
    val invoiceNumber: String?,
    val status: String,
    val issueDate: String,
    val dueDate: String,
    val coveredStartDate: String,
    val coveredEndDate: String,
    val totalAmountMinor: Long,
    val settingsJson: String,
    val voidReason: String?,
    val replacementInvoiceId: String?,
    val generationKey: String?,
    val createdAtEpochMillis: Long,
    val updatedAtEpochMillis: Long,
    val deleted: Boolean,
)

@Entity(
    tableName = "invoice_lines",
    foreignKeys = [
        ForeignKey(
            entity = InvoiceEntity::class,
            parentColumns = ["id"],
            childColumns = ["invoiceId"],
            onDelete = ForeignKey.CASCADE,
        ),
        ForeignKey(
            entity = ChargeEntryEntity::class,
            parentColumns = ["id"],
            childColumns = ["chargeId"],
            onDelete = ForeignKey.RESTRICT,
        ),
        ForeignKey(
            entity = TenantEntity::class,
            parentColumns = ["id"],
            childColumns = ["tenantId"],
            onDelete = ForeignKey.RESTRICT,
        ),
    ],
    indices = [Index("invoiceId"), Index("chargeId"), Index("tenantId")],
)
data class InvoiceLineEntity(
    @PrimaryKey val id: String,
    val invoiceId: String,
    val chargeId: String,
    val tenantId: String,
    val amountMinor: Long,
    val description: String,
    val updatedAtEpochMillis: Long,
    val deleted: Boolean,
)

@Entity(
    tableName = "invoice_settings",
    foreignKeys = [
        ForeignKey(
            entity = PropertyEntity::class,
            parentColumns = ["id"],
            childColumns = ["propertyId"],
            onDelete = ForeignKey.CASCADE,
        ),
    ],
)
data class InvoiceSettingsEntity(
    @PrimaryKey val propertyId: String,
    val settingsJson: String,
    val updatedAtEpochMillis: Long,
)

@Entity(
    tableName = "invoice_sync_cursors",
    foreignKeys = [
        ForeignKey(
            entity = PropertyEntity::class,
            parentColumns = ["id"],
            childColumns = ["propertyId"],
            onDelete = ForeignKey.CASCADE,
        ),
    ],
)
data class InvoiceSyncCursorEntity(
    @PrimaryKey val propertyId: String,
    val updatedAtEpochMillis: Long,
)

@Entity(
    tableName = "invoice_assets",
    primaryKeys = ["propertyId", "assetId"],
    foreignKeys = [
        ForeignKey(
            entity = PropertyEntity::class,
            parentColumns = ["id"],
            childColumns = ["propertyId"],
            onDelete = ForeignKey.CASCADE,
        ),
    ],
    indices = [Index("propertyId")],
)
data class InvoiceAssetEntity(
    val propertyId: String,
    val assetId: String,
    val mimeType: String,
    val bytes: ByteArray,
)
