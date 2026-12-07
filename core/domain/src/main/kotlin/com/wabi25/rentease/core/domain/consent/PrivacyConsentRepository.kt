package com.wabi25.rentease.core.domain.consent

import kotlinx.coroutines.flow.Flow

data class PrivacyConsent(
    val version: String,
    val acceptedAt: String,
    val accessRequestPending: Boolean = false,
    val accessRequestId: String? = null,
    val accessRequestPropertyId: String? = null,
    val accessRequestRejectionReason: String? = null,
    val tenantAccessGranted: Boolean = false,
)

interface PrivacyConsentRepository {
    fun observeAll(): Flow<Map<String, PrivacyConsent>>

    suspend fun get(userId: String): PrivacyConsent?

    suspend fun save(userId: String, consent: PrivacyConsent)

    suspend fun clear(userId: String)
}

class ConsentRequiredException :
    IllegalStateException("Accept the current privacy notice before using RentEase.")

object PrivacyNoticeVersion {
    const val CURRENT = "1"
}
