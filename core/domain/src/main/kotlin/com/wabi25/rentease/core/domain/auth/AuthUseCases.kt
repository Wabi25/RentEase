package com.wabi25.rentease.core.domain.auth

import com.wabi25.rentease.core.model.AuthUser
import javax.inject.Inject
import kotlinx.coroutines.flow.Flow

class ObserveAuthUserUseCase @Inject constructor(
    private val repository: AuthRepository,
) {
    operator fun invoke(): Flow<AuthUser?> = repository.observeUser()
}

class IsGoogleSignInConfiguredUseCase @Inject constructor(
    private val repository: AuthRepository,
) {
    operator fun invoke(): Boolean = repository.isGoogleSignInConfigured
}

class SignInWithGoogleIdTokenUseCase @Inject constructor(
    private val repository: AuthRepository,
) {
    suspend operator fun invoke(idToken: String): AuthUser =
        repository.signInWithGoogleIdToken(idToken)
}

class SignOutUseCase @Inject constructor(
    private val repository: AuthRepository,
) {
    suspend operator fun invoke() = repository.signOut()
}
