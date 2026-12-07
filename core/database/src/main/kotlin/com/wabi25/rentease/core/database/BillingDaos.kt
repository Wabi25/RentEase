package com.wabi25.rentease.core.database

import androidx.room.Dao
import androidx.room.Insert
import androidx.room.OnConflictStrategy
import androidx.room.Query
import androidx.room.Update
import kotlinx.coroutines.flow.Flow

@Dao
interface RentScheduleDao {
    @Query("SELECT * FROM rent_schedule_versions WHERE tenancyId = :tenancyId ORDER BY effectiveFromDate")
    fun observeForTenancy(tenancyId: String): Flow<List<RentScheduleVersionEntity>>

    @Query("SELECT * FROM rent_schedule_versions WHERE tenancyId = :tenancyId ORDER BY effectiveFromDate")
    suspend fun getForTenancy(tenancyId: String): List<RentScheduleVersionEntity>

    @Query("SELECT * FROM rent_schedule_versions WHERE id = :scheduleId")
    suspend fun getById(scheduleId: String): RentScheduleVersionEntity?

    @Insert(onConflict = OnConflictStrategy.ABORT)
    suspend fun insert(schedule: RentScheduleVersionEntity)

    @Insert(onConflict = OnConflictStrategy.REPLACE)
    suspend fun upsert(schedule: RentScheduleVersionEntity)

    @Insert(onConflict = OnConflictStrategy.REPLACE)
    suspend fun upsertAll(schedules: List<RentScheduleVersionEntity>)

    @Update
    suspend fun update(schedule: RentScheduleVersionEntity)
}

@Dao
interface AdditionalChargeRuleDao {
    @Query(
        "SELECT * FROM additional_charge_rule_versions WHERE tenancyId = :tenancyId ORDER BY effectiveFromDate",
    )
    fun observeForTenancy(tenancyId: String): Flow<List<AdditionalChargeRuleEntity>>

    @Query(
        "SELECT * FROM additional_charge_rule_versions WHERE tenancyId = :tenancyId ORDER BY effectiveFromDate",
    )
    suspend fun getForTenancy(tenancyId: String): List<AdditionalChargeRuleEntity>

    @Query("SELECT * FROM additional_charge_rule_versions WHERE id = :ruleId")
    suspend fun getById(ruleId: String): AdditionalChargeRuleEntity?

    @Insert(onConflict = OnConflictStrategy.ABORT)
    suspend fun insert(rule: AdditionalChargeRuleEntity)

    @Insert(onConflict = OnConflictStrategy.REPLACE)
    suspend fun upsert(rule: AdditionalChargeRuleEntity)

    @Insert(onConflict = OnConflictStrategy.REPLACE)
    suspend fun upsertAll(rules: List<AdditionalChargeRuleEntity>)

    @Update
    suspend fun update(rule: AdditionalChargeRuleEntity)
}

@Dao
interface ChargeEntryDao {
    @Query("SELECT * FROM charge_entries WHERE propertyId = :propertyId ORDER BY dueDate DESC, createdAtEpochMillis DESC")
    fun observeForProperty(propertyId: String): Flow<List<ChargeEntryEntity>>

    @Query("SELECT * FROM charge_entries WHERE id = :chargeId")
    suspend fun getById(chargeId: String): ChargeEntryEntity?

    @Query("SELECT * FROM charge_entries WHERE propertyId = :propertyId")
    suspend fun getForProperty(propertyId: String): List<ChargeEntryEntity>

    @Query("SELECT * FROM charge_entries WHERE id = :chargeId")
    fun observeById(chargeId: String): Flow<ChargeEntryEntity?>

    @Query("SELECT MAX(dueDate) FROM charge_entries WHERE scheduleVersionId = :scheduleVersionId")
    suspend fun getLatestOccurrenceDate(scheduleVersionId: String): String?

    @Query("SELECT EXISTS(SELECT 1 FROM charge_entries WHERE occurrenceKey = :occurrenceKey)")
    suspend fun hasOccurrence(occurrenceKey: String): Boolean

    @Query("SELECT EXISTS(SELECT 1 FROM charge_entries WHERE originalChargeId = :chargeId AND kind = 'REVERSAL')")
    suspend fun hasReversal(chargeId: String): Boolean

    @Insert(onConflict = OnConflictStrategy.ABORT)
    suspend fun insert(charge: ChargeEntryEntity)

    @Insert(onConflict = OnConflictStrategy.REPLACE)
    suspend fun upsert(charge: ChargeEntryEntity)

    @Update
    suspend fun update(charge: ChargeEntryEntity)

    @Insert(onConflict = OnConflictStrategy.REPLACE)
    suspend fun upsertAll(charges: List<ChargeEntryEntity>)
}

@Dao
interface ChargeTenantAllocationDao {
    @Query(
        """
        SELECT allocations.* FROM charge_tenant_allocations AS allocations
        INNER JOIN charge_entries AS charges ON charges.id = allocations.chargeId
        WHERE charges.propertyId = :propertyId
        """,
    )
    fun observeForProperty(propertyId: String): Flow<List<ChargeTenantAllocationEntity>>

    @Query(
        """
        SELECT allocations.* FROM charge_tenant_allocations AS allocations
        INNER JOIN charge_entries AS charges ON charges.id = allocations.chargeId
        WHERE charges.propertyId = :propertyId
        """,
    )
    suspend fun getForProperty(propertyId: String): List<ChargeTenantAllocationEntity>

    @Query("SELECT * FROM charge_tenant_allocations WHERE chargeId = :chargeId")
    suspend fun getForCharge(chargeId: String): List<ChargeTenantAllocationEntity>

    @Query("DELETE FROM charge_tenant_allocations WHERE chargeId = :chargeId")
    suspend fun deleteForCharge(chargeId: String)

    @Query(
        "DELETE FROM charge_tenant_allocations WHERE chargeId = :chargeId AND tenantId = :tenantId",
    )
    suspend fun delete(chargeId: String, tenantId: String)

    @Insert(onConflict = OnConflictStrategy.ABORT)
    suspend fun insertAll(allocations: List<ChargeTenantAllocationEntity>)

    @Insert(onConflict = OnConflictStrategy.REPLACE)
    suspend fun upsertAll(allocations: List<ChargeTenantAllocationEntity>)
}
