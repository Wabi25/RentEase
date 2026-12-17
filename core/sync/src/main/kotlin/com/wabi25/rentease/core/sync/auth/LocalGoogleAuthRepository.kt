package com.wabi25.rentease.core.sync.auth

import android.content.Context
import android.util.Base64
import com.wabi25.rentease.core.domain.auth.AuthIdentityException
import com.wabi25.rentease.core.domain.auth.AuthAccountScope
import com.wabi25.rentease.core.domain.auth.AuthRepository
import com.wabi25.rentease.core.model.AuthUser
import dagger.Binds
import dagger.Module
import dagger.hilt.InstallIn
import dagger.hilt.android.qualifiers.ApplicationContext
import dagger.hilt.components.SingletonComponent
import javax.inject.Inject
import javax.inject.Singleton
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.asStateFlow
import org.json.JSONObject

@Singleton
class LocalGoogleAuthRepository @Inject constructor(
    @param:ApplicationContext private val context: Context,
) : AuthRepository, AuthAccountScope {
    private val preferences = context.getSharedPreferences(PREFERENCES_NAME, Context.MODE_PRIVATE)
    private val userState = MutableStateFlow(readSavedUser())

    override val isGoogleSignInConfigured: Boolean
        get() {
            val resourceId = context.resources.getIdentifier(
                "google_web_client_id",
                "string",
                context.packageName,
            )
            return resourceId != 0 && context.getString(resourceId).isNotBlank()
        }

    override fun observeUser(): Flow<AuthUser?> = userState.asStateFlow()

    override fun currentAccountId(): String? = preferences.getString(KEY_USER_ID, null)

    override suspend fun signInWithGoogleIdToken(idToken: String): AuthUser {
        require(idToken.isNotBlank()) { "Google returned an empty identity token." }
        if (idToken == DEMO_SIGN_IN_TOKEN) {
            return saveUser(
                AuthUser(
                    id = DEMO_USER_ID,
                    displayName = "Demo Owner",
                    email = "owner@demo.rentease",
                ),
            )
        }
        if (idToken == DEMO_TENANT_SIGN_IN_TOKEN) {
            return saveUser(
                AuthUser(
                    id = DEMO_TENANT_USER_ID,
                    displayName = "Demo Tenant",
                    email = "tenant@example.test",
                ),
            )
        }
        val claims = parseClaims(idToken)
        val subject = claims.optString("sub").takeIf(String::isNotBlank)
            ?: throw AuthIdentityException("Google ID token is missing its subject.")
        val email = claims.optString("email").takeIf(String::isNotBlank)
            ?: throw AuthIdentityException("Google ID token is missing its email.")
        val user = AuthUser(
            id = subject,
            displayName = claims.optString("name").takeIf(String::isNotBlank),
            email = email,
        )
        return saveUser(user)
    }

    private fun saveUser(user: AuthUser): AuthUser {
        preferences.edit()
            .putString(KEY_USER_ID, user.id)
            .putString(KEY_DISPLAY_NAME, user.displayName)
            .putString(KEY_EMAIL, user.email)
            .apply()
        userState.value = user
        return user
    }

    override suspend fun signOut() {
        preferences.edit().clear().apply()
        userState.value = null
    }

    private fun readSavedUser(): AuthUser? {
        val id = preferences.getString(KEY_USER_ID, null) ?: return null
        val email = preferences.getString(KEY_EMAIL, null) ?: return null
        return AuthUser(
            id = id,
            displayName = preferences.getString(KEY_DISPLAY_NAME, null),
            email = email,
        )
    }

    private fun parseClaims(idToken: String): JSONObject = try {
        val encodedPayload = idToken.split('.').getOrNull(1)
            ?: throw AuthIdentityException("Google returned a malformed ID token.")
        val payload = Base64.decode(
            encodedPayload,
            Base64.URL_SAFE or Base64.NO_WRAP or Base64.NO_PADDING,
        )
        JSONObject(String(payload, Charsets.UTF_8))
    } catch (exception: AuthIdentityException) {
        throw exception
    } catch (exception: Exception) {
        throw AuthIdentityException("Google returned a malformed ID token.", exception)
    }

    private companion object {
        const val PREFERENCES_NAME = "rentease_google_identity"
        const val KEY_USER_ID = "user_id"
        const val KEY_DISPLAY_NAME = "display_name"
        const val KEY_EMAIL = "email"
        const val DEMO_SIGN_IN_TOKEN = "RENTEASE_DEMO_SIGN_IN"
        const val DEMO_TENANT_SIGN_IN_TOKEN = "RENTEASE_DEMO_TENANT_SIGN_IN"
        const val DEMO_USER_ID = "demo-owner"
        const val DEMO_TENANT_USER_ID = "demo-tenant"
    }
}

@Module
@InstallIn(SingletonComponent::class)
abstract class LocalGoogleAuthModule {
    @Binds
    @Singleton
    abstract fun bindAuthRepository(repository: LocalGoogleAuthRepository): AuthRepository

    @Binds
    @Singleton
    abstract fun bindAuthAccountScope(repository: LocalGoogleAuthRepository): AuthAccountScope
}
