package com.wabi25.rentease.feature.property

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.CircularProgressIndicator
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
import androidx.compose.ui.unit.dp
import androidx.hilt.navigation.compose.hiltViewModel
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.wabi25.rentease.core.designsystem.theme.RentEaseTheme
import com.wabi25.rentease.core.domain.property.formatMinorUnits
import com.wabi25.rentease.core.model.Property
import com.wabi25.rentease.core.model.PropertyDraft
import com.wabi25.rentease.core.model.RentalUnit
import java.util.Currency
import java.util.Locale
import java.util.TimeZone

@Composable
fun PropertyRoute(
    onSignOut: () -> Unit,
    onManageTenants: (String) -> Unit = {},
    onManageAccess: (String) -> Unit = {},
    onReviewPayments: (String) -> Unit = {},
    viewModel: PropertyViewModel = hiltViewModel(),
) {
    val state by viewModel.state.collectAsStateWithLifecycle()
    RentEaseTheme {
        PropertyScreen(
            state = state,
            onSignOut = onSignOut,
            onSelectProperty = viewModel::selectProperty,
            onNewProperty = viewModel::openNewProperty,
            onEditProperty = viewModel::openEditProperty,
            onPropertyDraftChange = viewModel::updatePropertyDraft,
            onSaveProperty = viewModel::saveProperty,
            onOpenArchived = viewModel::openArchivedProperties,
            onOpenOverview = viewModel::openOverview,
            onRestore = viewModel::restore,
            onRequestArchive = viewModel::requestArchive,
            onConfirmArchive = viewModel::confirmArchive,
            onDismissArchive = viewModel::dismissArchiveConfirmation,
            onOpenUnits = viewModel::openUnits,
            onManageTenants = onManageTenants,
            onManageAccess = onManageAccess,
            onReviewPayments = onReviewPayments,
            onNewUnit = viewModel::openNewUnit,
            onEditUnit = viewModel::openEditUnit,
            onUnitNameChange = viewModel::updateUnitName,
            onUnitRentChange = viewModel::updateUnitRent,
            onSaveUnit = viewModel::saveUnit,
        )
    }
}

