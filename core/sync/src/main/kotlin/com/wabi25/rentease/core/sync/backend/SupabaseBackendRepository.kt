package com.wabi25.rentease.core.sync.backend

import android.content.Context
import android.util.Base64
import com.wabi25.rentease.core.domain.backend.BackendConfigurationException
import com.wabi25.rentease.core.domain.backend.BackendRepository
import com.wabi25.rentease.core.domain.backend.BackendRequest
import com.wabi25.rentease.core.domain.backend.BackendRequestException
import com.wabi25.rentease.core.domain.backend.BackendResponse
import com.wabi25.rentease.core.domain.consent.PrivacyConsent
import com.wabi25.rentease.core.domain.consent.PrivacyConsentRepository
import com.wabi25.rentease.core.domain.consent.PrivacyNoticeVersion
import com.wabi25.rentease.core.sync.consent.prepareTenantAccessPayload
import com.wabi25.rentease.core.sync.consent.shouldPersistConsentBootstrap
import dagger.hilt.android.qualifiers.ApplicationContext
import java.net.HttpURLConnection
import java.net.URL
import java.security.MessageDigest
import javax.inject.Inject
import javax.inject.Singleton
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import org.json.JSONObject

@Singleton
class SupabaseBackendRepository @Inject constructor(
    @param:ApplicationContext private val context: Context,
    private val consentRepository: PrivacyConsentRepository,
) : BackendRepository {
    override suspend fun execute(request: BackendRequest): BackendResponse = withContext(Dispatchers.IO) {
        require(request.endpoint.isNotBlank()) { "Backend endpoint is required." }
        require(request.idToken.isNotBlank()) { "Google ID token is required for Supabase sign-in." }
        if (request.mutating) {
            require(!request.clientRequestId.isNullOrBlank()) {
                "Mutating API requests require a clientRequestId."
            }
        }
        val config = configuration()
        val accessToken = exchangeGoogleToken(config, request.idToken)
        if (request.endpoint == "getProofAsset") {
            return@withContext getProofAsset(config, accessToken, request)
        }
        val requestPayload = prepareTenantAccessPayload(request.endpoint, request.payloadJson)
        val uploadFiles = if (request.endpoint == "uploadProof") {
            prepareUploadMetadata(requestPayload)
        } else {
            null
        }
        val payload = JSONObject()
            .put("p_endpoint", request.endpoint)
            .put("p_property_id", request.propertyId)
            .put("p_payload", uploadFiles?.metadata ?: requestPayload)
            .put("p_client_request_id", request.clientRequestId)
        val response = post(
            URL("${config.url}/rest/v1/rpc/rentease_api"),
            config.anonKey,
            accessToken,
            payload,
        )
        if (!response.ok || uploadFiles == null) {
            if (response.ok) persistConsentBootstrap(request, response)
            return@withContext response
        }
        try {
            uploadFiles.files.forEachIndexed { index, file ->
                val path = JSONObject(response.responseJson)
                    .getJSONObject("data")
                    .getJSONArray("files")
                    .getJSONObject(index)
                    .getString("path")
                uploadProofFile(config, accessToken, path, file)
            }
            response.also { persistConsentBootstrap(request, it) }
        } catch (exception: Exception) {
            throw BackendRequestException(
                "SUPABASE_PROOF_UPLOAD_FAILED",
                0,
                exception.message ?: "A proof file could not be uploaded.",
            )
        }
    }

    private suspend fun persistConsentBootstrap(
        request: BackendRequest,
        response: BackendResponse,
    ) {
        if (!shouldPersistConsentBootstrap(request.endpoint, request.payloadJson, response.ok)) return
        val actorId = request.actorId?.takeIf(String::isNotBlank)
            ?: throw IllegalArgumentException("Google account ID is required for consent.")
        val data = JSONObject(response.responseJson).optJSONObject("data")
            ?: throw IllegalStateException("Supabase response is missing consent data.")
        val accessRequest = request.endpoint == "requestAccess" &&
            data.optString("status").equals("Submitted", ignoreCase = true)
        val requestId = data.optString("requestId").takeIf(String::isNotBlank)
        val propertyId = data.optString("propertyId").takeIf(String::isNotBlank)
            ?: request.propertyId?.takeIf(String::isNotBlank)
        if (accessRequest) {
            requireNotNull(requestId) { "Supabase response is missing the access request ID." }
            requireNotNull(propertyId) { "Supabase response is missing the access request property." }
        }
        val consent = data.optJSONObject("consent")
        val version = consent?.optString("version")?.takeIf(String::isNotBlank)
            ?: PrivacyNoticeVersion.CURRENT
        val acceptedAt = consent?.optString("acceptedAt")?.takeIf(String::isNotBlank)
            ?: java.time.Instant.now().toString()
        consentRepository.save(
            actorId,
            PrivacyConsent(
                version = version,
                acceptedAt = acceptedAt,
                accessRequestPending = accessRequest,
                accessRequestId = requestId.takeIf { accessRequest },
                accessRequestPropertyId = propertyId.takeIf { accessRequest },
            ),
        )
    }

    private fun exchangeGoogleToken(config: SupabaseConfig, idToken: String): String {
        val response = post(
            URL("${config.url}/auth/v1/token?grant_type=id_token"),
            config.anonKey,
            config.anonKey,
            JSONObject().put("provider", "google").put("id_token", idToken),
        )
        if (!response.ok) {
            throw BackendRequestException(
                response.errorCode ?: "SUPABASE_AUTH_FAILED",
                response.httpStatus,
                "Supabase rejected Google sign-in (${response.errorCode ?: response.httpStatus}).",
            )
        }
        return JSONObject(response.responseJson).optString("access_token")
            .takeIf(String::isNotBlank)
            ?: throw BackendRequestException(
                "SUPABASE_AUTH_INVALID_RESPONSE",
                response.httpStatus,
                "Supabase sign-in did not return an access token.",
            )
    }

    private fun post(
        url: URL,
        anonKey: String,
        bearerToken: String,
        body: JSONObject,
    ): BackendResponse {
        val connection = (url.openConnection() as HttpURLConnection).apply {
            requestMethod = "POST"
            connectTimeout = CONNECT_TIMEOUT_MILLIS
            readTimeout = READ_TIMEOUT_MILLIS
            doOutput = true
            setRequestProperty("Content-Type", "application/json; charset=utf-8")
            setRequestProperty("Accept", "application/json")
            setRequestProperty("apikey", anonKey)
            setRequestProperty("Authorization", "Bearer $bearerToken")
        }
        try {
            connection.outputStream.use { it.write(body.toString().toByteArray(Charsets.UTF_8)) }
            val status = connection.responseCode
            val stream = if (status >= 400) connection.errorStream else connection.inputStream
            val responseBody = stream?.bufferedReader(Charsets.UTF_8)?.use { it.readText() }.orEmpty()
            val responseJson = runCatching { JSONObject(responseBody) }
                .getOrElse { JSONObject().put("message", responseBody.take(512)) }
            val errorCode = responseJson.optString("code")
                .takeIf(String::isNotBlank)
                ?: responseJson.optString("error_code").takeIf(String::isNotBlank)
            return BackendResponse(
                httpStatus = status,
                ok = status in 200..299 && responseJson.optBoolean("ok", status in 200..299),
                responseJson = responseBody,
                errorCode = errorCode,
            )
        } finally {
            connection.disconnect()
        }
    }

    private fun prepareUploadMetadata(payload: JSONObject): PreparedProofUpload {
        val files = payload.optJSONArray("files")
            ?: throw IllegalArgumentException("Proof files are required.")
        require(files.length() in 1..5) { "Attach between one and five files." }
        val metadata = org.json.JSONArray()
        val uploads = buildList {
            for (index in 0 until files.length()) {
                val file = files.optJSONObject(index)
                    ?: throw IllegalArgumentException("A proof file entry is invalid.")
                val bytes = try {
                    Base64.decode(file.optString("contentBase64"), Base64.DEFAULT)
                } catch (exception: IllegalArgumentException) {
                    throw IllegalArgumentException("A proof file could not be decoded.", exception)
                }
                require(bytes.size in 1 until MAX_PROOF_FILE_BYTES) {
                    "Proof files must be smaller than 2 MB."
                }
                val digest = MessageDigest.getInstance("SHA-256")
                    .digest(bytes)
                    .joinToString("") { byte -> "%02x".format(byte) }
                require(digest == file.optString("sha256")) { "A proof file hash did not match its content." }
                val mimeType = file.optString("mimeType")
                require(mimeType in ALLOWED_PROOF_MIME_TYPES) {
                    "Proof files must be JPEG, PNG, or PDF."
                }
                metadata.put(
                    JSONObject()
                        .put("name", file.optString("name"))
                        .put("mimeType", mimeType)
                        .put("sha256", digest)
                        .put("sizeBytes", bytes.size),
                )
                add(ProofUpload(file.optString("name"), mimeType, bytes))
            }
        }
        payload.put("files", metadata)
        return PreparedProofUpload(payload, uploads)
    }

    private fun uploadProofFile(
        config: SupabaseConfig,
        accessToken: String,
        path: String,
        file: ProofUpload,
    ) {
        val uploadUrl = URL("${config.url}/storage/v1/object/rental-proofs/${encodePath(path)}")
        val result = rawRequest(
            uploadUrl,
            method = "POST",
            anonKey = config.anonKey,
            bearerToken = accessToken,
            contentType = file.mimeType,
            body = file.bytes,
        )
        if (result.status in 200..299) return
        if (result.status == HttpURLConnection.HTTP_CONFLICT || result.status == HttpURLConnection.HTTP_BAD_REQUEST) {
            val existing = rawRequest(uploadUrl, "GET", config.anonKey, accessToken)
            if (existing.status in 200..299 && existing.body.contentEquals(file.bytes)) return
        }
        throw BackendRequestException(
            "SUPABASE_STORAGE_UPLOAD_FAILED",
            result.status,
            "Supabase Storage rejected a proof upload (HTTP ${result.status}).",
        )
    }

    private fun getProofAsset(
        config: SupabaseConfig,
        accessToken: String,
        request: BackendRequest,
    ): BackendResponse {
        val fileId = JSONObject(request.payloadJson).optString("proofFileId")
        require(fileId.isNotBlank()) { "Proof file ID is required." }
        val metadataResponse = rawRequest(
            URL("${config.url}/rest/v1/proof_files?select=name,mime_type,object_path&id=eq.${encodeQueryValue(fileId)}&limit=1"),
            "GET",
            config.anonKey,
            accessToken,
        )
        if (metadataResponse.status !in 200..299) {
            return BackendResponse(
                metadataResponse.status,
                false,
                metadataResponse.body.toString(Charsets.UTF_8),
            )
        }
        val metadata = org.json.JSONArray(String(metadataResponse.body, Charsets.UTF_8))
            .optJSONObject(0)
            ?: throw BackendRequestException(
                "PROOF_FILE_NOT_FOUND",
                404,
                "The proof file is unavailable to this account.",
            )
        val fileResponse = rawRequest(
            URL("${config.url}/storage/v1/object/rental-proofs/${encodePath(metadata.getString("object_path"))}"),
            "GET",
            config.anonKey,
            accessToken,
        )
        if (fileResponse.status !in 200..299) {
            throw BackendRequestException(
                "SUPABASE_STORAGE_DOWNLOAD_FAILED",
                fileResponse.status,
                "The proof file could not be opened (HTTP ${fileResponse.status}).",
            )
        }
        val responseBody = JSONObject()
            .put("ok", true)
            .put(
                "data",
                JSONObject()
                    .put("name", metadata.optString("name"))
                    .put("mimeType", metadata.optString("mime_type"))
                    .put("contentBase64", Base64.encodeToString(fileResponse.body, Base64.NO_WRAP)),
            )
        return BackendResponse(200, true, responseBody.toString())
    }

    private fun rawRequest(
        url: URL,
        method: String,
        anonKey: String,
        bearerToken: String,
        contentType: String? = null,
        body: ByteArray? = null,
    ): RawResponse {
        val connection = (url.openConnection() as HttpURLConnection).apply {
            requestMethod = method
            connectTimeout = CONNECT_TIMEOUT_MILLIS
            readTimeout = READ_TIMEOUT_MILLIS
            setRequestProperty("apikey", anonKey)
            setRequestProperty("Authorization", "Bearer $bearerToken")
            contentType?.let { setRequestProperty("Content-Type", it) }
            if (body != null) doOutput = true
        }
        try {
            if (body != null) connection.outputStream.use { it.write(body) }
            val status = connection.responseCode
            val stream = if (status >= 400) connection.errorStream else connection.inputStream
            return RawResponse(status, stream?.use { it.readBytes() } ?: ByteArray(0))
        } finally {
            connection.disconnect()
        }
    }

    private fun encodePath(path: String): String =
        path.split('/').joinToString("/") { java.net.URLEncoder.encode(it, Charsets.UTF_8.name()) }

    private fun encodeQueryValue(value: String): String =
        java.net.URLEncoder.encode(value, Charsets.UTF_8.name())

    private fun configuration(): SupabaseConfig {
        val url = stringResource("supabase_url")
        val anonKey = stringResource("supabase_anon_key")
        if (url.isBlank() || anonKey.isBlank()) {
            throw BackendConfigurationException(
                "Set SUPABASE_URL and SUPABASE_ANON_KEY in local.properties to use Supabase.",
            )
        }
        val normalized = url.trim().trimEnd('/')
        require(normalized.startsWith("https://")) { "Supabase URL must use HTTPS." }
        return SupabaseConfig(normalized, anonKey.trim())
    }

    private fun stringResource(name: String): String {
        val resourceId = context.resources.getIdentifier(name, "string", context.packageName)
        return resourceId.takeIf { it != 0 }?.let(context::getString)?.trim().orEmpty()
    }

    private data class SupabaseConfig(val url: String, val anonKey: String)

    private data class ProofUpload(val name: String, val mimeType: String, val bytes: ByteArray)

    private data class PreparedProofUpload(
        val metadata: JSONObject,
        val files: List<ProofUpload>,
    )

    private data class RawResponse(val status: Int, val body: ByteArray)

    private companion object {
        const val CONNECT_TIMEOUT_MILLIS = 15_000
        const val READ_TIMEOUT_MILLIS = 30_000
        const val MAX_PROOF_FILE_BYTES = 2 * 1024 * 1024
        val ALLOWED_PROOF_MIME_TYPES = setOf("image/jpeg", "image/png", "application/pdf")
    }
}
