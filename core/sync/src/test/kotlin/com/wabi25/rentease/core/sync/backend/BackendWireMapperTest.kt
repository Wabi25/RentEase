package com.wabi25.rentease.core.sync.backend

import com.wabi25.rentease.core.domain.backend.BackendRequest
import com.wabi25.rentease.core.sync.consent.prepareTenantAccessPayload
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Test
import org.json.JSONObject

class BackendWireMapperTest {
    @Test
    fun sheetsEnvelopePreservesRequestAndPayloadFields() {
        val request = BackendRequest(
            endpoint = "uploadProof",
            idToken = "test-google-token",
            actorId = "tenant-1",
            propertyId = "property-1",
            payloadJson = """{"chargeIds":["charge-1"],"amountMinor":1200}""",
            clientRequestId = "proof-retry-1",
            since = "2026-12-01T00:00:00Z",
            mutating = true,
        )

        val envelope = toAppsScriptEnvelope(request)

        assertEquals(1, envelope.getInt("apiVersion"))
        assertEquals("uploadProof", envelope.getString("endpoint"))
        assertEquals("property-1", envelope.getString("propertyId"))
        assertEquals("proof-retry-1", envelope.getString("clientRequestId"))
        assertEquals("2026-12-01T00:00:00Z", envelope.getString("since"))
        assertEquals(1200, envelope.getJSONObject("payload").getInt("amountMinor"))
    }

    @Test
    fun supabaseRpcEnvelopeMapsAccessCodeAndDoesNotForwardGoogleToken() {
        val request = BackendRequest(
            endpoint = "requestAccess",
            idToken = "test-google-token",
            actorId = "tenant-1",
            propertyId = "property-1",
            payloadJson = """{"inviteCode":"abc123","name":"Tenant"}""",
            clientRequestId = "access-request-1",
            mutating = true,
        )

        val payload = prepareTenantAccessPayload(request.endpoint, request.payloadJson)
        val envelope = toSupabaseRpcEnvelope(request, payload)

        assertEquals("requestAccess", envelope.getString("p_endpoint"))
        assertEquals("property-1", envelope.getString("p_property_id"))
        assertEquals("access-request-1", envelope.getString("p_client_request_id"))
        assertEquals("abc123", envelope.getJSONObject("p_payload").getString("propertyCode"))
        assertEquals("abc123", envelope.getJSONObject("p_payload").getString("inviteCode"))
        assertFalse(envelope.has("idToken"))
    }
}
