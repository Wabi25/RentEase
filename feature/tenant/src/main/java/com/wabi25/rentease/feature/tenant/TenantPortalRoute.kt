package com.wabi25.rentease.feature.tenant

import android.Manifest
import android.content.Context
import android.content.ClipData
import android.content.ClipboardManager
import android.content.Intent
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.graphics.Canvas
import android.graphics.Paint
import android.graphics.pdf.PdfDocument
import android.net.Uri
import android.os.Build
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
import androidx.compose.foundation.Image
import androidx.compose.material3.Button
import androidx.compose.material3.Checkbox
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.NavigationBar
import androidx.compose.material3.NavigationBarItem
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
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.unit.dp
import androidx.core.content.FileProvider
import androidx.core.content.ContextCompat
import androidx.hilt.navigation.compose.hiltViewModel
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.wabi25.rentease.core.designsystem.theme.RentEaseTheme
import java.io.ByteArrayOutputStream
import java.io.File
import java.security.MessageDigest
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import com.google.zxing.BarcodeFormat
import com.google.zxing.WriterException
import com.google.zxing.qrcode.QRCodeWriter

private enum class TenantPortalTab(val label: String) {
    HOME("Home"),
    DUES("Dues"),
    PAY("Pay"),
    HISTORY("History"),
    ACCOUNT("Account"),
}

