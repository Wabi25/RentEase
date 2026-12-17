package com.wabi25.rentease.feature.tenant

import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performTextInput
import com.wabi25.rentease.core.designsystem.theme.RentEaseTheme
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test

class TenantProofFlowScreenTest {
    @get:Rule
    val composeRule = createComposeRule()

    @Test
    fun tenantSelectsDuesAndQueuesProofDetails() {
        var submitted: TenantPortalUiState? = null
        var filePickerOpened = false
        composeRule.setContent {
            var state by remember {
                mutableStateOf(
                    TenantPortalUiState(
                        dueOptions = listOf(
                            ProofDueOption("charge-older", "Rent", "November 2026", "2026-11-01"),
                            ProofDueOption("charge-newer", "Rent", "December 2026", "2026-12-01"),
                        ),
                    ),
                )
            }
            var fileButtonLabel by remember { mutableStateOf("Choose proof files") }
            RentEaseTheme {
                TenantProofSubmissionForm(
                    state = state,
                    fileButtonLabel = fileButtonLabel,
                    preparationError = null,
                    onToggleCharge = { id, selected ->
                        state = state.copy(
                            selectedChargeIds = if (selected) {
                                state.selectedChargeIds + id
                            } else {
                                state.selectedChargeIds - id
                            },
                        )
                    },
                    onAmountChange = { state = state.copy(amountMinor = it) },
                    onPaidAtChange = { state = state.copy(paidAt = it) },
                    onMethodChange = { state = state.copy(method = it) },
                    onReferenceChange = { state = state.copy(reference = it) },
                    onNoteChange = { state = state.copy(note = it) },
                    onChooseFiles = {
                        filePickerOpened = true
                        fileButtonLabel = "1 file(s) selected"
                    },
                    onSubmit = { submitted = state },
                )
            }
        }

        composeRule.onNodeWithTag("due-charge-older").performClick()
        composeRule.onNodeWithTag("due-charge-newer").performClick()
        composeRule.onNodeWithText("Amount paid (minor currency units)").performTextInput("125000")
        composeRule.onNodeWithText("Payment date (YYYY-MM-DD)").performTextInput("2026-12-17")
        composeRule.onNodeWithText("GCash").performClick()
        composeRule.onNodeWithText("Reference (optional)").performTextInput("TX-123")
        composeRule.onNodeWithText("Note (optional)").performTextInput("December rent")
        composeRule.onNodeWithText("Choose proof files").performClick()
        composeRule.onNodeWithText("1 file(s) selected").assertIsDisplayed()
        composeRule.onNodeWithText("Queue submission").performClick()

        composeRule.runOnIdle {
            assertTrue(filePickerOpened)
            assertEquals(setOf("charge-older", "charge-newer"), submitted?.selectedChargeIds)
            assertEquals("125000", submitted?.amountMinor)
            assertEquals("2026-12-17", submitted?.paidAt)
            assertEquals("GCash", submitted?.method)
            assertEquals("TX-123", submitted?.reference)
            assertEquals("December rent", submitted?.note)
        }
    }

    @Test
    fun declinedProofOffersAReuploadAction() {
        var resubmitRequested = false
        val proof = ProofSubmission(
            id = "proof-1",
            status = "REJECTED",
            amountMinor = 50000,
            paidAt = "2026-12-17",
            method = "GCash",
            reference = "TX-123",
            rejectionReason = "Please attach a clearer receipt.",
            revisionNumber = 1,
            chargeIds = listOf("charge-1"),
        )

        composeRule.setContent {
            RentEaseTheme {
                TenantProofHistoryItem(proof) { resubmitRequested = true }
            }
        }

        composeRule.onNodeWithText("Review note: Please attach a clearer receipt.").assertIsDisplayed()
        composeRule.onNodeWithText("Edit and resubmit").performClick()
        composeRule.runOnIdle { assertTrue(resubmitRequested) }
    }
}
