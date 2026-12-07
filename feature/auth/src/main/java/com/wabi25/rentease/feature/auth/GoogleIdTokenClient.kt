package com.wabi25.rentease.feature.auth

import android.app.Activity
import android.content.Context
import androidx.credentials.CredentialManager
import androidx.credentials.CustomCredential
import androidx.credentials.GetCredentialRequest
import androidx.credentials.exceptions.GetCredentialCancellationException
import androidx.credentials.exceptions.GetCredentialException
import com.google.android.libraries.identity.googleid.GetGoogleIdOption
import com.google.android.libraries.identity.googleid.GoogleIdTokenCredential
import com.google.android.libraries.identity.googleid.GoogleIdTokenParsingException
import dagger.hilt.android.qualifiers.ApplicationContext
import javax.inject.Inject
import javax.inject.Singleton

@Singleton
class GoogleIdTokenClient @Inject constructor(
    @param:ApplicationContext private val context: Context,
) {
    val isConfigured: Boolean
        get() = context.resources.getIdentifier(
            "google_web_client_id",
            "string",
            context.packageName,
        ) != 0

    suspend fun requestIdToken(activity: Activity): String? {
        val clientIdResource = context.resources.getIdentifier(
            "google_web_client_id",
            "string",
            context.packageName,
        )
        if (clientIdResource == 0) throw GoogleSignInSetupException()

        val option = GetGoogleIdOption.Builder()
            .setServerClientId(context.getString(clientIdResource))
            .setFilterByAuthorizedAccounts(false)
            .setAutoSelectEnabled(false)
            .build()
        val request = GetCredentialRequest.Builder()
            .addCredentialOption(option)
            .build()

        val credential = try {
            CredentialManager.create(context).getCredential(activity, request).credential
        } catch (_: GetCredentialCancellationException) {
            return null
        } catch (exception: GetCredentialException) {
            throw GoogleSignInProviderException(
                exception.localizedMessage ?: "Google sign-in could not be completed.",
                exception,
            )
        }

        if (credential !is CustomCredential ||
            credential.type != GoogleIdTokenCredential.TYPE_GOOGLE_ID_TOKEN_CREDENTIAL
        ) {
            throw GoogleSignInProviderException("Google did not return an ID token.")
        }

        return try {
            GoogleIdTokenCredential.createFrom(credential.data).idToken
        } catch (exception: GoogleIdTokenParsingException) {
            throw GoogleSignInProviderException("Google returned an invalid ID token.", exception)
        }
    }
}

class GoogleSignInSetupException :
    IllegalStateException("Set GOOGLE_WEB_CLIENT_ID to enable Google sign-in.")

class GoogleSignInProviderException(
    message: String,
    cause: Throwable? = null,
) : IllegalStateException(message, cause)
