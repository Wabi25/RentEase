package com.wabi25.rentease.feature.property

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Button
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalClipboardManager
import androidx.compose.ui.text.AnnotatedString
import androidx.compose.ui.unit.dp
import androidx.hilt.navigation.compose.hiltViewModel
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.wabi25.rentease.core.designsystem.theme.RentEaseTheme
import com.wabi25.rentease.core.domain.backend.BackendProvider
import com.wabi25.rentease.core.domain.property.PropertyAccessMember
import com.wabi25.rentease.core.domain.property.PropertyInvitation
import com.wabi25.rentease.core.model.PropertyRole

@Composable
fun PropertyAccessRoute(
    onBack: () -> Unit,
    viewModel: PropertyAccessViewModel = hiltViewModel(),
) {
    val state by viewModel.state.collectAsStateWithLifecycle()
    val clipboard = LocalClipboardManager.current
    RentEaseTheme {
        PropertyAccessScreen(
            state = state,
            canChangeMember = viewModel::canChange,
            onBack = onBack,
            onRefresh = viewModel::refresh,
            onInviteEmailChange = viewModel::updateInviteEmail,
            onInviteRoleChange = viewModel::updateInviteRole,
            onSendInvite = viewModel::sendInvite,
            onSetMemberRole = viewModel::setMemberRole,
            onRemoveMember = viewModel::removeMember,
            onRevokeInvite = viewModel::revokeInvite,
            onCreateTenantAccessCode = viewModel::createTenantAccessCode,
            onCopyTenantAccessCode = { code -> clipboard.setText(AnnotatedString(code)) },
        )
    }
}

@Composable
fun PropertyAccessScreen(
    state: PropertyAccessUiState,
    canChangeMember: (PropertyAccessMember) -> Boolean,
    onBack: () -> Unit,
    onRefresh: () -> Unit,
    onInviteEmailChange: (String) -> Unit,
    onInviteRoleChange: (String) -> Unit,
    onSendInvite: () -> Unit,
    onSetMemberRole: (PropertyAccessMember, String) -> Unit,
    onRemoveMember: (PropertyAccessMember) -> Unit,
    onRevokeInvite: (PropertyInvitation) -> Unit,
    modifier: Modifier = Modifier,
    onCreateTenantAccessCode: () -> Unit = {},
    onCopyTenantAccessCode: (String) -> Unit = {},
) {
    val grantRoles = when (state.currentRole) {
        PropertyRole.OWNER -> listOf("admin", "viewer", "tenant")
        PropertyRole.ADMIN -> listOf("viewer", "tenant")
        else -> emptyList()
    }
    Scaffold(modifier = modifier.fillMaxSize()) { insets ->
        Column(
            modifier = Modifier
                .fillMaxSize()
                .padding(insets)
                .verticalScroll(rememberScrollState())
                .padding(horizontal = 20.dp, vertical = 16.dp),
            verticalArrangement = Arrangement.spacedBy(12.dp),
        ) {
            Row(
                modifier = Modifier.fillMaxWidth(),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                TextButton(onClick = onBack, modifier = Modifier.heightIn(min = 48.dp)) {
                    Text("Back")
                }
                Text(
                    "Members & invitations",
                    style = MaterialTheme.typography.titleLarge,
                    modifier = Modifier.weight(1f),
                )
                TextButton(onClick = onRefresh, modifier = Modifier.heightIn(min = 48.dp)) {
                    Text("Refresh")
                }
            }
            Text("Property ID: ${state.propertyId}", style = MaterialTheme.typography.bodySmall)
            state.errorMessage?.let { Text(it, color = MaterialTheme.colorScheme.error) }
            state.message?.let { Text(it, color = MaterialTheme.colorScheme.primary) }

            if (state.isLoading) {
                Text("Loading access…", style = MaterialTheme.typography.bodyLarge)
            }
            Text("Members", style = MaterialTheme.typography.titleMedium)
            state.members.forEach { member ->
                MemberAccessRow(
                    member = member,
                    canManage = canChangeMember(member),
                    allowedRoles = if (state.currentRole == PropertyRole.OWNER) {
                        listOf("admin", "viewer", "tenant")
                    } else {
                        listOf("viewer", "tenant")
                    },
                    isSaving = state.isSaving,
                    onSetRole = { onSetMemberRole(member, it) },
                    onRemove = { onRemoveMember(member) },
                )
            }

            if (state.canManageAccess) {
                Spacer(Modifier.height(8.dp))
                if (state.backendProvider == BackendProvider.SUPABASE) {
                    Text("Tenant property access code", style = MaterialTheme.typography.titleMedium)
                    Text(
                        "Share this code and the property ID with a tenant. The code grants no access " +
                            "until a manager approves the tenant request.",
                        style = MaterialTheme.typography.bodySmall,
                    )
                    Button(
                        onClick = onCreateTenantAccessCode,
                        enabled = !state.isSaving,
                        modifier = Modifier.fillMaxWidth().heightIn(min = 48.dp),
                    ) {
                        Text(if (state.isSaving) "Creating…" else "Create tenant access code")
                    }
                    state.tenantAccessCode?.let { code ->
                        Text("Access code: $code", style = MaterialTheme.typography.titleMedium)
                        TextButton(onClick = { onCopyTenantAccessCode(code) }) { Text("Copy code") }
                    }
                }
                Text("Invite by email", style = MaterialTheme.typography.titleMedium)
                OutlinedTextField(
                    value = state.inviteEmail,
                    onValueChange = onInviteEmailChange,
                    label = { Text("Email address") },
                    singleLine = true,
                    modifier = Modifier.fillMaxWidth(),
                )
                RoleSelector(
                    role = state.inviteRole,
                    roles = grantRoles,
                    enabled = !state.isSaving,
                    onRoleChange = onInviteRoleChange,
                )
                Text(
                    "Invitations expire in 7 days and can be used once by the invited email.",
                    style = MaterialTheme.typography.bodySmall,
                )
                Button(
                    onClick = onSendInvite,
                    enabled = !state.isSaving && state.inviteEmail.isNotBlank(),
                    modifier = Modifier.fillMaxWidth().heightIn(min = 48.dp),
                ) {
                    Text(if (state.isSaving) "Sending…" else "Send invitation")
                }

                Text("Invitations", style = MaterialTheme.typography.titleMedium)
                state.invitations.forEach { invite ->
                    InvitationRow(
                        invite = invite,
                        canRevoke = invite.status == "ACTIVE" && !state.isSaving,
                        onRevoke = { onRevokeInvite(invite) },
                    )
                }
            }
        }
    }
}

