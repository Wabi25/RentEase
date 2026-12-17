package com.wabi25.rentease.core.sync.backend

import com.wabi25.rentease.core.domain.backend.BackendRequest
import org.json.JSONObject

internal fun toAppsScriptEnvelope(request: BackendRequest): JSONObject = JSONObject()
    .put("apiVersion", 1)
    .put("endpoint", request.endpoint)
    .put("idToken", request.idToken)
    .put("propertyId", request.propertyId)
    .put("clientRequestId", request.clientRequestId)
    .put("since", request.since)
    .put("payload", JSONObject(request.payloadJson))

internal fun toSupabaseRpcEnvelope(request: BackendRequest, payload: JSONObject): JSONObject = JSONObject()
    .put("p_endpoint", request.endpoint)
    .put("p_property_id", request.propertyId)
    .put("p_payload", payload)
    .put("p_client_request_id", request.clientRequestId)
