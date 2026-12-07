package com.wabi25.rentease.core.domain.property

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertThrows
import org.junit.Test

class MoneyAmountTest {
    @Test
    fun parsesAndFormatsPhpUsingMinorUnits() {
        assertEquals(123456L, parseMinorUnits("1234.56", "PHP"))
        assertEquals("1234.56", formatMinorUnits(123456L, "PHP"))
    }

    @Test
    fun respectsCurrenciesWithoutFractionalUnits() {
        assertEquals(125L, parseMinorUnits("125", "JPY"))
        assertEquals("125", formatMinorUnits(125L, "JPY"))
    }

    @Test
    fun permitsAnEmptyOptionalRent() {
        assertNull(parseMinorUnits(" ", "PHP"))
    }

    @Test
    fun rejectsPrecisionThatCannotBeRepresented() {
        assertThrows(ArithmeticException::class.java) {
            parseMinorUnits("1.234", "PHP")
        }
    }

    @Test
    fun signedAmountsPreserveExactMinorUnitPrecision() {
        assertEquals(-12345L, parseSignedMinorUnits("-123.45", "PHP"))
        assertEquals(500L, parseSignedMinorUnits("5", "PHP"))
        assertThrows(ArithmeticException::class.java) {
            parseSignedMinorUnits("-1.001", "PHP")
        }
    }
}