@Composable
private fun MemberAccessRow(
    member: PropertyAccessMember,
    canManage: Boolean,
    allowedRoles: List<String>,
    isSaving: Boolean,
    onSetRole: (String) -> Unit,
    onRemove: () -> Unit,
) {
    Column(
        modifier = Modifier.fillMaxWidth().padding(vertical = 4.dp),
        verticalArrangement = Arrangement.spacedBy(4.dp),
    ) {
        Text(member.displayName.ifBlank { member.email }, style = MaterialTheme.typography.bodyLarge)
        Text("${member.email} · ${member.role}", style = MaterialTheme.typography.bodyMedium)
        if (canManage) {
            Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                RoleSelector(
                    role = member.role,
                    roles = allowedRoles,
                    enabled = !isSaving,
                    onRoleChange = onSetRole,
                )
                TextButton(
                    onClick = onRemove,
                    enabled = !isSaving,
                    modifier = Modifier.heightIn(min = 48.dp),
                ) {
                    Text("Remove")
                }
            }
        }
    }
}

@Composable
private fun RoleSelector(
    role: String,
    roles: List<String>,
    enabled: Boolean,
    onRoleChange: (String) -> Unit,
) {
    var expanded by remember { mutableStateOf(false) }
    Column {
        OutlinedButton(
            onClick = { expanded = true },
            enabled = enabled,
            modifier = Modifier.heightIn(min = 48.dp),
        ) {
            Text("Role: $role")
        }
        DropdownMenu(expanded = expanded, onDismissRequest = { expanded = false }) {
            roles.forEach { option ->
                DropdownMenuItem(
                    text = { Text(option) },
                    onClick = {
                        expanded = false
                        if (option != role) onRoleChange(option)
                    },
                )
            }
        }
    }
}

@Composable
private fun InvitationRow(
    invite: PropertyInvitation,
    canRevoke: Boolean,
    onRevoke: () -> Unit,
) {
    Column(
        modifier = Modifier.fillMaxWidth().padding(vertical = 4.dp),
        verticalArrangement = Arrangement.spacedBy(2.dp),
    ) {
        Text("${invite.email} · ${invite.role}", style = MaterialTheme.typography.bodyLarge)
        Text("${invite.status} · expires ${invite.expiresAt}", style = MaterialTheme.typography.bodySmall)
        if (canRevoke) {
            TextButton(onClick = onRevoke, modifier = Modifier.heightIn(min = 48.dp)) {
                Text("Revoke invitation")
            }
        }
    }
}
