package com.wabi25.rentease.feature.billing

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
import com.wabi25.rentease.core.domain.property.formatMinorUnits
import com.wabi25.rentease.core.model.AdditionalChargeRule
import com.wabi25.rentease.core.model.BillingCadence
import com.wabi25.rentease.core.model.ChargeEntry
import com.wabi25.rentease.core.model.ChargeKind
import com.wabi25.rentease.core.model.ChargeStatus
import com.wabi25.rentease.core.model.DraftCharge
import com.wabi25.rentease.core.model.Tenant

@Composable
fun BillingRoute(
    onBack: () -> Unit,
    onOpenInvoices: () -> Unit,
    viewModel: BillingViewModel = hiltViewModel(),
) {
    val state by viewModel.state.collectAsStateWithLifecycle()
    val currency = state.property?.currencyCode ?: "PHP"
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
                TextButton(onClick = onBack) { Text("Tenancies") }
                Text("Rent and charges", style = MaterialTheme.typography.titleLarge, modifier = Modifier.weight(1f))
                TextButton(onClick = onOpenInvoices) { Text("Invoices") }
            }
            if (state.isLoading) {
                androidx.compose.material3.CircularProgressIndicator()
            } else {
                state.errorMessage?.let { Text(it, color = MaterialTheme.colorScheme.error) }
                state.message?.let { Text(it, color = MaterialTheme.colorScheme.primary) }
                state.tenancy?.let { tenancy ->
                    Text(
                        "${state.property?.name.orEmpty()} · ${state.links.mapNotNull { link ->
                            state.tenants.firstOrNull { it.id == link.tenantId }?.displayName
                        }.distinct().joinToString(", ")}",
                        style = MaterialTheme.typography.titleMedium,
                    )
                    Text("Tenancy dates: ${tenancy.moveInDate} – ${tenancy.moveOutDate ?: "Ongoing"}")
                }
                if (state.canManage) {
                    Text("Tenant occupancy", style = MaterialTheme.typography.headlineSmall)
                    state.links.forEach { link ->
                        val tenant = state.tenants.firstOrNull { it.id == link.tenantId } ?: return@forEach
                        OutlinedTextField(
                            value = state.tenantMoveOutDates[tenant.id].orEmpty(),
                            onValueChange = { viewModel.setTenantMoveOutDate(tenant.id, it) },
                            label = { Text("${tenant.displayName} last occupied day (blank if ongoing)") },
                            modifier = Modifier.fillMaxWidth(),
                            singleLine = true,
                        )
                        TextButton(
                            onClick = { viewModel.saveTenantMoveOutDate(tenant.id) },
                            enabled = !state.isSaving,
                        ) { Text("Save occupancy dates") }
                    }
                }

                Text("Rent schedule", style = MaterialTheme.typography.headlineSmall)
                state.schedules.forEach { schedule ->
                    Text(
                        "${formatMinorUnits(schedule.amountPerCycleMinor, currency)} $currency · " +
                            "${schedule.cadence.name.lowercase()} · due ${schedule.firstDueDate} " +
                            "(effective ${schedule.effectiveFromDate})",
                    )
                }
                if (state.canManage) {
                    OutlinedButton(
                        onClick = viewModel::openScheduleRevision,
                        modifier = Modifier.fillMaxWidth().heightIn(min = 48.dp),
                    ) { Text("Change rent schedule") }
                    if (state.showScheduleForm) {
                        ScheduleRevisionForm(state, viewModel)
                    }
                }

                Row(verticalAlignment = Alignment.CenterVertically) {
                    Text("Recurring and one-off charges", style = MaterialTheme.typography.headlineSmall, modifier = Modifier.weight(1f))
                    if (state.canManage) {
                        TextButton(onClick = viewModel::openNewRule) { Text("Add") }
                    }
                }
                state.rules.forEach { rule ->
                    RuleRow(
                        rule = rule,
                        currency = currency,
                        effectiveDate = state.ruleEffectiveDate,
                        onEdit = { viewModel.editRule(rule) },
                        onPause = { viewModel.pauseRule(rule.id) },
                        onEffectiveDateChange = { viewModel.updateRuleForm(effectiveDate = it) },
                        canManage = state.canManage,
                    )
                }
                if (state.canManage && state.showRuleForm) {
                    RuleForm(state = state, viewModel = viewModel)
                }

                Text("Charge drafts and posted entries", style = MaterialTheme.typography.headlineSmall)
                if (state.charges.isEmpty()) Text("No charges have been generated yet.")
                state.charges.forEach { item ->
                    val tenancy = state.tenancy
                    val periodStart = item.charge.periodStartDate ?: item.charge.dueDate
                    val periodEnd = item.charge.periodEndDate ?: item.charge.dueDate
                    val tenantIds = state.links.filter { link ->
                        val start = maxOf(
                            periodStart,
                            tenancy?.moveInDate ?: link.moveInDate,
                            link.moveInDate,
                        )
                        val end = listOfNotNull(
                            periodEnd,
                            tenancy?.moveOutDate,
                            link.moveOutDate,
                        ).minOrNull() ?: periodEnd
                        !end.isBefore(start)
                    }.map { it.tenantId }.toSet()
                    ChargeCard(
                        item = item,
                        tenants = state.tenants.filter { it.id in tenantIds },
                        currency = currency,
                        state = state,
                        viewModel = viewModel,
                        canManage = state.canManage,
                    )
                }
                Text("Posted charges by tenant", style = MaterialTheme.typography.headlineSmall)
                state.links.forEach { link ->
                    val tenant = state.tenants.firstOrNull { it.id == link.tenantId } ?: return@forEach
                    val balance = state.balances.firstOrNull { it.tenantId == tenant.id }?.postedChargesMinor ?: 0L
                    Text("${tenant.displayName}: ${formatMinorUnits(balance, currency)} $currency")
                }
                Spacer(Modifier.heightIn(min = 8.dp))
            }
        }
    }
}

