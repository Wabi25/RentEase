package com.wabi25.rentease.core.domain.auth

import com.wabi25.rentease.core.model.AuthUser
import kotlinx.coroutines.flow.Flow

interface AuthRepository {
    val isGoogleSignInConfigured: Boolean

    fun observeUser(): Flow<AuthUser?>

    suspend fun signInWithGoogleIdToken(idToken: String): AuthUser

    suspend fun signOut()
}

interface AuthAccountScope {
    fun currentAccountId(): String?
}

class GoogleSignInConfigurationException :
    IllegalStateException("Set GOOGLE_WEB_CLIENT_ID to enable Google sign-in.")

class AuthIdentityException(
    message: String,
    cause: Throwable? = null,
) : IllegalStateException(message, cause)
