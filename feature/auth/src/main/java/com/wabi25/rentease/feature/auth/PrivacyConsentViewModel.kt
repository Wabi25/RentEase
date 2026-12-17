package com.wabi25.rentease.feature.auth

import android.content.Context
import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import com.wabi25.rentease.core.domain.consent.PrivacyNoticeVersion
import com.wabi25.rentease.core.domain.auth.GoogleIdentityTokenProvider
import com.wabi25.rentease.core.domain.backend.BackendRepository
import com.wabi25.rentease.core.domain.backend.BackendRequest
import com.wabi25.rentease.core.model.AuthUser
import dagger.hilt.android.lifecycle.HiltViewModel
import dagger.hilt.android.qualifiers.ApplicationContext
import java.util.UUID
import javax.inject.Inject
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import org.json.JSONObject

enum class ConsentAccountType {
    PROPERTY_MANAGER,
    INVITED_MEMBER,
    TENANT,
}

data class PrivacyConsentUiState(
    val noticeVersion: String = PrivacyNoticeVersion.CURRENT,
    val accountType: ConsentAccountType = ConsentAccountType.PROPERTY_MANAGER,
    val accepted: Boolean = false,
    val propertyId: String = "",
    val inviteCode: String = "",
    val requestedUnit: String = "",
    val phone: String = "",
    val isSubmitting: Boolean = false,
    val errorMessage: String? = null,
)

@HiltViewModel
class PrivacyConsentViewModel @Inject constructor(
    @param:ApplicationContext private val context: Context,
    private val backendRepository: BackendRepository,
    private val tokenProvider: GoogleIdentityTokenProvider,
) : ViewModel() {
    private val mutableState = MutableStateFlow(
        PrivacyConsentUiState(noticeVersion = currentPrivacyNoticeVersion()),
    )
    val state = mutableState.asStateFlow()

    fun setAccountType(value: ConsentAccountType) = update { copy(accountType = value) }
    fun setAccepted(value: Boolean) = update { copy(accepted = value) }
    fun setPropertyId(value: String) = update { copy(propertyId = value) }
    fun setInviteCode(value: String) = update { copy(inviteCode = value) }
    fun setRequestedUnit(value: String) = update { copy(requestedUnit = value) }
    fun setPhone(value: String) = update { copy(phone = value) }

    fun submit(user: AuthUser) {
        val current = state.value
        if (!current.accepted || current.isSubmitting || !canSubmit(current)) return
        viewModelScope.launch {
            mutableState.update { it.copy(isSubmitting = true, errorMessage = null) }
            try {
                val token = tokenProvider.requestAuthorizedToken(user.id)
                    ?: error("Could not retrieve a Google sign-in token. Sign in again and retry.")
                val isTenant = current.accountType == ConsentAccountType.TENANT
                val isInvitedMember = current.accountType == ConsentAccountType.INVITED_MEMBER
                val payload = if (isTenant || isInvitedMember) {
                    JSONObject()
                        .put("privacyNoticeVersion", current.noticeVersion)
                        .put("inviteCode", current.inviteCode.trim())
                        .apply {
                            if (isTenant) {
                                put("propertyCode", current.inviteCode.trim())
                                put("name", user.displayName.orEmpty().ifBlank { user.email.orEmpty() })
                                put("phone", current.phone.trim())
                                put("unitRequested", current.requestedUnit.trim())
                            }
                        }
                } else {
                    JSONObject().put("privacyNoticeVersion", current.noticeVersion)
                }
                val response = backendRepository.execute(
                    BackendRequest(
                        endpoint = when {
                            isTenant -> "requestAccess"
                            isInvitedMember -> "acceptInvite"
                            else -> "acceptConsent"
                        },
                        idToken = token,
                        actorId = user.id,
                        propertyId = current.propertyId.trim().takeIf { isTenant || isInvitedMember },
                        payloadJson = payload.toString(),
                        clientRequestId = UUID.randomUUID().toString(),
                        mutating = true,
                    ),
                )
                if (!response.ok) {
                    error("RentEase could not record your acceptance (${response.errorCode ?: response.httpStatus}).")
                }
                mutableState.update { it.copy(isSubmitting = false) }
            } catch (exception: CancellationException) {
                throw exception
            } catch (exception: Exception) {
                mutableState.update {
                    it.copy(
                        isSubmitting = false,
                        errorMessage = exception.message ?: "Your acceptance could not be recorded.",
                    )
                }
            }
        }
    }

    private fun canSubmit(state: PrivacyConsentUiState): Boolean =
        when (state.accountType) {
            ConsentAccountType.PROPERTY_MANAGER -> true
            ConsentAccountType.INVITED_MEMBER ->
                state.propertyId.isNotBlank() && state.inviteCode.isNotBlank()
            ConsentAccountType.TENANT ->
                state.propertyId.isNotBlank() && state.inviteCode.isNotBlank() &&
                    state.requestedUnit.isNotBlank()
        }

    private fun update(transform: PrivacyConsentUiState.() -> PrivacyConsentUiState) {
        mutableState.update(transform)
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
}
