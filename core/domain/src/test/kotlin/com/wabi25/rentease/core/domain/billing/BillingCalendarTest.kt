package com.wabi25.rentease.core.domain.billing

import com.wabi25.rentease.core.model.BillingCadence
import com.wabi25.rentease.core.model.RentScheduleVersion
import java.time.LocalDate
import org.junit.Assert.assertEquals
import org.junit.Assert.assertThrows
import org.junit.Test

class BillingCalendarTest {
    @Test
    fun monthlyDatesClampAtMonthEndAndRestoreAnchorDay() {
        val anchor = LocalDate.of(2025, 1, 31)

        assertEquals(LocalDate.of(2025, 2, 28), dueDateAt(anchor, BillingCadence.MONTHLY, 1))
        assertEquals(LocalDate.of(2025, 3, 31), dueDateAt(anchor, BillingCadence.MONTHLY, 2))
    }

    @Test
    fun leapDayYearlyScheduleReturnsToLeapDay() {
        val anchor = LocalDate.of(2024, 2, 29)

        assertEquals(LocalDate.of(2025, 2, 28), dueDateAt(anchor, BillingCadence.YEARLY, 1))
        assertEquals(LocalDate.of(2028, 2, 29), dueDateAt(anchor, BillingCadence.YEARLY, 4))
    }

    @Test
    fun weeklyAndBiweeklyCadencesUseSevenAndFourteenDays() {
        val anchor = LocalDate.of(2026, 1, 5)

        assertEquals(LocalDate.of(2026, 1, 12), dueDateAt(anchor, BillingCadence.WEEKLY, 1))
        assertEquals(LocalDate.of(2026, 1, 19), dueDateAt(anchor, BillingCadence.BIWEEKLY, 1))
    }

    @Test
    fun nextPeriodStartsOnDueDateAndEndsDayBeforeNextDueDate() {
        val schedule = schedule(firstDue = LocalDate.of(2025, 1, 31))

        val period = billingPeriod(schedule, occurrence = 1)

        assertEquals(LocalDate.of(2025, 2, 28), period.startDate)
        assertEquals(LocalDate.of(2025, 3, 30), period.endDate)
        assertEquals(31, period.cycleDays)
    }

    @Test
    fun oneOffCannotBeUsedAsRentScheduleCadence() {
        assertThrows(IllegalArgumentException::class.java) {
            dueDateAt(LocalDate.of(2026, 1, 1), BillingCadence.ONE_OFF, 1)
        }
    }

    private fun schedule(firstDue: LocalDate) = RentScheduleVersion(
        id = "version-1",
        seriesId = "series-1",
        tenancyId = "tenancy-1",
        amountPerCycleMinor = 100_00L,
        cadence = BillingCadence.MONTHLY,
        firstDueDate = firstDue,
        firstPeriodStartDate = firstDue,
        firstPeriodEndDate = firstPeriodEndDate(firstDue, BillingCadence.MONTHLY),
        effectiveFromDate = firstDue,
        effectiveToDate = null,
        createdAtEpochMillis = 0L,
    )
}
