package com.wabi25.rentease.core.database

import androidx.room.Entity
import androidx.room.ForeignKey
import androidx.room.Index
import androidx.room.PrimaryKey

@Entity(
    tableName = "rent_schedule_versions",
    foreignKeys = [
        ForeignKey(
            entity = TenancyEntity::class,
            parentColumns = ["id"],
            childColumns = ["tenancyId"],
            onDelete = ForeignKey.CASCADE,
        ),
    ],
    indices = [
        Index("tenancyId"),
        Index("seriesId"),
        Index(value = ["seriesId", "effectiveFromDate"], unique = true),
    ],
)
data class RentScheduleVersionEntity(
    @PrimaryKey val id: String,
    val seriesId: String,
    val tenancyId: String,
    val amountPerCycleMinor: Long,
    val cadence: String,
    val firstDueDate: String,
    val firstPeriodStartDate: String,
    val firstPeriodEndDate: String,
    val effectiveFromDate: String,
    val effectiveToDate: String?,
    val createdAtEpochMillis: Long,
)

@Entity(
    tableName = "additional_charge_rule_versions",
    foreignKeys = [
        ForeignKey(
            entity = TenancyEntity::class,
            parentColumns = ["id"],
            childColumns = ["tenancyId"],
            onDelete = ForeignKey.CASCADE,
        ),
    ],
    indices = [
        Index("tenancyId"),
        Index("seriesId"),
        Index(value = ["seriesId", "effectiveFromDate"], unique = true),
    ],
)
data class AdditionalChargeRuleEntity(
    @PrimaryKey val id: String,
    val seriesId: String,
    val tenancyId: String,
    val description: String,
    val amountPerOccurrenceMinor: Long,
    val cadence: String,
    val firstDueDate: String,
    val effectiveFromDate: String,
    val effectiveToDate: String?,
    val createdAtEpochMillis: Long,
)

@Entity(
    tableName = "charge_entries",
    foreignKeys = [
        ForeignKey(
            entity = TenancyEntity::class,
            parentColumns = ["id"],
            childColumns = ["tenancyId"],
            onDelete = ForeignKey.RESTRICT,
        ),
    ],
    indices = [
        Index("propertyId"),
        Index("tenancyId"),
        Index("scheduleVersionId"),
        Index("originalChargeId"),
        Index(value = ["occurrenceKey"], unique = true),
    ],
)
data class ChargeEntryEntity(
    @PrimaryKey val id: String,
    val propertyId: String,
    val tenancyId: String,
    val scheduleVersionId: String?,
    val occurrenceKey: String?,
    val kind: String,
    val status: String,
    val description: String,
    val amountMinor: Long,
    val dueDate: String,
    val periodStartDate: String?,
    val periodEndDate: String?,
    val originalChargeId: String?,
    val correctionReason: String?,
    val createdAtEpochMillis: Long,
    val postedAtEpochMillis: Long?,
)

@Entity(
    tableName = "charge_tenant_allocations",
    primaryKeys = ["chargeId", "tenantId"],
    foreignKeys = [
        ForeignKey(
            entity = ChargeEntryEntity::class,
            parentColumns = ["id"],
            childColumns = ["chargeId"],
            onDelete = ForeignKey.CASCADE,
        ),
        ForeignKey(
            entity = TenantEntity::class,
            parentColumns = ["id"],
            childColumns = ["tenantId"],
            onDelete = ForeignKey.RESTRICT,
        ),
    ],
    indices = [Index("tenantId")],
)
data class ChargeTenantAllocationEntity(
    val chargeId: String,
    val tenantId: String,
    val amountMinor: Long,
)
