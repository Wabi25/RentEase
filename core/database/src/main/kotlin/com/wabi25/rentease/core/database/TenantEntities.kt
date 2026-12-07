package com.wabi25.rentease.core.database

import androidx.room.Entity
import androidx.room.ForeignKey
import androidx.room.Index
import androidx.room.PrimaryKey

@Entity(
    tableName = "tenants",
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
data class TenantEntity(
    @PrimaryKey val id: String,
    val propertyId: String,
    val displayName: String,
    val email: String?,
    val phone: String?,
    val createdAtEpochMillis: Long,
    val updatedAtEpochMillis: Long,
)

@Entity(
    tableName = "tenancies",
    foreignKeys = [
        ForeignKey(
            entity = PropertyEntity::class,
            parentColumns = ["id"],
            childColumns = ["propertyId"],
            onDelete = ForeignKey.CASCADE,
        ),
        ForeignKey(
            entity = RentalUnitEntity::class,
            parentColumns = ["id"],
            childColumns = ["unitId"],
            onDelete = ForeignKey.RESTRICT,
        ),
    ],
    indices = [Index("propertyId"), Index("unitId")],
)
data class TenancyEntity(
    @PrimaryKey val id: String,
    val propertyId: String,
    val unitId: String,
    val moveInDate: String,
    val moveOutDate: String?,
    val createdAtEpochMillis: Long,
    val updatedAtEpochMillis: Long,
)

@Entity(
    tableName = "tenancy_tenant_links",
    foreignKeys = [
        ForeignKey(
            entity = TenancyEntity::class,
            parentColumns = ["id"],
            childColumns = ["tenancyId"],
            onDelete = ForeignKey.CASCADE,
        ),
        ForeignKey(
            entity = TenantEntity::class,
            parentColumns = ["id"],
            childColumns = ["tenantId"],
            onDelete = ForeignKey.RESTRICT,
        ),
    ],
    indices = [
        Index("tenancyId"),
        Index("tenantId"),
        Index(value = ["tenancyId", "tenantId"], unique = true),
    ],
)
data class TenancyTenantLinkEntity(
    @PrimaryKey val id: String,
    val tenancyId: String,
    val tenantId: String,
    val moveInDate: String,
    val moveOutDate: String?,
)

@Entity(
    tableName = "tenant_rent_share_versions",
    foreignKeys = [
        ForeignKey(
            entity = TenancyTenantLinkEntity::class,
            parentColumns = ["id"],
            childColumns = ["tenancyTenantLinkId"],
            onDelete = ForeignKey.CASCADE,
        ),
    ],
    indices = [
        Index("tenancyTenantLinkId"),
        Index(value = ["tenancyTenantLinkId", "effectiveFromDate"], unique = true),
    ],
)
data class TenantRentShareVersionEntity(
    @PrimaryKey val id: String,
    val tenancyTenantLinkId: String,
    val effectiveFromDate: String,
    val effectiveToDate: String?,
    val amountPerCycleMinor: Long,
)
