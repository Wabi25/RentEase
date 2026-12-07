package com.wabi25.rentease.core.database

import androidx.room.Dao
import androidx.room.Insert
import androidx.room.OnConflictStrategy
import androidx.room.Query
import kotlinx.coroutines.flow.Flow

@Dao
interface PropertyDao {
    @Query(
        """
        SELECT p.* FROM properties AS p
        INNER JOIN property_members AS m ON m.propertyId = p.id
        WHERE m.userId = :userId AND p.archivedAtEpochMillis IS NULL
        ORDER BY p.name COLLATE NOCASE
        """,
    )
    fun observeActiveForUser(userId: String): Flow<List<PropertyEntity>>

    @Query(
        """
        SELECT p.* FROM properties AS p
        INNER JOIN property_members AS m ON m.propertyId = p.id
        WHERE m.userId = :userId
        ORDER BY p.name COLLATE NOCASE
        """,
    )
    suspend fun getAllForUser(userId: String): List<PropertyEntity>

    @Query(
        """
        SELECT p.* FROM properties AS p
        INNER JOIN property_members AS m ON m.propertyId = p.id
        WHERE m.userId = :userId AND p.archivedAtEpochMillis IS NOT NULL
        ORDER BY p.name COLLATE NOCASE
        """,
    )
    fun observeArchivedForUser(userId: String): Flow<List<PropertyEntity>>

    @Query("SELECT * FROM properties WHERE id = :propertyId")
    fun observeById(propertyId: String): Flow<PropertyEntity?>

    @Query("SELECT * FROM properties WHERE id = :propertyId")
    suspend fun getById(propertyId: String): PropertyEntity?

    @Insert(onConflict = OnConflictStrategy.REPLACE)
    suspend fun upsert(property: PropertyEntity)

    @Insert(onConflict = OnConflictStrategy.REPLACE)
    suspend fun upsertAll(properties: List<PropertyEntity>)
}

@Dao
interface PropertyMemberDao {
    @Query("SELECT * FROM property_members WHERE propertyId = :propertyId ORDER BY userId")
    fun observeForProperty(propertyId: String): Flow<List<PropertyMemberEntity>>

    @Query("SELECT * FROM property_members WHERE propertyId = :propertyId AND userId = :userId")
    suspend fun get(propertyId: String, userId: String): PropertyMemberEntity?

    @Query("SELECT * FROM property_members WHERE userId = :userId")
    suspend fun getForUser(userId: String): List<PropertyMemberEntity>

    @Query("DELETE FROM property_members WHERE userId = :userId")
    suspend fun deleteForUser(userId: String)

    @Insert(onConflict = OnConflictStrategy.REPLACE)
    suspend fun upsert(member: PropertyMemberEntity)

    @Insert(onConflict = OnConflictStrategy.REPLACE)
    suspend fun upsertAll(members: List<PropertyMemberEntity>)
}

@Dao
interface RentalUnitDao {
    @Query("SELECT * FROM rental_units WHERE propertyId = :propertyId ORDER BY name COLLATE NOCASE")
    fun observeForProperty(propertyId: String): Flow<List<RentalUnitEntity>>

    @Query("SELECT * FROM rental_units WHERE id = :unitId")
    suspend fun getById(unitId: String): RentalUnitEntity?

    @Query("SELECT * FROM rental_units WHERE propertyId = :propertyId")
    suspend fun getForProperty(propertyId: String): List<RentalUnitEntity>

    @Insert(onConflict = OnConflictStrategy.REPLACE)
    suspend fun upsert(unit: RentalUnitEntity)

    @Insert(onConflict = OnConflictStrategy.REPLACE)
    suspend fun upsertAll(units: List<RentalUnitEntity>)
}

@Dao
interface SyncOutboxDao {
    @Query("SELECT * FROM sync_outbox WHERE ownerUserId = :userId ORDER BY sequence LIMIT :limit")
    suspend fun getPending(userId: String, limit: Int = 100): List<SyncOutboxEntity>

    @Query(
        """
        SELECT * FROM sync_outbox
        WHERE ownerUserId = :userId
          AND resourcePath LIKE 'properties/%'
          AND instr(substr(resourcePath, 12), '/') = 0
        ORDER BY sequence
        LIMIT :limit
        """,
    )
    suspend fun getPendingProperties(userId: String, limit: Int = 100): List<SyncOutboxEntity>

    @Query(
        """
        SELECT * FROM sync_outbox
        WHERE ownerUserId = :userId
          AND (
            resourcePath LIKE 'properties/%/units/%'
            OR resourcePath LIKE 'properties/%/tenants/%'
            OR resourcePath LIKE 'properties/%/tenancies/%'
            OR resourcePath LIKE 'properties/%/tenancyTenantLinks/%'
            OR resourcePath LIKE 'properties/%/tenantRentShareVersions/%'
            OR resourcePath LIKE 'properties/%/rentScheduleVersions/%'
            OR resourcePath LIKE 'properties/%/additionalChargeRuleVersions/%'
            OR resourcePath LIKE 'properties/%/chargeEntries/%'
            OR resourcePath LIKE 'properties/%/chargeTenantAllocations/%'
          )
        ORDER BY sequence
        LIMIT :limit
        """,
    )
    suspend fun getPendingTenantBilling(userId: String, limit: Int = 100): List<SyncOutboxEntity>

    @Query(
        """
        SELECT * FROM sync_outbox
        WHERE ownerUserId = :userId
          AND (
            resourcePath LIKE 'properties/%/invoices/%'
            OR resourcePath LIKE 'properties/%/invoiceSettings/%'
          )
        ORDER BY sequence
        LIMIT :limit
        """,
    )
    suspend fun getPendingInvoices(userId: String, limit: Int = 100): List<SyncOutboxEntity>

    @Query(
        """
        SELECT * FROM sync_outbox
        WHERE ownerUserId = :userId
          AND resourcePath LIKE 'properties/%/tenantProofUploads/%'
        ORDER BY sequence
        LIMIT :limit
        """,
    )
    suspend fun getPendingTenantProofUploads(userId: String, limit: Int = 100): List<SyncOutboxEntity>

    @Query(
        """
        SELECT * FROM sync_outbox
        WHERE ownerUserId = :userId
          AND resourcePath LIKE 'users/%/propertyMembers/%'
        ORDER BY sequence
        LIMIT :limit
        """,
    )
    suspend fun getPendingPropertyMembers(userId: String, limit: Int = 100): List<SyncOutboxEntity>

    @Insert
    suspend fun enqueue(entry: SyncOutboxEntity)

    @Insert
    suspend fun enqueueAll(entries: List<SyncOutboxEntity>)

    @Query("DELETE FROM sync_outbox WHERE sequence = :sequence")
    suspend fun delete(sequence: Long)

    @Query("SELECT EXISTS(SELECT 1 FROM sync_outbox WHERE resourcePath = :resourcePath)")
    suspend fun hasPending(resourcePath: String): Boolean

    @Query("DELETE FROM sync_outbox WHERE resourcePath = :resourcePath")
    suspend fun deleteForResource(resourcePath: String)

}
