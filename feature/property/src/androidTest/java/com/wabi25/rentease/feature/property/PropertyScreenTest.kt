package com.wabi25.rentease.feature.property

import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import com.wabi25.rentease.core.designsystem.theme.RentEaseTheme
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test

class PropertyScreenTest {
    @get:Rule
    val composeRule = createComposeRule()

    @Test
    fun firstPropertyEmptyStateOffersCreation() {
        var createClicked = false

        composeRule.setContent {
            RentEaseTheme {
                PropertyScreen(
                    state = PropertyUiState(isLoading = false),
                    onSignOut = {},
                    onSelectProperty = {},
                    onNewProperty = { createClicked = true },
                    onEditProperty = {},
                    onPropertyDraftChange = {},
                    onSaveProperty = {},
                    onOpenArchived = {},
                    onOpenOverview = {},
                    onRestore = {},
                    onRequestArchive = {},
                    onConfirmArchive = {},
                    onDismissArchive = {},
                    onOpenUnits = {},
                    onNewUnit = {},
                    onEditUnit = {},
                    onUnitNameChange = {},
                    onUnitRentChange = {},
                    onSaveUnit = {},
                )
            }
        }

        composeRule.onNodeWithText("Set up your first property").assertIsDisplayed()
        composeRule.onNodeWithText("Create property").performClick()
        composeRule.runOnIdle { assertTrue(createClicked) }
    }
}
