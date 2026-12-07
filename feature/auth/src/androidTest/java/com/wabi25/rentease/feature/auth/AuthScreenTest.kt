package com.wabi25.rentease.feature.auth

import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.assertIsEnabled
import androidx.compose.ui.test.assertIsNotEnabled
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import com.wabi25.rentease.core.designsystem.theme.RentEaseTheme
import org.junit.Rule
import org.junit.Test

class AuthScreenTest {
    @get:Rule
    val composeRule = createComposeRule()

    @Test
    fun signInRequiresGoogleWebClientId() {
        composeRule.setContent {
            RentEaseTheme {
                AuthScreen(
                    state = AuthUiState(isConfigured = false),
                    onSignIn = {},
                )
            }
        }

        composeRule.onNodeWithText("Continue with Google").assertIsNotEnabled()
        composeRule.onNodeWithText("Google sign-in needs a Web OAuth client ID. Set GOOGLE_WEB_CLIENT_ID in local Gradle properties.")
            .assertIsDisplayed()
    }

    @Test
    fun consentMustBeAcceptedBeforeContinuing() {
        composeRule.setContent {
            var accepted by remember { mutableStateOf(false) }
            PrivacyConsentScreen(
                state = PrivacyConsentUiState(noticeVersion = "1", accepted = accepted),
                onAccountTypeChange = {},
                onAcceptedChange = { accepted = it },
                onPropertyIdChange = {},
                onInviteCodeChange = {},
                onRequestedUnitChange = {},
                onPhoneChange = {},
                onContinue = {},
                onSignOut = {},
            )
        }

        composeRule.onNodeWithText("Version 1").assertIsDisplayed()
        composeRule.onNodeWithText("Accept and continue").assertIsNotEnabled()
        composeRule.onNodeWithText("I have read and accept this privacy notice.").performClick()
        composeRule.onNodeWithText("Accept and continue").assertIsEnabled()
    }

    @Test
    fun tenantConsentRequiresAccessRequestDetails() {
        composeRule.setContent {
            PrivacyConsentScreen(
                state = PrivacyConsentUiState(
                    accountType = ConsentAccountType.TENANT,
                    accepted = true,
                ),
                onAccountTypeChange = {},
                onAcceptedChange = {},
                onPropertyIdChange = {},
                onInviteCodeChange = {},
                onRequestedUnitChange = {},
                onPhoneChange = {},
                onContinue = {},
                onSignOut = {},
            )
        }

        composeRule.onNodeWithText("Accept and request access").assertIsNotEnabled()
        composeRule.onNodeWithText("Property ID").assertIsDisplayed()
        composeRule.onNodeWithText("Invitation code").assertIsDisplayed()
        composeRule.onNodeWithText("Unit").assertIsDisplayed()
    }

    @Test
    fun tenantConsentCanContinueWhenRequiredAccessRequestDetailsArePresent() {
        composeRule.setContent {
            PrivacyConsentScreen(
                state = PrivacyConsentUiState(
                    accountType = ConsentAccountType.TENANT,
                    accepted = true,
                    propertyId = "property-1",
                    inviteCode = "invite-1",
                    requestedUnit = "Unit 1",
                ),
                onAccountTypeChange = {},
                onAcceptedChange = {},
                onPropertyIdChange = {},
                onInviteCodeChange = {},
                onRequestedUnitChange = {},
                onPhoneChange = {},
                onContinue = {},
                onSignOut = {},
            )
        }

        composeRule.onNodeWithText("Accept and request access").assertIsEnabled()
    }
}
