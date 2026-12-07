package com.wabi25.rentease.core.domain.billing

import com.wabi25.rentease.core.model.AdditionalChargeRuleDraft
import com.wabi25.rentease.core.model.BillingCadence
import com.wabi25.rentease.core.model.RentScheduleDraft
import com.wabi25.rentease.core.model.TenantDraft
import com.wabi25.rentease.core.model.TenancyDraft
import com.wabi25.rentease.core.model.TenancyTenantDraft
import java.time.LocalDate
import org.junit.Assert.assertEquals
import org.junit.Assert.assertThrows
import org.junit.Test

class TenantBillingValidationTest {
    @Test
    fun normalizesContactFieldsAndRequiresTenantName() {
        assertEquals(
            TenantDraft("Alex Smith", "alex@example.com", "+1 555 0100"),
            normalizeTenantDraft(TenantDraft(" Alex Smith ", " Alex@Example.com ", " +1 555 0100 ")),
        )
        assertThrows(IllegalArgumentException::class.java) {
            normalizeTenantDraft(TenantDraft(" ", null, null))
        }
    }

    @Test
    fun tenancyRequiresParticipantSharesToMatchScheduledRent() {
        assertThrows(IllegalArgumentException::class.java) {
            validateTenancyDraft(
                tenancy = TenancyDraft("unit", day(1), null),
                participants = listOf(
                    TenancyTenantDraft("tenant-1", day(1), null, 5_000L),
                ),
                schedule = rentSchedule(amount = 10_000L),
            )
        }
    }

    @Test
    fun firstRentPeriodMustMeetNextDueDateWithoutGapOrOverlap() {
        val draft = rentSchedule(amount = 10_000L).copy(firstPeriodEndDate = day(28))

        assertThrows(IllegalArgumentException::class.java) {
            validateRentScheduleDraft(draft)
        }
    }

    @Test
    fun recurringAdditionalChargeAcceptsIndependentCadence() {
        validateAdditionalChargeDraft(
            AdditionalChargeRuleDraft(
                description = "Parking",
                amountPerOccurrenceMinor = 2_500L,
                cadence = BillingCadence.MONTHLY,
                firstDueDate = day(1),
                effectiveFromDate = day(1),
            ),
        )
    }

    private fun rentSchedule(amount: Long) = RentScheduleDraft(
        amountPerCycleMinor = amount,
        cadence = BillingCadence.MONTHLY,
        firstDueDate = day(1),
        firstPeriodStartDate = day(1),
        firstPeriodEndDate = day(31),
        effectiveFromDate = day(1),
    )

    private fun day(day: Int) = LocalDate.of(2025, 1, day)
}
