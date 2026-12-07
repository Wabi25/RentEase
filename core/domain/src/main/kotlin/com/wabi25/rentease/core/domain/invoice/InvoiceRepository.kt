package com.wabi25.rentease.core.domain.invoice

import com.wabi25.rentease.core.model.Invoice
import com.wabi25.rentease.core.model.InvoiceChargeOption
import com.wabi25.rentease.core.model.InvoiceSettings
import java.time.LocalDate
import kotlinx.coroutines.flow.Flow
import javax.inject.Inject

interface InvoiceRepository {
    fun observeInvoices(propertyId: String, tenancyId: String): Flow<List<Invoice>>

    fun observeInvoiceCharges(
        propertyId: String,
        tenancyId: String,
        tenantId: String,
    ): Flow<List<InvoiceChargeOption>>

    fun observeSettings(propertyId: String): Flow<InvoiceSettings>

    suspend fun createDraft(
        actorUserId: String,
        propertyId: String,
        tenancyId: String,
        tenantId: String,
        chargeIds: List<String>,
        issueDate: LocalDate,
        dueDate: LocalDate,
        coveredStartDate: LocalDate,
        coveredEndDate: LocalDate,
        settings: InvoiceSettings,
    ): Invoice

    suspend fun updateDraft(
        actorUserId: String,
        invoiceId: String,
        chargeIds: List<String>,
        issueDate: LocalDate,
        dueDate: LocalDate,
        coveredStartDate: LocalDate,
        coveredEndDate: LocalDate,
        settings: InvoiceSettings,
    ): Invoice

    suspend fun saveSettings(actorUserId: String, propertyId: String, settings: InvoiceSettings)

    suspend fun uploadAsset(
        actorUserId: String,
        propertyId: String,
        assetType: String,
        mimeType: String,
        bytes: ByteArray,
    ): String

    suspend fun downloadAsset(actorUserId: String, propertyId: String, assetId: String): InvoiceAsset

    suspend fun issue(actorUserId: String, invoiceId: String): Invoice

    suspend fun void(
        actorUserId: String,
        invoiceId: String,
        reason: String,
        replacementInvoiceId: String? = null,
    ): Invoice

    suspend fun generateUpcomingDrafts(actorUserId: String, leadDays: Long = 7): Int
}

data class InvoiceAsset(val mimeType: String, val bytes: ByteArray)

class InvoiceNotFoundException : IllegalStateException("Invoice was not found.")

class InvoiceImmutableException : IllegalStateException("Issued invoices cannot be edited.")

class InvoiceIssuanceException(message: String) : IllegalStateException(message)

class GenerateUpcomingInvoiceDraftsUseCase @Inject constructor(
    private val repository: InvoiceRepository,
) {
    suspend operator fun invoke(actorUserId: String, leadDays: Long = 7): Int =
        repository.generateUpcomingDrafts(actorUserId, leadDays)
}
