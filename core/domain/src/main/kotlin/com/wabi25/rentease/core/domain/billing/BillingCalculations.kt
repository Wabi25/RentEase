package com.wabi25.rentease.core.domain.billing

import com.wabi25.rentease.core.model.ChargeAllocation
import com.wabi25.rentease.core.model.ChargeEntry
import com.wabi25.rentease.core.model.ChargeStatus
import com.wabi25.rentease.core.model.TenantChargeBalance
import java.math.BigDecimal
import java.math.BigInteger
import java.math.RoundingMode
import java.time.LocalDate
import java.time.temporal.ChronoUnit

data class ParticipantRentShare(
    val tenantId: String,
    val amountPerCycleMinor: Long,
    val moveInDate: LocalDate,
    val moveOutDate: LocalDate?,
)

data class RentChargeAmounts(
    val totalMinor: Long,
    val tenantAllocations: Map<String, Long>,
)

fun calculateRentChargeAmounts(
    amountPerCycleMinor: Long,
    period: BillingPeriod,
    tenancyMoveInDate: LocalDate,
    tenancyMoveOutDate: LocalDate?,
    participantShares: List<ParticipantRentShare>,
): RentChargeAmounts? {
    require(amountPerCycleMinor >= 0L) { "Rent cannot be negative." }
    val tenancyOccupiedDays = occupiedDays(
        period.startDate,
        period.endDate,
        tenancyMoveInDate,
        tenancyMoveOutDate,
    )
    if (tenancyOccupiedDays == 0) return null

    val totalMinor = prorateMinorUnits(amountPerCycleMinor, tenancyOccupiedDays, period.cycleDays)
    if (totalMinor == 0L) {
        return RentChargeAmounts(totalMinor = 0L, tenantAllocations = emptyMap())
    }

    val weights = participantShares.mapNotNull { share ->
        require(share.amountPerCycleMinor >= 0L) { "Tenant rent shares cannot be negative." }
        val days = occupiedDays(
            period.startDate,
            period.endDate,
            share.moveInDate,
            share.moveOutDate,
        )
        if (days == 0 || share.amountPerCycleMinor == 0L) {
            null
        } else {
            share.tenantId to BigInteger.valueOf(share.amountPerCycleMinor)
                .multiply(BigInteger.valueOf(days.toLong()))
        }
    }.toMap()
    require(weights.isNotEmpty()) { "No tenant rent shares overlap the charge period." }
    return RentChargeAmounts(
        totalMinor = totalMinor,
        tenantAllocations = allocateByLargestRemainder(totalMinor, weights),
    )
}

fun prorateMinorUnits(amountMinor: Long, occupiedDays: Int, cycleDays: Int): Long {
    require(amountMinor >= 0L) { "Amount cannot be negative." }
    require(cycleDays > 0) { "Billing cycle must contain at least one day." }
    require(occupiedDays >= 0) { "Occupied days cannot be negative." }
    return BigDecimal.valueOf(amountMinor)
        .multiply(BigDecimal.valueOf(occupiedDays.toLong()))
        .divide(BigDecimal.valueOf(cycleDays.toLong()), 0, RoundingMode.HALF_UP)
        .longValueExact()
}

fun allocateByLargestRemainder(
    totalMinor: Long,
    weights: Map<String, BigInteger>,
): Map<String, Long> {
    require(totalMinor >= 0L) { "Allocation total cannot be negative." }
    require(weights.values.all { it.signum() >= 0 }) { "Allocation weights cannot be negative." }
    val positiveWeights = weights.filterValues { it.signum() > 0 }
    if (totalMinor == 0L) return positiveWeights.keys.associateWith { 0L }
    require(positiveWeights.isNotEmpty()) { "At least one positive allocation weight is required." }

    val denominator = positiveWeights.values.fold(BigInteger.ZERO, BigInteger::add)
    val total = BigInteger.valueOf(totalMinor)
    val floors = mutableMapOf<String, Long>()
    val remainders = mutableListOf<Pair<String, BigInteger>>()
    var allocated = BigInteger.ZERO

    positiveWeights.forEach { (tenantId, weight) ->
        val (quotient, remainder) = total.multiply(weight).divideAndRemainder(denominator)
        val floor = quotient.longValueExact()
        floors[tenantId] = floor
        allocated = allocated.add(quotient)
        remainders += tenantId to remainder
    }

    val unitsLeft = total.subtract(allocated).intValueExact()
    remainders
        .sortedWith(compareByDescending<Pair<String, BigInteger>> { it.second }.thenBy { it.first })
        .take(unitsLeft)
        .forEach { (tenantId) -> floors[tenantId] = Math.addExact(floors.getValue(tenantId), 1L) }
    return floors.toSortedMap()
}

fun validateAllocations(totalMinor: Long, allocations: List<ChargeAllocation>) {
    val sum = allocations.fold(BigInteger.ZERO) { current, allocation ->
        current.add(BigInteger.valueOf(allocation.amountMinor))
    }
    require(sum == BigInteger.valueOf(totalMinor)) {
        "Tenant allocations must sum exactly to the charge amount."
    }
    require(allocations.map(ChargeAllocation::tenantId).distinct().size == allocations.size) {
        "A tenant can have only one allocation per charge."
    }
}

fun postedChargeBalances(
    entries: List<ChargeEntry>,
    allocations: List<ChargeAllocation>,
): List<TenantChargeBalance> {
    val postedChargeIds = entries
        .asSequence()
        .filter { it.status == ChargeStatus.POSTED }
        .map(ChargeEntry::id)
        .toSet()
    val balances = allocations
        .asSequence()
        .filter { it.chargeId in postedChargeIds }
        .groupBy(ChargeAllocation::tenantId)
        .map { (tenantId, tenantAllocations) ->
            TenantChargeBalance(
                tenantId = tenantId,
                postedChargesMinor = tenantAllocations.fold(0L) { total, allocation ->
                    Math.addExact(total, allocation.amountMinor)
                },
            )
        }
    return balances.sortedBy(TenantChargeBalance::tenantId)
}

private fun occupiedDays(
    periodStart: LocalDate,
    periodEnd: LocalDate,
    occupancyStart: LocalDate,
    occupancyEnd: LocalDate?,
): Int {
    val start = maxOf(periodStart, occupancyStart)
    val end = minOf(periodEnd, occupancyEnd ?: periodEnd)
    return if (end.isBefore(start)) 0 else ChronoUnit.DAYS.between(start, end).toInt() + 1
}
