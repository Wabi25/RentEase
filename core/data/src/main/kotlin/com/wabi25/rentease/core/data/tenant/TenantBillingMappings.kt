package com.wabi25.rentease.core.data.tenant

import com.wabi25.rentease.core.database.AdditionalChargeRuleEntity
import com.wabi25.rentease.core.database.ChargeEntryEntity
import com.wabi25.rentease.core.database.ChargeTenantAllocationEntity
import com.wabi25.rentease.core.database.RentScheduleVersionEntity
import com.wabi25.rentease.core.database.SyncOutboxEntity
import com.wabi25.rentease.core.database.TenantEntity
import com.wabi25.rentease.core.database.TenantRentShareVersionEntity
import com.wabi25.rentease.core.database.TenancyEntity
import com.wabi25.rentease.core.database.TenancyTenantLinkEntity
import com.wabi25.rentease.core.model.AdditionalChargeRule
import com.wabi25.rentease.core.model.BillingCadence
import com.wabi25.rentease.core.model.ChargeAllocation
import com.wabi25.rentease.core.model.ChargeEntry
import com.wabi25.rentease.core.model.ChargeKind
import com.wabi25.rentease.core.model.ChargeStatus
import com.wabi25.rentease.core.model.RentScheduleVersion
import com.wabi25.rentease.core.model.Tenant
import com.wabi25.rentease.core.model.TenantRentShareVersion
import com.wabi25.rentease.core.model.Tenancy
import com.wabi25.rentease.core.model.TenancyTenantLink
import java.time.LocalDate
import org.json.JSONObject

internal fun TenantEntity.toModel() = Tenant(
    id = id,
    propertyId = propertyId,
    displayName = displayName,
    email = email,
    phone = phone,
    createdAtEpochMillis = createdAtEpochMillis,
    updatedAtEpochMillis = updatedAtEpochMillis,
)

internal fun Tenant.toEntity() = TenantEntity(
    id = id,
    propertyId = propertyId,
    displayName = displayName,
    email = email,
    phone = phone,
    createdAtEpochMillis = createdAtEpochMillis,
    updatedAtEpochMillis = updatedAtEpochMillis,
)

internal fun TenancyEntity.toModel() = Tenancy(
    id = id,
    propertyId = propertyId,
    unitId = unitId,
    moveInDate = LocalDate.parse(moveInDate),
    moveOutDate = moveOutDate?.let(LocalDate::parse),
    createdAtEpochMillis = createdAtEpochMillis,
    updatedAtEpochMillis = updatedAtEpochMillis,
)

internal fun Tenancy.toEntity() = TenancyEntity(
    id = id,
    propertyId = propertyId,
    unitId = unitId,
    moveInDate = moveInDate.toString(),
    moveOutDate = moveOutDate?.toString(),
    createdAtEpochMillis = createdAtEpochMillis,
    updatedAtEpochMillis = updatedAtEpochMillis,
)

internal fun TenancyTenantLinkEntity.toModel() = TenancyTenantLink(
    id = id,
    tenancyId = tenancyId,
    tenantId = tenantId,
    moveInDate = LocalDate.parse(moveInDate),
    moveOutDate = moveOutDate?.let(LocalDate::parse),
)

internal fun TenantRentShareVersionEntity.toModel() = TenantRentShareVersion(
    id = id,
    tenancyTenantLinkId = tenancyTenantLinkId,
    effectiveFromDate = LocalDate.parse(effectiveFromDate),
    effectiveToDate = effectiveToDate?.let(LocalDate::parse),
    amountPerCycleMinor = amountPerCycleMinor,
)

internal fun RentScheduleVersionEntity.toModel() = RentScheduleVersion(
    id = id,
    seriesId = seriesId,
    tenancyId = tenancyId,
    amountPerCycleMinor = amountPerCycleMinor,
    cadence = parseEnum<BillingCadence>(cadence, "rent cadence"),
    firstDueDate = LocalDate.parse(firstDueDate),
    firstPeriodStartDate = LocalDate.parse(firstPeriodStartDate),
    firstPeriodEndDate = LocalDate.parse(firstPeriodEndDate),
    effectiveFromDate = LocalDate.parse(effectiveFromDate),
    effectiveToDate = effectiveToDate?.let(LocalDate::parse),
    createdAtEpochMillis = createdAtEpochMillis,
)

