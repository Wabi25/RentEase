package com.wabi25.rentease.core.sync.backend

import android.content.Context
import com.wabi25.rentease.core.domain.backend.BackendConfigurationException
import com.wabi25.rentease.core.domain.backend.BackendProvider
import com.wabi25.rentease.core.domain.backend.BackendProviderSelection
import com.wabi25.rentease.core.domain.backend.BackendRepository
import com.wabi25.rentease.core.domain.backend.BackendRequest
import com.wabi25.rentease.core.domain.backend.BackendResponse
import com.wabi25.rentease.core.domain.consent.ConsentRequiredException
import com.wabi25.rentease.core.domain.consent.PrivacyConsent
import com.wabi25.rentease.core.domain.consent.PrivacyConsentRepository
import com.wabi25.rentease.core.domain.consent.PrivacyNoticeVersion
import com.wabi25.rentease.core.sync.consent.shouldPersistConsentBootstrap
import dagger.Module
import dagger.Provides
import dagger.hilt.InstallIn
import dagger.hilt.android.qualifiers.ApplicationContext
import dagger.hilt.components.SingletonComponent
import java.net.HttpURLConnection
import java.net.URL
import javax.inject.Inject
import javax.inject.Singleton
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import org.json.JSONObject

@Singleton
class AppsScriptBackendRepository @Inject constructor(
    @param:ApplicationContext private val context: Context,
    private val consentRepository: PrivacyConsentRepository,
) : BackendRepository {
    override suspend fun execute(request: BackendRequest): BackendResponse = withContext(Dispatchers.IO) {
        require(request.endpoint.isNotBlank()) { "Backend endpoint is required." }
        require(request.idToken.isNotBlank()) { "Google ID token is required for every API request." }
        val actorId = request.actorId?.takeIf(String::isNotBlank)
            ?: throw IllegalArgumentException("Google account ID is required for every API request.")
        if (request.mutating) {
            require(!request.clientRequestId.isNullOrBlank()) {
                "Mutating API requests require a clientRequestId."
            }
        }
        if (request.endpoint !in CONSENT_BOOTSTRAP_ENDPOINTS &&
            consentRepository.get(actorId)?.version != currentPrivacyNoticeVersion()
        ) {
            throw ConsentRequiredException()
        }

        val url = URL(configuredApiUrl())
        val connection = (url.openConnection() as HttpURLConnection).apply {
            requestMethod = "POST"
            connectTimeout = CONNECT_TIMEOUT_MILLIS
            readTimeout = READ_TIMEOUT_MILLIS
            doOutput = true
            instanceFollowRedirects = true
            setRequestProperty("Content-Type", "application/json; charset=utf-8")
            setRequestProperty("Accept", "application/json")
        }
        try {
            val body = JSONObject()
                .put("apiVersion", API_VERSION)
                .put("endpoint", request.endpoint)
                .put("idToken", request.idToken)
                .put("propertyId", request.propertyId)
                .put("clientRequestId", request.clientRequestId)
                .put("since", request.since)
                .put("payload", JSONObject(request.payloadJson))
            connection.outputStream.use { output ->
                output.write(body.toString().toByteArray(Charsets.UTF_8))
            }
            val status = connection.responseCode
            val responseStream = if (status >= 400) connection.errorStream else connection.inputStream
            val responseBody = responseStream?.bufferedReader(Charsets.UTF_8)?.use { it.readText() }.orEmpty()
            val responseJson = runCatching { JSONObject(responseBody) }
                .getOrElse {
                    throw IllegalStateException("Apps Script returned a non-JSON response (HTTP $status).", it)
                }
            val errorCode = responseJson.optJSONObject("error")?.optString("code")
                ?.takeIf(String::isNotBlank)
            if (errorCode == CONSENT_REQUIRED_ERROR) consentRepository.clear(actorId)
            if (status in 200..299 && responseJson.optBoolean("ok") &&
                shouldPersistConsentBootstrap(request.endpoint, request.payloadJson, responseOk = true)
            ) {
                val data = responseJson.optJSONObject("data")
                val consent = data?.optJSONObject("consent")
                val version = consent?.optString("version").orEmpty()
                val acceptedAt = consent?.optString("acceptedAt").orEmpty()
                if (version.isNotBlank() && acceptedAt.isNotBlank()) {
                    val accessRequest = request.endpoint == "requestAccess" &&
                        data?.optString("status") == "Submitted"
                    consentRepository.save(
                        actorId,
                        PrivacyConsent(
                            version = version,
                            acceptedAt = acceptedAt,
                            accessRequestPending = accessRequest,
                            accessRequestId = data?.optString("requestId")?.takeIf(String::isNotBlank),
                            accessRequestPropertyId = request.propertyId.takeIf { accessRequest },
                        ),
                    )
                }
            }
            BackendResponse(
                httpStatus = status,
                ok = status in 200..299 && responseJson.optBoolean("ok"),
                responseJson = responseBody,
                errorCode = errorCode,
            )
        } finally {
            connection.disconnect()
        }
    }

    private fun configuredApiUrl(): String {
        val resourceId = context.resources.getIdentifier(
            "apps_script_api_url",
            "string",
            context.packageName,
        )
        val value = resourceId.takeIf { it != 0 }?.let(context::getString)?.trim().orEmpty()
        if (value.isBlank()) {
            throw BackendConfigurationException(
                "Set APPS_SCRIPT_API_URL to the deployed Google Apps Script Web App URL.",
            )
        }
        require(value.startsWith("https://")) { "Apps Script API URL must use HTTPS." }
        return value
    }

    private fun currentPrivacyNoticeVersion(): String {
        val resourceId = context.resources.getIdentifier(
            "privacy_notice_version",
            "string",
            context.packageName,
        )
        return resourceId.takeIf { it != 0 }?.let(context::getString)?.trim()
            ?.takeIf(String::isNotBlank)
            ?: PrivacyNoticeVersion.CURRENT
    }

    private companion object {
        const val API_VERSION = 1
        const val CONSENT_REQUIRED_ERROR = "CONSENT_REQUIRED"
        const val CONNECT_TIMEOUT_MILLIS = 15_000
        const val READ_TIMEOUT_MILLIS = 30_000
        val CONSENT_BOOTSTRAP_ENDPOINTS = setOf("acceptConsent", "acceptInvite", "requestAccess")
    }
}

@Module
@InstallIn(SingletonComponent::class)
object BackendRepositoryModule {
    @Provides
    @Singleton
    fun provideBackendRepository(
        selection: BackendProviderSelection,
        sheets: AppsScriptBackendRepository,
        supabase: SupabaseBackendRepository,
        demo: DemoBackendRepository,
    ): BackendRepository = object : BackendRepository {
        override suspend fun execute(request: BackendRequest): BackendResponse =
            when (selection.selectedProvider.value) {
                BackendProvider.SHEETS -> sheets.execute(request)
                BackendProvider.SUPABASE -> supabase.execute(request)
                BackendProvider.DEMO -> demo.execute(request)
            }
    }
}
