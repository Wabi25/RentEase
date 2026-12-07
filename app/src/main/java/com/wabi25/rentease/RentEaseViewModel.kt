package com.wabi25.rentease

import android.content.Context
import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import com.wabi25.rentease.core.domain.auth.ObserveAuthUserUseCase
import com.wabi25.rentease.core.domain.auth.SignOutUseCase
import com.wabi25.rentease.core.domain.consent.PrivacyConsentRepository
import com.wabi25.rentease.core.domain.consent.PrivacyNoticeVersion
import com.wabi25.rentease.core.model.AuthUser
import dagger.hilt.android.lifecycle.HiltViewModel
import dagger.hilt.android.qualifiers.ApplicationContext
import javax.inject.Inject
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.launch

sealed interface AppAuthenticationState {
    data object Loading : AppAuthenticationState

    data object SignedOut : AppAuthenticationState

    data class SignedIn(
        val user: AuthUser,
        val requiresConsent: Boolean,
        val tenantAccessPending: Boolean,
        val tenantAccessGranted: Boolean,
        val tenantPropertyId: String?,
        val accessRequestRejectionReason: String?,
    ) : AppAuthenticationState
}

@HiltViewModel
class RentEaseViewModel @Inject constructor(
    @param:ApplicationContext private val context: Context,
    observeAuthUser: ObserveAuthUserUseCase,
    privacyConsentRepository: PrivacyConsentRepository,
    private val signOutUseCase: SignOutUseCase,
    private val chargeDraftScheduler: ChargeDraftScheduler,
) : ViewModel() {
    private val mutableState = MutableStateFlow<AppAuthenticationState>(AppAuthenticationState.Loading)
    val state = mutableState.asStateFlow()

    init {
        viewModelScope.launch {
            var scheduledUserId: String? = null
            combine(observeAuthUser(), privacyConsentRepository.observeAll()) { user, consents ->
                user?.let {
                    AppAuthenticationState.SignedIn(
                        user = it,
                        requiresConsent = consents[it.id]?.version != currentPrivacyNoticeVersion(),
                        tenantAccessPending = consents[it.id]?.accessRequestPending == true,
                        tenantAccessGranted = consents[it.id]?.tenantAccessGranted == true,
                        tenantPropertyId = consents[it.id]?.accessRequestPropertyId,
                        accessRequestRejectionReason = consents[it.id]?.accessRequestRejectionReason,
                    )
                } ?: AppAuthenticationState.SignedOut
            }.collect { nextState ->
                val user = (nextState as? AppAuthenticationState.SignedIn)?.user
                val nextUserId = user?.id
                if (scheduledUserId != null && scheduledUserId != nextUserId) {
                    chargeDraftScheduler.cancel(scheduledUserId!!)
                }
                if (nextUserId != null) {
                    chargeDraftScheduler.schedule(nextUserId)
                }
                scheduledUserId = nextUserId
                mutableState.value = nextState
            }
        }
    }

    fun signOut() {
        viewModelScope.launch {
            signOutUseCase()
        }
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
