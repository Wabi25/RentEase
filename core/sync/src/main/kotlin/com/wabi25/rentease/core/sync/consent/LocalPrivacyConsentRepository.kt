package com.wabi25.rentease.core.sync.consent

import android.content.Context
import android.util.Base64
import com.wabi25.rentease.core.domain.consent.PrivacyConsent
import com.wabi25.rentease.core.domain.consent.PrivacyConsentRepository
import dagger.Binds
import dagger.Module
import dagger.hilt.InstallIn
import dagger.hilt.android.qualifiers.ApplicationContext
import dagger.hilt.components.SingletonComponent
import javax.inject.Inject
import javax.inject.Singleton
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.asStateFlow

@Singleton
class LocalPrivacyConsentRepository @Inject constructor(
    @param:ApplicationContext context: Context,
) : PrivacyConsentRepository {
    private val preferences = context.getSharedPreferences(PREFERENCES_NAME, Context.MODE_PRIVATE)
    private val consents = MutableStateFlow(readAll())

    override fun observeAll(): Flow<Map<String, PrivacyConsent>> = consents.asStateFlow()

    override suspend fun get(userId: String): PrivacyConsent? = consents.value[userId]

    override suspend fun save(userId: String, consent: PrivacyConsent) {
        require(userId.isNotBlank())
        val key = userKey(userId)
        preferences.edit()
            .putString("$key.version", consent.version)
            .putString("$key.accepted_at", consent.acceptedAt)
            .putBoolean("$key.access_request_pending", consent.accessRequestPending)
            .putString("$key.access_request_id", consent.accessRequestId)
            .putString("$key.access_request_property_id", consent.accessRequestPropertyId)
            .putString("$key.access_request_rejection_reason", consent.accessRequestRejectionReason)
            .putBoolean("$key.tenant_access_granted", consent.tenantAccessGranted)
            .apply()
        consents.value = consents.value + (userId to consent)
    }

    override suspend fun clear(userId: String) {
        val key = userKey(userId)
        preferences.edit()
            .remove("$key.version")
            .remove("$key.accepted_at")
            .remove("$key.access_request_pending")
            .remove("$key.access_request_id")
            .remove("$key.access_request_property_id")
            .remove("$key.access_request_rejection_reason")
            .remove("$key.tenant_access_granted")
            .apply()
        consents.value = consents.value - userId
    }

    private fun readAll(): Map<String, PrivacyConsent> = preferences.all.keys
        .filter { it.startsWith(CONSENT_PREFIX) && it.endsWith(VERSION_SUFFIX) }
        .mapNotNull { versionKey ->
            val encodedUserId = versionKey.removePrefix(CONSENT_PREFIX).removeSuffix(VERSION_SUFFIX)
            val acceptedAtKey = "$CONSENT_PREFIX$encodedUserId$ACCEPTED_AT_SUFFIX"
            val userId = runCatching {
                String(Base64.decode(encodedUserId, Base64.URL_SAFE or Base64.NO_WRAP), Charsets.UTF_8)
            }.getOrNull()?.takeIf(String::isNotBlank) ?: return@mapNotNull null
            val version = preferences.getString(versionKey, null) ?: return@mapNotNull null
            val acceptedAt = preferences.getString(acceptedAtKey, null) ?: return@mapNotNull null
            val accessRequestPending = preferences.getBoolean(
                "$CONSENT_PREFIX$encodedUserId$ACCESS_REQUEST_PENDING_SUFFIX",
                false,
            )
            val accessRequestId = preferences.getString(
                "$CONSENT_PREFIX$encodedUserId$ACCESS_REQUEST_ID_SUFFIX",
                null,
            )
            val accessRequestPropertyId = preferences.getString(
                "$CONSENT_PREFIX$encodedUserId$ACCESS_REQUEST_PROPERTY_ID_SUFFIX",
                null,
            )
            val rejectionReason = preferences.getString(
                "$CONSENT_PREFIX$encodedUserId$ACCESS_REQUEST_REJECTION_REASON_SUFFIX",
                null,
            )
            val tenantAccessGranted = preferences.getBoolean(
                "$CONSENT_PREFIX$encodedUserId$TENANT_ACCESS_GRANTED_SUFFIX",
                false,
            )
            userId to PrivacyConsent(
                version = version,
                acceptedAt = acceptedAt,
                accessRequestPending = accessRequestPending,
                accessRequestId = accessRequestId,
                accessRequestPropertyId = accessRequestPropertyId,
                accessRequestRejectionReason = rejectionReason,
                tenantAccessGranted = tenantAccessGranted,
            )
        }
        .toMap()

    private fun userKey(userId: String): String {
        val encoded = Base64.encodeToString(
            userId.toByteArray(Charsets.UTF_8),
            Base64.URL_SAFE or Base64.NO_WRAP or Base64.NO_PADDING,
        )
        return "$CONSENT_PREFIX$encoded"
    }

    private companion object {
        const val PREFERENCES_NAME = "rentease_privacy_consent"
        const val CONSENT_PREFIX = "user."
        const val VERSION_SUFFIX = ".version"
        const val ACCEPTED_AT_SUFFIX = ".accepted_at"
        const val ACCESS_REQUEST_PENDING_SUFFIX = ".access_request_pending"
        const val ACCESS_REQUEST_ID_SUFFIX = ".access_request_id"
        const val ACCESS_REQUEST_PROPERTY_ID_SUFFIX = ".access_request_property_id"
        const val ACCESS_REQUEST_REJECTION_REASON_SUFFIX = ".access_request_rejection_reason"
        const val TENANT_ACCESS_GRANTED_SUFFIX = ".tenant_access_granted"
    }
}

@Module
@InstallIn(SingletonComponent::class)
abstract class PrivacyConsentRepositoryModule {
    @Binds
    @Singleton
    abstract fun bindPrivacyConsentRepository(
        repository: LocalPrivacyConsentRepository,
    ): PrivacyConsentRepository
}
