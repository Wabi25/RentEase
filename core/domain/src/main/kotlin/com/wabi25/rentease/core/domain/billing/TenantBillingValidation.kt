package com.wabi25.rentease.core.domain.billing

import com.wabi25.rentease.core.model.AdditionalChargeRuleDraft
import com.wabi25.rentease.core.model.BillingCadence
import com.wabi25.rentease.core.model.RentScheduleDraft
import com.wabi25.rentease.core.model.TenantDraft
import com.wabi25.rentease.core.model.TenancyDraft
import com.wabi25.rentease.core.model.TenancyTenantDraft
import java.math.BigInteger

fun normalizeTenantDraft(draft: TenantDraft): TenantDraft {
    val normalized = draft.copy(
        displayName = draft.displayName.trim(),
        email = draft.email.normalizedOptional()?.lowercase(),
        phone = draft.phone.normalizedOptional(),
    )
    require(normalized.displayName.isNotEmpty()) { "Tenant name is required." }
    val email = normalized.email
    require(email == null || EMAIL_PATTERN.matches(email)) {
        "Enter a valid email address."
    }
    return normalized
}

fun validateTenancyDraft(
    tenancy: TenancyDraft,
    participants: List<TenancyTenantDraft>,
    schedule: RentScheduleDraft,
) {
    require(tenancy.moveOutDate?.isBefore(tenancy.moveInDate) != true) {
        "Move-out date cannot be before move-in."
    }
    require(participants.isNotEmpty()) { "A tenancy must have at least one tenant." }
    require(participants.map(TenancyTenantDraft::tenantId).distinct().size == participants.size) {
        "A tenant can appear only once in a tenancy."
    }
    participants.forEach { participant ->
        require(participant.moveOutDate?.isBefore(participant.moveInDate) != true) {
            "Tenant move-out date cannot be before move-in."
        }
        require(tenancy.moveOutDate == null ||
            !participant.moveInDate.isAfter(tenancy.moveOutDate)
        ) {
            "A tenant cannot move in after the tenancy ends."
        }
        require(!participant.moveInDate.isBefore(tenancy.moveInDate)) {
            "A tenant cannot move in before the tenancy begins."
        }
        require(tenancy.moveOutDate == null ||
            participant.moveOutDate?.isAfter(tenancy.moveOutDate) != true
        ) {
            "A tenant cannot move out after the tenancy ends."
        }
        require(participant.rentSharePerCycleMinor >= 0L) {
            "Tenant rent share cannot be negative."
        }
    }
    validateRentScheduleDraft(schedule)
    val sharesTotal = participants.fold(BigInteger.ZERO) { total, participant ->
        total.add(BigInteger.valueOf(participant.rentSharePerCycleMinor))
    }
    require(sharesTotal == BigInteger.valueOf(schedule.amountPerCycleMinor)) {
        "Tenant rent shares must sum exactly to the scheduled rent."
    }
}

fun validateRentScheduleDraft(draft: RentScheduleDraft) {
    require(draft.amountPerCycleMinor > 0L) { "Rent must be greater than zero." }
    require(draft.cadence != BillingCadence.ONE_OFF) { "Rent must use a recurring cadence." }
    require(!draft.effectiveFromDate.isAfter(draft.firstDueDate)) {
        "The first due date cannot be before the schedule's effective date."
    }
    require(!draft.effectiveFromDate.isAfter(draft.firstPeriodStartDate)) {
        "The first rent period cannot begin before its schedule takes effect."
    }
    require(!draft.firstPeriodStartDate.isAfter(draft.firstPeriodEndDate)) {
        "First rent period end cannot precede its start."
    }
    require(draft.firstPeriodEndDate == firstPeriodEndDate(draft.firstDueDate, draft.cadence)) {
        "The first rent period must end the day before the second scheduled due date."
    }
}

fun validateAdditionalChargeDraft(draft: AdditionalChargeRuleDraft) {
    require(draft.description.isNotBlank()) { "Charge description is required." }
    require(draft.amountPerOccurrenceMinor > 0L) { "Charge amount must be greater than zero." }
    if (draft.cadence == BillingCadence.ONE_OFF) {
        require(draft.firstDueDate == draft.effectiveFromDate) {
            "A one-off charge is effective on its due date."
        }
    } else {
        require(!draft.effectiveFromDate.isAfter(draft.firstDueDate)) {
            "First due date cannot precede the charge rule's effective date."
        }
    }
}

private fun String?.normalizedOptional(): String? = this?.trim()?.takeIf(String::isNotEmpty)

private val EMAIL_PATTERN = Regex("^[^\\s@]+@[^\\s@]+\\.[^\\s@]+$")