@Composable
fun PropertyScreen(
    state: PropertyUiState,
    onSignOut: () -> Unit,
    onSelectProperty: (String) -> Unit,
    onNewProperty: () -> Unit,
    onEditProperty: () -> Unit,
    onPropertyDraftChange: ((PropertyDraft) -> PropertyDraft) -> Unit,
    onSaveProperty: () -> Unit,
    onOpenArchived: () -> Unit,
    onOpenOverview: () -> Unit,
    onRestore: (String) -> Unit,
    onRequestArchive: () -> Unit,
    onConfirmArchive: () -> Unit,
    onDismissArchive: () -> Unit,
    onOpenUnits: () -> Unit,
    onManageTenants: (String) -> Unit = {},
    onManageAccess: (String) -> Unit = {},
    onReviewPayments: (String) -> Unit = {},
    onNewUnit: () -> Unit,
    onEditUnit: (RentalUnit) -> Unit,
    onUnitNameChange: (String) -> Unit,
    onUnitRentChange: (String) -> Unit,
    onSaveUnit: () -> Unit,
    modifier: Modifier = Modifier,
) {
    Scaffold(modifier = modifier.fillMaxSize()) { innerPadding ->
        Column(
            modifier = Modifier
                .fillMaxSize()
                .padding(innerPadding)
                .padding(horizontal = 20.dp, vertical = 12.dp),
        ) {
            Row(
                modifier = Modifier.fillMaxWidth(),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                if (state.page != PropertyPage.OVERVIEW) {
                    TextButton(onClick = onOpenOverview) {
                        Text("Back")
                    }
                    Spacer(Modifier.width(8.dp))
                }
                Text(
                    text = if (state.page == PropertyPage.ARCHIVED) "Archived properties" else "RentEase",
                    style = MaterialTheme.typography.titleLarge,
                    modifier = Modifier.weight(1f),
                )
                TextButton(onClick = onSignOut) {
                    Text("Sign out")
                }
            }

            state.errorMessage?.let { message ->
                Text(
                    text = message,
                    color = MaterialTheme.colorScheme.error,
                    style = MaterialTheme.typography.bodyMedium,
                    modifier = Modifier.padding(vertical = 8.dp),
                )
            }
            state.message?.let { message ->
                Text(
                    text = message,
                    color = MaterialTheme.colorScheme.primary,
                    style = MaterialTheme.typography.bodyMedium,
                    modifier = Modifier.padding(vertical = 8.dp),
                )
            }

            if (state.isLoading) {
                Box(
                    modifier = Modifier.fillMaxSize(),
                    contentAlignment = Alignment.Center,
                ) {
                    CircularProgressIndicator()
                }
            } else {
                when (state.page) {
                    PropertyPage.OVERVIEW -> PropertyOverview(
                        state = state,
                        onSelectProperty = onSelectProperty,
                        onNewProperty = onNewProperty,
                        onEditProperty = onEditProperty,
                        onOpenArchived = onOpenArchived,
                        onRequestArchive = onRequestArchive,
                        onOpenUnits = onOpenUnits,
                        onManageTenants = onManageTenants,
                        onManageAccess = onManageAccess,
                        onReviewPayments = onReviewPayments,
                    )
                    PropertyPage.PROPERTY_FORM -> state.propertyDraft?.let { draft ->
                        PropertyForm(
                            draft = draft,
                            isSaving = state.isSaving,
                            isEditing = state.editingPropertyId != null,
                            canChangeCurrency = state.editingPropertyId == null ||
                                state.canChangeSelectedCurrency,
                            onDraftChange = onPropertyDraftChange,
                            onSave = onSaveProperty,
                        )
                    }
                    PropertyPage.ARCHIVED -> ArchivedProperties(
                        properties = state.archivedProperties,
                        onRestore = onRestore,
                        modifier = Modifier.weight(1f),
                    )
                    PropertyPage.UNITS -> UnitList(
                        property = state.selectedProperty,
                        units = state.units,
                        canManage = state.canManageSelectedProperty,
                        onNewUnit = onNewUnit,
                        onEditUnit = onEditUnit,
                        modifier = Modifier.weight(1f),
                    )
                    PropertyPage.UNIT_FORM -> UnitForm(
                        name = state.unitName,
                        rentText = state.unitRentText,
                        currencyCode = state.selectedProperty?.currencyCode ?: "PHP",
                        isSaving = state.isSaving,
                        onNameChange = onUnitNameChange,
                        onRentChange = onUnitRentChange,
                        onSave = onSaveUnit,
                    )
                }
            }
        }
    }

    if (state.showArchiveConfirmation) {
        AlertDialog(
            onDismissRequest = onDismissArchive,
            title = { Text("Archive property?") },
            text = {
                Text(
                    "This property and its units will be hidden from the active list. You can restore it later.",
                )
            },
            confirmButton = {
                TextButton(onClick = onConfirmArchive) {
                    Text("Archive")
                }
            },
            dismissButton = {
                TextButton(onClick = onDismissArchive) {
                    Text("Cancel")
                }
            },
        )
    }
}