@Composable
fun TenantPortalRoute(
    userId: String,
    propertyId: String,
    onSignOut: () -> Unit,
    viewModel: TenantPortalViewModel = hiltViewModel(),
) {
    val context = LocalContext.current
    val state by viewModel.state.collectAsStateWithLifecycle()
    var notificationsGranted by remember {
        mutableStateOf(
            Build.VERSION.SDK_INT < 33 ||
                ContextCompat.checkSelfPermission(context, Manifest.permission.POST_NOTIFICATIONS) ==
                android.content.pm.PackageManager.PERMISSION_GRANTED,
        )
    }
    val notificationPermissionLauncher = rememberLauncherForActivityResult(
        ActivityResultContracts.RequestPermission(),
    ) { granted -> notificationsGranted = granted }
    var fileUris by remember { mutableStateOf<List<Uri>>(emptyList()) }
    var selectedTab by remember { mutableStateOf(TenantPortalTab.HOME) }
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
        viewModel.observeCache(userId, propertyId)
        viewModel.refresh(userId, propertyId)
        while (true) {
            kotlinx.coroutines.delay(60_000)
            viewModel.refresh(userId, propertyId)
        }
    }

    RentEaseTheme {
        Scaffold(
            bottomBar = {
                NavigationBar {
                    TenantPortalTab.entries.forEach { tab ->
                        NavigationBarItem(
                            selected = selectedTab == tab,
                            onClick = { selectedTab = tab },
                            icon = { Text(tab.label.take(1)) },
                            label = { Text(tab.label) },
                        )
                    }
                }
            },
        ) { padding ->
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
                }
                state.errorMessage?.let { Text(it, color = MaterialTheme.colorScheme.error) }
                state.message?.let { Text(it, color = MaterialTheme.colorScheme.primary) }
                if (state.isLoading) CircularProgressIndicator()
                when (selectedTab) {
                    TenantPortalTab.HOME -> {
                        Text("Welcome. Review your dues, submit payment proof, and track approvals.")
                        Text("${state.dueOptions.size} open due(s) · ${state.proofs.size} payment proof(s)")
                        state.proofs.firstOrNull()?.let { proof ->
                            Text("Latest proof: ${proof.status.replace('_', ' ')} · ${proof.paidAt}")
                        }
                        OutlinedButton(
                            onClick = { viewModel.refresh(userId, propertyId) },
                            enabled = !state.isRefreshing,
                            modifier = Modifier.fillMaxWidth().heightIn(min = 48.dp),
                        ) {
                            Text(if (state.isRefreshing) "Refreshing…" else "Refresh")
                        }
                    }
                    TenantPortalTab.DUES -> {
                        Text("Dues", style = MaterialTheme.typography.titleLarge)
                        if (state.dueOptions.isEmpty()) Text("No open dues.")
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
                    }
                    TenantPortalTab.PAY -> {
                        Text("Pay", style = MaterialTheme.typography.titleLarge)
                        Text("Select the dues covered, then submit proof. Payment is confirmed after your landlord approves your proof.")
                        val paymentInfo = state.paymentInfo
                        paymentInfo.instructions.takeIf(String::isNotBlank)?.let { Text(it) }
                        val qrBitmap = remember(paymentInfo.qrText) { paymentInfo.qrText.toQrBitmap() }
                        qrBitmap?.let {
                            Image(
                                bitmap = it.asImageBitmap(),
                                contentDescription = "Static property payment QR code",
                                modifier = Modifier.align(Alignment.CenterHorizontally),
                            )
                        }
                        if (paymentInfo.qrText.isBlank()) {
                            Text("The property has not configured a payment QR code.")
                        } else if (qrBitmap == null) {
                            Text("The configured QR payload could not be displayed.", color = MaterialTheme.colorScheme.error)
                        }
                        if (state.amountMinor.isNotBlank() || state.reference.isNotBlank()) {
                            TextButton(
                                onClick = {
                                    val copied = buildString {
                                        if (state.amountMinor.isNotBlank()) {
                                            append("Amount (${paymentInfo.currencyCode} minor units): ${state.amountMinor}")
                                        }
                                        if (state.reference.isNotBlank()) {
                                            if (isNotEmpty()) append('\n')
                                            append("Reference: ${state.reference}")
                                        }
                                    }
                                    val clipboard = context.getSystemService(Context.CLIPBOARD_SERVICE) as ClipboardManager
                                    clipboard.setPrimaryClip(ClipData.newPlainText("Payment amount and reference", copied))
                                },
                            ) { Text("Copy amount and reference") }
                        }
                        state.dueOptions.forEach { due ->
                            Row(verticalAlignment = Alignment.CenterVertically) {
                                Checkbox(
                                    checked = due.chargeId in state.selectedChargeIds,
                                    onCheckedChange = { viewModel.toggleCharge(due.chargeId, it) },
                                )
                                Text("${due.label} · ${due.periodLabel} · due ${due.dueDate}")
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
                        Text("Method")
                        Row(horizontalArrangement = Arrangement.spacedBy(4.dp)) {
                            listOf("GCash", "Maya", "Bank", "Cash", "Other").forEach { method ->
                                TextButton(onClick = { viewModel.updateForm(method = method) }) {
                                    Text(if (state.method == method) "• $method" else method)
                                }
                            }
                        }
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
                    }
                    TenantPortalTab.HISTORY -> {
                        Text("History", style = MaterialTheme.typography.titleLarge)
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
                            Text("Invoices", style = MaterialTheme.typography.titleMedium)
                            if (state.invoices.isEmpty()) Text("No issued invoices are available.")
                            state.invoices.forEach { invoice ->
                                Column(verticalArrangement = Arrangement.spacedBy(4.dp)) {
                                    Text("${invoice.invoiceNumber} · ${invoice.status}")
                                    Text("Issued ${invoice.issueDate} · due ${invoice.dueDate}")
                                    Text("${invoice.currencyCode} ${formatInvoiceAmount(invoice.totalAmountMinor)}")
                                    invoice.lines.forEach { line ->
                                        Text("${line.description}: ${invoice.currencyCode} ${formatInvoiceAmount(line.amountMinor)}")
                                    }
                                    TextButton(
                                        onClick = {
                                            try {
                                                val file = createTenantInvoicePdf(context, invoice)
                                                val uri = FileProvider.getUriForFile(
                                                    context,
                                                    "${context.packageName}.files",
                                                    file,
                                                )
                                                val share = Intent(Intent.ACTION_SEND).apply {
                                                    type = "application/pdf"
                                                    putExtra(Intent.EXTRA_STREAM, uri)
                                                    clipData = ClipData.newUri(
                                                        context.contentResolver,
                                                        "Tenant invoice",
                                                        uri,
                                                    )
                                                    addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
                                                }
                                                context.startActivity(Intent.createChooser(share, "View or share invoice PDF"))
                                            } catch (exception: Exception) {
                                                viewModel.showError(exception.message ?: "Invoice PDF could not be opened.")
                                            }
                                        },
                                    ) { Text("View / share invoice PDF") }
                                }
                            }
                        }
                    }
                    TenantPortalTab.ACCOUNT -> {
                        Text("Account", style = MaterialTheme.typography.titleLarge)
                        Text(userId)
                        if (Build.VERSION.SDK_INT >= 33 && !notificationsGranted) {
                            Text("Allow notifications to receive payment approval and decline alerts.")
                            TextButton(
                                onClick = {
                                    notificationPermissionLauncher.launch(Manifest.permission.POST_NOTIFICATIONS)
                                },
                            ) { Text("Enable payment alerts") }
                        }
                        TextButton(onClick = onSignOut) { Text("Sign out") }
                        if (state.notifications.isNotEmpty()) {
                            Text("Inbox", style = MaterialTheme.typography.titleMedium)
                            state.notifications.forEach { Text(it) }
                        }
                    }
                }
                Spacer(Modifier.heightIn(min = 8.dp))
            }
        }
    }
}

