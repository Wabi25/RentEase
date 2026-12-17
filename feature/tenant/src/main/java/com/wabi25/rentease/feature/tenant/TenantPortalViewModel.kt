package com.wabi25.rentease.feature.tenant

import android.Manifest
import android.app.NotificationChannel
import android.app.NotificationManager
import android.content.Context
import android.content.pm.PackageManager
import android.os.Build
import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import androidx.core.app.NotificationCompat
import androidx.core.content.ContextCompat
import com.wabi25.rentease.core.database.BackendCacheDao
import com.wabi25.rentease.core.database.BackendCacheEntity
import com.wabi25.rentease.core.database.SyncOutboxDao
import com.wabi25.rentease.core.database.SyncOutboxEntity
import com.wabi25.rentease.core.domain.auth.GoogleIdentityTokenProvider
import com.wabi25.rentease.core.domain.backend.BackendRepository
import com.wabi25.rentease.core.domain.backend.BackendRequest
import com.wabi25.rentease.core.sync.proof.TenantProofSyncScheduler
import dagger.hilt.android.qualifiers.ApplicationContext
import dagger.hilt.android.lifecycle.HiltViewModel
import java.util.UUID
import javax.inject.Inject
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.collectLatest
import kotlinx.coroutines.launch
import org.json.JSONArray
import org.json.JSONObject

data class ProofDueOption(
    val chargeId: String,
    val label: String,
    val periodLabel: String,
    val dueDate: String,
)

data class ProofSubmission(
    val id: String,
    val status: String,
    val amountMinor: Long,
    val paidAt: String,
    val method: String,
    val reference: String,
    val rejectionReason: String?,
    val revisionNumber: Int,
    val chargeIds: List<String>,
)

data class TenantPaymentInfo(
    val qrText: String = "",
    val instructions: String = "",
    val currencyCode: String = "PHP",
)

data class TenantInvoiceLine(
    val description: String,
    val amountMinor: Long,
)

data class TenantInvoice(
    val id: String,
    val invoiceNumber: String,
    val status: String,
    val issueDate: String,
    val dueDate: String,
    val totalAmountMinor: Long,
    val currencyCode: String,
    val lines: List<TenantInvoiceLine>,
)

data class TenantPortalUiState(
    val proofs: List<ProofSubmission> = emptyList(),
    val dueOptions: List<ProofDueOption> = emptyList(),
    val notifications: List<String> = emptyList(),
    val paymentInfo: TenantPaymentInfo = TenantPaymentInfo(),
    val invoices: List<TenantInvoice> = emptyList(),
    val selectedChargeIds: Set<String> = emptySet(),
    val amountMinor: String = "",
    val paidAt: String = "",
    val method: String = "",
    val reference: String = "",
    val note: String = "",
    val resubmittingProofId: String? = null,
    val isLoading: Boolean = true,
    val isRefreshing: Boolean = false,
    val isSubmitting: Boolean = false,
    val message: String? = null,
    val errorMessage: String? = null,
)

data class ProofFileData(
    val name: String,
    val mimeType: String,
    val contentBase64: String,
    val sha256: String,
)

