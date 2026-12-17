package com.wabi25.rentease.core.sync.auth

import android.content.Context
import android.util.Base64
import androidx.credentials.CredentialManager
import androidx.credentials.CustomCredential
import androidx.credentials.GetCredentialRequest
import androidx.credentials.exceptions.GetCredentialException
import com.google.android.libraries.identity.googleid.GetGoogleIdOption
import com.google.android.libraries.identity.googleid.GoogleIdTokenCredential
import com.google.android.libraries.identity.googleid.GoogleIdTokenParsingException
import com.wabi25.rentease.core.domain.auth.GoogleIdentityTokenProvider as DomainGoogleIdentityTokenProvider
import com.wabi25.rentease.core.domain.backend.BackendProvider
import com.wabi25.rentease.core.domain.backend.BackendProviderSelection
import dagger.Binds
import dagger.Module
import dagger.hilt.InstallIn
import dagger.hilt.components.SingletonComponent
import dagger.hilt.android.qualifiers.ApplicationContext
import javax.inject.Inject
import javax.inject.Singleton
import org.json.JSONObject

@Singleton
class GoogleIdTokenProvider @Inject constructor(
    @param:ApplicationContext private val context: Context,
    private val backendProviderSelection: BackendProviderSelection,
) : DomainGoogleIdentityTokenProvider {
    override suspend fun requestAuthorizedToken(expectedSubject: String): String? {
        if (backendProviderSelection.selectedProvider.value == BackendProvider.DEMO) {
            return when (expectedSubject) {
                DEMO_USER_ID -> DEMO_SIGN_IN_TOKEN
                DEMO_TENANT_USER_ID -> DEMO_TENANT_SIGN_IN_TOKEN
                else -> null
            }
        }
        val clientIdResource = context.resources.getIdentifier(
            "google_web_client_id",
            "string",
            context.packageName,
        )
        if (clientIdResource == 0 || context.getString(clientIdResource).isBlank()) return null

        val option = GetGoogleIdOption.Builder()
            .setServerClientId(context.getString(clientIdResource))
            .setFilterByAuthorizedAccounts(true)
            .setAutoSelectEnabled(true)
            .build()
        val request = GetCredentialRequest.Builder()
            .addCredentialOption(option)
            .build()
        val credential = try {
            CredentialManager.create(context).getCredential(context, request).credential
        } catch (_: GetCredentialException) {
            return null
        }
        if (credential !is CustomCredential ||
            credential.type != GoogleIdTokenCredential.TYPE_GOOGLE_ID_TOKEN_CREDENTIAL
        ) {
            return null
        }
        val idToken = try {
            GoogleIdTokenCredential.createFrom(credential.data).idToken
        } catch (_: GoogleIdTokenParsingException) {
            return null
        }
        return idToken.takeIf { tokenSubject(it) == expectedSubject }
    }

    private fun tokenSubject(idToken: String): String? = runCatching {
        val payload = idToken.split('.')[1]
        val decoded = Base64.decode(payload, Base64.URL_SAFE or Base64.NO_WRAP or Base64.NO_PADDING)
        JSONObject(String(decoded, Charsets.UTF_8)).optString("sub").takeIf(String::isNotBlank)
    }.getOrNull()

    private companion object {
        const val DEMO_SIGN_IN_TOKEN = "RENTEASE_DEMO_SIGN_IN"
        const val DEMO_TENANT_SIGN_IN_TOKEN = "RENTEASE_DEMO_TENANT_SIGN_IN"
        const val DEMO_USER_ID = "demo-owner"
        const val DEMO_TENANT_USER_ID = "demo-tenant"
    }
}

@Module
@InstallIn(SingletonComponent::class)
abstract class GoogleIdentityTokenProviderModule {
    @Binds
    @Singleton
    abstract fun bindGoogleIdentityTokenProvider(
        provider: GoogleIdTokenProvider,
    ): DomainGoogleIdentityTokenProvider
}
