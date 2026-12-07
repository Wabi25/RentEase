package com.wabi25.rentease.core.model

import java.time.LocalDate

data class Tenancy(
    val id: String,
    val propertyId: String,
    val unitId: String,
    val moveInDate: LocalDate,
    val moveOutDate: LocalDate?,
    val createdAtEpochMillis: Long,
    val updatedAtEpochMillis: Long,
) {
    fun statusOn(propertyLocalDate: LocalDate): TenancyStatus = when {
        propertyLocalDate.isBefore(moveInDate) -> TenancyStatus.UPCOMING
        moveOutDate != null && propertyLocalDate.isAfter(moveOutDate) -> TenancyStatus.PAST
        else -> TenancyStatus.CURRENT
    }
}

enum class TenancyStatus {
    UPCOMING,
    CURRENT,
    PAST,
}

data class TenancyTenantLink(
    val id: String,
    val tenancyId: String,
    val tenantId: String,
    val moveInDate: LocalDate,
    val moveOutDate: LocalDate?,
)

data class TenantRentShareVersion(
    val id: String,
    val tenancyTenantLinkId: String,
    val effectiveFromDate: LocalDate,
    val effectiveToDate: LocalDate?,
    val amountPerCycleMinor: Long,
)

data class TenancyDraft(
    val unitId: String,
    val moveInDate: LocalDate,
    val moveOutDate: LocalDate?,
)

data class TenancyTenantDraft(
    val tenantId: String,
    val moveInDate: LocalDate,
    val moveOutDate: LocalDate?,
    val rentSharePerCycleMinor: Long,
)
