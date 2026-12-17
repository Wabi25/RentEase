package com.wabi25.rentease.core.sync.consent

import org.json.JSONObject

internal fun shouldPersistConsentBootstrap(
    endpoint: String,
    payloadJson: String,
    responseOk: Boolean,
): Boolean {
    if (!responseOk || endpoint !in setOf("acceptConsent", "acceptInvite", "requestAccess")) return false
    return endpoint != "requestAccess" ||
        !JSONObject(payloadJson).optString("operation").equals("status", ignoreCase = true)
}

internal fun prepareTenantAccessPayload(endpoint: String, payloadJson: String): JSONObject {
    val payload = JSONObject(payloadJson)
    if (endpoint == "requestAccess" && payload.optString("propertyCode").isBlank()) {
        payload.optString("inviteCode").takeIf(String::isNotBlank)?.let {
            payload.put("propertyCode", it)
        }
    }
    return payload
}
