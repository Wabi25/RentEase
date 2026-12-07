package com.wabi25.rentease.feature.tenant

import android.content.Context
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.net.Uri
import android.util.Base64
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
import androidx.compose.material3.Checkbox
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
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.unit.dp
import androidx.hilt.navigation.compose.hiltViewModel
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.wabi25.rentease.core.designsystem.theme.RentEaseTheme
import java.io.ByteArrayOutputStream
import java.security.MessageDigest
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

@Composable
fun TenantPortalRoute(
    userId: String,
    propertyId: String,
    onSignOut: () -> Unit,
    viewModel: TenantPortalViewModel = hiltViewModel(),
) {
    val context = LocalContext.current
    val state by viewModel.state.collectAsStateWithLifecycle()
    var fileUris by remember { mutableStateOf<List<Uri>>(emptyList()) }
    var preparationError by remember { mutableStateOf<String?>(null) }
    val scope = rememberCoroutineScope()
    val filePicker = rememberLauncherForActivityResult(
        ActivityResultContracts.OpenMultipleDocuments(),
    ) { selected ->
        if (selected.size <= 5) {
            fileUris = selected
            preparationError = null
        } else {
            fileUris = selected.take(5)
            preparationError = "Choose no more than five files."
        }
    }

    LaunchedEffect(userId, propertyId) {
        viewModel.observeCache(propertyId)
        viewModel.refresh(userId, propertyId)
        while (true) {
            kotlinx.coroutines.delay(60_000)
            viewModel.refresh(userId, propertyId)
        }
    }

    RentEaseTheme {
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
                    Text("Tenant portal", style = MaterialTheme.typography.headlineSmall, modifier = Modifier.weight(1f))
                    TextButton(onClick = onSignOut) { Text("Sign out") }
                }
                Text(
                    "Upload payment evidence and track your submissions. This app does not show balances or invoices.",
                    style = MaterialTheme.typography.bodyMedium,
                )
                state.errorMessage?.let { Text(it, color = MaterialTheme.colorScheme.error) }
                state.message?.let { Text(it, color = MaterialTheme.colorScheme.primary) }
                if (state.isLoading) CircularProgressIndicator()
                OutlinedButton(
                    onClick = { viewModel.refresh(userId, propertyId) },
                    enabled = !state.isRefreshing,
                    modifier = Modifier.fillMaxWidth().heightIn(min = 48.dp),
                ) {
                    Text(if (state.isRefreshing) "Refreshing…" else "Refresh submissions")
                }

                Text("Submit payment proof", style = MaterialTheme.typography.titleLarge)
                Text("Select the due periods covered by this payment.")
                state.dueOptions.forEach { due ->
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        Checkbox(
                            checked = due.chargeId in state.selectedChargeIds,
                            onCheckedChange = { viewModel.toggleCharge(due.chargeId, it) },
                        )
                        Column {
                            Text("${due.label} · ${due.periodLabel}")
                            Text("Due ${due.dueDate}", style = MaterialTheme.typography.bodySmall)
                        }
                    }
                }
                OutlinedTextField(
                    value = state.amountMinor,
                    onValueChange = { viewModel.updateForm(amountMinor = it) },
                    label = { Text("Amount paid (minor currency units)") },
                    modifier = Modifier.fillMaxWidth(),
                    singleLine = true,
                )
                OutlinedTextField(
                    value = state.paidAt,
                    onValueChange = { viewModel.updateForm(paidAt = it) },
                    label = { Text("Payment date (YYYY-MM-DD)") },
                    modifier = Modifier.fillMaxWidth(),
                    singleLine = true,
                )
                OutlinedTextField(
                    value = state.method,
                    onValueChange = { viewModel.updateForm(method = it) },
                    label = { Text("Payment method") },
                    modifier = Modifier.fillMaxWidth(),
                    singleLine = true,
                )
                OutlinedTextField(
                    value = state.reference,
                    onValueChange = { viewModel.updateForm(reference = it) },
                    label = { Text("Reference (optional)") },
                    modifier = Modifier.fillMaxWidth(),
                    singleLine = true,
                )
                OutlinedTextField(
                    value = state.note,
                    onValueChange = { viewModel.updateForm(note = it) },
                    label = { Text("Note (optional)") },
                    modifier = Modifier.fillMaxWidth(),
                )
                OutlinedButton(
                    onClick = {
                        filePicker.launch(arrayOf("image/jpeg", "image/png", "application/pdf"))
                    },
                    modifier = Modifier.fillMaxWidth().heightIn(min = 48.dp),
                ) {
                    Text(if (fileUris.isEmpty()) "Choose proof files" else "${fileUris.size} file(s) selected")
                }
                Button(
                    onClick = {
                        scope.launch {
                            try {
                                val files = prepareProofFiles(context, fileUris)
                                viewModel.submit(userId, propertyId, files)
                                fileUris = emptyList()
                                preparationError = null
                            } catch (exception: Exception) {
                                viewModel.showError(exception.message ?: "Selected files could not be prepared.")
                            }
                        }
                    },
                    enabled = !state.isSubmitting && preparationError == null,
                    modifier = Modifier.fillMaxWidth().heightIn(min = 48.dp),
                ) {
                    Text(if (state.isSubmitting) "Queueing…" else "Queue submission")
                }
                preparationError?.let { Text(it, color = MaterialTheme.colorScheme.error) }

                Text("My submissions", style = MaterialTheme.typography.titleLarge)
                if (state.proofs.isEmpty()) Text("No submissions yet.")
                state.proofs.forEach { proof ->
                    Column(
                        modifier = Modifier.fillMaxWidth(),
                        verticalArrangement = Arrangement.spacedBy(4.dp),
                    ) {
                        Text("${proof.status.replace('_', ' ')} · ${proof.paidAt}", style = MaterialTheme.typography.titleMedium)
                        Text("${proof.method} · ${proof.amountMinor} minor units")
                        proof.rejectionReason?.let {
                            Text("Review note: $it", color = MaterialTheme.colorScheme.error)
                        }
                        if (proof.status == "REJECTED" || proof.status == "RESUBMISSION_REQUESTED") {
                            TextButton(onClick = { viewModel.startResubmission(proof) }) {
                                Text("Edit and resubmit")
                            }
                        }
                    }
                }
                if (state.notifications.isNotEmpty()) {
                    Text("Inbox", style = MaterialTheme.typography.titleLarge)
                    state.notifications.forEach { Text(it) }
                }
                Spacer(Modifier.heightIn(min = 8.dp))
            }
        }
    }
}

