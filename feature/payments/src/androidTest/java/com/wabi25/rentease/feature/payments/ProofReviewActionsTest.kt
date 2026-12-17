package com.wabi25.rentease.feature.payments

import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.test.assertIsNotEnabled
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performTextInput
import com.wabi25.rentease.core.designsystem.theme.RentEaseTheme
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test

class ProofReviewActionsTest {
    @get:Rule
    val composeRule = createComposeRule()

    @Test
    fun managerApprovesSubmittedProof() {
        var approved = false
        composeRule.setContent {
            RentEaseTheme {
                ProofReviewActions(
                    status = "SUBMITTED",
                    isSaving = false,
                    reason = "",
                    onReasonChange = {},
                    onApprove = { approved = true },
                    onReject = {},
                    onRequestResubmission = {},
                )
            }
        }

        composeRule.onNodeWithText("Approve payment").performClick()
        composeRule.runOnIdle { assertTrue(approved) }
    }

    @Test
    fun managerMustProvideReasonBeforeDecliningProof() {
        var declinedWithReason: String? = null
        composeRule.setContent {
            var reason by remember { mutableStateOf("") }
            RentEaseTheme {
                ProofReviewActions(
                    status = "SUBMITTED",
                    isSaving = false,
                    reason = reason,
                    onReasonChange = { reason = it },
                    onApprove = {},
                    onReject = { declinedWithReason = reason },
                    onRequestResubmission = {},
                )
            }
        }

        composeRule.onNodeWithText("Reject").assertIsNotEnabled()
        composeRule.onNodeWithText("Reason").performTextInput("Transfer does not match the statement.")
        composeRule.onNodeWithText("Reject").performClick()
        composeRule.runOnIdle {
            assertEquals("Transfer does not match the statement.", declinedWithReason)
        }
    }
}
