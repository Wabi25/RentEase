package com.wabi25.rentease.feature.payments

import android.content.Context
import android.graphics.Paint
import android.graphics.pdf.PdfDocument
import java.io.File

fun createPaymentReceiptPdf(context: Context, payment: PaymentRecord): File {
    val directory = File(context.cacheDir, RECEIPT_DIRECTORY)
    check(directory.exists() || directory.mkdirs()) { "Receipt storage could not be created." }
    val safeId = payment.id.replace(Regex("[^A-Za-z0-9._-]"), "_")
    val file = File(directory, "receipt-$safeId.pdf")
    val document = PdfDocument()
    try {
        val paint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            color = android.graphics.Color.BLACK
            textSize = 14f
        }
        val titlePaint = Paint(paint).apply {
            textSize = 22f
            typeface = android.graphics.Typeface.create(
                android.graphics.Typeface.DEFAULT,
                android.graphics.Typeface.BOLD,
            )
        }
        val allocationLines = if (payment.allocations.isEmpty()) {
            listOf("No charge allocation details available.")
        } else {
            payment.allocations.map { (chargeId, amountMinor) -> "$chargeId: $amountMinor" }
        }
        val lines = listOf(
            "Receipt ID: ${payment.id}",
            "Tenant ID: ${payment.tenantId}",
            "Date paid: ${payment.paidAt}",
            "Method: ${payment.method}",
            "Source: ${payment.source}",
            "Amount (minor currency units): ${payment.amountMinor}",
            "Charge allocations:",
        ) + allocationLines + "Generated on this device. This receipt is not a payment request."
        lines.chunked(LINES_PER_PAGE).forEachIndexed { index, pageLines ->
            val page = document.startPage(
                PdfDocument.PageInfo.Builder(PAGE_WIDTH, PAGE_HEIGHT, index + 1).create(),
            )
            val canvas = page.canvas
            var y = 64f
            if (index == 0) {
                canvas.drawText("RentEase payment receipt", 48f, y, titlePaint)
                y += 42f
            }
            pageLines.forEach { line ->
                canvas.drawText(line.take(MAX_LINE_LENGTH), 48f, y, paint)
                y += 26f
            }
            document.finishPage(page)
        }
        file.outputStream().use { output -> document.writeTo(output) }
        return file
    } finally {
        document.close()
    }
}

private const val RECEIPT_DIRECTORY = "payment-receipts"
private const val PAGE_WIDTH = 595
private const val PAGE_HEIGHT = 842
private const val LINES_PER_PAGE = 28
private const val MAX_LINE_LENGTH = 78
