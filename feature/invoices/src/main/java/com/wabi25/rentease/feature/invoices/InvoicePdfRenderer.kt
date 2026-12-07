package com.wabi25.rentease.feature.invoices

import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.graphics.Canvas
import android.graphics.Paint
import android.graphics.Rect
import android.graphics.Typeface
import android.graphics.pdf.PdfDocument
import android.graphics.pdf.PdfRenderer
import android.os.ParcelFileDescriptor
import com.google.zxing.BarcodeFormat
import com.google.zxing.qrcode.QRCodeWriter
import com.wabi25.rentease.core.domain.invoice.InvoiceTotals
import com.wabi25.rentease.core.model.Invoice
import com.wabi25.rentease.core.model.InvoiceCurrencyDisplay
import com.wabi25.rentease.core.model.InvoicePaperSize
import java.io.File
import java.math.BigDecimal
import java.text.NumberFormat
import java.util.Currency
import java.util.Locale

internal class InvoicePdfRenderer {
    fun render(
        directory: File,
        invoice: Invoice,
        propertyName: String,
        tenantName: String,
        logoBytes: ByteArray?,
        signatureBytes: ByteArray?,
    ): File {
        require(invoice.lines.isNotEmpty()) { "An invoice needs at least one line item." }
        val pageWidth = if (invoice.settings.paperSize == InvoicePaperSize.A4) 595 else 612
        val pageHeight = if (invoice.settings.paperSize == InvoicePaperSize.A4) 842 else 792
        val pdf = PdfDocument()
        val accent = android.graphics.Color.parseColor(invoice.settings.accentColor)
        val logo = logoBytes?.let { BitmapFactory.decodeByteArray(it, 0, it.size) }
        val signature = signatureBytes?.let { BitmapFactory.decodeByteArray(it, 0, it.size) }
        var qr: Bitmap? = null
        try {
        var pageNumber = 1
        var page = newPage(pdf, pageWidth, pageHeight, pageNumber)
        var canvas = page.canvas
        var y = drawHeader(
            canvas = canvas,
            invoice = invoice,
            propertyName = propertyName,
            tenantName = tenantName,
            pageWidth = pageWidth,
            accent = accent,
            logo = logo,
        )

        fun nextPage() {
            pdf.finishPage(page)
            pageNumber++
            page = newPage(pdf, pageWidth, pageHeight, pageNumber)
            canvas = page.canvas
            y = drawHeader(
                canvas = canvas,
                invoice = invoice,
                propertyName = propertyName,
                tenantName = tenantName,
                pageWidth = pageWidth,
                accent = accent,
                logo = logo,
            )
        }

        val left = 44f
        val right = pageWidth - 44f
        val amountX = right
        val body = textPaint(12f)
        val bold = textPaint(12f, bold = true)
        val muted = textPaint(10f, color = android.graphics.Color.DKGRAY)
        val amountPaint = textPaint(12f).apply { textAlign = Paint.Align.RIGHT }

        canvas.drawText("Description", left, y, bold)
        canvas.drawText("Amount", amountX, y, bold.apply { textAlign = Paint.Align.RIGHT })
        y += 12f
        canvas.drawLine(left, y, right, y, body.apply { color = accent; strokeWidth = 1.5f })
        y += 18f

        invoice.lines.filterNot { it.deleted }.forEach { line ->
            val wrapped = wrap(line.description, body, right - left - 140f)
            val requiredHeight = wrapped.size * 16f + 12f
            if (y + requiredHeight > pageHeight - 100f) nextPage()
            wrapped.forEach { text ->
                canvas.drawText(text, left, y, body)
                y += 16f
            }
            canvas.drawText(formatAmount(line.amountMinor, invoice), amountX, y - 16f, amountPaint)
            canvas.drawLine(left, y + 3f, right, y + 3f, muted.apply { strokeWidth = 0.5f })
            y += 14f
        }

        if (y > pageHeight - 245f) nextPage()
        y += 8f
        val total = InvoiceTotals.total(invoice.lines)
        canvas.drawText("Total due", left, y, textPaint(15f, bold = true))
        canvas.drawText(
            formatAmount(total, invoice),
            amountX,
            y,
            textPaint(15f, bold = true).apply { textAlign = Paint.Align.RIGHT },
        )
        y += 30f

        val settings = invoice.settings
        if (settings.paymentInstructions.isNotBlank()) {
            canvas.drawText("Payment instructions", left, y, textPaint(11f, bold = true))
            y += 16f
            wrap(settings.paymentInstructions, muted, right - left - 125f).forEach { text ->
                if (y > pageHeight - 72f) nextPage()
                canvas.drawText(text, left, y, muted)
                y += 14f
            }
        }
        qr = settings.qrText.takeIf(String::isNotBlank)?.let(::makeQrBitmap)
        if (qr != null) {
            val qrSize = 96
            canvas.drawBitmap(qr, null, Rect((right - qrSize).toInt(), (pageHeight - 170).toInt(), right.toInt(), (pageHeight - 74).toInt()), null)
            canvas.drawText("Static payment reference", right - qrSize, (pageHeight - 60).toFloat(), muted)
        }
        settings.footer.takeIf(String::isNotBlank)?.let { footer ->
            wrap(footer, muted, right - left - 150f).forEachIndexed { index, text ->
                canvas.drawText(text, left, (pageHeight - 52 + index * 13).toFloat(), muted)
            }
        }
        signature?.let {
            canvas.drawBitmap(
                it,
                null,
                Rect((right - 150).toInt(), (pageHeight - 125).toInt(), (right - 50).toInt(), (pageHeight - 75).toInt()),
                null,
            )
            canvas.drawText("Authorized signature", (right - 150).toFloat(), (pageHeight - 64).toFloat(), muted)
        }
        pdf.finishPage(page)

        val pdfDirectory = File(directory, "invoice-pdfs").apply {
            check(isDirectory || mkdirs()) { "Invoice preview directory could not be created." }
        }
        val output = File.createTempFile("rentease-invoice-", ".pdf", pdfDirectory)
        output.outputStream().use(pdf::writeTo)
        return output
        } finally {
            pdf.close()
            logo?.recycle()
            signature?.recycle()
            qr?.recycle()
        }
    }

