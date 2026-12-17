package com.wabi25.rentease.core.sync.consent

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class ConsentBootstrapResponseTest {
    @Test
    fun accessStatusPollDoesNotOverwriteSavedConsentForEitherBackend() {
        assertFalse(
            shouldPersistConsentBootstrap(
                "requestAccess",
                """{"operation":"status","requestId":"request-1"}""",
                responseOk = true,
            ),
        )
        assertTrue(
            shouldPersistConsentBootstrap(
                "requestAccess",
                """{"propertyCode":"invite-code"}""",
                responseOk = true,
            ),
        )
        assertFalse(
            shouldPersistConsentBootstrap("acceptInvite", "{}", responseOk = false),
        )
    }

    @Test
    fun inviteCodeIsMappedToSupabasePropertyCodeWithoutChangingSheetsPayload() {
        val requestPayload = """{"inviteCode":"ABC123","name":"Tenant"}"""

        assertEquals(
            "ABC123",
            prepareTenantAccessPayload("requestAccess", requestPayload).getString("propertyCode"),
        )
        assertTrue(prepareTenantAccessPayload("requestAccess", requestPayload).has("inviteCode"))
        assertEquals(
            requestPayload,
            prepareTenantAccessPayload("otherEndpoint", requestPayload).toString(),
        )
    }
}
