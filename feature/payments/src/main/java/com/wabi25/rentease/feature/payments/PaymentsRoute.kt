package com.wabi25.rentease.feature.payments

import android.graphics.BitmapFactory
import android.graphics.Bitmap
import android.graphics.pdf.PdfRenderer
import android.content.ClipData
import android.content.Intent
import android.os.ParcelFileDescriptor
import android.util.Base64
import androidx.core.content.FileProvider
import androidx.compose.foundation.gestures.detectTransformGestures
import androidx.compose.foundation.Image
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
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.unit.dp
import androidx.hilt.navigation.compose.hiltViewModel
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.wabi25.rentease.core.designsystem.theme.RentEaseTheme
import java.io.File

@Composable
fun PaymentsRoute(
    onBack: () -> Unit,
    viewModel: PaymentsViewModel = hiltViewModel(),
) {
    val state by viewModel.state.collectAsStateWithLifecycle()
    val context = LocalContext.current
    LaunchedEffect(Unit) { viewModel.refresh() }
    RentEaseTheme {
        Scaffold { padding ->
            Column(
                modifier = Modifier.fillMaxSize().padding(padding).padding(horizontal = 20.dp, vertical = 12.dp)
                    .verticalScroll(rememberScrollState()),
                verticalArrangement = Arrangement.spacedBy(12.dp),
            ) {
                Row {
                    TextButton(onClick = onBack) { Text("Properties") }
                    Text("Access & payments", style = MaterialTheme.typography.headlineSmall)
                }
                state.errorMessage?.let { Text(it, color = MaterialTheme.colorScheme.error) }
                state.message?.let { Text(it, color = MaterialTheme.colorScheme.primary) }
                if (state.isLoading) CircularProgressIndicator()
                OutlinedButton(
                    onClick = viewModel::refresh,
                    enabled = !state.isRefreshing,
                    modifier = Modifier.fillMaxWidth().heightIn(min = 48.dp),
                ) {
                    Text(if (state.isRefreshing) "Refreshing…" else "Refresh")
                }
                if (!state.canWrite) {
                    Text("View-only access. Only owners and admins can review or record payments.")
                }

                if (state.canWrite) {
                    Text("Tenant payment details", style = MaterialTheme.typography.titleLarge)
                    Text("The QR payload is static. Tenants still submit proof and payment is confirmed only after approval.")
                    ManagerField("Static QR payload (URL or payment string)", "paymentQrText", state, viewModel)
                    ManagerField("Payment instructions and account details", "paymentInstructions", state, viewModel)
                    Button(
                        onClick = viewModel::savePaymentInfo,
                        enabled = !state.isSaving,
                        modifier = Modifier.fillMaxWidth().heightIn(min = 48.dp),
                    ) { Text("Save tenant payment details") }
                }

                Text("Access requests (${state.accessRequests.size})", style = MaterialTheme.typography.titleLarge)
                state.accessRequests.forEach { request ->
                    Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                        Text(request.name, style = MaterialTheme.typography.titleMedium)
                        Text("${request.email} · ${request.phone}")
                        Text("Requested unit: ${request.unitRequested}")
                        if (state.canWrite) {
                            Text("Approve by setting the tenancy and rent terms.")
                            ManagerField("Unit ID", "unitId", state, viewModel)
                            ManagerField("Existing tenant ID (optional)", "tenantId", state, viewModel)
                            ManagerField("Move-in date (YYYY-MM-DD)", "moveInDate", state, viewModel)
                            ManagerField("Move-out date (optional)", "moveOutDate", state, viewModel)
                            ManagerField("Rent per cycle (minor units)", "rentAmountMinor", state, viewModel)
                            ManagerField("Cadence (MONTHLY, WEEKLY, etc.)", "cadence", state, viewModel)
                            ManagerField("First due date (YYYY-MM-DD)", "firstDueDate", state, viewModel)
                            ManagerField("First period start (YYYY-MM-DD)", "firstPeriodStartDate", state, viewModel)
                            ManagerField("First period end (YYYY-MM-DD)", "firstPeriodEndDate", state, viewModel)
                            ManagerField("Rent effective from (YYYY-MM-DD)", "effectiveFromDate", state, viewModel)
                            ManagerField("Grace days", "graceDays", state, viewModel)
                            ManagerField("Late fee (minor units)", "lateFeeAmountMinor", state, viewModel)
                            Button(
                                onClick = { viewModel.approveAccess(request) },
                                enabled = !state.isSaving,
                                modifier = Modifier.fillMaxWidth().heightIn(min = 48.dp),
                            ) { Text("Approve and create tenancy") }
                            ManagerField("Rejection reason", "accessReason", state, viewModel)
                            TextButton(
                                onClick = { viewModel.rejectAccess(request) },
                                enabled = !state.isSaving,
                            ) { Text("Reject request") }
                        }
                    }
                }

                Text(
                    "Payment proof reviews (${
                        filterProofQueue(state.proofs, ProofQueueStatusFilter.PENDING, "", "").size
                    } pending)",
                    style = MaterialTheme.typography.titleLarge,
                )
                Row(horizontalArrangement = Arrangement.spacedBy(4.dp)) {
                    ProofQueueStatusFilter.entries.forEach { filter ->
                        TextButton(onClick = { viewModel.setProofStatusFilter(filter) }) {
                            Text(if (state.proofQueueStatusFilter == filter) "• ${filter.label}" else filter.label)
                        }
                    }
                }
                OutlinedTextField(
                    value = state.proofTenantFilter,
                    onValueChange = viewModel::setProofTenantFilter,
                    label = { Text("Filter by tenant ID") },
                    singleLine = true,
                    modifier = Modifier.fillMaxWidth(),
                )
                OutlinedTextField(
                    value = state.proofMonthFilter,
                    onValueChange = viewModel::setProofMonthFilter,
                    label = { Text("Filter by month (YYYY-MM)") },
                    singleLine = true,
                    modifier = Modifier.fillMaxWidth(),
                )
                state.visibleProofs.forEach { proof ->
                    Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
                        Text("${proof.status} · ${proof.paidAt}", style = MaterialTheme.typography.titleMedium)
                        Text("Tenant ${proof.tenantId} · ${proof.amountMinor} minor units")
                        Text("${proof.method} · ${proof.reference}")
                        if (proof.amountMismatch) {
                            Text(
                                "Amount differs from selected dues",
                                color = MaterialTheme.colorScheme.error,
                            )
                        }
                        if (proof.note.isNotBlank()) Text(proof.note)
                        if (proof.duplicateProofIds.isNotEmpty()) {
                            Text(
                                "Possible duplicate: ${proof.duplicateProofIds.joinToString()}",
                                color = MaterialTheme.colorScheme.error,
                            )
                        }
                        proof.attachments.forEach { file ->
                            TextButton(onClick = { viewModel.loadProofAsset(file.id) }) {
                                Text("View ${file.name} (${file.mimeType})")
                            }
                        }
                        proof.rejectionReason?.let { Text("Review reason: $it") }
                        if (state.canWrite && proof.status == "SUBMITTED") {
                            ManagerField("Approved amount (minor units)", "approvedAmount:${proof.id}", state, viewModel)
                            ManagerField(
                                "Allocations (chargeId=amount, comma-separated)",
                                "allocations:${proof.id}",
                                state,
                                viewModel,
                            )
                            ProofReviewActions(
                                status = proof.status,
                                isSaving = state.isSaving,
                                reason = state.fields["proofReason:${proof.id}"].orEmpty(),
                                onReasonChange = { viewModel.updateField("proofReason:${proof.id}", it) },
                                onApprove = { viewModel.approveProof(proof) },
                                onReject = { viewModel.rejectProof(proof) },
                                onRequestResubmission = { viewModel.requestResubmission(proof) },
                            )
                        }
                    }
                }

                if (state.canWrite) {
                    Text("Record cash payment", style = MaterialTheme.typography.titleLarge)
                    ManagerField("Tenant ID", "cashTenantId", state, viewModel)
                    ManagerField("Tenancy ID", "cashTenancyId", state, viewModel)
                    ManagerField("Charge ID", "cashChargeId", state, viewModel)
                    ManagerField("Amount (minor units)", "cashAmountMinor", state, viewModel)
                    ManagerField("Payment date (YYYY-MM-DD)", "cashPaidAt", state, viewModel)
                    ManagerField("Note", "cashNote", state, viewModel)
                    Button(
                        onClick = viewModel::recordCashPayment,
                        enabled = !state.isSaving,
                        modifier = Modifier.fillMaxWidth().heightIn(min = 48.dp),
                    ) { Text("Record cash") }
                }

                Text("Payments (${state.payments.size})", style = MaterialTheme.typography.titleLarge)
                state.payments.forEach { payment ->
                    Column {
                        Text("${payment.status} · ${payment.paidAt} · ${payment.method} · ${payment.amountMinor} minor units · ${payment.source}")
                        payment.voidReason?.let { Text("Void reason: $it") }
                        TextButton(onClick = {
                            try {
                                val file = createPaymentReceiptPdf(context, payment)
                                val uri = FileProvider.getUriForFile(
                                    context,
                                    "${context.packageName}.files",
                                    file,
                                )
                                val share = Intent(Intent.ACTION_SEND).apply {
                                    type = "application/pdf"
                                    putExtra(Intent.EXTRA_STREAM, uri)
                                    clipData = ClipData.newUri(context.contentResolver, "Payment receipt", uri)
                                    addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
                                }
                                context.startActivity(Intent.createChooser(share, "Share payment receipt"))
                            } catch (exception: Exception) {
                                viewModel.showError(exception.message ?: "The payment receipt could not be shared.")
                            }
                        }) { Text("Create and share PDF receipt") }
                        if (state.canWrite && payment.status == "POSTED") {
                            ManagerField("Void reason (required)", "paymentVoidReason:${payment.id}", state, viewModel)
                            TextButton(
                                onClick = { viewModel.voidPayment(payment) },
                                enabled = !state.isSaving,
                            ) { Text("Void payment") }
                        }
                    }
                }

                Text("Inbox (${state.notifications.size})", style = MaterialTheme.typography.titleLarge)
                state.notifications.forEach { item ->
                    Column {
                        Text(item.optString("title"), style = MaterialTheme.typography.titleMedium)
                        Text(item.optString("message"))
                        if (item.optString("readAtEpochMillis").isBlank()) {
                            TextButton(
                                onClick = { viewModel.markNotificationRead(item.optString("id")) },
                            ) { Text("Mark read") }
                        }
                    }
                }
                Spacer(Modifier.heightIn(min = 8.dp))
            }
        }
    }

    state.selectedAsset?.let { asset ->
        AlertDialog(
            onDismissRequest = viewModel::closeAsset,
            confirmButton = {
                TextButton(onClick = viewModel::closeAsset) { Text("Close") }
            },
            title = { Text(asset.name) },
            text = {
                var pageIndex by remember(asset.contentBase64) { mutableIntStateOf(0) }
                val preview = remember(asset.contentBase64, pageIndex) {
                    renderProofPreview(context, asset, pageIndex)
                }
                val bitmap = preview.bitmap?.asImageBitmap()
                if (bitmap == null) {
                    Text("Preview unavailable for ${asset.name}.")
                } else {
                    var scale by remember(asset.contentBase64) { mutableFloatStateOf(1f) }
                    Image(
                        bitmap = bitmap,
                        contentDescription = asset.name,
                        modifier = Modifier.fillMaxWidth().heightIn(max = 500.dp)
                            .graphicsLayer(scaleX = scale, scaleY = scale)
                            .pointerInput(asset.contentBase64) {
                                detectTransformGestures { _, _, zoom, _ ->
                                    scale = (scale * zoom).coerceIn(1f, 5f)
                                }
                            },
                    )
                    if (asset.mimeType == "application/pdf" && preview.pageCount > 1) {
                        Row {
                            TextButton(
                                onClick = { pageIndex = (pageIndex - 1).coerceAtLeast(0) },
                                enabled = pageIndex > 0,
                            ) { Text("Previous page") }
                            Text("Page ${pageIndex + 1} of ${preview.pageCount}")
                            TextButton(
                                onClick = { pageIndex = (pageIndex + 1).coerceAtMost(preview.pageCount - 1) },
                                enabled = pageIndex < preview.pageCount - 1,
                            ) { Text("Next page") }
                        }
                    }
                }
            },
        )
    }
}

