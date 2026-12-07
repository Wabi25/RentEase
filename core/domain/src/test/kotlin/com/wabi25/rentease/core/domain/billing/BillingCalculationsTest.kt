package com.wabi25.rentease.core.domain.billing

import com.wabi25.rentease.core.model.BillingCadence
import com.wabi25.rentease.core.model.ChargeAllocation
import com.wabi25.rentease.core.model.ChargeEntry
import com.wabi25.rentease.core.model.ChargeKind
import com.wabi25.rentease.core.model.ChargeStatus
import com.wabi25.rentease.core.model.RentScheduleVersion
import java.math.BigInteger
import java.time.LocalDate
import org.junit.Assert.assertEquals
import org.junit.Assert.assertThrows
import org.junit.Test

class BillingCalculationsTest {
    @Test
    fun proratesActualOccupiedDaysAndDistributesMinorUnitRemainderExactly() {
        val cycleStart = LocalDate.of(2025, 1, 1)
        val period = BillingPeriod(
            dueDate = cycleStart,
            startDate = cycleStart,
            endDate = LocalDate.of(2025, 1, 30),
            cycleDays = 30,
        )

        val result = calculateRentChargeAmounts(
            amountPerCycleMinor = 101L,
            period = period,
            tenancyMoveInDate = LocalDate.of(2025, 1, 16),
            tenancyMoveOutDate = null,
            participantShares = listOf(
                ParticipantRentShare("tenant-b", 51L, cycleStart, null),
                ParticipantRentShare("tenant-a", 50L, cycleStart, null),
            ),
        )

        assertEquals(51L, result?.totalMinor)
        assertEquals(mapOf("tenant-a" to 25L, "tenant-b" to 26L), result?.tenantAllocations)
    }

    @Test
    fun largestRemainderUsesStableTenantIdTieBreak() {
        val result = allocateByLargestRemainder(
            totalMinor = 2L,
            weights = mapOf(
                "tenant-c" to BigInteger.ONE,
                "tenant-b" to BigInteger.ONE,
                "tenant-a" to BigInteger.ONE,
            ),
        )

        assertEquals(mapOf("tenant-a" to 1L, "tenant-b" to 1L, "tenant-c" to 0L), result)
    }

    @Test
    fun rejectsAllocationsThatDoNotEqualChargeTotal() {
        assertThrows(IllegalArgumentException::class.java) {
            validateAllocations(
                totalMinor = 100L,
                allocations = listOf(ChargeAllocation("charge", "tenant", 99L)),
            )
        }
    }

    @Test
    fun postedChargeBalanceIncludesReversalsAndAdjustmentsButExcludesDrafts() {
        val entries = listOf(
            charge("posted", ChargeKind.RENT, ChargeStatus.POSTED),
            charge("draft", ChargeKind.ADDITIONAL, ChargeStatus.DRAFT),
            charge("reversal", ChargeKind.REVERSAL, ChargeStatus.POSTED),
            charge("adjustment", ChargeKind.ADJUSTMENT, ChargeStatus.POSTED),
        )
        val allocations = listOf(
            ChargeAllocation("posted", "tenant", 1_000L),
            ChargeAllocation("draft", "tenant", 500L),
            ChargeAllocation("reversal", "tenant", -1_000L),
            ChargeAllocation("adjustment", "tenant", 75L),
        )

        assertEquals(
            listOf(com.wabi25.rentease.core.model.TenantChargeBalance("tenant", 75L)),
            postedChargeBalances(entries, allocations),
        )
    }

    private fun charge(id: String, kind: ChargeKind, status: ChargeStatus) = ChargeEntry(
        id = id,
        propertyId = "property",
        tenancyId = "tenancy",
        scheduleVersionId = null,
        occurrenceKey = null,
        kind = kind,
        status = status,
        description = id,
        amountMinor = 100L,
        dueDate = LocalDate.of(2025, 1, 1),
        periodStartDate = null,
        periodEndDate = null,
        originalChargeId = null,
        correctionReason = null,
        createdAtEpochMillis = 0L,
        postedAtEpochMillis = if (status == ChargeStatus.POSTED) 1L else null,
    )
}
