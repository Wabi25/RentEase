package com.wabi25.rentease.core.database

import androidx.room.Entity
import androidx.room.ForeignKey
import androidx.room.Index
import androidx.room.PrimaryKey
import java.util.UUID

@Entity(tableName = "properties")
data class PropertyEntity(
    @PrimaryKey val id: String,
    val name: String,
    val street: String?,
    val city: String?,
    val region: String?,
    val postalCode: String?,
    val currencyCode: String,
    val timeZoneId: String,
    val archivedAtEpochMillis: Long?,
    val createdAtEpochMillis: Long,
    val updatedAtEpochMillis: Long,
)

@Entity(
    tableName = "property_members",
    primaryKeys = ["propertyId", "userId"],
    foreignKeys = [
        ForeignKey(
            entity = PropertyEntity::class,
            parentColumns = ["id"],
            childColumns = ["propertyId"],
            onDelete = ForeignKey.CASCADE,
        ),
    ],
    indices = [Index("userId")],
)
data class PropertyMemberEntity(
    val propertyId: String,
    val userId: String,
    val role: String,
    val createdAtEpochMillis: Long,
)

@Entity(
    tableName = "rental_units",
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
data class RentalUnitEntity(
    @PrimaryKey val id: String,
    val propertyId: String,
    val name: String,
    val monthlyDefaultRentMinor: Long?,
    val createdAtEpochMillis: Long,
    val updatedAtEpochMillis: Long,
)

@Entity(
    tableName = "sync_outbox",
    indices = [Index(value = ["clientRequestId"], unique = true)],
)
data class SyncOutboxEntity(
    @PrimaryKey(autoGenerate = true) val sequence: Long = 0,
    val ownerUserId: String,
    val resourcePath: String,
    val payloadJson: String,
    val clientRequestId: String = UUID.randomUUID().toString(),
    val createdAtEpochMillis: Long,
)
