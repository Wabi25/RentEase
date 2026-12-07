package com.wabi25.rentease.feature.invoices

import android.content.Intent
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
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
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Card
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
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.core.content.FileProvider
import androidx.hilt.navigation.compose.hiltViewModel
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.wabi25.rentease.core.domain.property.formatMinorUnits
import com.wabi25.rentease.core.model.Invoice
import com.wabi25.rentease.core.model.InvoiceCurrencyDisplay
import com.wabi25.rentease.core.model.InvoicePaperSize
import com.wabi25.rentease.core.model.InvoiceStatus
import com.wabi25.rentease.core.model.InvoiceTemplate
import java.io.ByteArrayOutputStream
import java.io.File
import java.io.IOException

@Composable
fun InvoicesRoute(
    onBack: () -> Unit,
    viewModel: InvoiceViewModel = hiltViewModel(),
) {
    val state by viewModel.state.collectAsStateWithLifecycle()
    val context = LocalContext.current
    var pickerAssetType by remember { mutableStateOf("logo") }
    var fileMessage by remember { mutableStateOf<String?>(null) }
    val imagePicker = rememberLauncherForActivityResult(
        ActivityResultContracts.GetContent(),
    ) { uri ->
        if (uri != null) {
            fileMessage = null
            val mimeType = context.contentResolver.getType(uri) ?: "image/png"
            if (mimeType !in setOf("image/png", "image/jpeg")) {
                fileMessage = "Choose a PNG or JPEG image."
            } else {
                var exceedsLimit = false
                var readError: String? = null
                val bytes = try {
                    context.contentResolver.openInputStream(uri)?.use { input ->
                        val output = ByteArrayOutputStream()
                        val buffer = ByteArray(8_192)
                        while (true) {
                            val count = input.read(buffer)
                            if (count < 0) break
                            if (output.size() + count > 1_048_576) {
                                exceedsLimit = true
                                break
                            }
                            output.write(buffer, 0, count)
                        }
                        if (exceedsLimit) null else output.toByteArray()
                    }
                } catch (exception: IOException) {
                    readError = exception.message ?: "Image could not be read."
                    null
                }
                if (readError != null) {
                    fileMessage = readError
                } else if (exceedsLimit) {
                    fileMessage = "Invoice images must be no larger than 1 MiB."
                } else if (bytes == null) {
                    fileMessage = "The selected image could not be opened."
                } else {
                    viewModel.uploadAsset(pickerAssetType, mimeType, bytes)
                }
            }
        }
    }
    val pdfSaver = rememberLauncherForActivityResult(
        ActivityResultContracts.CreateDocument("application/pdf"),
    ) { uri ->
        val source = state.previewPath?.let(::File)
        if (uri != null && source != null && source.exists()) {
            try {
                context.contentResolver.openOutputStream(uri)?.use { output ->
                    source.inputStream().use { input -> input.copyTo(output) }
                } ?: error("The selected destination could not be opened.")
                fileMessage = "PDF saved."
            } catch (exception: Exception) {
                fileMessage = exception.message ?: "PDF could not be saved."
            }
        }
    }

    Scaffold { padding ->
        Column(
            modifier = Modifier
                .fillMaxSize()
                .padding(padding)
                .padding(horizontal = 20.dp, vertical = 12.dp)
                .verticalScroll(rememberScrollState()),
            verticalArrangement = Arrangement.spacedBy(14.dp),
        ) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                TextButton(onClick = onBack) { Text("Billing") }
                Text("Invoices", style = MaterialTheme.typography.titleLarge)
            }
            if (state.isLoading) CircularProgressIndicator()
            state.errorMessage?.let { Text(it, color = MaterialTheme.colorScheme.error) }
            state.message?.let { Text(it, color = MaterialTheme.colorScheme.primary) }
            fileMessage?.let { Text(it, color = MaterialTheme.colorScheme.primary) }

            if (state.tenants.isNotEmpty()) {
                TenantSelector(
                    tenants = state.tenants,
                    selectedTenantId = state.selectedTenantId,
                    onSelect = viewModel::selectTenant,
                )
            }

            Text("Invoice drafts and issued records", style = MaterialTheme.typography.headlineSmall)
            val selectedTenantInvoices = state.invoices.filter { it.tenantId == state.selectedTenantId }
            if (selectedTenantInvoices.isEmpty()) Text("No invoices for this tenant in this tenancy yet.")
            if (state.isManager && selectedTenantInvoices.any { it.status == InvoiceStatus.ISSUED }) {
                OutlinedTextField(
                    value = state.voidReason,
                    onValueChange = viewModel::updateVoidReason,
                    label = { Text("Reason for voiding an issued invoice") },
                    modifier = Modifier.fillMaxWidth(),
                    minLines = 2,
                )
            }
            selectedTenantInvoices.forEach { invoice ->
                val activeLines = invoice.lines.filterNot { it.deleted }
                val canIssue = activeLines.isNotEmpty() && activeLines.all { line ->
                    state.charges.firstOrNull { it.chargeId == line.chargeId }?.status ==
                        com.wabi25.rentease.core.model.ChargeStatus.POSTED
                }
                InvoiceCard(
                    invoice = invoice,
                    replacementInvoices = selectedTenantInvoices.filter {
                        it.id != invoice.id && it.status == InvoiceStatus.DRAFT
                    },
                    currencyCode = state.property?.currencyCode ?: "PHP",
                    isManager = state.isManager,
                    isSaving = state.isSaving,
                    canIssue = canIssue,
                    onEdit = { viewModel.editDraft(invoice) },
                    onPreview = { viewModel.createPreview(invoice, context.cacheDir) },
                    onIssue = { viewModel.issue(invoice) },
                    onVoid = { replacementId -> viewModel.void(invoice, replacementId) },
                )
            }

            if (state.isManager && state.tenants.isNotEmpty()) {
                Text("Create or edit draft", style = MaterialTheme.typography.headlineSmall)
                OutlinedButton(
                    onClick = viewModel::startNewDraft,
                    modifier = Modifier.fillMaxWidth().heightIn(min = 48.dp),
                ) { Text("New invoice draft") }
                OutlinedTextField(
                    value = state.issueDate,
                    onValueChange = { viewModel.updateDates(issueDate = it) },
                    label = { Text("Issue date (YYYY-MM-DD)") },
                    modifier = Modifier.fillMaxWidth(),
                    singleLine = true,
                )
                OutlinedTextField(
                    value = state.dueDate,
                    onValueChange = { viewModel.updateDates(dueDate = it) },
                    label = { Text("Due date (YYYY-MM-DD)") },
                    modifier = Modifier.fillMaxWidth(),
                    singleLine = true,
                )
                OutlinedTextField(
                    value = state.coveredStartDate,
                    onValueChange = { viewModel.updateDates(coveredStartDate = it) },
                    label = { Text("Covered period start") },
                    modifier = Modifier.fillMaxWidth(),
                    singleLine = true,
                )
                OutlinedTextField(
                    value = state.coveredEndDate,
                    onValueChange = { viewModel.updateDates(coveredEndDate = it) },
                    label = { Text("Covered period end") },
                    modifier = Modifier.fillMaxWidth(),
                    singleLine = true,
                )
                Text("Charge allocations for this tenant", style = MaterialTheme.typography.titleMedium)
                if (state.charges.isEmpty()) {
                    Text("No eligible charge allocations are available offline.")
                }
                state.charges.forEach { charge ->
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        verticalAlignment = Alignment.CenterVertically,
                    ) {
                        Checkbox(
                            checked = charge.chargeId in state.selectedChargeIds,
                            onCheckedChange = { viewModel.toggleCharge(charge.chargeId, it) },
                        )
                        Column(modifier = Modifier.weight(1f)) {
                            Text(charge.description, fontWeight = FontWeight.Medium)
                            Text("${charge.status.name} · due ${charge.dueDate}")
                        }
                        Text(formatMinorUnits(charge.amountMinor, state.property?.currencyCode ?: "PHP"))
                    }
                }
                Button(
                    onClick = viewModel::saveDraft,
                    enabled = !state.isSaving,
                    modifier = Modifier.fillMaxWidth().heightIn(min = 48.dp),
                ) {
                    Text(if (state.selectedInvoiceId == null) "Save draft" else "Update draft")
                }
            }

            if (state.isManager) {
                InvoiceSettingsEditor(
                    settings = state.settings,
                    isSaving = state.isSaving,
                    onChange = viewModel::updateSettings,
                    onSave = viewModel::saveSettings,
                    onChooseAsset = { type ->
                        pickerAssetType = type
                        imagePicker.launch("image/*")
                    },
                )
            }

            state.previewBitmap?.let { bitmap ->
                Text("PDF preview", style = MaterialTheme.typography.headlineSmall)
                Card(modifier = Modifier.fillMaxWidth()) {
                    androidx.compose.foundation.Image(
                        bitmap = bitmap.asImageBitmap(),
                        contentDescription = "First page of the invoice PDF",
                        modifier = Modifier.fillMaxWidth(),
                        contentScale = ContentScale.FillWidth,
                    )
                }
                Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    OutlinedButton(
                        onClick = {
                            val name = state.invoices.firstOrNull {
                                it.id == state.selectedInvoiceId
                            }?.invoiceNumber ?: "RentEase-invoice"
                            pdfSaver.launch("$name.pdf")
                        },
                    ) { Text("Save PDF") }
                    OutlinedButton(onClick = {
                        val file = state.previewPath?.let(::File)
                        if (file != null && file.exists()) {
                            val uri = FileProvider.getUriForFile(
                                context,
                                "${context.packageName}.files",
                                file,
                            )
                            val intent = Intent(Intent.ACTION_SEND).apply {
                                type = "application/pdf"
                                putExtra(Intent.EXTRA_STREAM, uri)
                                addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
                            }
                            context.startActivity(Intent.createChooser(intent, "Share invoice PDF"))
                        } else {
                            fileMessage = "The PDF preview is no longer available."
                        }
                    }) { Text("Share PDF") }
                }
            }
        }
    }
}

