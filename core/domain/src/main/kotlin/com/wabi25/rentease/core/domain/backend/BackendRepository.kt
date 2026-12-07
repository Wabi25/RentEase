package com.wabi25.rentease.core.domain.backend

data class BackendRequest(
    val endpoint: String,
    val idToken: String,
    val actorId: String? = null,
    val propertyId: String? = null,
    val payloadJson: String = "{}",
    val clientRequestId: String? = null,
    val since: String? = null,
    val mutating: Boolean = false,
)

data class BackendResponse(
    val httpStatus: Int,
    val ok: Boolean,
    val responseJson: String,
    val errorCode: String? = null,
)

interface BackendRepository {
    suspend fun execute(request: BackendRequest): BackendResponse
}

class BackendConfigurationException(message: String) : IllegalStateException(message)

class BackendRequestException(
    val code: String,
    val httpStatus: Int,
    message: String,
) : IllegalStateException(message)