@Composable
private fun RuleRow(
    rule: AdditionalChargeRule,
    currency: String,
    effectiveDate: String,
    onEdit: () -> Unit,
    onPause: () -> Unit,
    onEffectiveDateChange: (String) -> Unit,
    canManage: Boolean,
) {
    Column(verticalArrangement = Arrangement.spacedBy(4.dp)) {
        Text("${rule.description} · ${formatMinorUnits(rule.amountPerOccurrenceMinor, currency)} $currency")
        Text(
            "${rule.cadence.name.lowercase()} · first due ${rule.firstDueDate} · " +
                "effective ${rule.effectiveFromDate} – ${rule.effectiveToDate ?: "Active"}",
        )
        if (canManage) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                TextButton(onClick = onEdit) { Text("Revise") }
                if (rule.effectiveToDate == null) {
                    TextButton(onClick = onPause) { Text("Pause") }
                }
            }
            if (rule.effectiveToDate == null) {
                OutlinedTextField(
                    value = effectiveDate,
                    onValueChange = onEffectiveDateChange,
                    label = { Text("Pause/revision effective date (YYYY-MM-DD)") },
                    modifier = Modifier.fillMaxWidth(),
                    singleLine = true,
                )
            }
        }
    }
}

@Composable
private fun RuleForm(state: BillingUiState, viewModel: BillingViewModel) {
    Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
        Text(if (state.editingRuleId == null) "New charge rule" else "Revise charge rule", style = MaterialTheme.typography.titleMedium)
        OutlinedTextField(
            value = state.ruleDescription,
            onValueChange = { viewModel.updateRuleForm(description = it) },
            label = { Text("Description") },
            modifier = Modifier.fillMaxWidth(),
        )
        OutlinedTextField(
            value = state.ruleAmount,
            onValueChange = { viewModel.updateRuleForm(amount = it) },
            label = { Text("Amount per occurrence (${state.property?.currencyCode})") },
            modifier = Modifier.fillMaxWidth(),
            singleLine = true,
        )
        CadenceSelector(state.ruleCadence) { viewModel.updateRuleForm(cadence = it) }
        OutlinedTextField(
            value = state.ruleDueDate,
            onValueChange = { viewModel.updateRuleForm(dueDate = it) },
            label = { Text("First due date (YYYY-MM-DD)") },
            modifier = Modifier.fillMaxWidth(),
            singleLine = true,
        )
        OutlinedTextField(
            value = state.ruleEffectiveDate,
            onValueChange = { viewModel.updateRuleForm(effectiveDate = it) },
            label = { Text("Effective from (YYYY-MM-DD)") },
            modifier = Modifier.fillMaxWidth(),
            singleLine = true,
        )
        Button(
            onClick = viewModel::saveRule,
            enabled = !state.isSaving,
            modifier = Modifier.fillMaxWidth().heightIn(min = 48.dp),
        ) {
            Text(if (state.isSaving) "Saving…" else "Save rule")
        }
    }
}