private fun createTenantInvoicePdf(context: Context, invoice: TenantInvoice): File {
    val directory = File(context.cacheDir, "invoice-pdfs")
    check(directory.isDirectory || directory.mkdirs()) { "Invoice PDF cache could not be created." }
    val safeName = invoice.invoiceNumber.replace(Regex("[^A-Za-z0-9._-]"), "_").take(80)
    val output = File.createTempFile("tenant-$safeName-", ".pdf", directory)
    val document = PdfDocument()
    val bodyPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        color = android.graphics.Color.BLACK
        textSize = 12f
    }
    val titlePaint = Paint(bodyPaint).apply {
        textSize = 20f
        typeface = android.graphics.Typeface.create(android.graphics.Typeface.DEFAULT, android.graphics.Typeface.BOLD)
    }
    try {
        var pageNumber = 0
        var page: PdfDocument.Page? = null
        var canvas: Canvas? = null
        var y = 0f
        fun startPage() {
            pageNumber++
            page = document.startPage(PdfDocument.PageInfo.Builder(595, 842, pageNumber).create())
            canvas = page?.canvas
            y = 54f
            canvas?.drawText("RentEase invoice", 44f, y, titlePaint)
            y += 30f
            canvas?.drawText("Invoice: ${invoice.invoiceNumber}", 44f, y, bodyPaint)
            y += 18f
            canvas?.drawText("Status: ${invoice.status}", 44f, y, bodyPaint)
            y += 18f
            canvas?.drawText("Issued: ${invoice.issueDate}    Due: ${invoice.dueDate}", 44f, y, bodyPaint)
            y += 28f
        }
        fun finishPage() {
            page?.let(document::finishPage)
            page = null
            canvas = null
        }
        startPage()
        val lines = invoice.lines.ifEmpty {
            listOf(TenantInvoiceLine("Invoice total", invoice.totalAmountMinor))
        }
        lines.forEach { line ->
            if (y > 760f) {
                finishPage()
                startPage()
            }
            val description = line.description.ifBlank { "Invoice item" }.take(90)
            canvas?.drawText(description, 44f, y, bodyPaint)
            canvas?.drawText(
                "${invoice.currencyCode} ${formatInvoiceAmount(line.amountMinor)}",
                350f,
                y,
                bodyPaint,
            )
            y += 22f
        }
        y += 12f
        canvas?.drawText(
            "Total due: ${invoice.currencyCode} ${formatInvoiceAmount(invoice.totalAmountMinor)}",
            44f,
            y,
            titlePaint,
        )
        finishPage()
        output.outputStream().use(document::writeTo)
        return output
    } finally {
        document.close()
    }
}

private fun formatInvoiceAmount(amountMinor: Long): String =
    "%.2f".format(java.util.Locale.US, amountMinor / 100.0)