@Composable
private fun PropertyOverview(
    state: PropertyUiState,
    onSelectProperty: (String) -> Unit,
    onNewProperty: () -> Unit,
    onEditProperty: () -> Unit,
    onOpenArchived: () -> Unit,
    onRequestArchive: () -> Unit,
    onOpenUnits: () -> Unit,
    onManageTenants: (String) -> Unit,
    onManageAccess: (String) -> Unit,
    onReviewPayments: (String) -> Unit,
) {
    Column(
        modifier = Modifier
            .fillMaxSize()
            .verticalScroll(rememberScrollState())
            .padding(top = 20.dp),
        verticalArrangement = Arrangement.spacedBy(14.dp),
    ) {
        if (state.activeProperties.isEmpty()) {
            Text(
                text = "Set up your first property",
                style = MaterialTheme.typography.headlineSmall,
            )
            Text(
                text = "Add its name, currency and time zone to get started.",
                style = MaterialTheme.typography.bodyLarge,
            )
            Button(
                onClick = onNewProperty,
                modifier = Modifier
                    .fillMaxWidth()
                    .heightIn(min = 48.dp),
            ) {
                Text("Create property")
            }
            TextButton(
                onClick = onOpenArchived,
                modifier = Modifier.heightIn(min = 48.dp),
            ) {
                Text("View archived properties")
            }
        } else {
            PropertySelector(
                properties = state.activeProperties,
                selectedPropertyId = state.selectedPropertyId,
                onSelectProperty = onSelectProperty,
            )

            state.selectedProperty?.let { property ->
                Text(property.name, style = MaterialTheme.typography.headlineSmall)
                formatAddress(property)?.let { address ->
                    Text(address, style = MaterialTheme.typography.bodyLarge)
                }
                Text(
                    text = "Currency: ${property.currencyCode}",
                    style = MaterialTheme.typography.bodyLarge,
                )
                Text(
                    text = "Time zone: ${property.timeZoneId}",
                    style = MaterialTheme.typography.bodyLarge,
                )
                Text(
                    text = "Units: ${state.units.size}",
                    style = MaterialTheme.typography.bodyMedium,
                )
                OutlinedButton(
                    onClick = onOpenUnits,
                    modifier = Modifier
                        .fillMaxWidth()
                        .heightIn(min = 48.dp),
                ) {
                    Text("Manage units")
                }
                OutlinedButton(
                    onClick = { onManageTenants(property.id) },
                    modifier = Modifier
                        .fillMaxWidth()
                        .heightIn(min = 48.dp),
                ) {
                    Text("Tenants and rent")
                }
                OutlinedButton(
                    onClick = { onManageAccess(property.id) },
                    modifier = Modifier
                        .fillMaxWidth()
                        .heightIn(min = 48.dp),
                ) {
                    Text("Members & invitations")
                }
                OutlinedButton(
                    onClick = { onReviewPayments(property.id) },
                    modifier = Modifier.fillMaxWidth().heightIn(min = 48.dp),
                ) {
                    Text("Review payment proofs")
                }
                if (state.canManageSelectedProperty) {
                    OutlinedButton(
                        onClick = onEditProperty,
                        modifier = Modifier
                            .fillMaxWidth()
                            .heightIn(min = 48.dp),
                    ) {
                        Text("Edit property")
                    }
                    OutlinedButton(
                        onClick = onRequestArchive,
                        modifier = Modifier
                            .fillMaxWidth()
                            .heightIn(min = 48.dp),
                    ) {
                        Text("Archive property")
                    }
                }
            }
            if (state.canManageSelectedProperty) {
                Button(
                    onClick = onNewProperty,
                    modifier = Modifier
                        .fillMaxWidth()
                        .heightIn(min = 48.dp),
                ) {
                    Text("Add another property")
                }
            }
            TextButton(
                onClick = onOpenArchived,
                modifier = Modifier.heightIn(min = 48.dp),
            ) {
                Text("View archived properties (${state.archivedProperties.size})")
            }
        }
    }
}

@Composable
private fun PropertySelector(
    properties: List<Property>,
    selectedPropertyId: String?,
    onSelectProperty: (String) -> Unit,
) {
    var expanded by remember { mutableStateOf(false) }
    val selected = properties.firstOrNull { it.id == selectedPropertyId }

    Box(modifier = Modifier.fillMaxWidth()) {
        OutlinedButton(
            onClick = { expanded = true },
            modifier = Modifier
                .fillMaxWidth()
                .heightIn(min = 48.dp),
        ) {
            Text("Current property: ${selected?.name ?: "Select"}")
        }
        DropdownMenu(
            expanded = expanded,
            onDismissRequest = { expanded = false },
            modifier = Modifier.heightIn(max = 360.dp),
        ) {
            properties.forEach { property ->
                DropdownMenuItem(
                    text = { Text(property.name) },
                    onClick = {
                        expanded = false
                        onSelectProperty(property.id)
                    },
                )
            }
        }
    }
}

