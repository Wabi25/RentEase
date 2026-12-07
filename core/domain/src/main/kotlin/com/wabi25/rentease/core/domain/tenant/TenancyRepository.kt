package com.wabi25.rentease.core.domain.tenant

import com.wabi25.rentease.core.model.RentScheduleDraft
import com.wabi25.rentease.core.model.RentScheduleVersion
import com.wabi25.rentease.core.model.Tenancy
import com.wabi25.rentease.core.model.TenancyDraft
import com.wabi25.rentease.core.model.TenancyTenantDraft
import com.wabi25.rentease.core.model.TenancyTenantLink
import com.wabi25.rentease.core.model.TenantRentShareVersion
import java.time.LocalDate
import kotlinx.coroutines.flow.Flow

interface TenancyRepository {
    fun observeTenancies(propertyId: String): Flow<List<Tenancy>>

    fun observeTenancy(tenancyId: String): Flow<Tenancy?>

    fun observeTenantLinks(tenancyId: String): Flow<List<TenancyTenantLink>>

    fun observeRentShareVersions(tenancyId: String): Flow<List<TenantRentShareVersion>>

    fun observeRentSchedules(tenancyId: String): Flow<List<RentScheduleVersion>>

    suspend fun createTenancy(
        actorUserId: String,
        propertyId: String,
        draft: TenancyDraft,
        participants: List<TenancyTenantDraft>,
        schedule: RentScheduleDraft,
    ): Tenancy

    suspend fun updateRentShares(
        actorUserId: String,
        tenancyId: String,
        effectiveFromDate: LocalDate,
        sharesPerCycleMinor: Map<String, Long>,
    )

    suspend fun reviseRentSchedule(
        actorUserId: String,
        tenancyId: String,
        draft: RentScheduleDraft,
        sharesPerCycleMinor: Map<String, Long>,
    )

    suspend fun endTenancy(actorUserId: String, tenancyId: String, moveOutDate: LocalDate)

    suspend fun updateTenantMoveOutDate(
        actorUserId: String,
        tenancyId: String,
        tenantId: String,
        moveOutDate: LocalDate?,
    )
}

class TenancyNotFoundException : IllegalStateException("Tenancy was not found.")

class TenantNotFoundException : IllegalStateException("Tenant was not found.")
