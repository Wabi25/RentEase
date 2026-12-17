package com.wabi25.rentease.feature.auth

import android.app.Activity
import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import com.wabi25.rentease.core.domain.auth.AuthIdentityException
import com.wabi25.rentease.core.domain.auth.IsGoogleSignInConfiguredUseCase
import com.wabi25.rentease.core.domain.auth.ObserveAuthUserUseCase
import com.wabi25.rentease.core.domain.auth.SignInWithGoogleIdTokenUseCase
import com.wabi25.rentease.core.domain.backend.BackendProvider
import com.wabi25.rentease.core.domain.backend.BackendProviderSelection
import dagger.hilt.android.lifecycle.HiltViewModel
import javax.inject.Inject
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch

data class AuthUiState(
    val isConfigured: Boolean = false,
    val isDemoMode: Boolean = false,
    val isSigningIn: Boolean = false,
    val errorMessage: String? = null,
)

@HiltViewModel
class AuthViewModel @Inject constructor(
    isGoogleSignInConfigured: IsGoogleSignInConfiguredUseCase,
    private val observeAuthUser: ObserveAuthUserUseCase,
    private val signInWithGoogle: SignInWithGoogleIdTokenUseCase,
    private val googleIdTokenClient: GoogleIdTokenClient,
    private val backendProviderSelection: BackendProviderSelection,
) : ViewModel() {
    private val mutableState = MutableStateFlow(
        AuthUiState(
            isConfigured = isGoogleSignInConfigured() && googleIdTokenClient.isConfigured,
        ),
    )
    val state = mutableState.asStateFlow()

    init {
        viewModelScope.launch {
            backendProviderSelection.selectedProvider.collect { provider ->
                mutableState.update {
                    it.copy(
                        isDemoMode = provider == BackendProvider.DEMO,
                        isConfigured = provider == BackendProvider.DEMO ||
                            (isGoogleSignInConfigured() && googleIdTokenClient.isConfigured),
                    )
                }
            }
        }
        viewModelScope.launch {
            observeAuthUser().collect {
                mutableState.update { current -> current.copy(isSigningIn = false) }
            }
        }
    }

    fun signIn(activity: Activity) {
        if (!state.value.isConfigured || state.value.isSigningIn) return
        viewModelScope.launch {
            mutableState.update { it.copy(isSigningIn = true, errorMessage = null) }
            try {
                if (backendProviderSelection.selectedProvider.value == BackendProvider.DEMO) {
                    signInWithGoogle(DEMO_SIGN_IN_TOKEN)
                } else {
                    val token = googleIdTokenClient.requestIdToken(activity)
                    if (token != null) signInWithGoogle(token)
                }
                mutableState.update { it.copy(isSigningIn = false) }
            } catch (exception: CancellationException) {
                throw exception
            } catch (exception: GoogleSignInSetupException) {
                fail(exception.message ?: "Google sign-in setup is incomplete.")
            } catch (exception: GoogleSignInProviderException) {
                fail(exception.message ?: "Google sign-in could not be completed.")
            } catch (exception: AuthIdentityException) {
                fail(exception.message ?: "Google identity could not be read.")
            }
        }
    }

    fun signInAsDemoTenant() {
        if (!state.value.isDemoMode || state.value.isSigningIn) return
        viewModelScope.launch {
            mutableState.update { it.copy(isSigningIn = true, errorMessage = null) }
            try {
                signInWithGoogle(DEMO_TENANT_SIGN_IN_TOKEN)
                mutableState.update { it.copy(isSigningIn = false) }
            } catch (exception: CancellationException) {
                throw exception
            } catch (exception: Exception) {
                fail(exception.message ?: "Demo tenant sign-in failed.")
            }
        }
    }

    private fun fail(message: String) {
        mutableState.update { it.copy(isSigningIn = false, errorMessage = message) }
    }

    private companion object {
        const val DEMO_SIGN_IN_TOKEN = "RENTEASE_DEMO_SIGN_IN"
        const val DEMO_TENANT_SIGN_IN_TOKEN = "RENTEASE_DEMO_TENANT_SIGN_IN"
    }
}
