package com.wabi25.rentease.core.model

import java.time.LocalDate

enum class InvoiceStatus {
    DRAFT,
    ISSUED,
    VOID,
}

enum class InvoiceTemplate {
    CLASSIC,
    MODERN,
    MINIMAL,
}

enum class InvoiceCurrencyDisplay {
    SYMBOL,
    CODE,
}

enum class InvoicePaperSize {
    A4,
    LETTER,
}

data class InvoiceSettings(
    val template: InvoiceTemplate = InvoiceTemplate.CLASSIC,
    val accentColor: String = "#1565C0",
    val currencyDisplay: InvoiceCurrencyDisplay = InvoiceCurrencyDisplay.CODE,
    val currencyCode: String = "PHP",
    val contactName: String = "",
    val contactEmail: String = "",
    val contactPhone: String = "",
    val paymentInstructions: String = "",
    val qrText: String = "",
    val footer: String = "",
    val paperSize: InvoicePaperSize = InvoicePaperSize.A4,
    val logoAssetId: String? = null,
    val signatureAssetId: String? = null,
)

data class InvoiceLine(
    val id: String,
    val invoiceId: String,
    val chargeId: String,
    val tenantId: String,
    val amountMinor: Long,
    val description: String,
    val deleted: Boolean = false,
)

data class Invoice(
    val id: String,
    val propertyId: String,
    val tenancyId: String,
    val tenantId: String,
    val invoiceNumber: String?,
    val status: InvoiceStatus,
    val issueDate: LocalDate,
    val dueDate: LocalDate,
    val coveredStartDate: LocalDate,
    val coveredEndDate: LocalDate,
    val totalAmountMinor: Long,
    val settings: InvoiceSettings,
    val voidReason: String?,
    val replacementInvoiceId: String?,
    val generationKey: String?,
    val createdAtEpochMillis: Long,
    val updatedAtEpochMillis: Long,
    val deleted: Boolean = false,
    val lines: List<InvoiceLine> = emptyList(),
)

data class InvoiceChargeOption(
    val chargeId: String,
    val tenantId: String,
    val description: String,
    val amountMinor: Long,
    val dueDate: LocalDate,
    val periodStartDate: LocalDate?,
    val periodEndDate: LocalDate?,
    val status: ChargeStatus,
)
