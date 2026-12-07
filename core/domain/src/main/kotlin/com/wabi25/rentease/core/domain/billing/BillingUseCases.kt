package com.wabi25.rentease.core.domain.billing

import com.wabi25.rentease.core.model.AdditionalChargeRule
import com.wabi25.rentease.core.model.AdditionalChargeRuleDraft
import com.wabi25.rentease.core.model.ChargeAllocation
import com.wabi25.rentease.core.model.ChargeEntry
import com.wabi25.rentease.core.model.TenantChargeBalance
import java.time.LocalDate
import javax.inject.Inject
import kotlinx.coroutines.flow.Flow

class ObserveAdditionalChargeRulesUseCase @Inject constructor(
    private val repository: BillingRepository,
) {
    operator fun invoke(tenancyId: String): Flow<List<AdditionalChargeRule>> =
        repository.observeAdditionalChargeRules(tenancyId)
}

class ObserveChargesUseCase @Inject constructor(
    private val repository: BillingRepository,
) {
    operator fun invoke(propertyId: String) = repository.observeCharges(propertyId)
}

class ObserveTenantChargeBalancesUseCase @Inject constructor(
    private val repository: BillingRepository,
) {
    operator fun invoke(propertyId: String): Flow<List<TenantChargeBalance>> =
        repository.observeTenantChargeBalances(propertyId)
}

class CreateAdditionalChargeRuleUseCase @Inject constructor(
    private val repository: BillingRepository,
) {
    suspend operator fun invoke(
        actorUserId: String,
        tenancyId: String,
        draft: AdditionalChargeRuleDraft,
    ): AdditionalChargeRule {
        validateAdditionalChargeDraft(draft)
        return repository.createAdditionalChargeRule(actorUserId, tenancyId, draft)
    }
}

class ReviseAdditionalChargeRuleUseCase @Inject constructor(
    private val repository: BillingRepository,
) {
    suspend operator fun invoke(
        actorUserId: String,
        ruleId: String,
        draft: AdditionalChargeRuleDraft,
    ): AdditionalChargeRule {
        validateAdditionalChargeDraft(draft)
        return repository.reviseAdditionalChargeRule(actorUserId, ruleId, draft)
    }
}

class PauseAdditionalChargeRuleUseCase @Inject constructor(
    private val repository: BillingRepository,
) {
    suspend operator fun invoke(actorUserId: String, ruleId: String, effectiveDate: LocalDate) =
        repository.pauseAdditionalChargeRule(actorUserId, ruleId, effectiveDate)
}

class UpdateDraftChargeUseCase @Inject constructor(
    private val repository: BillingRepository,
) {
    suspend operator fun invoke(
        actorUserId: String,
        chargeId: String,
        description: String,
        amountMinor: Long,
        allocations: List<ChargeAllocation>,
    ): ChargeEntry {
        require(description.isNotBlank()) { "Charge description is required." }
        require(amountMinor > 0L) { "Charge amount must be greater than zero." }
        require(allocations.all { it.amountMinor >= 0L }) {
            "Draft allocations cannot be negative."
        }
        return repository.updateDraftCharge(
            actorUserId,
            chargeId,
            description.trim(),
            amountMinor,
            allocations,
        )
    }
}

class PostDraftChargeUseCase @Inject constructor(
    private val repository: BillingRepository,
) {
    suspend operator fun invoke(actorUserId: String, chargeId: String): ChargeEntry =
        repository.postDraftCharge(actorUserId, chargeId)
}

class ReversePostedChargeUseCase @Inject constructor(
    private val repository: BillingRepository,
) {
    suspend operator fun invoke(actorUserId: String, chargeId: String, reason: String): ChargeEntry {
        require(reason.isNotBlank()) { "A reason is required to reverse a posted charge." }
        return repository.reversePostedCharge(actorUserId, chargeId, reason.trim())
    }
}

class CreateAdjustmentUseCase @Inject constructor(
    private val repository: BillingRepository,
) {
    suspend operator fun invoke(
        actorUserId: String,
        chargeId: String,
        amountMinor: Long,
        reason: String,
        allocations: List<ChargeAllocation>,
    ): ChargeEntry {
        require(amountMinor != 0L) { "Adjustment must change the posted balance." }
        require(reason.isNotBlank()) { "A reason is required for an adjustment." }
        validateAllocations(amountMinor, allocations)
        return repository.createAdjustment(
            actorUserId,
            chargeId,
            amountMinor,
            reason.trim(),
            allocations,
        )
    }
}

class GenerateDueChargeDraftsUseCase @Inject constructor(
    private val repository: BillingRepository,
) {
    suspend operator fun invoke(userId: String, leadDays: Long = 0): Int =
        repository.generateDueDrafts(userId, leadDays)
}
