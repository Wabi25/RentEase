package com.wabi25.rentease.feature.auth

import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.test.assertIsEnabled
import androidx.compose.ui.test.assertIsNotEnabled
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performTextInput
import com.wabi25.rentease.core.designsystem.theme.RentEaseTheme
import org.junit.Assert.assertEquals
import org.junit.Rule
import org.junit.Test

class TenantAccessRequestScreenTest {
    @get:Rule
    val composeRule = createComposeRule()

    @Test
    fun tenantRequestRequiresPropertyCodeUnitAndConsent() {
        var submitted = false
        composeRule.setContent {
            var state by remember { mutableStateOf(PrivacyConsentUiState()) }
            RentEaseTheme {
                PrivacyConsentScreen(
                    state = state,
                    onAccountTypeChange = { state = state.copy(accountType = it) },
                    onAcceptedChange = { state = state.copy(accepted = it) },
                    onPropertyIdChange = { state = state.copy(propertyId = it) },
                    onInviteCodeChange = { state = state.copy(inviteCode = it) },
                    onRequestedUnitChange = { state = state.copy(requestedUnit = it) },
                    onPhoneChange = { state = state.copy(phone = it) },
                    onContinue = { submitted = true },
                    onSignOut = {},
                )
            }
        }

        composeRule.onNodeWithText("Tenant").performClick()
        composeRule.onNodeWithText("Accept and request access").assertIsNotEnabled()
        composeRule.onNodeWithText("Property ID").performTextInput("property-1")
        composeRule.onNodeWithText("Property access code").performTextInput("ABC123")
        composeRule.onNodeWithText("Unit").performTextInput("Unit 2")
        composeRule.onNodeWithText("I have read and accept this privacy notice.").performClick()
        composeRule.onNodeWithText("Accept and request access").assertIsEnabled().performClick()

        composeRule.runOnIdle { assertEquals(true, submitted) }
    }
}
