package com.wabi25.rentease

import android.content.Context
import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import com.wabi25.rentease.core.domain.auth.ObserveAuthUserUseCase
import com.wabi25.rentease.core.domain.auth.SignOutUseCase
import com.wabi25.rentease.core.domain.consent.PrivacyConsentRepository
import com.wabi25.rentease.core.domain.consent.PrivacyNoticeVersion
import com.wabi25.rentease.core.domain.backend.BackendProvider
import com.wabi25.rentease.core.domain.backend.BackendProviderSelection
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
    private val backendProviderSelection: BackendProviderSelection,
) : ViewModel() {
    private val mutableState = MutableStateFlow<AppAuthenticationState>(AppAuthenticationState.Loading)
    val state = mutableState.asStateFlow()
    val backendProvider = backendProviderSelection.selectedProvider

    init {
        viewModelScope.launch {
            var scheduledUserId: String? = null
            combine(
                observeAuthUser(),
                privacyConsentRepository.observeAll(),
                backendProviderSelection.selectedProvider,
            ) { user, consents, provider ->
                user?.let {
                    val demoTenant = provider == BackendProvider.DEMO && it.id == "demo-tenant"
                    AppAuthenticationState.SignedIn(
                        user = it,
                        requiresConsent = !demoTenant &&
                            consents[it.id]?.version != currentPrivacyNoticeVersion(),
                        tenantAccessPending = consents[it.id]?.accessRequestPending == true,
                        tenantAccessGranted = demoTenant || consents[it.id]?.tenantAccessGranted == true,
                        tenantPropertyId = if (demoTenant) "demo-property-1"
                        else consents[it.id]?.accessRequestPropertyId,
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

    fun selectBackend(provider: BackendProvider) {
        if (provider == backendProvider.value) return
        viewModelScope.launch {
            backendProviderSelection.select(provider)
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