@Composable
private fun TenantSelector(
    tenants: List<com.wabi25.rentease.core.model.Tenant>,
    selectedTenantId: String?,
    onSelect: (String) -> Unit,
) {
    var expanded by remember { mutableStateOf(false) }
    val selected = tenants.firstOrNull { it.id == selectedTenantId }
    Column {
        Text("Invoice for")
        OutlinedButton(
            onClick = { expanded = true },
            modifier = Modifier.fillMaxWidth().heightIn(min = 48.dp),
        ) { Text(selected?.displayName ?: "Choose tenant") }
        DropdownMenu(expanded = expanded, onDismissRequest = { expanded = false }) {
            tenants.forEach { tenant ->
                DropdownMenuItem(
                    text = { Text(tenant.displayName) },
                    onClick = {
                        expanded = false
                        onSelect(tenant.id)
                    },
                )
            }
        }
    }
}

@Composable
private fun InvoiceCard(
    invoice: Invoice,
    replacementInvoices: List<Invoice>,
    currencyCode: String,
    isManager: Boolean,
    isSaving: Boolean,
    canIssue: Boolean,
    onEdit: () -> Unit,
    onPreview: () -> Unit,
    onIssue: () -> Unit,
    onVoid: (String?) -> Unit,
) {
    var confirmIssue by remember(invoice.id) { mutableStateOf(false) }
    var confirmVoid by remember(invoice.id) { mutableStateOf(false) }
    var replacementInvoiceId by remember(invoice.id) { mutableStateOf<String?>(null) }
    var replacementMenuExpanded by remember(invoice.id) { mutableStateOf(false) }
    Card(modifier = Modifier.fillMaxWidth()) {
        Column(
            modifier = Modifier.padding(14.dp),
            verticalArrangement = Arrangement.spacedBy(6.dp),
        ) {
            Text(
                invoice.invoiceNumber ?: "Draft invoice",
                style = MaterialTheme.typography.titleMedium,
                fontWeight = FontWeight.SemiBold,
            )
            Text("${invoice.status} · due ${invoice.dueDate}")
            Text("Coverage: ${invoice.coveredStartDate} to ${invoice.coveredEndDate}")
            Text("Total: ${formatMinorUnits(invoice.totalAmountMinor, currencyCode)}")
            Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                OutlinedButton(onClick = onPreview, enabled = !isSaving) { Text("Preview PDF") }
                if (isManager && invoice.status == com.wabi25.rentease.core.model.InvoiceStatus.DRAFT) {
                    TextButton(onClick = onEdit) { Text("Edit") }
                    TextButton(
                        onClick = { confirmIssue = true },
                        enabled = !isSaving && canIssue,
                    ) { Text("Issue") }
                }
                if (isManager && invoice.status == com.wabi25.rentease.core.model.InvoiceStatus.ISSUED) {
                    TextButton(onClick = { confirmVoid = true }, enabled = !isSaving) { Text("Void") }
                }
            }
            if (isManager && invoice.status == com.wabi25.rentease.core.model.InvoiceStatus.DRAFT && !canIssue) {
                Text("Post every charge line before issuing this invoice.")
            }
        }
    }
    if (confirmIssue) {
        AlertDialog(
            onDismissRequest = { confirmIssue = false },
            title = { Text("Issue invoice?") },
            text = { Text("Issuing assigns a permanent invoice number. Only posted charge lines can be issued.") },
            confirmButton = {
                TextButton(
                    onClick = {
                        confirmIssue = false
                        onIssue()
                    },
                    enabled = !isSaving && canIssue,
                ) { Text("Issue") }
            },
            dismissButton = {
                TextButton(onClick = { confirmIssue = false }) { Text("Cancel") }
            },
        )
    }
    if (confirmVoid) {
        AlertDialog(
            onDismissRequest = { confirmVoid = false },
            title = { Text("Void invoice?") },
            text = {
                Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    Text("This issued invoice becomes immutable and keeps its number. Enter a reason before confirming.")
                    if (replacementInvoices.isNotEmpty()) {
                        Text("Link a replacement draft (optional)")
                        OutlinedButton(
                            onClick = { replacementMenuExpanded = true },
                            modifier = Modifier.fillMaxWidth(),
                        ) {
                            Text(
                                replacementInvoices.firstOrNull { it.id == replacementInvoiceId }
                                    ?.let { "Draft due ${it.dueDate}" }
                                    ?: "No replacement",
                            )
                        }
                        DropdownMenu(
                            expanded = replacementMenuExpanded,
                            onDismissRequest = { replacementMenuExpanded = false },
                        ) {
                            DropdownMenuItem(
                                text = { Text("No replacement") },
                                onClick = {
                                    replacementInvoiceId = null
                                    replacementMenuExpanded = false
                                },
                            )
                            replacementInvoices.forEach { replacement ->
                                DropdownMenuItem(
                                    text = { Text("Draft · due ${replacement.dueDate}") },
                                    onClick = {
                                        replacementInvoiceId = replacement.id
                                        replacementMenuExpanded = false
                                    },
                                )
                            }
                        }
                    }
                }
            },
            confirmButton = {
                TextButton(
                    onClick = {
                        confirmVoid = false
                        onVoid(replacementInvoiceId?.takeIf { id ->
                            replacementInvoices.any { it.id == id }
                        })
                    },
                    enabled = !isSaving,
                ) { Text("Void invoice") }
            },
            dismissButton = {
                TextButton(onClick = { confirmVoid = false }) { Text("Cancel") }
            },
        )
    }
}

