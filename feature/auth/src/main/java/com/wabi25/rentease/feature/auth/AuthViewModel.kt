package com.wabi25.rentease.feature.auth

import android.app.Activity
import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import com.wabi25.rentease.core.domain.auth.AuthIdentityException
import com.wabi25.rentease.core.domain.auth.IsGoogleSignInConfiguredUseCase
import com.wabi25.rentease.core.domain.auth.ObserveAuthUserUseCase
import com.wabi25.rentease.core.domain.auth.SignInWithGoogleIdTokenUseCase
import dagger.hilt.android.lifecycle.HiltViewModel
import javax.inject.Inject
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch

data class AuthUiState(
    val isConfigured: Boolean = false,
    val isSigningIn: Boolean = false,
    val errorMessage: String? = null,
)

@HiltViewModel
class AuthViewModel @Inject constructor(
    isGoogleSignInConfigured: IsGoogleSignInConfiguredUseCase,
    private val observeAuthUser: ObserveAuthUserUseCase,
    private val signInWithGoogle: SignInWithGoogleIdTokenUseCase,
    private val googleIdTokenClient: GoogleIdTokenClient,
) : ViewModel() {
    private val mutableState = MutableStateFlow(
        AuthUiState(
            isConfigured = isGoogleSignInConfigured() && googleIdTokenClient.isConfigured,
        ),
    )
    val state = mutableState.asStateFlow()

    init {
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
                val token = googleIdTokenClient.requestIdToken(activity)
                if (token != null) signInWithGoogle(token)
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

    private fun fail(message: String) {
        mutableState.update { it.copy(isSigningIn = false, errorMessage = message) }
    }
}
