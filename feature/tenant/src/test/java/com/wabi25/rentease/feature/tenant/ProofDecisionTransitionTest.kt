package com.wabi25.rentease.feature.tenant

import org.junit.Assert.assertEquals
import org.junit.Test

class ProofDecisionTransitionTest {
    @Test
    fun notifiesOnlyKnownProofsThatChangeToApprovedOrDeclined() {
        val proofs = listOf(
            submission("approved", "APPROVED"),
            submission("declined", "REJECTED"),
            submission("pending", "SUBMITTED"),
            submission("new-proof", "APPROVED"),
        )

        assertEquals(
            listOf("approved", "declined"),
            proofDecisionTransitions(
                mapOf(
                    "approved" to "SUBMITTED",
                    "declined" to "SUBMITTED",
                    "pending" to "SUBMITTED",
                ),
                proofs,
            ).map(ProofSubmission::id),
        )
    }

    private fun submission(id: String, status: String) = ProofSubmission(
        id = id,
        status = status,
        amountMinor = 100,
        paidAt = "2026-12-01",
        method = "cash",
        reference = "",
        rejectionReason = null,
        revisionNumber = 1,
        chargeIds = emptyList(),
    )
}
