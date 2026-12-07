package com.wabi25.rentease.core.domain.property

import com.wabi25.rentease.core.model.PropertyDraft
import com.wabi25.rentease.core.model.RentalUnitDraft
import org.junit.Assert.assertThrows
import org.junit.Test

class PropertyValidationTest {
    @Test
    fun rejectsUnknownCurrency() {
        assertThrows(IllegalArgumentException::class.java) {
            validatePropertyDraft(validProperty().copy(currencyCode = "NOT_A_CURRENCY"))
        }
    }

    @Test
    fun rejectsUnknownTimeZone() {
        assertThrows(IllegalArgumentException::class.java) {
            validatePropertyDraft(validProperty().copy(timeZoneId = "Not/A_Time_Zone"))
        }
    }

    @Test
    fun rejectsNegativeMonthlyDefaultRent() {
        assertThrows(IllegalArgumentException::class.java) {
            validateUnitDraft(RentalUnitDraft(name = "Unit 1", monthlyDefaultRentMinor = -1L))
        }
    }

    private fun validProperty() = PropertyDraft(
        name = "Property",
        street = null,
        city = null,
        region = null,
        postalCode = null,
        currencyCode = "PHP",
        timeZoneId = "Asia/Manila",
    )
}
