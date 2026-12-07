package com.wabi25.rentease.core.domain.billing

import com.wabi25.rentease.core.model.BillingCadence
import com.wabi25.rentease.core.model.RentScheduleVersion
import java.time.LocalDate
import java.time.YearMonth
import java.time.temporal.ChronoUnit

data class BillingPeriod(
    val dueDate: LocalDate,
    val startDate: LocalDate,
    val endDate: LocalDate,
    val cycleDays: Int,
)

fun dueDateAt(anchor: LocalDate, cadence: BillingCadence, occurrence: Int): LocalDate {
    require(occurrence >= 0) { "Occurrence cannot be negative." }
    return when (cadence) {
        BillingCadence.WEEKLY -> anchor.plusDays(7L * occurrence)
        BillingCadence.BIWEEKLY -> anchor.plusDays(14L * occurrence)
        BillingCadence.MONTHLY -> monthOccurrence(anchor, occurrence.toLong())
        BillingCadence.QUARTERLY -> monthOccurrence(anchor, 3L * occurrence)
        BillingCadence.YEARLY -> monthOccurrence(anchor, 12L * occurrence)
        BillingCadence.ONE_OFF -> {
            require(occurrence == 0) { "A one-off charge has only one due date." }
            anchor
        }
    }
}

fun billingPeriod(schedule: RentScheduleVersion, occurrence: Int): BillingPeriod {
    require(schedule.cadence != BillingCadence.ONE_OFF) {
        "Rent schedules cannot use a one-off cadence."
    }
    val dueDate = dueDateAt(schedule.firstDueDate, schedule.cadence, occurrence)
    val nextDueDate = dueDateAt(schedule.firstDueDate, schedule.cadence, occurrence + 1)
    val startDate = if (occurrence == 0) schedule.firstPeriodStartDate else dueDate
    val endDate = if (occurrence == 0) schedule.firstPeriodEndDate else nextDueDate.minusDays(1)
    val cycleDays = ChronoUnit.DAYS.between(dueDate, nextDueDate).toInt()
    require(cycleDays > 0) { "Billing cycle must contain at least one day." }
    require(!endDate.isBefore(startDate)) { "Billing period end cannot precede its start." }
    return BillingPeriod(dueDate, startDate, endDate, cycleDays)
}

fun firstPeriodEndDate(firstDueDate: LocalDate, cadence: BillingCadence): LocalDate =
    dueDateAt(firstDueDate, cadence, 1).minusDays(1)

private fun monthOccurrence(anchor: LocalDate, monthsAfter: Long): LocalDate {
    val targetMonth = YearMonth.from(anchor).plusMonths(monthsAfter)
    return targetMonth.atDay(minOf(anchor.dayOfMonth, targetMonth.lengthOfMonth()))
}