@HiltViewModel
class TenantPortalViewModel @Inject constructor(
    @param:ApplicationContext private val context: Context,
    private val backendRepository: BackendRepository,
    private val tokenProvider: GoogleIdentityTokenProvider,
    private val outboxDao: SyncOutboxDao,
    private val cacheDao: BackendCacheDao,
    private val syncScheduler: TenantProofSyncScheduler,
) : ViewModel() {
    private val mutableState = MutableStateFlow(TenantPortalUiState())
    val state = mutableState.asStateFlow()

    fun observeCache(userId: String, propertyId: String) {
        viewModelScope.launch {
            cacheDao.observe(propertyId, CACHE_TYPE).collectLatest { records ->
                records.firstOrNull()?.let { applySnapshot(it.payloadJson, userId, propertyId) }
            }
        }
    }

    fun refresh(userId: String, propertyId: String) {
        if (state.value.isRefreshing) return
        viewModelScope.launch {
            mutableState.value = state.value.copy(isLoading = true, isRefreshing = true, errorMessage = null)
            try {
                val token = tokenProvider.requestAuthorizedToken(userId)
                    ?: error("Could not retrieve a Google sign-in token. Sign in again and retry.")
                val response = backendRepository.execute(
                    BackendRequest(
                        endpoint = "listMyProofs",
                        idToken = token,
                        actorId = userId,
                        propertyId = propertyId,
                        payloadJson = JSONObject().put("sinceEpochMillis", 0).toString(),
                    ),
                )
                if (!response.ok) {
                    error("Submissions could not be refreshed (${response.errorCode ?: response.httpStatus}).")
                }
                val data = JSONObject(response.responseJson).getJSONObject("data")
                val paymentResponse = backendRepository.execute(
                    BackendRequest(
                        endpoint = "getTenantPaymentInfo",
                        idToken = token,
                        actorId = userId,
                        propertyId = propertyId,
                    ),
                )
                if (!paymentResponse.ok) {
                    error("Property payment details could not be loaded (${paymentResponse.errorCode ?: paymentResponse.httpStatus}).")
                }
                val paymentInfoJson = JSONObject(paymentResponse.responseJson)
                    .getJSONObject("data")
                    .optJSONObject("paymentInfo") ?: JSONObject()
                val paymentInfo = TenantPaymentInfo(
                    qrText = paymentInfoJson.optString("qrText"),
                    instructions = paymentInfoJson.optString("instructions"),
                    currencyCode = paymentInfoJson.optString("currencyCode", "PHP"),
                )
                val invoiceResponse = backendRepository.execute(
                    BackendRequest(
                        endpoint = "listMyInvoices",
                        idToken = token,
                        actorId = userId,
                        propertyId = propertyId,
                    ),
                )
                if (!invoiceResponse.ok) {
                    error("Tenant invoices could not be loaded (${invoiceResponse.errorCode ?: invoiceResponse.httpStatus}).")
                }
                val invoiceData = JSONObject(invoiceResponse.responseJson).getJSONObject("data")
                val invoiceRecords = invoiceData.optJSONObject("records") ?: JSONObject()
                val linesByInvoice = invoiceRecords.optJSONArray("invoiceLines").toJsonObjects()
                    .groupBy { it.optString("invoiceId") }
                val currencyCode = invoiceData.optJSONObject("settings")
                    ?.optString("currencyCode")
                    ?.takeIf(String::isNotBlank) ?: paymentInfo.currencyCode
                val invoices = invoiceRecords.optJSONArray("invoices").toJsonObjects()
                    .filter { it.optString("status").uppercase() in setOf("ISSUED", "PAID", "VOID") }
                    .map { invoice ->
                        val invoiceId = invoice.optString("id")
                        TenantInvoice(
                            id = invoiceId,
                            invoiceNumber = invoice.optString("invoiceNumber").ifBlank { invoiceId },
                            status = invoice.optString("status").uppercase(),
                            issueDate = invoice.optString("issueDate"),
                            dueDate = invoice.optString("dueDate"),
                            totalAmountMinor = invoice.optLong("totalAmountMinor"),
                            currencyCode = currencyCode,
                            lines = linesByInvoice[invoiceId].orEmpty().map { line ->
                                TenantInvoiceLine(
                                    description = line.optString("description"),
                                    amountMinor = line.optLong("amountMinor"),
                                )
                            },
                        )
                    }
                cacheDao.upsertAll(
                    listOf(
                        BackendCacheEntity(
                            propertyId = propertyId,
                            recordType = CACHE_TYPE,
                            recordId = "snapshot",
                            payloadJson = data.toString(),
                            updatedAtEpochMillis = System.currentTimeMillis(),
                        ),
                    ),
                )
                applySnapshot(data.toString(), userId, propertyId, notifyStatusChanges = true)
                mutableState.value = state.value.copy(
                    isLoading = false,
                    isRefreshing = false,
                    errorMessage = null,
                    paymentInfo = paymentInfo,
                    invoices = invoices,
                )
            } catch (exception: CancellationException) {
                throw exception
            } catch (exception: Exception) {
                mutableState.value = state.value.copy(
                    isLoading = false,
                    isRefreshing = false,
                    errorMessage = exception.message ?: "Submissions could not be refreshed.",
                )
            }
        }
    }

    fun updateForm(
        amountMinor: String? = null,
        paidAt: String? = null,
        method: String? = null,
        reference: String? = null,
        note: String? = null,
    ) {
        mutableState.value = state.value.copy(
            amountMinor = amountMinor ?: state.value.amountMinor,
            paidAt = paidAt ?: state.value.paidAt,
            method = method ?: state.value.method,
            reference = reference ?: state.value.reference,
            note = note ?: state.value.note,
            errorMessage = null,
        )
    }

    fun toggleCharge(chargeId: String, selected: Boolean) {
        val selectedIds = state.value.selectedChargeIds.toMutableSet()
        if (selected) selectedIds += chargeId else selectedIds -= chargeId
        mutableState.value = state.value.copy(selectedChargeIds = selectedIds, errorMessage = null)
    }

    fun startResubmission(proof: ProofSubmission) {
        mutableState.value = state.value.copy(
            resubmittingProofId = proof.id,
            selectedChargeIds = proof.chargeIds.toSet(),
            amountMinor = proof.amountMinor.toString(),
            paidAt = proof.paidAt,
            method = proof.method,
            reference = proof.reference,
            note = "",
            message = "Attach updated files and submit revision ${proof.revisionNumber + 1}.",
            errorMessage = null,
        )
    }

    fun submit(
        userId: String,
        propertyId: String,
        files: List<ProofFileData>,
    ) {
        val current = state.value
        if (current.isSubmitting) return
        if (current.selectedChargeIds.isEmpty()) {
            mutableState.value = current.copy(errorMessage = "Select at least one due.")
            return
        }
        val amount = current.amountMinor.toLongOrNull()?.takeIf { it > 0 }
        if (amount == null) {
            mutableState.value = current.copy(errorMessage = "Enter the amount in minor currency units.")
            return
        }
        if (current.paidAt.isBlank() || current.method.isBlank()) {
            mutableState.value = current.copy(errorMessage = "Enter the payment date and method.")
            return
        }
        if (files.isEmpty() || files.size > 5) {
            mutableState.value = current.copy(errorMessage = "Attach between one and five files.")
            return
        }
        viewModelScope.launch {
            mutableState.value = state.value.copy(isSubmitting = true, errorMessage = null)
            try {
                val clientRequestId = UUID.randomUUID().toString()
                val payload = JSONObject()
                    .put("chargeIds", JSONArray(current.selectedChargeIds.toList()))
                    .put("amountMinor", amount)
                    .put("paidAt", current.paidAt)
                    .put("method", current.method.trim())
                    .put("reference", current.reference.trim())
                    .put("note", current.note.trim())
                    .put("files", JSONArray().apply {
                        files.forEach { file ->
                            put(
                                JSONObject()
                                    .put("name", file.name)
                                    .put("mimeType", file.mimeType)
                                    .put("contentBase64", file.contentBase64)
                                    .put("sha256", file.sha256),
                            )
                        }
                    })
                current.resubmittingProofId?.let { payload.put("supersedesProofId", it) }
                outboxDao.enqueue(
                    SyncOutboxEntity(
                        ownerUserId = userId,
                        resourcePath = "properties/$propertyId/tenantProofUploads/$clientRequestId",
                        payloadJson = payload.toString(),
                        clientRequestId = clientRequestId,
                        createdAtEpochMillis = System.currentTimeMillis(),
                    ),
                )
                syncScheduler.enqueue(userId)
                mutableState.value = state.value.copy(
                    isSubmitting = false,
                    resubmittingProofId = null,
                    selectedChargeIds = emptySet(),
                    amountMinor = "",
                    paidAt = "",
                    method = "",
                    reference = "",
                    note = "",
                    isLoading = false,
                    message = "Submission queued. It will upload when a connection is available.",
                )
            } catch (exception: CancellationException) {
                throw exception
            } catch (exception: Exception) {
                mutableState.value = state.value.copy(
                    isSubmitting = false,
                    errorMessage = exception.message ?: "Your proof could not be queued.",
                )
            }
        }
    }

    fun clearMessage() {
        mutableState.value = state.value.copy(message = null)
    }

    fun showError(message: String) {
        mutableState.value = state.value.copy(errorMessage = message)
    }

    private fun applySnapshot(
        snapshot: String,
        userId: String,
        propertyId: String,
        notifyStatusChanges: Boolean = false,
    ) {
        val data = JSONObject(snapshot)
        val proofs = data.optJSONArray("proofs").toJsonObjects().map { proof ->
            ProofSubmission(
                id = proof.optString("id"),
                status = proof.optString("status"),
                amountMinor = proof.optLong("amountMinor"),
                paidAt = proof.optString("paidAt"),
                method = proof.optString("method"),
                reference = proof.optString("reference"),
                rejectionReason = proof.optString("rejectionReason").takeIf(String::isNotBlank),
                revisionNumber = proof.optInt("revisionNumber", 1),
                chargeIds = proof.optJSONArray("chargeIds").toStringList(),
            )
        }
        val preferences = context.getSharedPreferences(STATUS_PREFERENCES, Context.MODE_PRIVATE)
        val statusKeyPrefix = "$userId:$propertyId:"
        val knownStatuses = proofs.mapNotNull { proof ->
            preferences.getString(statusKeyPrefix + proof.id, null)?.let { proof.id to it }
        }.toMap()
        if (notifyStatusChanges) {
            proofDecisionTransitions(knownStatuses, proofs).forEach(::notifyProofDecision)
        }
        preferences.edit().apply {
            proofs.forEach { proof -> putString(statusKeyPrefix + proof.id, proof.status) }
        }.apply()
        val dueOptions = data.optJSONArray("dueOptions").toJsonObjects().map { due ->
            ProofDueOption(
                chargeId = due.optString("chargeId"),
                label = due.optString("label"),
                periodLabel = due.optString("periodLabel"),
                dueDate = due.optString("dueDate"),
            )
        }

        val notifications = data.optJSONArray("notifications").toJsonObjects().map { notification ->
            "${notification.optString("title")}: ${notification.optString("message")}"
        }
        mutableState.value = state.value.copy(
            proofs = proofs,
            dueOptions = dueOptions,
            notifications = notifications,
            isLoading = false,
        )
    }

    private fun notifyProofDecision(proof: ProofSubmission) {
        if (Build.VERSION.SDK_INT >= 33 &&
            ContextCompat.checkSelfPermission(context, Manifest.permission.POST_NOTIFICATIONS) !=
            PackageManager.PERMISSION_GRANTED
        ) return
        val manager = context.getSystemService(NotificationManager::class.java)
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
            manager.createNotificationChannel(
                NotificationChannel(
                    NOTIFICATION_CHANNEL_ID,
                    "Payment proof updates",
                    NotificationManager.IMPORTANCE_DEFAULT,
                ),
            )
        }
        val approved = proof.status == "APPROVED"
        manager.notify(
            proof.id.hashCode(),
            NotificationCompat.Builder(context, NOTIFICATION_CHANNEL_ID)
                .setSmallIcon(android.R.drawable.ic_dialog_info)
                .setContentTitle(if (approved) "Payment approved" else "Payment proof declined")
                .setContentText(
                    if (approved) "Your landlord approved your payment proof."
                    else proof.rejectionReason ?: "Your landlord declined your payment proof.",
                )
                .setAutoCancel(true)
                .build(),
        )
    }

    private fun JSONArray?.toJsonObjects(): List<JSONObject> =
        (0 until (this?.length() ?: 0)).mapNotNull { index -> this?.optJSONObject(index) }

    private fun JSONArray?.toStringList(): List<String> =
        (0 until (this?.length() ?: 0)).mapNotNull { index -> this?.optString(index) }

    private companion object {
        const val CACHE_TYPE = "tenant-proof-snapshot"
        const val STATUS_PREFERENCES = "tenant_proof_status_notifications"
        const val NOTIFICATION_CHANNEL_ID = "tenant-payment-proof-updates"
    }
}

internal fun proofDecisionTransitions(
    previousStatuses: Map<String, String>,
    proofs: List<ProofSubmission>,
): List<ProofSubmission> = proofs.filter { proof ->
    previousStatuses[proof.id] != null &&
        previousStatuses[proof.id] != proof.status &&
        proof.status in setOf("APPROVED", "REJECTED")
}