private suspend fun prepareProofFiles(context: Context, uris: List<Uri>): List<ProofFileData> =
    withContext(Dispatchers.IO) {
        require(uris.size in 1..5) { "Attach between one and five files." }
        uris.map { uri ->
            val mimeType = context.contentResolver.getType(uri)?.lowercase()
                ?: error("The selected file type could not be determined.")
            require(mimeType in ALLOWED_MIME_TYPES) { "Proof files must be JPEG, PNG, or PDF." }
            val bytes = context.contentResolver.openInputStream(uri)?.use { input ->
                val output = ByteArrayOutputStream()
                val buffer = ByteArray(DEFAULT_BUFFER_SIZE)
                var total = 0
                while (true) {
                    val read = input.read(buffer)
                    if (read < 0) break
                    total += read
                    require(total <= MAX_SOURCE_FILE_BYTES) { "A selected file is too large to process." }
                    output.write(buffer, 0, read)
                }
                output.toByteArray()
            } ?: error("The selected file could not be read.")
            val normalized = when (mimeType) {
                "image/jpeg", "image/png" -> compressImage(bytes, mimeType)
                else -> bytes
            }
            require(normalized.size <= MAX_FILE_BYTES) { "Each proof file must be no larger than 1.5 MB." }
            val name = uri.lastPathSegment?.substringAfterLast('/')?.takeIf(String::isNotBlank) ?: "proof"
            ProofFileData(
                name = name.take(120),
                mimeType = mimeType,
                contentBase64 = Base64.encodeToString(normalized, Base64.NO_WRAP),
                sha256 = sha256(normalized),
            )
        }
    }

private fun compressImage(source: ByteArray, mimeType: String): ByteArray {
    val bounds = BitmapFactory.Options().apply { inJustDecodeBounds = true }
    BitmapFactory.decodeByteArray(source, 0, source.size, bounds)
    require(bounds.outWidth > 0 && bounds.outHeight > 0) { "The selected image is invalid." }
    var sampleSize = 1
    while (bounds.outWidth / sampleSize > 2048 || bounds.outHeight / sampleSize > 2048) {
        sampleSize *= 2
    }
    var bitmap = BitmapFactory.decodeByteArray(
        source,
        0,
        source.size,
        BitmapFactory.Options().apply { inSampleSize = sampleSize },
    ) ?: error("The selected image could not be decoded.")
    try {
        repeat(6) { attempt ->
            val output = ByteArrayOutputStream()
            val format = if (mimeType == "image/png") Bitmap.CompressFormat.PNG else Bitmap.CompressFormat.JPEG
            val quality = if (format == Bitmap.CompressFormat.JPEG) 85 - attempt * 8 else 100
            bitmap.compress(format, quality.coerceAtLeast(45), output)
            if (output.size() <= MAX_FILE_BYTES) return output.toByteArray()
            val resized = Bitmap.createScaledBitmap(
                bitmap,
                (bitmap.width * 0.8f).toInt().coerceAtLeast(1),
                (bitmap.height * 0.8f).toInt().coerceAtLeast(1),
                true,
            )
            if (resized !== bitmap) bitmap.recycle()
            bitmap = resized
        }
        error("The selected image cannot be compressed below 1.5 MB.")
    } finally {
        bitmap.recycle()
    }
}

private fun sha256(bytes: ByteArray): String = MessageDigest.getInstance("SHA-256")
    .digest(bytes)
    .joinToString("") { byte -> "%02x".format(byte) }

private const val MAX_FILE_BYTES = (1.5 * 1024 * 1024).toInt()
private const val MAX_SOURCE_FILE_BYTES = 16 * 1024 * 1024
private val ALLOWED_MIME_TYPES = setOf("image/jpeg", "image/png", "application/pdf")
