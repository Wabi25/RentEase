package com.wabi25.rentease.core.sync.proof

import com.wabi25.rentease.core.database.SyncOutboxEntity
import com.wabi25.rentease.core.domain.backend.BackendRequest

internal data class TenantProofSyncRequest(
    val propertyId: String,
    val request: BackendRequest,
)

internal fun SyncOutboxEntity.toTenantProofSyncRequest(idToken: String): TenantProofSyncRequest? {
    val prefix = "properties/"
    val separator = "/tenantProofUploads/"
    if (!resourcePath.startsWith(prefix)) return null
    val propertyId = resourcePath.removePrefix(prefix).substringBefore(separator)
    if (propertyId.isBlank() || resourcePath != "$prefix$propertyId$separator$clientRequestId") return null
    return TenantProofSyncRequest(
        propertyId = propertyId,
        request = BackendRequest(
            endpoint = "uploadProof",
            idToken = idToken,
            actorId = ownerUserId,
            propertyId = propertyId,
            payloadJson = payloadJson,
            clientRequestId = clientRequestId,
            mutating = true,
        ),
    )
}