@Composable
private fun PropertyForm(
    draft: PropertyDraft,
    isSaving: Boolean,
    isEditing: Boolean,
    canChangeCurrency: Boolean,
    onDraftChange: ((PropertyDraft) -> PropertyDraft) -> Unit,
    onSave: () -> Unit,
) {
    Column(
        modifier = Modifier
            .fillMaxSize()
            .verticalScroll(rememberScrollState())
            .padding(top = 16.dp, bottom = 24.dp),
        verticalArrangement = Arrangement.spacedBy(12.dp),
    ) {
        Text(
            text = if (isEditing) "Edit property" else "New property",
            style = MaterialTheme.typography.headlineSmall,
        )
        OutlinedTextField(
            value = draft.name,
            onValueChange = { value -> onDraftChange { current -> current.copy(name = value) } },
            label = { Text("Property name") },
            modifier = Modifier.fillMaxWidth(),
            singleLine = true,
        )
        CurrencyPicker(
            currencyCode = draft.currencyCode,
            enabled = canChangeCurrency,
            onSelect = { value ->
                onDraftChange { current -> current.copy(currencyCode = value) }
            },
        )
        if (!canChangeCurrency) {
            Text(
                "Clear unit default rents before changing the property currency.",
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
        }
        TimeZonePicker(
            value = draft.timeZoneId,
            onValueChange = { value ->
                onDraftChange { current -> current.copy(timeZoneId = value) }
            },
        )
        Text("Optional address", style = MaterialTheme.typography.titleMedium)
        AddressField("Street", draft.street) { value ->
            onDraftChange { current -> current.copy(street = value) }
        }
        AddressField("City", draft.city) { value ->
            onDraftChange { current -> current.copy(city = value) }
        }
        AddressField("Region", draft.region) { value ->
            onDraftChange { current -> current.copy(region = value) }
        }
        AddressField("Postal code", draft.postalCode) { value ->
            onDraftChange { current -> current.copy(postalCode = value) }
        }
        Button(
            onClick = onSave,
            enabled = !isSaving,
            modifier = Modifier
                .fillMaxWidth()
                .heightIn(min = 48.dp),
        ) {
            Text(if (isSaving) "Saving…" else "Save property")
        }
    }
}

@Composable
private fun AddressField(
    label: String,
    value: String?,
    onValueChange: (String) -> Unit,
) {
    OutlinedTextField(
        value = value.orEmpty(),
        onValueChange = onValueChange,
        label = { Text(label) },
        modifier = Modifier.fillMaxWidth(),
        singleLine = true,
    )
}

@Composable
private fun CurrencyPicker(
    currencyCode: String,
    enabled: Boolean,
    onSelect: (String) -> Unit,
) {
    var expanded by remember { mutableStateOf(false) }
    val currencies = remember {
        Currency.getAvailableCurrencies()
            .filter { it.defaultFractionDigits >= 0 }
            .sortedBy { it.getDisplayName(Locale.getDefault()) }
    }
    val currency = Currency.getInstance(currencyCode)
    val currencyLabel = "${currency.currencyCode} — ${currency.getDisplayName(Locale.getDefault())}"

    Box(modifier = Modifier.fillMaxWidth()) {
        OutlinedButton(
            onClick = { expanded = true },
            enabled = enabled,
            modifier = Modifier
                .fillMaxWidth()
                .heightIn(min = 48.dp),
        ) {
            Text("Currency: $currencyLabel")
        }
        DropdownMenu(
            expanded = expanded,
            onDismissRequest = { expanded = false },
            modifier = Modifier.heightIn(max = 360.dp),
        ) {
            currencies.forEach { currency ->
                DropdownMenuItem(
                    text = { Text("${currency.currencyCode} — ${currency.getDisplayName(Locale.getDefault())}") },
                    onClick = {
                        expanded = false
                        onSelect(currency.currencyCode)
                    },
                )
            }
        }
    }
}

@Composable
private fun TimeZonePicker(
    value: String,
    onValueChange: (String) -> Unit,
) {
    var expanded by remember { mutableStateOf(false) }
    val timeZones = remember { TimeZone.getAvailableIDs().distinct().sorted() }
    val matches = remember(value) {
        timeZones.filter { it.contains(value, ignoreCase = true) }.take(60)
    }

    Box(modifier = Modifier.fillMaxWidth()) {
        OutlinedTextField(
            value = value,
            onValueChange = {
                onValueChange(it)
                expanded = true
            },
            label = { Text("IANA time zone") },
            supportingText = { Text("Preselected from this device; choose a valid time zone.") },
            modifier = Modifier.fillMaxWidth(),
            singleLine = true,
        )
        DropdownMenu(
            expanded = expanded && matches.isNotEmpty(),
            onDismissRequest = { expanded = false },
            modifier = Modifier.heightIn(max = 320.dp),
        ) {
            matches.forEach { zoneId ->
                DropdownMenuItem(
                    text = { Text(zoneId) },
                    onClick = {
                        onValueChange(zoneId)
                        expanded = false
                    },
                )
            }
        }
    }
}

@Composable
private fun ArchivedProperties(
    properties: List<Property>,
    onRestore: (String) -> Unit,
    modifier: Modifier = Modifier,
) {
    Column(
        modifier = modifier
            .fillMaxWidth()
            .verticalScroll(rememberScrollState())
            .padding(top = 16.dp),
        verticalArrangement = Arrangement.spacedBy(12.dp),
    ) {
        if (properties.isEmpty()) {
            Text("There are no archived properties.")
        } else {
            properties.forEach { property ->
                Column(
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(vertical = 8.dp),
                    verticalArrangement = Arrangement.spacedBy(6.dp),
                ) {
                    Text(property.name, style = MaterialTheme.typography.titleMedium)
                    formatAddress(property)?.let { Text(it) }
                    Text("${property.currencyCode} · ${property.timeZoneId}")
                    OutlinedButton(
                        onClick = { onRestore(property.id) },
                        modifier = Modifier.heightIn(min = 48.dp),
                    ) {
                        Text("Restore property")
                    }
                }
            }
        }
    }
}

@Composable
private fun UnitList(
    property: Property?,
    units: List<RentalUnit>,
    canManage: Boolean,
    onNewUnit: () -> Unit,
    onEditUnit: (RentalUnit) -> Unit,
    modifier: Modifier = Modifier,
) {
    Column(
        modifier = modifier
            .fillMaxWidth()
            .verticalScroll(rememberScrollState())
            .padding(top = 16.dp),
        verticalArrangement = Arrangement.spacedBy(12.dp),
    ) {
        Text("Units · ${property?.name.orEmpty()}", style = MaterialTheme.typography.headlineSmall)
        if (units.isEmpty()) {
            Text("No units have been added to this property.")
        } else {
            units.forEach { unit ->
                Column(
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(vertical = 8.dp),
                    verticalArrangement = Arrangement.spacedBy(6.dp),
                ) {
                    Text(unit.name, style = MaterialTheme.typography.titleMedium)
                    val defaultRent = unit.monthlyDefaultRentMinor
                    Text(
                        defaultRent?.let {
                            "Default monthly rent: ${property?.currencyCode?.let { code -> formatMinorUnits(it, code) }} ${property?.currencyCode}"
                        } ?: "No default rent",
                    )
                    if (canManage) {
                        OutlinedButton(
                            onClick = { onEditUnit(unit) },
                            modifier = Modifier.heightIn(min = 48.dp),
                        ) {
                            Text("Edit unit")
                        }
                    }
                }
            }
        }
        if (canManage) {
            Button(
                onClick = onNewUnit,
                modifier = Modifier
                    .fillMaxWidth()
                    .heightIn(min = 48.dp),
            ) {
                Text("Add unit")
            }
        }
    }
}

@Composable
private fun UnitForm(
    name: String,
    rentText: String,
    currencyCode: String,
    isSaving: Boolean,
    onNameChange: (String) -> Unit,
    onRentChange: (String) -> Unit,
    onSave: () -> Unit,
) {
    Column(
        modifier = Modifier
            .fillMaxSize()
            .verticalScroll(rememberScrollState())
            .padding(top = 16.dp, bottom = 24.dp),
        verticalArrangement = Arrangement.spacedBy(12.dp),
    ) {
        Text("Unit details", style = MaterialTheme.typography.headlineSmall)
        OutlinedTextField(
            value = name,
            onValueChange = onNameChange,
            label = { Text("Unit name") },
            modifier = Modifier.fillMaxWidth(),
            singleLine = true,
        )
        OutlinedTextField(
            value = rentText,
            onValueChange = onRentChange,
            label = { Text("Optional monthly default rent ($currencyCode)") },
            supportingText = { Text("Used as a suggestion for new tenancies; actual rent belongs to the tenancy.") },
            modifier = Modifier.fillMaxWidth(),
            singleLine = true,
        )
        Button(
            onClick = onSave,
            enabled = !isSaving,
            modifier = Modifier
                .fillMaxWidth()
                .heightIn(min = 48.dp),
        ) {
            Text(if (isSaving) "Saving…" else "Save unit")
        }
    }
}

private fun formatAddress(property: Property): String? =
    listOfNotNull(property.street, property.city, property.region, property.postalCode)
        .joinToString(", ")
        .takeIf(String::isNotBlank)