internal fun AdditionalChargeRuleEntity.toModel() = AdditionalChargeRule(
    id = id,
    seriesId = seriesId,
    tenancyId = tenancyId,
    description = description,
    amountPerOccurrenceMinor = amountPerOccurrenceMinor,
    cadence = parseEnum<BillingCadence>(cadence, "additional charge cadence"),
    firstDueDate = LocalDate.parse(firstDueDate),
    effectiveFromDate = LocalDate.parse(effectiveFromDate),
    effectiveToDate = effectiveToDate?.let(LocalDate::parse),
    createdAtEpochMillis = createdAtEpochMillis,
)

internal fun ChargeEntryEntity.toModel() = ChargeEntry(
    id = id,
    propertyId = propertyId,
    tenancyId = tenancyId,
    scheduleVersionId = scheduleVersionId,
    occurrenceKey = occurrenceKey,
    kind = parseEnum<ChargeKind>(kind, "charge kind"),
    status = parseEnum<ChargeStatus>(status, "charge status"),
    description = description,
    amountMinor = amountMinor,
    dueDate = LocalDate.parse(dueDate),
    periodStartDate = periodStartDate?.let(LocalDate::parse),
    periodEndDate = periodEndDate?.let(LocalDate::parse),
    originalChargeId = originalChargeId,
    correctionReason = correctionReason,
    createdAtEpochMillis = createdAtEpochMillis,
    postedAtEpochMillis = postedAtEpochMillis,
)

internal fun ChargeTenantAllocationEntity.toModel() =
    ChargeAllocation(chargeId = chargeId, tenantId = tenantId, amountMinor = amountMinor)

internal fun ChargeAllocation.toEntity() =
    ChargeTenantAllocationEntity(chargeId = chargeId, tenantId = tenantId, amountMinor = amountMinor)

internal fun TenantEntity.toOutbox(ownerUserId: String, now: Long) = SyncOutboxEntity(
    ownerUserId = ownerUserId,
    resourcePath = "properties/$propertyId/tenants/$id",
    payloadJson = JSONObject()
        .put("id", id)
        .put("propertyId", propertyId)
        .put("displayName", displayName)
        .put("email", email ?: JSONObject.NULL)
        .put("phone", phone ?: JSONObject.NULL)
        .put("createdAtEpochMillis", createdAtEpochMillis)
        .put("updatedAtEpochMillis", updatedAtEpochMillis)
        .toString(),
    createdAtEpochMillis = now,
)

internal fun TenancyEntity.toOutbox(ownerUserId: String, now: Long) = SyncOutboxEntity(
    ownerUserId = ownerUserId,
    resourcePath = "properties/$propertyId/tenancies/$id",
    payloadJson = JSONObject()
        .put("id", id)
        .put("propertyId", propertyId)
        .put("unitId", unitId)
        .put("moveInDate", moveInDate)
        .put("moveOutDate", moveOutDate ?: JSONObject.NULL)
        .put("createdAtEpochMillis", createdAtEpochMillis)
        .put("updatedAtEpochMillis", updatedAtEpochMillis)
        .toString(),
    createdAtEpochMillis = now,
)

internal fun TenancyTenantLinkEntity.toOutbox(propertyId: String, ownerUserId: String, now: Long) =
    SyncOutboxEntity(
        ownerUserId = ownerUserId,
        resourcePath = "properties/$propertyId/tenancyTenantLinks/$id",
        payloadJson = JSONObject()
            .put("id", id)
            .put("tenancyId", tenancyId)
            .put("tenantId", tenantId)
            .put("moveInDate", moveInDate)
            .put("moveOutDate", moveOutDate ?: JSONObject.NULL)
            .toString(),
        createdAtEpochMillis = now,
    )

internal fun TenantRentShareVersionEntity.toOutbox(
    propertyId: String,
    tenancyId: String,
    ownerUserId: String,
    now: Long,
) = SyncOutboxEntity(
    ownerUserId = ownerUserId,
    resourcePath = "properties/$propertyId/tenantRentShareVersions/$id",
    payloadJson = JSONObject()
        .put("id", id)
        .put("tenancyId", tenancyId)
        .put("tenancyTenantLinkId", tenancyTenantLinkId)
        .put("effectiveFromDate", effectiveFromDate)
        .put("effectiveToDate", effectiveToDate ?: JSONObject.NULL)
        .put("amountPerCycleMinor", amountPerCycleMinor)
        .toString(),
    createdAtEpochMillis = now,
)