@Composable
private fun ScheduleRevisionForm(state: BillingUiState, viewModel: BillingViewModel) {
    val currency = state.property?.currencyCode ?: "PHP"
    val effectiveDate = runCatching { java.time.LocalDate.parse(state.scheduleEffectiveDate) }.getOrNull()
    Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
        Text("Revise rent schedule", style = MaterialTheme.typography.titleMedium)
        OutlinedTextField(
            value = state.scheduleAmount,
            onValueChange = { viewModel.updateScheduleForm(amount = it) },
            label = { Text("Rent per cycle ($currency)") },
            modifier = Modifier.fillMaxWidth(),
        )
        CadenceSelector(state.scheduleCadence, allowOneOff = false) {
            viewModel.updateScheduleForm(cadence = it)
        }
        OutlinedTextField(
            value = state.scheduleEffectiveDate,
            onValueChange = { viewModel.updateScheduleForm(effectiveDate = it) },
            label = { Text("Effective from (YYYY-MM-DD)") },
            modifier = Modifier.fillMaxWidth(),
        )
        OutlinedTextField(
            value = state.scheduleDueDate,
            onValueChange = { viewModel.updateScheduleForm(dueDate = it) },
            label = { Text("First due date (YYYY-MM-DD)") },
            modifier = Modifier.fillMaxWidth(),
        )
        OutlinedTextField(
            value = state.schedulePeriodStartDate,
            onValueChange = { viewModel.updateScheduleForm(periodStartDate = it) },
            label = { Text("First period start (YYYY-MM-DD)") },
            modifier = Modifier.fillMaxWidth(),
        )
        val firstPeriodEnd = runCatching {
            com.wabi25.rentease.core.domain.billing.firstPeriodEndDate(
                java.time.LocalDate.parse(state.scheduleDueDate),
                state.scheduleCadence,
            )
        }.getOrNull()
        Text("First period ends: ${firstPeriodEnd ?: "enter a valid first due date"}")
        Text("Rent shares must sum to the new scheduled amount.")
        state.links.filter { link ->
            effectiveDate != null &&
                !link.moveInDate.isAfter(effectiveDate) &&
            link.moveOutDate?.isBefore(effectiveDate) != true
        }.forEach { link ->
            val name = state.tenants.firstOrNull { it.id == link.tenantId }?.displayName ?: link.tenantId
            OutlinedTextField(
                value = state.scheduleShares[link.tenantId].orEmpty(),
                onValueChange = { viewModel.updateScheduleShare(link.tenantId, it) },
                label = { Text("$name share ($currency)") },
                modifier = Modifier.fillMaxWidth(),
            )
        }
        Button(
            onClick = viewModel::saveScheduleRevision,
            enabled = !state.isSaving,
            modifier = Modifier.fillMaxWidth().heightIn(min = 48.dp),
        ) { Text(if (state.isSaving) "Saving…" else "Save revised schedule") }
    }
}

