package com.wabi25.rentease.feature.tenant

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Button
import androidx.compose.material3.Checkbox
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.RadioButton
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
import androidx.compose.ui.unit.dp
import androidx.hilt.navigation.compose.hiltViewModel
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.wabi25.rentease.core.domain.billing.firstPeriodEndDate
import com.wabi25.rentease.core.domain.property.formatMinorUnits
import com.wabi25.rentease.core.model.BillingCadence
import com.wabi25.rentease.core.model.Tenant
import java.time.LocalDate

@Composable
fun TenantRoute(
    onBack: () -> Unit,
    onOpenBilling: (String) -> Unit,
    viewModel: TenantViewModel = hiltViewModel(),
) {
    val state by viewModel.state.collectAsStateWithLifecycle()
    Scaffold { padding ->
        Column(
            modifier = Modifier
                .fillMaxSize()
                .padding(padding)
                .padding(horizontal = 20.dp, vertical = 12.dp)
                .verticalScroll(rememberScrollState()),
            verticalArrangement = Arrangement.spacedBy(12.dp),
        ) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                TextButton(onClick = onBack) { Text("Properties") }
                Text(
                    state.property?.name ?: "Tenants",
                    style = MaterialTheme.typography.titleLarge,
                )
            }
            if (state.isLoading) {
                CircularProgressIndicator()
            } else {
                state.errorMessage?.let { Text(it, color = MaterialTheme.colorScheme.error) }
                state.message?.let { Text(it, color = MaterialTheme.colorScheme.primary) }

                Text("Tenants", style = MaterialTheme.typography.headlineSmall)
                state.tenants.forEach { tenant ->
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        verticalAlignment = Alignment.CenterVertically,
                    ) {
                        Column(modifier = Modifier.weight(1f)) {
                            Text(tenant.displayName, style = MaterialTheme.typography.titleMedium)
                            Text(listOfNotNull(tenant.email, tenant.phone).joinToString(" · "))
                        }
                        if (state.canManage) {
                            TextButton(onClick = { viewModel.editTenant(tenant) }) { Text("Edit") }
                        }
                    }
                }
                if (state.canManage) {
                    if (!state.showTenantForm) {
                        OutlinedButton(
                            onClick = viewModel::openNewTenant,
                            modifier = Modifier.fillMaxWidth().heightIn(min = 48.dp),
                        ) {
                            Text("Add tenant")
                        }
                    } else {
                        TenantForm(
                            state = state,
                            onNameChange = { viewModel.updateTenantForm(name = it) },
                            onEmailChange = { viewModel.updateTenantForm(email = it) },
                            onPhoneChange = { viewModel.updateTenantForm(phone = it) },
                            onSave = viewModel::saveTenant,
                            onCancel = viewModel::closeTenantForm,
                        )
                    }
                }

                Text("Tenancies", style = MaterialTheme.typography.headlineSmall)
                state.tenancies.forEach { tenancy ->
                    val unitName = state.units.firstOrNull { it.id == tenancy.unitId }?.name ?: "Unit"
                    Column(
                        modifier = Modifier.fillMaxWidth(),
                        verticalArrangement = Arrangement.spacedBy(4.dp),
                    ) {
                        Text(unitName, style = MaterialTheme.typography.titleMedium)
                        Text(
                            "${tenancy.statusOn(LocalDate.now(state.property?.timeZoneId?.let(java.time.ZoneId::of) ?: java.time.ZoneId.systemDefault()))} · " +
                                "${tenancy.moveInDate} – ${tenancy.moveOutDate ?: "Ongoing"}",
                        )
                        if (state.canManage && tenancy.moveOutDate == null) {
                            TextButton(onClick = { viewModel.beginEndingTenancy(tenancy) }) {
                                Text("Set move-out date")
                            }
                        }
                        if (state.endingTenancyId == tenancy.id) {
                            DateField(
                                "Last occupied day (YYYY-MM-DD)",
                                state.tenancyEndDate,
                                viewModel::setTenancyEndDate,
                            )
                            Row {
                                Button(
                                    onClick = { viewModel.confirmEndTenancy(tenancy.id) },
                                    enabled = !state.isSaving,
                                ) { Text("Save move-out") }
                                TextButton(onClick = viewModel::cancelEndingTenancy) { Text("Cancel") }
                            }
                        }
                        OutlinedButton(
                            onClick = { onOpenBilling(tenancy.id) },
                            modifier = Modifier.fillMaxWidth().heightIn(min = 48.dp),
                        ) {
                            Text("Manage rent and charges")
                        }
                    }
                }
                if (state.canManage) {
                    OutlinedButton(
                        onClick = { viewModel.openTenancyForm() },
                        enabled = state.units.isNotEmpty() && state.tenants.isNotEmpty(),
                        modifier = Modifier.fillMaxWidth().heightIn(min = 48.dp),
                    ) {
                        Text(if (state.showTenancyForm) "Close tenancy form" else "Create tenancy")
                    }
                    if (state.showTenancyForm) {
                        TenancyForm(state = state, viewModel = viewModel)
                    }
                }
                Spacer(Modifier.heightIn(min = 8.dp))
            }
        }
    }
}

