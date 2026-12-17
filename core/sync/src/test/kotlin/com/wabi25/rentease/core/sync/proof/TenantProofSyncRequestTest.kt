package com.wabi25.rentease.core.sync.proof

import com.wabi25.rentease.core.database.SyncOutboxEntity
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class TenantProofSyncRequestTest {
    @Test
    fun queuedRequestPreservesIdempotencyKeyAcrossRetries() {
        val entry = SyncOutboxEntity(
            sequence = 9,
            ownerUserId = "tenant-1",
            resourcePath = "properties/property-1/tenantProofUploads/request-123",
            payloadJson = """{"amountMinor":12000}""",
            clientRequestId = "request-123",
            createdAtEpochMillis = 100,
        )

        val firstAttempt = entry.toTenantProofSyncRequest("token-a")!!
        val retry = entry.toTenantProofSyncRequest("token-b")!!

        assertEquals(firstAttempt.propertyId, retry.propertyId)
        assertEquals(firstAttempt.request.endpoint, retry.request.endpoint)
        assertEquals(firstAttempt.request.actorId, retry.request.actorId)
        assertEquals(firstAttempt.request.payloadJson, retry.request.payloadJson)
        assertEquals(firstAttempt.request.clientRequestId, retry.request.clientRequestId)
        assertEquals("request-123", firstAttempt.request.clientRequestId)
        assertTrue(firstAttempt.request.mutating)
    }

    @Test
    fun malformedResourcePathIsRejectedRatherThanMisrouted() {
        val entry = SyncOutboxEntity(
            ownerUserId = "tenant-1",
            resourcePath = "properties/property-1/tenantProofUploads/another-request",
            payloadJson = "{}",
            clientRequestId = "request-123",
            createdAtEpochMillis = 100,
        )

        assertNull(entry.toTenantProofSyncRequest("token"))
    }
}