@Composable
private fun ChargeCard(
    item: DraftCharge,
    tenants: List<Tenant>,
    currency: String,
    state: BillingUiState,
    viewModel: BillingViewModel,
    canManage: Boolean,
) {
    val charge = item.charge
    Column(
        modifier = Modifier.fillMaxWidth(),
        verticalArrangement = Arrangement.spacedBy(6.dp),
    ) {
        Text(charge.description, style = MaterialTheme.typography.titleMedium)
        Text(
            "${charge.kind.name.lowercase()} · ${charge.status.name.lowercase()} · due ${charge.dueDate} · " +
                "${formatMinorUnits(charge.amountMinor, currency)} $currency",
        )
        item.allocations.forEach { allocation ->
            val name = tenants.firstOrNull { it.id == allocation.tenantId }?.displayName ?: allocation.tenantId
            Text("$name: ${formatMinorUnits(allocation.amountMinor, currency)} $currency")
        }
        if (canManage && charge.status == ChargeStatus.DRAFT) {
            if (state.editingChargeId != charge.id) {
                TextButton(onClick = { viewModel.beginEditCharge(item) }) { Text("Edit draft allocations") }
            } else {
                OutlinedTextField(
                    value = state.chargeDescription,
                    onValueChange = { viewModel.updateChargeForm(description = it) },
                    label = { Text("Description") },
                    modifier = Modifier.fillMaxWidth(),
                )
                OutlinedTextField(
                    value = state.chargeAmount,
                    onValueChange = { viewModel.updateChargeForm(amount = it) },
                    label = { Text("Charge amount ($currency)") },
                    modifier = Modifier.fillMaxWidth(),
                )
                tenants.forEach { tenant ->
                    OutlinedTextField(
                        value = state.chargeAllocations[tenant.id].orEmpty(),
                        onValueChange = { viewModel.updateChargeAllocation(tenant.id, it) },
                        label = { Text("${tenant.displayName} allocation ($currency)") },
                        modifier = Modifier.fillMaxWidth(),
                    )
                }
                Button(
                    onClick = viewModel::saveDraftCharge,
                    enabled = !state.isSaving,
                    modifier = Modifier.fillMaxWidth().heightIn(min = 48.dp),
                ) { Text("Save draft") }
            }
            Button(
                onClick = { viewModel.postCharge(charge.id) },
                enabled = !state.isSaving && state.editingChargeId != charge.id,
                modifier = Modifier.fillMaxWidth().heightIn(min = 48.dp),
            ) {
                Text("Post charge")
            }
        } else if (canManage && charge.status == ChargeStatus.POSTED && charge.kind != ChargeKind.REVERSAL) {
            TextButton(onClick = { viewModel.startCorrection(charge) }) { Text("Correct posted charge") }
        }
        if (canManage && state.correctionChargeId == charge.id) {
            OutlinedTextField(
                value = state.correctionReason,
                onValueChange = { viewModel.updateCorrectionForm(reason = it) },
                label = { Text("Correction reason (required)") },
                modifier = Modifier.fillMaxWidth(),
            )
            if (charge.status == ChargeStatus.POSTED && charge.kind != ChargeKind.REVERSAL) {
                Row {
                    TextButton(
                        onClick = { viewModel.reverseCharge(charge.id) },
                        enabled = !state.isSaving,
                    ) { Text("Reverse in full") }
                }
                OutlinedTextField(
                    value = state.correctionAmount,
                    onValueChange = { viewModel.updateCorrectionForm(amount = it) },
                    label = { Text("Signed adjustment amount ($currency)") },
                    modifier = Modifier.fillMaxWidth(),
                )
                tenants.forEach { tenant ->
                    OutlinedTextField(
                        value = state.correctionAllocations[tenant.id].orEmpty(),
                        onValueChange = { viewModel.updateCorrectionAllocation(tenant.id, it) },
                        label = { Text("${tenant.displayName} signed allocation ($currency)") },
                        modifier = Modifier.fillMaxWidth(),
                    )
                }
                Button(
                    onClick = viewModel::saveAdjustment,
                    enabled = !state.isSaving,
                    modifier = Modifier.fillMaxWidth().heightIn(min = 48.dp),
                ) { Text("Post adjustment") }
            }
        }
    }
}

@Composable
private fun CadenceSelector(
    value: BillingCadence,
    allowOneOff: Boolean = true,
    onSelect: (BillingCadence) -> Unit,
) {
    var expanded by remember { mutableStateOf(false) }
    Column {
        OutlinedButton(onClick = { expanded = true }, modifier = Modifier.fillMaxWidth().heightIn(min = 48.dp)) {
            Text(value.name.lowercase().replaceFirstChar(Char::uppercase))
        }
        DropdownMenu(expanded = expanded, onDismissRequest = { expanded = false }) {
            BillingCadence.entries.filter { allowOneOff || it != BillingCadence.ONE_OFF }.forEach { cadence ->
                DropdownMenuItem(
                    text = { Text(cadence.name.lowercase().replaceFirstChar(Char::uppercase)) },
                    onClick = {
                        onSelect(cadence)
                        expanded = false
                    },
                )
            }
        }
    }
}
