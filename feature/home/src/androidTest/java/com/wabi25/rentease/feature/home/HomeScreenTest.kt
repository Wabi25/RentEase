package com.wabi25.rentease.feature.home

import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onNodeWithText
import com.wabi25.rentease.core.designsystem.theme.RentEaseTheme
import org.junit.Rule
import org.junit.Test

class HomeScreenTest {
    @get:Rule
    val composeRule = createComposeRule()

    @Test
    fun displaysApplicationName() {
        composeRule.setContent {
            RentEaseTheme {
                HomeScreen()
            }
        }

        composeRule.onNodeWithText("RentEase").assertIsDisplayed()
    }
}
