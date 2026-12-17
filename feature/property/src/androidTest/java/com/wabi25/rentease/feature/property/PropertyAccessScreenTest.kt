package com.wabi25.rentease.feature.property

import androidx.compose.ui.test.assertCountEquals
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onAllNodesWithText
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import com.wabi25.rentease.core.designsystem.theme.RentEaseTheme
import com.wabi25.rentease.core.domain.property.PropertyAccessMember
import com.wabi25.rentease.core.domain.backend.BackendProvider
import com.wabi25.rentease.core.model.PropertyRole
import org.junit.Assert.assertEquals
import org.junit.Rule
import org.junit.Test

class PropertyAccessScreenTest {
    @get:Rule
    val composeRule = createComposeRule()

    @Test
    fun ownerCanChangeMemberRoleAndSendInvitation() {
        var changedRole: String? = null
        var inviteSent = false
        val member = PropertyAccessMember(
            id = "member-viewer",
            email = "viewer@example.test",
            displayName = "Property Viewer",
            role = "viewer",
            createdAt = "2026-01-01",
        )

        composeRule.setContent {
            RentEaseTheme {
                PropertyAccessScreen(
                    state = PropertyAccessUiState(
                        propertyId = "property-1",
                        currentUserEmail = "owner@example.test",
                        currentRole = PropertyRole.OWNER,
                        members = listOf(member),
                        inviteEmail = "new-member@example.test",
                    ),
                    canChangeMember = { it.role != "owner" },
                    onBack = {},
                    onRefresh = {},
                    onInviteEmailChange = {},
                    onInviteRoleChange = {},
                    onSendInvite = { inviteSent = true },
                    onSetMemberRole = { _, role -> changedRole = role },
                    onRemoveMember = {},
                    onRevokeInvite = {},
                )
            }
        }

        composeRule.onNodeWithText("Members & invitations").assertIsDisplayed()
        composeRule.onNodeWithText("viewer@example.test · viewer").assertIsDisplayed()
        composeRule.onAllNodesWithText("Role: viewer").get(0).performClick()
        composeRule.onNodeWithText("admin").performClick()
        composeRule.onNodeWithText("Send invitation").performClick()

        composeRule.runOnIdle {
            assertEquals("admin", changedRole)
            assertEquals(true, inviteSent)
        }
    }

    @Test
    fun viewerCannotSeeInvitationOrMemberManagementControls() {
        composeRule.setContent {
            RentEaseTheme {
                PropertyAccessScreen(
                    state = PropertyAccessUiState(
                        propertyId = "property-1",
                        currentUserEmail = "viewer@example.test",
                        currentRole = PropertyRole.VIEWER,
                        members = listOf(
                            PropertyAccessMember(
                                id = "member-owner",
                                email = "owner@example.test",
                                displayName = "Property Owner",
                                role = "owner",
                                createdAt = "2026-01-01",
                            ),
                        ),
                    ),
                    canChangeMember = { false },
                    onBack = {},
                    onRefresh = {},
                    onInviteEmailChange = {},
                    onInviteRoleChange = {},
                    onSendInvite = {},
                    onSetMemberRole = { _, _ -> },
                    onRemoveMember = {},
                    onRevokeInvite = {},
                )
            }
        }

        composeRule.onNodeWithText("owner@example.test · owner").assertIsDisplayed()
        composeRule.onAllNodesWithText("Invite by email").assertCountEquals(0)
        composeRule.onAllNodesWithText("Remove").assertCountEquals(0)
    }

    @Test
    fun supabaseManagerCanCreateAndCopyTenantAccessCode() {
        var created = false
        var copiedCode: String? = null
        composeRule.setContent {
            RentEaseTheme {
                PropertyAccessScreen(
                    state = PropertyAccessUiState(
                        propertyId = "property-1",
                        currentRole = PropertyRole.OWNER,
                        backendProvider = BackendProvider.SUPABASE,
                        tenantAccessCode = "invite-code-123",
                        isLoading = false,
                    ),
                    canChangeMember = { false },
                    onBack = {},
                    onRefresh = {},
                    onInviteEmailChange = {},
                    onInviteRoleChange = {},
                    onSendInvite = {},
                    onSetMemberRole = { _, _ -> },
                    onRemoveMember = {},
                    onRevokeInvite = {},
                    onCreateTenantAccessCode = { created = true },
                    onCopyTenantAccessCode = { copiedCode = it },
                )
            }
        }

        composeRule.onNodeWithText("Create tenant access code").performClick()
        composeRule.onNodeWithText("Copy code").performClick()

        composeRule.runOnIdle {
            assertEquals(true, created)
            assertEquals("invite-code-123", copiedCode)
        }
    }
}
