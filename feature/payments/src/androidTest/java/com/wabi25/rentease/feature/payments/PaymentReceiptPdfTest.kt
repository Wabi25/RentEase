package com.wabi25.rentease.feature.payments

import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith

@RunWith(AndroidJUnit4::class)
class PaymentReceiptPdfTest {
    @Test
    fun createsShareablePdfReceiptWithAllocationDetails() {
        val context = InstrumentationRegistry.getInstrumentation().targetContext
        val file = createPaymentReceiptPdf(
            context,
            PaymentRecord(
                id = "payment-test-001",
                tenantId = "tenant-test-001",
                amountMinor = 1200,
                paidAt = "2026-03-16",
                method = "Cash",
                source = "MANUAL",
                allocations = listOf("charge-test-001" to 1200),
            ),
        )

        try {
            val bytes = file.readBytes()
            assertTrue(bytes.size > 100)
            assertTrue(String(bytes, 0, 5, Charsets.US_ASCII).startsWith("%PDF-"))
        } finally {
            file.delete()
        }
    }
}
