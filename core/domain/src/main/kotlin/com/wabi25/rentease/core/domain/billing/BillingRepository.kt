package com.wabi25.rentease.core.domain.billing

import com.wabi25.rentease.core.model.AdditionalChargeRule
import com.wabi25.rentease.core.model.AdditionalChargeRuleDraft
import com.wabi25.rentease.core.model.ChargeAllocation
import com.wabi25.rentease.core.model.ChargeEntry
import com.wabi25.rentease.core.model.DraftCharge
import com.wabi25.rentease.core.model.TenantChargeBalance
import java.time.LocalDate
import kotlinx.coroutines.flow.Flow

interface BillingRepository {
    fun observeAdditionalChargeRules(tenancyId: String): Flow<List<AdditionalChargeRule>>

    fun observeCharges(propertyId: String): Flow<List<DraftCharge>>

    fun observeTenantChargeBalances(propertyId: String): Flow<List<TenantChargeBalance>>

    suspend fun createAdditionalChargeRule(
        actorUserId: String,
        tenancyId: String,
        draft: AdditionalChargeRuleDraft,
    ): AdditionalChargeRule

    suspend fun reviseAdditionalChargeRule(
        actorUserId: String,
        ruleId: String,
        draft: AdditionalChargeRuleDraft,
    ): AdditionalChargeRule

    suspend fun pauseAdditionalChargeRule(actorUserId: String, ruleId: String, effectiveDate: LocalDate)

    suspend fun updateDraftCharge(
        actorUserId: String,
        chargeId: String,
        description: String,
        amountMinor: Long,
        allocations: List<ChargeAllocation>,
    ): ChargeEntry

    suspend fun postDraftCharge(actorUserId: String, chargeId: String): ChargeEntry

    suspend fun reversePostedCharge(actorUserId: String, chargeId: String, reason: String): ChargeEntry

    suspend fun createAdjustment(
        actorUserId: String,
        chargeId: String,
        amountMinor: Long,
        reason: String,
        allocations: List<ChargeAllocation>,
    ): ChargeEntry

    suspend fun generateDueDrafts(userId: String, leadDays: Long = 0): Int
}

class ChargeNotFoundException : IllegalStateException("Charge was not found.")

class ChargeAlreadyPostedException : IllegalStateException("Posted charges cannot be edited.")

class ChargeNotPostableException(message: String) : IllegalStateException(message)

class ChargeAlreadyReversedException : IllegalStateException("This charge has already been reversed.")

class ChargeRuleNotFoundException : IllegalStateException("Charge rule was not found.")