private fun String.toQrBitmap(): Bitmap? {
    if (isBlank()) return null
    return try {
        val matrix = QRCodeWriter().encode(this, BarcodeFormat.QR_CODE, 480, 480)
        Bitmap.createBitmap(matrix.width, matrix.height, Bitmap.Config.ARGB_8888).also { bitmap ->
            for (x in 0 until matrix.width) {
                for (y in 0 until matrix.height) {
                    bitmap.setPixel(
                        x,
                        y,
                        if (matrix[x, y]) android.graphics.Color.BLACK else android.graphics.Color.WHITE,
                    )
                }
            }
        }
    } catch (exception: WriterException) {
        null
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
            val isImage = mimeType == "image/jpeg" || mimeType == "image/png"
            val normalized = if (isImage) compressProofImage(bytes) else bytes
            val normalizedMimeType = if (isImage) "image/jpeg" else mimeType
            require(normalized.size < MAX_FILE_BYTES) { "Each proof file must be smaller than 2 MB." }
            val name = uri.lastPathSegment?.substringAfterLast('/')?.takeIf(String::isNotBlank) ?: "proof"
            ProofFileData(
                name = if (isImage) name.substringBeforeLast('.', name).take(112) + ".jpg" else name.take(120),
                mimeType = normalizedMimeType,
                contentBase64 = Base64.encodeToString(normalized, Base64.NO_WRAP),
                sha256 = sha256(normalized),
            )
        }
    }

internal fun compressProofImage(source: ByteArray): ByteArray {
    val isJpeg = source.size >= 2 && source[0] == 0xFF.toByte() && source[1] == 0xD8.toByte()
    val isPng = source.size >= 8 && source.copyOfRange(0, 8).contentEquals(
        byteArrayOf(0x89.toByte(), 0x50, 0x4E, 0x47, 0x0D, 0x0A, 0x1A, 0x0A),
    )
    require(isJpeg || isPng) { "The selected image is invalid." }
    val bounds = BitmapFactory.Options().apply { inJustDecodeBounds = true }
    BitmapFactory.decodeByteArray(source, 0, source.size, bounds)
    require(bounds.outWidth > 0 && bounds.outHeight > 0) { "The selected image is invalid." }
    var sampleSize = 1
    while (
        maxOf(bounds.outWidth / (sampleSize * 2), bounds.outHeight / (sampleSize * 2)) >= 1600
    ) {
        sampleSize *= 2
    }
    var bitmap = BitmapFactory.decodeByteArray(
        source,
        0,
        source.size,
        BitmapFactory.Options().apply { inSampleSize = sampleSize },
    ) ?: error("The selected image could not be decoded.")
    try {
        val longestEdge = maxOf(bitmap.width, bitmap.height)
        if (longestEdge > 1600) {
            val scale = 1600f / longestEdge
            val resized = Bitmap.createScaledBitmap(
                bitmap,
                (bitmap.width * scale).toInt().coerceAtLeast(1),
                (bitmap.height * scale).toInt().coerceAtLeast(1),
                true,
            )
            if (resized !== bitmap) bitmap.recycle()
            bitmap = resized
        }
        var quality = 75
        repeat(8) {
            val output = ByteArrayOutputStream()
            bitmap.compress(Bitmap.CompressFormat.JPEG, quality, output)
            if (output.size() < MAX_FILE_BYTES) return output.toByteArray()
            if (quality > 50) {
                quality -= 5
                return@repeat
            }
            val resized = Bitmap.createScaledBitmap(
                bitmap,
                (bitmap.width * 0.85f).toInt().coerceAtLeast(1),
                (bitmap.height * 0.85f).toInt().coerceAtLeast(1),
                true,
            )
            if (resized !== bitmap) bitmap.recycle()
            bitmap = resized
            quality = 75
        }
        error("The selected image cannot be compressed below 2 MB.")
    } finally {
        bitmap.recycle()
    }
}

private fun sha256(bytes: ByteArray): String = MessageDigest.getInstance("SHA-256")
    .digest(bytes)
    .joinToString("") { byte -> "%02x".format(byte) }

private const val MAX_FILE_BYTES = 2 * 1024 * 1024
private const val MAX_SOURCE_FILE_BYTES = 16 * 1024 * 1024
private val ALLOWED_MIME_TYPES = setOf("image/jpeg", "image/png", "application/pdf")
