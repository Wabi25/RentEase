package com.wabi25.rentease.feature.payments

import androidx.lifecycle.SavedStateHandle
import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import com.wabi25.rentease.core.database.BackendCacheDao
import com.wabi25.rentease.core.database.BackendCacheEntity
import com.wabi25.rentease.core.domain.auth.GoogleIdentityTokenProvider
import com.wabi25.rentease.core.domain.backend.BackendRepository
import com.wabi25.rentease.core.domain.backend.BackendRequest
import dagger.hilt.android.lifecycle.HiltViewModel
import java.util.UUID
import javax.inject.Inject
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.launch
import org.json.JSONArray
import org.json.JSONObject

data class AccessReviewItem(
    val id: String,
    val email: String,
    val name: String,
    val phone: String,
    val unitRequested: String,
    val status: String,
)

data class ProofReviewItem(
    val id: String,
    val tenantId: String,
    val tenancyId: String,
    val amountMinor: Long,
    val paidAt: String,
    val method: String,
    val reference: String,
    val note: String,
    val status: String,
    val rejectionReason: String?,
    val chargeIds: List<String>,
    val amountMismatch: Boolean = false,
    val duplicateProofIds: List<String>,
    val attachments: List<ProofReviewAttachment>,
)

data class ProofReviewAttachment(
    val id: String,
    val name: String,
    val mimeType: String,
)

data class ProofAsset(
    val name: String,
    val mimeType: String,
    val contentBase64: String,
)

data class PaymentRecord(
    val id: String,
    val tenantId: String,
    val amountMinor: Long,
    val paidAt: String,
    val method: String,
    val source: String,
    val allocations: List<Pair<String, Long>>,
    val status: String = "POSTED",
    val voidReason: String? = null,
)

enum class ProofQueueStatusFilter(val label: String) {
    ALL("All"),
    PENDING("Pending"),
    APPROVED("Approved"),
    DECLINED("Declined"),
}

data class PaymentsUiState(
    val accessRequests: List<AccessReviewItem> = emptyList(),
    val proofs: List<ProofReviewItem> = emptyList(),
    val payments: List<PaymentRecord> = emptyList(),
    val proofQueueStatusFilter: ProofQueueStatusFilter = ProofQueueStatusFilter.ALL,
    val proofTenantFilter: String = "",
    val proofMonthFilter: String = "",
    val notifications: List<JSONObject> = emptyList(),
    val paymentInfo: PropertyPaymentInfo = PropertyPaymentInfo(),
    val canWrite: Boolean = false,
    val fields: Map<String, String> = emptyMap(),
    val selectedAsset: ProofAsset? = null,
    val isLoading: Boolean = true,
    val isRefreshing: Boolean = false,
    val isSaving: Boolean = false,
    val errorMessage: String? = null,
    val message: String? = null,
) {
    val visibleProofs: List<ProofReviewItem>
        get() = filterProofQueue(proofs, proofQueueStatusFilter, proofTenantFilter, proofMonthFilter)
}

internal fun filterProofQueue(
    proofs: List<ProofReviewItem>,
    statusFilter: ProofQueueStatusFilter,
    tenantFilter: String,
    monthFilter: String,
): List<ProofReviewItem> {
    val tenant = tenantFilter.trim()
    val month = monthFilter.trim()
    return proofs.filter { proof ->
        val statusMatches = when (statusFilter) {
            ProofQueueStatusFilter.ALL -> true
            ProofQueueStatusFilter.PENDING -> proof.status in setOf("SUBMITTED", "RESUBMITTED", "RESUBMISSION_REQUESTED")
            ProofQueueStatusFilter.APPROVED -> proof.status == "APPROVED"
            ProofQueueStatusFilter.DECLINED -> proof.status == "REJECTED"
        }
        statusMatches &&
            (tenant.isBlank() || proof.tenantId.contains(tenant, ignoreCase = true)) &&
            (month.isBlank() || proof.paidAt.take(7) == month)
    }
}

data class PropertyPaymentInfo(
    val qrText: String = "",
    val instructions: String = "",
    val currencyCode: String = "PHP",
)

