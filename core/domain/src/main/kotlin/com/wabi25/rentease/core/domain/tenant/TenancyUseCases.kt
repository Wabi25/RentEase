package com.wabi25.rentease.core.domain.tenant

import com.wabi25.rentease.core.model.RentScheduleDraft
import com.wabi25.rentease.core.model.Tenancy
import com.wabi25.rentease.core.model.TenancyDraft
import com.wabi25.rentease.core.model.TenancyTenantDraft
import com.wabi25.rentease.core.domain.billing.validateRentScheduleDraft
import com.wabi25.rentease.core.domain.billing.validateTenancyDraft
import java.time.LocalDate
import javax.inject.Inject
import kotlinx.coroutines.flow.Flow

class ObserveTenanciesUseCase @Inject constructor(
    private val repository: TenancyRepository,
) {
    operator fun invoke(propertyId: String): Flow<List<Tenancy>> = repository.observeTenancies(propertyId)
}

class ObserveTenancyUseCase @Inject constructor(
    private val repository: TenancyRepository,
) {
    operator fun invoke(tenancyId: String): Flow<Tenancy?> = repository.observeTenancy(tenancyId)
}

class ObserveTenancyTenantLinksUseCase @Inject constructor(
    private val repository: TenancyRepository,
) {
    operator fun invoke(tenancyId: String) = repository.observeTenantLinks(tenancyId)
}

class ObserveRentShareVersionsUseCase @Inject constructor(
    private val repository: TenancyRepository,
) {
    operator fun invoke(tenancyId: String) = repository.observeRentShareVersions(tenancyId)
}

class ObserveRentSchedulesUseCase @Inject constructor(
    private val repository: TenancyRepository,
) {
    operator fun invoke(tenancyId: String) = repository.observeRentSchedules(tenancyId)
}

class CreateTenancyUseCase @Inject constructor(
    private val repository: TenancyRepository,
) {
    suspend operator fun invoke(
        actorUserId: String,
        propertyId: String,
        draft: TenancyDraft,
        participants: List<TenancyTenantDraft>,
        schedule: RentScheduleDraft,
    ): Tenancy {
        validateTenancyDraft(draft, participants, schedule)
        return repository.createTenancy(actorUserId, propertyId, draft, participants, schedule)
    }
}

class UpdateRentSharesUseCase @Inject constructor(
    private val repository: TenancyRepository,
) {
    suspend operator fun invoke(
        actorUserId: String,
        tenancyId: String,
        effectiveFromDate: LocalDate,
        sharesPerCycleMinor: Map<String, Long>,
    ) = repository.updateRentShares(actorUserId, tenancyId, effectiveFromDate, sharesPerCycleMinor)
}

class ReviseRentScheduleUseCase @Inject constructor(
    private val repository: TenancyRepository,
) {
    suspend operator fun invoke(
        actorUserId: String,
        tenancyId: String,
        draft: RentScheduleDraft,
        sharesPerCycleMinor: Map<String, Long>,
    ) {
        validateRentScheduleDraft(draft)
        require(sharesPerCycleMinor.values.all { it >= 0L }) {
            "Tenant rent shares cannot be negative."
        }
        require(sharesPerCycleMinor.values.sumUsingBigInteger() == draft.amountPerCycleMinor) {
            "Tenant rent shares must sum exactly to the scheduled rent."
        }
        repository.reviseRentSchedule(actorUserId, tenancyId, draft, sharesPerCycleMinor)
    }
}

class EndTenancyUseCase @Inject constructor(
    private val repository: TenancyRepository,
) {
    suspend operator fun invoke(actorUserId: String, tenancyId: String, moveOutDate: LocalDate) =
        repository.endTenancy(actorUserId, tenancyId, moveOutDate)
}

class UpdateTenantMoveOutDateUseCase @Inject constructor(
    private val repository: TenancyRepository,
) {
    suspend operator fun invoke(
        actorUserId: String,
        tenancyId: String,
        tenantId: String,
        moveOutDate: LocalDate?,
    ) = repository.updateTenantMoveOutDate(actorUserId, tenancyId, tenantId, moveOutDate)
}

private fun Collection<Long>.sumUsingBigInteger(): Long {
    val sum = fold(java.math.BigInteger.ZERO) { total, amount ->
        total.add(java.math.BigInteger.valueOf(amount))
    }
    return sum.longValueExact()
}