internal fun RentScheduleVersionEntity.toOutbox(propertyId: String, ownerUserId: String, now: Long) =
    SyncOutboxEntity(
        ownerUserId = ownerUserId,
        resourcePath = "properties/$propertyId/rentScheduleVersions/$id",
        payloadJson = JSONObject()
            .put("id", id)
            .put("seriesId", seriesId)
            .put("tenancyId", tenancyId)
            .put("amountPerCycleMinor", amountPerCycleMinor)
            .put("cadence", cadence)
            .put("firstDueDate", firstDueDate)
            .put("firstPeriodStartDate", firstPeriodStartDate)
            .put("firstPeriodEndDate", firstPeriodEndDate)
            .put("effectiveFromDate", effectiveFromDate)
            .put("effectiveToDate", effectiveToDate ?: JSONObject.NULL)
            .put("createdAtEpochMillis", createdAtEpochMillis)
            .toString(),
        createdAtEpochMillis = now,
    )

internal fun AdditionalChargeRuleEntity.toOutbox(
    propertyId: String,
    ownerUserId: String,
    now: Long,
) = SyncOutboxEntity(
    ownerUserId = ownerUserId,
    resourcePath = "properties/$propertyId/additionalChargeRuleVersions/$id",
    payloadJson = JSONObject()
        .put("id", id)
        .put("seriesId", seriesId)
        .put("tenancyId", tenancyId)
        .put("description", description)
        .put("amountPerOccurrenceMinor", amountPerOccurrenceMinor)
        .put("cadence", cadence)
        .put("firstDueDate", firstDueDate)
        .put("effectiveFromDate", effectiveFromDate)
        .put("effectiveToDate", effectiveToDate ?: JSONObject.NULL)
        .put("createdAtEpochMillis", createdAtEpochMillis)
        .toString(),
    createdAtEpochMillis = now,
)

internal fun ChargeEntryEntity.toOutbox(ownerUserId: String, now: Long) = SyncOutboxEntity(
    ownerUserId = ownerUserId,
    resourcePath = "properties/$propertyId/chargeEntries/$id",
    payloadJson = JSONObject()
        .put("id", id)
        .put("propertyId", propertyId)
        .put("tenancyId", tenancyId)
        .put("scheduleVersionId", scheduleVersionId ?: JSONObject.NULL)
        .put("occurrenceKey", occurrenceKey ?: JSONObject.NULL)
        .put("kind", kind)
        .put("status", status)
        .put("description", description)
        .put("amountMinor", amountMinor)
        .put("dueDate", dueDate)
        .put("periodStartDate", periodStartDate ?: JSONObject.NULL)
        .put("periodEndDate", periodEndDate ?: JSONObject.NULL)
        .put("originalChargeId", originalChargeId ?: JSONObject.NULL)
        .put("correctionReason", correctionReason ?: JSONObject.NULL)
        .put("createdAtEpochMillis", createdAtEpochMillis)
        .put("postedAtEpochMillis", postedAtEpochMillis ?: JSONObject.NULL)
        .toString(),
    createdAtEpochMillis = now,
)

internal fun ChargeTenantAllocationEntity.toOutbox(
    propertyId: String,
    ownerUserId: String,
    now: Long,
) = SyncOutboxEntity(
    ownerUserId = ownerUserId,
    resourcePath = "properties/$propertyId/chargeTenantAllocations/${chargeId}_$tenantId",
    payloadJson = JSONObject()
        .put("id", "${chargeId}_$tenantId")
        .put("propertyId", propertyId)
        .put("chargeId", chargeId)
        .put("tenantId", tenantId)
        .put("amountMinor", amountMinor)
        .toString(),
    createdAtEpochMillis = now,
)

private inline fun <reified T : Enum<T>> parseEnum(value: String, label: String): T =
    try {
        enumValueOf(value)
    } catch (exception: IllegalArgumentException) {
        throw IllegalStateException("Unknown $label: $value", exception)
    }