private data class RenderedProofPreview(
    val bitmap: Bitmap?,
    val pageCount: Int,
)

private fun renderProofPreview(
    context: android.content.Context,
    asset: ProofAsset,
    pageIndex: Int,
): RenderedProofPreview {
    val bytes = try {
        Base64.decode(asset.contentBase64, Base64.DEFAULT)
    } catch (exception: IllegalArgumentException) {
        return RenderedProofPreview(null, 0)
    }
    if (asset.mimeType.startsWith("image/")) {
        return RenderedProofPreview(BitmapFactory.decodeByteArray(bytes, 0, bytes.size), 1)
    }
    if (asset.mimeType != "application/pdf") return RenderedProofPreview(null, 0)
    val file = File.createTempFile("rentease-proof-", ".pdf", context.cacheDir)
    return try {
        file.outputStream().use { it.write(bytes) }
        val descriptor = ParcelFileDescriptor.open(file, ParcelFileDescriptor.MODE_READ_ONLY)
        PdfRenderer(descriptor).use { renderer ->
            if (renderer.pageCount < 1) return RenderedProofPreview(null, 0)
            val selectedPage = pageIndex.coerceIn(0, renderer.pageCount - 1)
            val bitmap = renderer.openPage(selectedPage).use { page ->
                Bitmap.createBitmap(page.width, page.height, Bitmap.Config.ARGB_8888).also { bitmap ->
                    page.render(bitmap, null, null, PdfRenderer.Page.RENDER_MODE_FOR_DISPLAY)
                }
            }
            RenderedProofPreview(bitmap, renderer.pageCount)
        }
    } catch (exception: Exception) {
        RenderedProofPreview(null, 0)
    } finally {
        file.delete()
    }
}