@HiltViewModel
class PaymentsViewModel @Inject constructor(
    savedStateHandle: SavedStateHandle,
    private val backendRepository: BackendRepository,
    private val tokenProvider: GoogleIdentityTokenProvider,
    private val cacheDao: BackendCacheDao,
) : ViewModel() {
    private val userId: String = checkNotNull(savedStateHandle["userId"])
    private val propertyId: String = checkNotNull(savedStateHandle["propertyId"])
    private var idToken: String? = null
    private val mutableState = MutableStateFlow(PaymentsUiState())
    val state = mutableState.asStateFlow()

    init {
        viewModelScope.launch {
            try {
                val access = cacheDao.getSnapshot(propertyId, "access-requests")?.payloadJson
                val payment = cacheDao.getSnapshot(propertyId, "payment-records")?.payloadJson
                val notifications = cacheDao.getSnapshot(propertyId, "notifications")?.payloadJson
                applySnapshots(access, payment, notifications)
            } catch (exception: CancellationException) {
                throw exception
            } catch (exception: Exception) {
                mutableState.value = state.value.copy(
                    errorMessage = exception.message ?: "Cached payment data could not be loaded.",
                )
            }
        }
    }

    fun refresh() {
        if (state.value.isRefreshing) return
        viewModelScope.launch {
            mutableState.value = state.value.copy(isLoading = true, isRefreshing = true, errorMessage = null)
            try {
                idToken = tokenProvider.requestAuthorizedToken(userId)
                    ?: error("Could not retrieve a Google sign-in token. Sign in again and retry.")
                val roleResponse = call("whoami")
                val role = JSONObject(roleResponse).optJSONObject("data")
                    ?.optJSONObject("property")?.optString("role").orEmpty().lowercase()
                val accessResponse = call("listAccessRequests")
                val paymentResponse = call("listPaymentRecords")
                val notificationResponse = call("listNotifications")
                val paymentInfoResponse = call("getTenantPaymentInfo")
                val accessData = JSONObject(accessResponse).getJSONObject("data")
                val paymentData = JSONObject(paymentResponse).getJSONObject("data")
                val notificationData = JSONObject(notificationResponse).getJSONObject("data")
                val paymentInfoData = JSONObject(paymentInfoResponse)
                    .getJSONObject("data")
                    .optJSONObject("paymentInfo") ?: JSONObject()
                val paymentInfo = PropertyPaymentInfo(
                    qrText = paymentInfoData.optString("qrText"),
                    instructions = paymentInfoData.optString("instructions"),
                    currencyCode = paymentInfoData.optString("currencyCode", "PHP"),
                )
                val requests = accessData.optJSONArray("records").objects().map { row ->
                    AccessReviewItem(
                        id = row.optString("id"),
                        email = row.optString("email"),
                        name = row.optString("name"),
                        phone = row.optString("phone"),
                        unitRequested = row.optString("unitRequested"),
                        status = row.optString("status"),
                    )
                }.filter { it.status == "PENDING" }
                val proofs = paymentData.optJSONArray("proofs").objects().map { row ->
                    ProofReviewItem(
                        id = row.optString("id"),
                        tenantId = row.optString("tenantId"),
                        tenancyId = row.optString("tenancyId"),
                        amountMinor = row.optLong("amountMinor"),
                        paidAt = row.optString("paidAt"),
                        method = row.optString("method"),
                        reference = row.optString("reference"),
                        note = row.optString("note"),
                        status = row.optString("status"),
                        rejectionReason = row.optString("rejectionReason").takeIf(String::isNotBlank),
                        chargeIds = row.optJSONArray("chargeIds").strings(),
                        amountMismatch = row.optBoolean("amountMismatch"),
                        duplicateProofIds = row.optJSONArray("duplicateProofIds").strings(),
                        attachments = row.optJSONArray("attachments").objects().map { file ->
                            ProofReviewAttachment(
                                id = file.optString("id"),
                                name = file.optString("name"),
                                mimeType = file.optString("mimeType"),
                            )
                        },
                    )
                }
                val allocationsByPaymentId = paymentData.optJSONArray("allocations").objects()
                    .groupBy { it.optString("paymentId") }
                val payments = paymentData.optJSONArray("payments").objects().map { row ->
                    PaymentRecord(
                        id = row.optString("id"),
                        tenantId = row.optString("tenantId"),
                        amountMinor = row.optLong("amountMinor"),
                        paidAt = row.optString("paidAt"),
                        method = row.optString("method"),
                        source = row.optString("source"),
                        allocations = allocationsByPaymentId[row.optString("id")].orEmpty().map { allocation ->
                            allocation.optString("chargeId") to allocation.optLong("amountMinor")
                        },
                        status = row.optString("status", "POSTED"),
                        voidReason = row.optString("voidReason").takeIf(String::isNotBlank),
                    )
                }
                cacheSnapshot("access-requests", accessData.toString())
                cacheSnapshot("payment-records", paymentData.toString())
                cacheSnapshot("notifications", notificationData.toString())
                mutableState.value = state.value.copy(
                    accessRequests = requests,
                    proofs = proofs,
                    payments = payments,
                    notifications = notificationData.optJSONArray("notifications").objects(),
                    paymentInfo = paymentInfo,
                    fields = state.value.fields + mapOf(
                        "paymentQrText" to paymentInfo.qrText,
                        "paymentInstructions" to paymentInfo.instructions,
                    ).filterKeys { it !in state.value.fields },
                    canWrite = role == "owner" || role == "admin",
                    isLoading = false,
                    isRefreshing = false,
                    errorMessage = null,
                )
            } catch (exception: CancellationException) {
                throw exception
            } catch (exception: Exception) {
                mutableState.value = state.value.copy(
                    isLoading = false,
                    isRefreshing = false,
                    errorMessage = exception.message ?: "Payment data could not be refreshed.",
                )
            }
        }
    }

    fun updateField(key: String, value: String) {
        mutableState.value = state.value.copy(fields = state.value.fields + (key to value), errorMessage = null)
    }

    fun setProofStatusFilter(filter: ProofQueueStatusFilter) {
        mutableState.value = state.value.copy(proofQueueStatusFilter = filter)
    }

    fun setProofTenantFilter(value: String) {
        mutableState.value = state.value.copy(proofTenantFilter = value)
    }

    fun setProofMonthFilter(value: String) {
        mutableState.value = state.value.copy(proofMonthFilter = value)
    }

    fun showError(message: String) {
        mutableState.value = state.value.copy(errorMessage = message)
    }

    fun approveAccess(request: AccessReviewItem) {
        val values = state.value.fields
        val payload = JSONObject()
            .put("requestId", request.id)
            .put("unitId", values["unitId"].orEmpty())
            .put("moveInDate", values["moveInDate"].orEmpty())
            .put("moveOutDate", values["moveOutDate"].orEmpty())
            .put("rentAmountMinor", values["rentAmountMinor"]?.toLongOrNull() ?: -1)
            .put("cadence", values["cadence"].orEmpty())
            .put("firstDueDate", values["firstDueDate"].orEmpty())
            .put("firstPeriodStartDate", values["firstPeriodStartDate"].orEmpty())
            .put("firstPeriodEndDate", values["firstPeriodEndDate"].orEmpty())
            .put("effectiveFromDate", values["effectiveFromDate"].orEmpty())
            .put("graceDays", values["graceDays"]?.toIntOrNull() ?: -1)
            .put("lateFeeAmountMinor", values["lateFeeAmountMinor"]?.toLongOrNull() ?: -1)
        values["tenantId"]?.trim()?.takeIf(String::isNotBlank)?.let { payload.put("tenantId", it) }
        mutate("approveAccessRequest", payload)
    }

    fun rejectAccess(request: AccessReviewItem) {
        mutate(
            "rejectAccessRequest",
            JSONObject()
                .put("requestId", request.id)
                .put("reason", state.value.fields["accessReason"].orEmpty()),
        )
    }

    fun approveProof(proof: ProofReviewItem) {
        val amount = state.value.fields["approvedAmount:${proof.id}"]?.toLongOrNull()
            ?: proof.amountMinor
        val allocations = parseAllocations(state.value.fields["allocations:${proof.id}"].orEmpty())
            .ifEmpty {
                proof.chargeIds.singleOrNull()?.let { listOf(it to amount) }.orEmpty()
            }
        mutate(
            "approveProof",
            JSONObject()
                .put("proofId", proof.id)
                .put("approvedAmountMinor", amount)
                .put("allocations", JSONArray().apply {
                    allocations.forEach { (chargeId, amountMinor) ->
                        put(JSONObject().put("chargeId", chargeId).put("amountMinor", amountMinor))
                    }
                }),
        )
    }

    fun rejectProof(proof: ProofReviewItem) {
        mutate(
            "rejectProof",
            JSONObject().put("proofId", proof.id).put("reason", state.value.fields["proofReason:${proof.id}"].orEmpty()),
        )
    }

    fun requestResubmission(proof: ProofReviewItem) {
        mutate(
            "requestProofResubmission",
            JSONObject().put("proofId", proof.id).put("reason", state.value.fields["proofReason:${proof.id}"].orEmpty()),
        )
    }

    fun recordCashPayment() {
        val values = state.value.fields
        val amount = values["cashAmountMinor"]?.toLongOrNull() ?: -1
        mutate(
            "recordCashPayment",
            JSONObject()
                .put("tenantId", values["cashTenantId"].orEmpty())
                .put("tenancyId", values["cashTenancyId"].orEmpty())
                .put("amountMinor", amount)
                .put("paidAt", values["cashPaidAt"].orEmpty())
                .put("allocations", JSONArray().put(
                    JSONObject()
                        .put("chargeId", values["cashChargeId"].orEmpty())
                        .put("amountMinor", amount),
                ))
                .put("note", values["cashNote"].orEmpty()),
        )
    }

    fun voidPayment(payment: PaymentRecord) {
        val reason = state.value.fields["paymentVoidReason:${payment.id}"].orEmpty().trim()
        if (reason.isBlank()) {
            mutableState.value = state.value.copy(errorMessage = "A reason is required to void a payment.")
            return
        }
        mutate(
            "voidPayment",
            JSONObject().put("paymentId", payment.id).put("reason", reason),
        )
    }

    fun markNotificationRead(notificationId: String) {
        mutate("markNotificationRead", JSONObject().put("notificationId", notificationId))
    }

    fun savePaymentInfo() {
        val values = state.value.fields
        mutate(
            "saveTenantPaymentInfo",
            JSONObject()
                .put("qrText", values["paymentQrText"].orEmpty())
                .put("instructions", values["paymentInstructions"].orEmpty()),
        )
    }

    fun loadProofAsset(proofFileId: String) {
        viewModelScope.launch {
            try {
                val data = JSONObject(call("getProofAsset", JSONObject().put("proofFileId", proofFileId)))
                    .getJSONObject("data")
                mutableState.value = state.value.copy(
                    selectedAsset = ProofAsset(
                        name = data.optString("name"),
                        mimeType = data.optString("mimeType"),
                        contentBase64 = data.optString("contentBase64"),
                    ),
                    errorMessage = null,
                )
            } catch (exception: CancellationException) {
                throw exception
            } catch (exception: Exception) {
                mutableState.value = state.value.copy(
                    errorMessage = exception.message ?: "Proof file could not be opened.",
                )
            }
        }
    }

    fun closeAsset() {
        mutableState.value = state.value.copy(selectedAsset = null)
    }

    private fun mutate(endpoint: String, payload: JSONObject) {
        if (!state.value.canWrite) {
            mutableState.value = state.value.copy(errorMessage = "Only property owners and admins can make this change.")
            return
        }
        if (state.value.isSaving) return
        viewModelScope.launch {
            mutableState.value = state.value.copy(isSaving = true, errorMessage = null, message = null)
            try {
                val response = call(endpoint, payload, UUID.randomUUID().toString(), mutating = true)
                JSONObject(response).optJSONObject("data")
                mutableState.value = state.value.copy(
                    isSaving = false,
                    message = "Change saved.",
                    fields = emptyMap(),
                )
                refresh()
            } catch (exception: CancellationException) {
                throw exception
            } catch (exception: Exception) {
                mutableState.value = state.value.copy(
                    isSaving = false,
                    errorMessage = exception.message ?: "The change could not be saved.",
                )
            }
        }
    }

    private suspend fun call(
        endpoint: String,
        payload: JSONObject = JSONObject(),
        clientRequestId: String? = null,
        mutating: Boolean = false,
    ): String {
        val token = idToken ?: tokenProvider.requestAuthorizedToken(userId)
            ?.also { idToken = it }
            ?: error("Could not retrieve a Google sign-in token.")
        val response = backendRepository.execute(
            BackendRequest(
                endpoint = endpoint,
                idToken = token,
                actorId = userId,
                propertyId = propertyId,
                payloadJson = payload.toString(),
                clientRequestId = clientRequestId,
                mutating = mutating,
            ),
        )
        if (!response.ok) error("$endpoint failed (${response.errorCode ?: response.httpStatus}).")
        return response.responseJson
    }

    private suspend fun cacheSnapshot(type: String, json: String) {
        cacheDao.upsertAll(
            listOf(
                BackendCacheEntity(
                    propertyId = propertyId,
                    recordType = type,
                    recordId = "snapshot",
                    payloadJson = json,
                    updatedAtEpochMillis = System.currentTimeMillis(),
                ),
            ),
        )
    }

    private fun applySnapshots(accessJson: String?, paymentJson: String?, notificationJson: String?) {
        val requests = accessJson?.let(::JSONObject)?.optJSONArray("records").objects().map { row ->
            AccessReviewItem(
                id = row.optString("id"),
                email = row.optString("email"),
                name = row.optString("name"),
                phone = row.optString("phone"),
                unitRequested = row.optString("unitRequested"),
                status = row.optString("status"),
            )
        }.orEmpty().filter { it.status == "PENDING" }
        val paymentData = paymentJson?.let(::JSONObject)
        val proofs = paymentData?.optJSONArray("proofs").objects().map { row ->
            ProofReviewItem(
                id = row.optString("id"),
                tenantId = row.optString("tenantId"),
                tenancyId = row.optString("tenancyId"),
                amountMinor = row.optLong("amountMinor"),
                paidAt = row.optString("paidAt"),
                method = row.optString("method"),
                reference = row.optString("reference"),
                note = row.optString("note"),
                status = row.optString("status"),
                rejectionReason = row.optString("rejectionReason").takeIf(String::isNotBlank),
                chargeIds = row.optJSONArray("chargeIds").strings(),
                amountMismatch = row.optBoolean("amountMismatch"),
                duplicateProofIds = row.optJSONArray("duplicateProofIds").strings(),
                attachments = row.optJSONArray("attachments").objects().map { file ->
                    ProofReviewAttachment(file.optString("id"), file.optString("name"), file.optString("mimeType"))
                },
            )
        }.orEmpty()
        val payments = paymentData?.optJSONArray("payments").objects().map { row ->
            PaymentRecord(
                row.optString("id"),
                row.optString("tenantId"),
                row.optLong("amountMinor"),
                row.optString("paidAt"),
                row.optString("method"),
                row.optString("source"),
                paymentData?.optJSONArray("allocations").objects()
                    .filter { it.optString("paymentId") == row.optString("id") }
                    .map { it.optString("chargeId") to it.optLong("amountMinor") },
                row.optString("status", "POSTED"),
                row.optString("voidReason").takeIf(String::isNotBlank),
            )
        }
        val notifications = notificationJson?.let(::JSONObject)
            ?.optJSONArray("notifications").objects().orEmpty()
        mutableState.value = state.value.copy(
            accessRequests = requests,
            proofs = proofs,
            payments = payments,
            notifications = notifications,
            isLoading = false,
        )
    }

    private fun parseAllocations(value: String): List<Pair<String, Long>> =
        value.split(',').mapNotNull { item ->
            val parts = item.trim().split('=')
            if (parts.size != 2) return@mapNotNull null
            val amount = parts[1].trim().toLongOrNull() ?: return@mapNotNull null
            parts[0].trim().takeIf(String::isNotBlank)?.let { it to amount }
        }

    private fun JSONArray?.objects(): List<JSONObject> =
        (0 until (this?.length() ?: 0)).mapNotNull { this?.optJSONObject(it) }

    private fun JSONArray?.strings(): List<String> =
        (0 until (this?.length() ?: 0)).mapNotNull { this?.optString(it) }
}
