package com.wabi25.rentease.feature.auth

import androidx.compose.foundation.clickable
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
import androidx.compose.material3.Checkbox
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.RadioButton
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp
import androidx.hilt.navigation.compose.hiltViewModel
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.wabi25.rentease.core.designsystem.theme.RentEaseTheme
import com.wabi25.rentease.core.model.AuthUser

@Composable
fun PrivacyConsentRoute(
    user: AuthUser,
    onSignOut: () -> Unit,
    viewModel: PrivacyConsentViewModel = hiltViewModel(),
) {
    val state by viewModel.state.collectAsStateWithLifecycle()
    RentEaseTheme {
        PrivacyConsentScreen(
            state = state,
            onAccountTypeChange = viewModel::setAccountType,
            onAcceptedChange = viewModel::setAccepted,
            onPropertyIdChange = viewModel::setPropertyId,
            onInviteCodeChange = viewModel::setInviteCode,
            onRequestedUnitChange = viewModel::setRequestedUnit,
            onPhoneChange = viewModel::setPhone,
            onContinue = { viewModel.submit(user) },
            onSignOut = onSignOut,
        )
    }
}

@Composable
fun PrivacyConsentScreen(
    state: PrivacyConsentUiState,
    onAccountTypeChange: (ConsentAccountType) -> Unit,
    onAcceptedChange: (Boolean) -> Unit,
    onPropertyIdChange: (String) -> Unit,
    onInviteCodeChange: (String) -> Unit,
    onRequestedUnitChange: (String) -> Unit,
    onPhoneChange: (String) -> Unit,
    onContinue: () -> Unit,
    onSignOut: () -> Unit,
    modifier: Modifier = Modifier,
) {
    val canSubmit = state.accepted && !state.isSubmitting &&
        when (state.accountType) {
            ConsentAccountType.PROPERTY_MANAGER -> true
            ConsentAccountType.INVITED_MEMBER ->
                state.propertyId.isNotBlank() && state.inviteCode.isNotBlank()
            ConsentAccountType.TENANT ->
                state.propertyId.isNotBlank() && state.inviteCode.isNotBlank() &&
                    state.requestedUnit.isNotBlank()
        }
    Column(
        modifier = modifier
            .fillMaxSize()
            .verticalScroll(rememberScrollState())
            .padding(horizontal = 24.dp, vertical = 32.dp),
        verticalArrangement = Arrangement.Center,
    ) {
        Text("Privacy notice", style = MaterialTheme.typography.headlineMedium)
        Spacer(Modifier.height(8.dp))
        Text("Version ${state.noticeVersion}", style = MaterialTheme.typography.labelLarge)
        Spacer(Modifier.height(20.dp))
        Text(
            "RentEase uses your account details and rental information to manage rental relationships. " +
                "Data is stored in the RentEase service and cached on this device for offline access. " +
                "Your acceptance and the notice version are recorded.",
            style = MaterialTheme.typography.bodyLarge,
        )
        Spacer(Modifier.height(24.dp))
        Text("I am using RentEase as a", style = MaterialTheme.typography.titleMedium)
        AccountTypeOption(
            label = "Property owner, manager or viewer",
            selected = state.accountType == ConsentAccountType.PROPERTY_MANAGER,
            onClick = { onAccountTypeChange(ConsentAccountType.PROPERTY_MANAGER) },
        )
        AccountTypeOption(
            label = "I was invited as an owner, manager or viewer",
            selected = state.accountType == ConsentAccountType.INVITED_MEMBER,
            onClick = { onAccountTypeChange(ConsentAccountType.INVITED_MEMBER) },
        )
        AccountTypeOption(
            label = "Tenant",
            selected = state.accountType == ConsentAccountType.TENANT,
            onClick = { onAccountTypeChange(ConsentAccountType.TENANT) },
        )
        if (state.accountType == ConsentAccountType.INVITED_MEMBER ||
            state.accountType == ConsentAccountType.TENANT
        ) {
            OutlinedTextField(
                value = state.propertyId,
                onValueChange = onPropertyIdChange,
                label = { Text("Property ID") },
                singleLine = true,
                modifier = Modifier.fillMaxWidth(),
            )
            OutlinedTextField(
                value = state.inviteCode,
                onValueChange = onInviteCodeChange,
                label = {
                    Text(
                        if (state.accountType == ConsentAccountType.TENANT) {
                            "Property access code"
                        } else {
                            "Invitation code"
                        },
                    )
                },
                singleLine = true,
                modifier = Modifier.fillMaxWidth(),
            )
            if (state.accountType == ConsentAccountType.TENANT) {
                OutlinedTextField(
                    value = state.requestedUnit,
                    onValueChange = onRequestedUnitChange,
                    label = { Text("Unit") },
                    singleLine = true,
                    modifier = Modifier.fillMaxWidth(),
                )
                OutlinedTextField(
                    value = state.phone,
                    onValueChange = onPhoneChange,
                    label = { Text("Phone (optional)") },
                    singleLine = true,
                    modifier = Modifier.fillMaxWidth(),
                )
            }
        }
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .heightIn(min = 48.dp)
                .clickable { onAcceptedChange(!state.accepted) },
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Checkbox(checked = state.accepted, onCheckedChange = onAcceptedChange)
            Text("I have read and accept this privacy notice.", style = MaterialTheme.typography.bodyMedium)
        }
        state.errorMessage?.let {
            Text(it, color = MaterialTheme.colorScheme.error, style = MaterialTheme.typography.bodyMedium)
        }
        Spacer(Modifier.height(16.dp))
        Button(
            onClick = onContinue,
            enabled = canSubmit,
            modifier = Modifier.fillMaxWidth().heightIn(min = 48.dp),
        ) {
            if (state.isSubmitting) {
                CircularProgressIndicator()
            } else {
                Text(
                    when (state.accountType) {
                        ConsentAccountType.PROPERTY_MANAGER -> "Accept and continue"
                        ConsentAccountType.INVITED_MEMBER -> "Accept invitation and notice"
                        ConsentAccountType.TENANT -> "Accept and request access"
                    },
                )
            }
        }
        Spacer(Modifier.height(8.dp))
        TextButton(
            onClick = onSignOut,
            modifier = Modifier.fillMaxWidth().heightIn(min = 48.dp),
        ) {
            Text("Sign out")
        }
    }
}

