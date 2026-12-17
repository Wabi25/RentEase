package com.wabi25.rentease.feature.payments

import org.junit.Assert.assertEquals
import org.junit.Test

class ProofQueueFilterTest {
    private val proofs = listOf(
        proof("pending", "SUBMITTED", "tenant-1", "2026-12-01"),
        proof("approved", "APPROVED", "tenant-1", "2026-12-02"),
        proof("declined", "REJECTED", "tenant-2", "2026-11-30"),
        proof("resubmit", "RESUBMITTED", "tenant-2", "2026-12-15"),
    )

    @Test
    fun combinesStatusTenantAndMonthFilters() {
        assertEquals(
            listOf("pending"),
            filterProofQueue(proofs, ProofQueueStatusFilter.PENDING, "TENANT-1", "2026-12")
                .map(ProofReviewItem::id),
        )
        assertEquals(
            listOf("approved"),
            filterProofQueue(proofs, ProofQueueStatusFilter.APPROVED, "tenant-1", "2026-12")
                .map(ProofReviewItem::id),
        )
        assertEquals(
            listOf("declined"),
            filterProofQueue(proofs, ProofQueueStatusFilter.DECLINED, "tenant-2", "2026-11")
                .map(ProofReviewItem::id),
        )
    }

    @Test
    fun allStatusFilterIncludesEveryStateWhileApplyingTenantAndMonth() {
        assertEquals(
            listOf("pending", "approved", "resubmit"),
            filterProofQueue(proofs, ProofQueueStatusFilter.ALL, "", "2026-12")
                .map(ProofReviewItem::id),
        )
    }

    private fun proof(id: String, status: String, tenantId: String, paidAt: String) = ProofReviewItem(
        id = id,
        tenantId = tenantId,
        tenancyId = "lease-1",
        amountMinor = 100,
        paidAt = paidAt,
        method = "cash",
        reference = "",
        note = "",
        status = status,
        rejectionReason = null,
        chargeIds = emptyList(),
        duplicateProofIds = emptyList(),
        attachments = emptyList(),
    )
}