@Composable
private fun ManagerField(
    label: String,
    key: String,
    state: PaymentsUiState,
    viewModel: PaymentsViewModel,
) {
    OutlinedTextField(
        value = state.fields[key].orEmpty(),
        onValueChange = { viewModel.updateField(key, it) },
        label = { Text(label) },
        modifier = Modifier.fillMaxWidth(),
        singleLine = true,
    )
}

@Composable
internal fun ProofReviewActions(
    status: String,
    isSaving: Boolean,
    reason: String,
    onReasonChange: (String) -> Unit,
    onApprove: () -> Unit,
    onReject: () -> Unit,
    onRequestResubmission: () -> Unit,
) {
    if (status != "SUBMITTED") return
    ManagerFieldValue(
        label = "Reason",
        value = reason,
        onValueChange = onReasonChange,
    )
    Button(
        onClick = onApprove,
        enabled = !isSaving,
        modifier = Modifier.fillMaxWidth().heightIn(min = 48.dp),
    ) { Text("Approve payment") }
    Row {
        TextButton(
            onClick = onReject,
            enabled = !isSaving && reason.isNotBlank(),
        ) { Text("Reject") }
        TextButton(
            onClick = onRequestResubmission,
            enabled = !isSaving && reason.isNotBlank(),
        ) { Text("Request resubmission") }
    }
}

@Composable
private fun ManagerFieldValue(
    label: String,
    value: String,
    onValueChange: (String) -> Unit,
) {
    OutlinedTextField(
        value = value,
        onValueChange = onValueChange,
        label = { Text(label) },
        modifier = Modifier.fillMaxWidth(),
        singleLine = true,
    )
}
