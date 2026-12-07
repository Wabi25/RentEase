package com.wabi25.rentease.core.domain.invoice

import com.wabi25.rentease.core.model.InvoiceLine
import org.junit.Assert.assertEquals
import org.junit.Test

class InvoiceTotalsTest {
    @Test
    fun `total includes signed corrections and ignores deleted lines`() {
        val total = InvoiceTotals.total(
            listOf(
                line("rent", 125_000),
                line("adjustment", -500),
                line("deleted", 999_999, deleted = true),
            ),
        )

        assertEquals(124_500, total)
    }

    @Test(expected = ArithmeticException::class)
    fun `total rejects overflow`() {
        InvoiceTotals.total(
            listOf(
                line("first", Long.MAX_VALUE),
                line("second", 1),
            ),
        )
    }

    private fun line(id: String, amount: Long, deleted: Boolean = false) =
        InvoiceLine(
            id = id,
            invoiceId = "invoice",
            chargeId = id,
            tenantId = "tenant",
            amountMinor = amount,
            description = id,
            deleted = deleted,
        )
}
