package com.wabi25.rentease.core.model

import java.time.LocalDate

enum class BillingCadence {
    WEEKLY,
    BIWEEKLY,
    MONTHLY,
    QUARTERLY,
    YEARLY,
    ONE_OFF,
}

data class RentScheduleVersion(
    val id: String,
    val seriesId: String,
    val tenancyId: String,
    val amountPerCycleMinor: Long,
    val cadence: BillingCadence,
    val firstDueDate: LocalDate,
    val firstPeriodStartDate: LocalDate,
    val firstPeriodEndDate: LocalDate,
    val effectiveFromDate: LocalDate,
    val effectiveToDate: LocalDate?,
    val createdAtEpochMillis: Long,
)

data class RentScheduleDraft(
    val amountPerCycleMinor: Long,
    val cadence: BillingCadence,
    val firstDueDate: LocalDate,
    val firstPeriodStartDate: LocalDate,
    val firstPeriodEndDate: LocalDate,
    val effectiveFromDate: LocalDate,
)

data class AdditionalChargeRule(
    val id: String,
    val seriesId: String,
    val tenancyId: String,
    val description: String,
    val amountPerOccurrenceMinor: Long,
    val cadence: BillingCadence,
    val firstDueDate: LocalDate,
    val effectiveFromDate: LocalDate,
    val effectiveToDate: LocalDate?,
    val createdAtEpochMillis: Long,
)

data class AdditionalChargeRuleDraft(
    val description: String,
    val amountPerOccurrenceMinor: Long,
    val cadence: BillingCadence,
    val firstDueDate: LocalDate,
    val effectiveFromDate: LocalDate,
)

enum class ChargeKind {
    RENT,
    ADDITIONAL,
    ADJUSTMENT,
    REVERSAL,
}

enum class ChargeStatus {
    DRAFT,
    POSTED,
}

data class ChargeEntry(
    val id: String,
    val propertyId: String,
    val tenancyId: String,
    val scheduleVersionId: String?,
    val occurrenceKey: String?,
    val kind: ChargeKind,
    val status: ChargeStatus,
    val description: String,
    val amountMinor: Long,
    val dueDate: LocalDate,
    val periodStartDate: LocalDate?,
    val periodEndDate: LocalDate?,
    val originalChargeId: String?,
    val correctionReason: String?,
    val createdAtEpochMillis: Long,
    val postedAtEpochMillis: Long?,
)

data class ChargeAllocation(
    val chargeId: String,
    val tenantId: String,
    val amountMinor: Long,
)

data class DraftCharge(
    val charge: ChargeEntry,
    val allocations: List<ChargeAllocation>,
)

data class TenantChargeBalance(
    val tenantId: String,
    val postedChargesMinor: Long,
)
