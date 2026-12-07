package com.wabi25.rentease.feature.auth

import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import com.wabi25.rentease.core.domain.auth.GoogleIdentityTokenProvider
import com.wabi25.rentease.core.domain.backend.BackendRepository
import com.wabi25.rentease.core.domain.backend.BackendRequest
import com.wabi25.rentease.core.domain.consent.PrivacyConsentRepository
import com.wabi25.rentease.core.model.AuthUser
import dagger.hilt.android.lifecycle.HiltViewModel
import java.util.UUID
import javax.inject.Inject
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.launch
import org.json.JSONObject

data class TenantAccessStatusUiState(
    val isRefreshing: Boolean = false,
    val statusMessage: String = "Waiting for a property manager to review your request.",
    val errorMessage: String? = null,
)

@HiltViewModel
class TenantAccessStatusViewModel @Inject constructor(
    private val backendRepository: BackendRepository,
    private val tokenProvider: GoogleIdentityTokenProvider,
    private val consentRepository: PrivacyConsentRepository,
) : ViewModel() {
    private val mutableState = MutableStateFlow(TenantAccessStatusUiState())
    val state = mutableState.asStateFlow()

    fun refresh(user: AuthUser) {
        if (state.value.isRefreshing) return
        viewModelScope.launch {
            mutableState.value = state.value.copy(isRefreshing = true, errorMessage = null)
            try {
                val consent = consentRepository.get(user.id)
                    ?: error("Your access request is not available on this device.")
                val requestId = consent.accessRequestId
                    ?: error("Your access request is missing its reference. Contact the property manager.")
                val propertyId = consent.accessRequestPropertyId
                    ?: error("Your access request is missing its property reference.")
                val token = tokenProvider.requestAuthorizedToken(user.id)
                    ?: error("Could not retrieve a Google sign-in token. Sign in again and retry.")
                val response = backendRepository.execute(
                    BackendRequest(
                        endpoint = "requestAccess",
                        idToken = token,
                        actorId = user.id,
                        propertyId = propertyId,
                        payloadJson = JSONObject()
                            .put("operation", "status")
                            .put("requestId", requestId)
                            .toString(),
                        clientRequestId = UUID.randomUUID().toString(),
                    ),
                )
                if (!response.ok) {
                    error("RentEase could not refresh your request (${response.errorCode ?: response.httpStatus}).")
                }
                val data = JSONObject(response.responseJson).getJSONObject("data")
                val status = data.optString("status").uppercase()
                val rejectionReason = data.optString("rejectionReason").takeIf(String::isNotBlank)
                consentRepository.save(
                    user.id,
                    consent.copy(
                        accessRequestPending = status == "PENDING",
                        accessRequestRejectionReason = rejectionReason,
                        tenantAccessGranted = status == "APPROVED",
                    ),
                )
                mutableState.value = state.value.copy(
                    isRefreshing = false,
                    statusMessage = when (status) {
                        "APPROVED" -> "Your access was approved. Opening tenant mode…"
                        "REJECTED" -> "Your access request was not approved."
                        else -> "Your request is pending property manager review."
                    },
                    errorMessage = null,
                )
            } catch (exception: CancellationException) {
                throw exception
            } catch (exception: Exception) {
                mutableState.value = state.value.copy(
                    isRefreshing = false,
                    errorMessage = exception.message ?: "Your request status could not be refreshed.",
                )
            }
        }
    }
}