    fun preview(file: File): Bitmap =
        ParcelFileDescriptor.open(file, ParcelFileDescriptor.MODE_READ_ONLY).use { descriptor ->
            PdfRenderer(descriptor).use { renderer ->
                require(renderer.pageCount > 0) { "The generated invoice PDF has no pages." }
                renderer.openPage(0).use { page ->
                    val width = 900
                    val height = (page.height * width / page.width).coerceAtLeast(1)
                    Bitmap.createBitmap(width, height, Bitmap.Config.ARGB_8888).also { bitmap ->
                        page.render(bitmap, null, null, PdfRenderer.Page.RENDER_MODE_FOR_DISPLAY)
                    }
                }
            }
        }

    private fun drawHeader(
        canvas: Canvas,
        invoice: Invoice,
        propertyName: String,
        tenantName: String,
        pageWidth: Int,
        accent: Int,
        logo: Bitmap?,
    ): Float {
        val left = 44f
        val right = pageWidth - 44f
        val top = 40f
        val settings = invoice.settings
        when (settings.template) {
            com.wabi25.rentease.core.model.InvoiceTemplate.CLASSIC -> {
                val paint = Paint(Paint.ANTI_ALIAS_FLAG).apply { color = accent }
                canvas.drawRect(left, top, right, top + 8, paint)
            }
            com.wabi25.rentease.core.model.InvoiceTemplate.MODERN -> {
                val paint = Paint(Paint.ANTI_ALIAS_FLAG).apply { color = accent }
                canvas.drawRect(left, top, right, top + 66, paint)
            }
            com.wabi25.rentease.core.model.InvoiceTemplate.MINIMAL -> {
                val paint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
                    color = accent
                    style = Paint.Style.STROKE
                    strokeWidth = 1.5f
                }
                canvas.drawRect(left, top, right, top + 4, paint)
            }
        }
        val titleColor = if (settings.template == com.wabi25.rentease.core.model.InvoiceTemplate.MODERN) {
            android.graphics.Color.WHITE
        } else {
            android.graphics.Color.BLACK
        }
        val titlePaint = textPaint(24f, bold = true, color = titleColor)
        val subtitlePaint = textPaint(12f, color = titleColor)
        val titleY = if (settings.template == com.wabi25.rentease.core.model.InvoiceTemplate.MODERN) top + 32 else top + 42
        canvas.drawText("INVOICE", left, titleY, titlePaint)
        canvas.drawText(propertyName.take(60), left, titleY + 20, subtitlePaint)
        logo?.let {
            canvas.drawBitmap(
                it,
                null,
                Rect((right - 104).toInt(), (top + 12).toInt(), right.toInt(), (top + 56).toInt()),
                null,
            )
        }
        var y = if (settings.template == com.wabi25.rentease.core.model.InvoiceTemplate.MODERN) top + 92 else top + 86
        canvas.drawText("Bill to: $tenantName", left, y, textPaint(13f, bold = true))
        y += 19f
        canvas.drawText("Invoice: ${invoice.invoiceNumber ?: "Draft"}", left, y, textPaint(11f))
        canvas.drawText("Issue date: ${invoice.issueDate}", right, y, textPaint(11f).apply { textAlign = Paint.Align.RIGHT })
        y += 16f
        canvas.drawText("Due date: ${invoice.dueDate}", left, y, textPaint(11f))
        canvas.drawText(
            "Covered: ${invoice.coveredStartDate} to ${invoice.coveredEndDate}",
            right,
            y,
            textPaint(11f).apply { textAlign = Paint.Align.RIGHT },
        )
        y += 16f
        if (settings.contactName.isNotBlank()) {
            canvas.drawText("Contact: ${settings.contactName}", left, y, textPaint(10f, color = android.graphics.Color.DKGRAY))
            y += 14f
        }
        if (settings.contactEmail.isNotBlank() || settings.contactPhone.isNotBlank()) {
            canvas.drawText(
                listOf(settings.contactEmail, settings.contactPhone).filter(String::isNotBlank).joinToString(" · "),
                left,
                y,
                textPaint(10f, color = android.graphics.Color.DKGRAY),
            )
            y += 14f
        }
        return y + 18f
    }

    private fun newPage(document: PdfDocument, width: Int, height: Int, pageNumber: Int) =
        document.startPage(PdfDocument.PageInfo.Builder(width, height, pageNumber).create())

    private fun makeQrBitmap(value: String): Bitmap {
        val matrix = QRCodeWriter().encode(value, BarcodeFormat.QR_CODE, 240, 240)
        val bitmap = Bitmap.createBitmap(matrix.width, matrix.height, Bitmap.Config.ARGB_8888)
        for (x in 0 until matrix.width) {
            for (y in 0 until matrix.height) {
                bitmap.setPixel(
                    x,
                    y,
                    if (matrix[x, y]) android.graphics.Color.BLACK else android.graphics.Color.WHITE,
                )
            }
        }
        return bitmap
    }

    private fun wrap(value: String, paint: Paint, width: Float): List<String> {
        val result = mutableListOf<String>()
        value.split(Regex("\\s+")).forEach { word ->
            val current = result.lastOrNull()
            if (current == null || paint.measureText("$current $word") > width) {
                result += word
            } else {
                result[result.lastIndex] = "$current $word"
            }
        }
        return result.ifEmpty { listOf("") }
    }

    private fun formatAmount(amountMinor: Long, invoice: Invoice): String {
        val currency = Currency.getInstance(invoice.settings.currencyCode)
        val scale = currency.defaultFractionDigits.coerceAtLeast(0)
        val amount = BigDecimal.valueOf(amountMinor, scale)
        val formatter = NumberFormat.getNumberInstance(Locale.US).apply {
            minimumFractionDigits = scale
            maximumFractionDigits = scale
        }
        val formatted = formatter.format(amount)
        return if (invoice.settings.currencyDisplay == InvoiceCurrencyDisplay.CODE) {
            "${currency.currencyCode} $formatted"
        } else {
            val locale = if (currency.currencyCode == "PHP") {
                Locale.Builder().setLanguage("en").setRegion("PH").build()
            } else {
                Locale.getDefault()
            }
            currency.getSymbol(locale) + formatted
        }
    }

    private fun textPaint(
        size: Float,
        bold: Boolean = false,
        color: Int = android.graphics.Color.BLACK,
    ) = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        textSize = size
        this.color = color
        typeface = if (bold) Typeface.create(Typeface.DEFAULT, Typeface.BOLD) else Typeface.DEFAULT
    }
}