@Composable
private fun InvoiceSettingsEditor(
    settings: com.wabi25.rentease.core.model.InvoiceSettings,
    isSaving: Boolean,
    onChange: (com.wabi25.rentease.core.model.InvoiceSettings) -> Unit,
    onSave: () -> Unit,
    onChooseAsset: (String) -> Unit,
) {
    Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
        Text("Property invoice defaults", style = MaterialTheme.typography.headlineSmall)
        Text("Changes are cached offline and synced to the property.")
        Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            InvoiceTemplate.entries.forEach { template ->
                TextButton(onClick = { onChange(settings.copy(template = template)) }) {
                    Text(if (settings.template == template) "• ${template.name}" else template.name)
                }
            }
        }
        Text("Accent color")
        Row(horizontalArrangement = Arrangement.spacedBy(4.dp)) {
            ACCENT_COLORS.forEach { color ->
                TextButton(onClick = { onChange(settings.copy(accentColor = color)) }) {
                    Text(if (settings.accentColor == color) "● $color" else color)
                }
            }
        }
        Text("Currency display")
        Row(verticalAlignment = Alignment.CenterVertically) {
            RadioButton(
                selected = settings.currencyDisplay == InvoiceCurrencyDisplay.CODE,
                onClick = { onChange(settings.copy(currencyDisplay = InvoiceCurrencyDisplay.CODE)) },
            )
            Text("Currency code")
            RadioButton(
                selected = settings.currencyDisplay == InvoiceCurrencyDisplay.SYMBOL,
                onClick = { onChange(settings.copy(currencyDisplay = InvoiceCurrencyDisplay.SYMBOL)) },
            )
            Text("Symbol")
        }
        Text("Paper size")
        Row(verticalAlignment = Alignment.CenterVertically) {
            RadioButton(
                selected = settings.paperSize == InvoicePaperSize.A4,
                onClick = { onChange(settings.copy(paperSize = InvoicePaperSize.A4)) },
            )
            Text("A4")
            RadioButton(
                selected = settings.paperSize == InvoicePaperSize.LETTER,
                onClick = { onChange(settings.copy(paperSize = InvoicePaperSize.LETTER)) },
            )
            Text("Letter")
        }
        OutlinedTextField(
            value = settings.contactName,
            onValueChange = { onChange(settings.copy(contactName = it)) },
            label = { Text("Property contact name") },
            modifier = Modifier.fillMaxWidth(),
            singleLine = true,
        )
        OutlinedTextField(
            value = settings.contactEmail,
            onValueChange = { onChange(settings.copy(contactEmail = it)) },
            label = { Text("Contact email") },
            modifier = Modifier.fillMaxWidth(),
            singleLine = true,
        )
        OutlinedTextField(
            value = settings.contactPhone,
            onValueChange = { onChange(settings.copy(contactPhone = it)) },
            label = { Text("Contact phone") },
            modifier = Modifier.fillMaxWidth(),
            singleLine = true,
        )
        OutlinedTextField(
            value = settings.paymentInstructions,
            onValueChange = { onChange(settings.copy(paymentInstructions = it)) },
            label = { Text("Printed payment instructions") },
            modifier = Modifier.fillMaxWidth(),
            minLines = 2,
        )
        OutlinedTextField(
            value = settings.qrText,
            onValueChange = { onChange(settings.copy(qrText = it)) },
            label = { Text("Static QR text (printed only)") },
            modifier = Modifier.fillMaxWidth(),
            minLines = 2,
        )
        OutlinedTextField(
            value = settings.footer,
            onValueChange = { onChange(settings.copy(footer = it)) },
            label = { Text("Invoice footer") },
            modifier = Modifier.fillMaxWidth(),
            minLines = 2,
        )
        Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            OutlinedButton(
                onClick = { onChooseAsset("logo") },
                enabled = !isSaving,
                modifier = Modifier.heightIn(min = 48.dp),
            ) { Text(if (settings.logoAssetId == null) "Upload logo" else "Replace logo") }
            OutlinedButton(
                onClick = { onChooseAsset("signature") },
                enabled = !isSaving,
                modifier = Modifier.heightIn(min = 48.dp),
            ) { Text(if (settings.signatureAssetId == null) "Upload signature" else "Replace signature") }
        }
        Button(
            onClick = onSave,
            enabled = !isSaving,
            modifier = Modifier.fillMaxWidth().heightIn(min = 48.dp),
        ) { Text("Save property defaults") }
    }
}

private val ACCENT_COLORS = listOf("#1565C0", "#00897B", "#6D4C41", "#5E35B1", "#EF6C00")