@Composable
fun TenantAccessPendingRoute(
    user: AuthUser,
    rejectionReason: String?,
    onRetryRequest: () -> Unit,
    onSignOut: () -> Unit,
) {
    val viewModel: TenantAccessStatusViewModel = hiltViewModel()
    val status by viewModel.state.collectAsStateWithLifecycle()
    LaunchedEffect(user.id) {
        while (true) {
            viewModel.refresh(user)
            kotlinx.coroutines.delay(30_000)
        }
    }
    RentEaseTheme {
        Column(
            modifier = Modifier
                .fillMaxSize()
                .padding(24.dp),
            verticalArrangement = Arrangement.Center,
            horizontalAlignment = Alignment.CenterHorizontally,
        ) {
            Text(
                if (rejectionReason == null) "Access request submitted" else "Access request not approved",
                style = MaterialTheme.typography.headlineMedium,
            )
            Spacer(Modifier.height(16.dp))
            Text(
                "Your privacy notice acceptance is recorded. A property manager must approve " +
                    "your request before tenant features become available.",
                style = MaterialTheme.typography.bodyLarge,
            )
            Text(status.statusMessage, style = MaterialTheme.typography.bodyMedium)
            rejectionReason?.let {
                Text("Reason: $it", color = MaterialTheme.colorScheme.error)
            }
            status.errorMessage?.let { Text(it, color = MaterialTheme.colorScheme.error) }
            if (status.isRefreshing) CircularProgressIndicator()
            if (rejectionReason != null) {
                TextButton(
                    onClick = onRetryRequest,
                    modifier = Modifier.fillMaxWidth().heightIn(min = 48.dp),
                ) {
                    Text("Submit a new access request")
                }
            }
            TextButton(
                onClick = { viewModel.refresh(user) },
                enabled = !status.isRefreshing,
                modifier = Modifier.fillMaxWidth().heightIn(min = 48.dp),
            ) {
                Text("Refresh request status")
            }
            user.email?.takeIf(String::isNotBlank)?.let { email ->
                Spacer(Modifier.height(8.dp))
                Text(email, style = MaterialTheme.typography.bodyMedium)
            }
            Spacer(Modifier.height(24.dp))
            androidx.compose.material3.TextButton(
                onClick = onSignOut,
                modifier = Modifier.fillMaxWidth().heightIn(min = 48.dp),
            ) {
                Text("Sign out")
            }
        }
    }
}

@Composable
private fun AccountTypeOption(
    label: String,
    selected: Boolean,
    onClick: () -> Unit,
) {
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .heightIn(min = 48.dp)
            .clickable(onClick = onClick),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        RadioButton(selected = selected, onClick = onClick)
        Text(label, style = MaterialTheme.typography.bodyLarge)
    }
}