@Composable
private fun TenantForm(
    state: TenantUiState,
    onNameChange: (String) -> Unit,
    onEmailChange: (String) -> Unit,
    onPhoneChange: (String) -> Unit,
    onSave: () -> Unit,
    onCancel: () -> Unit,
) {
    Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
        Text(if (state.editingTenantId == null) "New tenant" else "Edit tenant", style = MaterialTheme.typography.titleMedium)
        OutlinedTextField(
            value = state.tenantName,
            onValueChange = onNameChange,
            label = { Text("Name") },
            modifier = Modifier.fillMaxWidth(),
            singleLine = true,
        )
        OutlinedTextField(
            value = state.tenantEmail,
            onValueChange = onEmailChange,
            label = { Text("Email (optional)") },
            modifier = Modifier.fillMaxWidth(),
            singleLine = true,
        )
        OutlinedTextField(
            value = state.tenantPhone,
            onValueChange = onPhoneChange,
            label = { Text("Phone (optional)") },
            modifier = Modifier.fillMaxWidth(),
            singleLine = true,
        )
        Row {
            Button(onClick = onSave, enabled = !state.isSaving, modifier = Modifier.weight(1f).heightIn(min = 48.dp)) {
                Text(if (state.isSaving) "Saving…" else "Save tenant")
            }
            TextButton(onClick = onCancel, modifier = Modifier.heightIn(min = 48.dp)) { Text("Cancel") }
        }
    }
}

@Composable
private fun TenancyForm(state: TenantUiState, viewModel: TenantViewModel) {
    Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
        Text("Tenancy details", style = MaterialTheme.typography.titleMedium)
        UnitSelector(
            state = state,
            onSelect = viewModel::setUnit,
        )
        DateField("Tenancy move-in (YYYY-MM-DD)", state.moveInDate, viewModel::setMoveInDate)
        DateField("Tenancy move-out (optional)", state.moveOutDate, viewModel::setMoveOutDate)
        OutlinedTextField(
            value = state.rentAmount,
            onValueChange = viewModel::setRentAmount,
            label = { Text("Rent per ${state.cadence.name.lowercase()} cycle (${state.property?.currencyCode})") },
            modifier = Modifier.fillMaxWidth(),
            singleLine = true,
        )
        CadenceSelector(state.cadence, viewModel::setCadence)
        DateField("First due date (YYYY-MM-DD)", state.firstDueDate, viewModel::setFirstDueDate)
        DateField("First period starts (YYYY-MM-DD)", state.firstPeriodStartDate, viewModel::setFirstPeriodStartDate)
        val firstPeriodEnd = runCatching {
            firstPeriodEndDate(LocalDate.parse(state.firstDueDate), state.cadence)
        }.getOrNull()
        Text("First period ends: ${firstPeriodEnd ?: "enter a valid first due date"}")
        Text("Select tenants and set their share of each rent cycle.")
        state.tenants.forEach { tenant ->
            val selected = state.selectedTenantShares.containsKey(tenant.id)
            Column {
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Checkbox(
                        checked = selected,
                        onCheckedChange = { viewModel.setTenantSelected(tenant.id, it) },
                    )
                    Text(tenant.displayName, modifier = Modifier.weight(1f))
                    if (selected) {
                        OutlinedTextField(
                            value = state.selectedTenantShares[tenant.id].orEmpty(),
                            onValueChange = { viewModel.setTenantShare(tenant.id, it) },
                            label = { Text("Share (${state.property?.currencyCode})") },
                            modifier = Modifier.weight(1f),
                            singleLine = true,
                        )
                    }
                }
                if (selected) {
                    DateField(
                        "Tenant move-in (YYYY-MM-DD)",
                        state.participantMoveInDates[tenant.id] ?: state.moveInDate,
                        { viewModel.setParticipantMoveIn(tenant.id, it) },
                    )
                    OutlinedTextField(
                        value = state.participantMoveOutDates[tenant.id].orEmpty(),
                        onValueChange = { viewModel.setParticipantMoveOut(tenant.id, it) },
                        label = { Text("Tenant move-out (optional, YYYY-MM-DD)") },
                        modifier = Modifier.fillMaxWidth(),
                        singleLine = true,
                    )
                }
            }
        }
        Button(
            onClick = viewModel::createTenancy,
            enabled = !state.isSaving,
            modifier = Modifier.fillMaxWidth().heightIn(min = 48.dp),
        ) {
            Text(if (state.isSaving) "Saving…" else "Save tenancy")
        }
    }
}

@Composable
private fun UnitSelector(state: TenantUiState, onSelect: (String) -> Unit) {
    var expanded by remember { mutableStateOf(false) }
    val selectedUnit = state.units.firstOrNull { it.id == state.selectedUnitId }
    Column {
        OutlinedButton(onClick = { expanded = true }, modifier = Modifier.fillMaxWidth().heightIn(min = 48.dp)) {
            Text(selectedUnit?.name ?: "Select a unit")
        }
        DropdownMenu(expanded = expanded, onDismissRequest = { expanded = false }) {
            state.units.forEach { unit ->
                DropdownMenuItem(
                    text = { Text(unit.name) },
                    onClick = {
                        onSelect(unit.id)
                        expanded = false
                    },
                )
            }
        }
        selectedUnit?.monthlyDefaultRentMinor?.let { rent ->
            Text("Suggested monthly rent: ${state.property?.currencyCode} ${formatMinorUnits(rent, state.property?.currencyCode ?: "PHP")}")
        }
    }
}

@Composable
private fun CadenceSelector(value: BillingCadence, onSelect: (BillingCadence) -> Unit) {
    Column {
        Text("Billing cadence")
        BillingCadence.entries.filter { it != BillingCadence.ONE_OFF }.forEach { cadence ->
            Row(
                modifier = Modifier.fillMaxWidth(),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                RadioButton(selected = value == cadence, onClick = { onSelect(cadence) })
                Text(cadence.name.lowercase().replaceFirstChar(Char::uppercase))
            }
        }
    }
}

@Composable
private fun DateField(label: String, value: String, onChange: (String) -> Unit) {
    OutlinedTextField(
        value = value,
        onValueChange = onChange,
        label = { Text(label) },
        modifier = Modifier.fillMaxWidth(),
        singleLine = true,
    )
}
