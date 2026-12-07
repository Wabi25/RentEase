package com.wabi25.rentease.feature.invoices

import androidx.lifecycle.SavedStateHandle
import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import com.wabi25.rentease.core.domain.invoice.InvoiceRepository
import com.wabi25.rentease.core.domain.property.ObservePropertyMembersUseCase
import com.wabi25.rentease.core.domain.property.ObservePropertyUseCase
import com.wabi25.rentease.core.domain.tenant.ObserveTenancyTenantLinksUseCase
import com.wabi25.rentease.core.domain.tenant.ObserveTenantsUseCase
import com.wabi25.rentease.core.model.Invoice
import com.wabi25.rentease.core.model.InvoiceChargeOption
import com.wabi25.rentease.core.model.InvoiceSettings
import com.wabi25.rentease.core.model.InvoiceStatus
import com.wabi25.rentease.core.model.Property
import com.wabi25.rentease.core.model.PropertyRole
import com.wabi25.rentease.core.model.Tenant
import dagger.hilt.android.lifecycle.HiltViewModel
import java.io.File
import java.io.IOException
import java.time.LocalDate
import java.time.ZoneId
import java.time.format.DateTimeParseException
import javax.inject.Inject
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Job
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch

data class InvoiceUiState(
    val property: Property? = null,
    val tenants: List<Tenant> = emptyList(),
    val invoices: List<Invoice> = emptyList(),
    val charges: List<InvoiceChargeOption> = emptyList(),
    val settings: InvoiceSettings = InvoiceSettings(),
    val draftSettings: InvoiceSettings? = null,
    val selectedTenantId: String? = null,
    val selectedInvoiceId: String? = null,
    val selectedChargeIds: Set<String> = emptySet(),
    val issueDate: String = "",
    val dueDate: String = "",
    val coveredStartDate: String = "",
    val coveredEndDate: String = "",
    val voidReason: String = "",
    val isManager: Boolean = false,
    val isLoading: Boolean = true,
    val isSaving: Boolean = false,
    val errorMessage: String? = null,
    val message: String? = null,
    val previewPath: String? = null,
    val previewBitmap: android.graphics.Bitmap? = null,
)

@HiltViewModel
class InvoiceViewModel @Inject constructor(
    savedStateHandle: SavedStateHandle,
    observeProperty: ObservePropertyUseCase,
    observeMembers: ObservePropertyMembersUseCase,
    observeTenants: ObserveTenantsUseCase,
    observeTenantLinks: ObserveTenancyTenantLinksUseCase,
    private val repository: InvoiceRepository,
) : ViewModel() {
    private val userId: String = checkNotNull(savedStateHandle["userId"])
    private val propertyId: String = checkNotNull(savedStateHandle["propertyId"])
    private val tenancyId: String = checkNotNull(savedStateHandle["tenancyId"])
    private val mutableState = MutableStateFlow(InvoiceUiState())
    val state = mutableState.asStateFlow()
    private var chargeJob: Job? = null
    private val pdfRenderer = InvoicePdfRenderer()

    init {
        viewModelScope.launch {
            combine(
                observeProperty(propertyId),
                observeMembers(propertyId),
                observeTenants(propertyId),
                observeTenantLinks(tenancyId),
            ) { property, members, allTenants, links ->
                val tenantIds = links.map { it.tenantId }.toSet()
                val tenants = allTenants.filter { it.id in tenantIds }
                val current = mutableState.value
                val selected = current.selectedTenantId?.takeIf { id -> tenants.any { it.id == id } }
                    ?: tenants.firstOrNull()?.id
                Triple(
                    property,
                    members.firstOrNull { it.userId == userId }?.role
                        in setOf(PropertyRole.OWNER, PropertyRole.ADMIN),
                    tenants to selected,
                )
            }.collect { (property, canManage, tenantPair) ->
                val (tenants, selectedTenant) = tenantPair
                mutableState.update {
                    it.copy(
                        property = property,
                        isManager = canManage,
                        tenants = tenants,
                        selectedTenantId = selectedTenant,
                        issueDate = it.issueDate.ifBlank {
                            property?.let { currentProperty ->
                                LocalDate.now(ZoneId.of(currentProperty.timeZoneId)).toString()
                            }.orEmpty()
                        },
                        dueDate = it.dueDate.ifBlank {
                            property?.let { currentProperty ->
                                LocalDate.now(ZoneId.of(currentProperty.timeZoneId)).toString()
                            }.orEmpty()
                        },
                        coveredStartDate = it.coveredStartDate.ifBlank {
                            property?.let { currentProperty ->
                                LocalDate.now(ZoneId.of(currentProperty.timeZoneId)).toString()
                            }.orEmpty()
                        },
                        coveredEndDate = it.coveredEndDate.ifBlank {
                            property?.let { currentProperty ->
                                LocalDate.now(ZoneId.of(currentProperty.timeZoneId)).toString()
                            }.orEmpty()
                        },
                        isLoading = false,
                    )
                }
                selectedTenant?.let(::observeCharges)
            }
        }
        viewModelScope.launch {
            repository.observeInvoices(propertyId, tenancyId).collect { invoices ->
                mutableState.update { it.copy(invoices = invoices) }
            }
        }
        viewModelScope.launch {
            repository.observeSettings(propertyId).collect { settings ->
                mutableState.update { it.copy(settings = settings) }
            }
        }
    }

    fun selectTenant(tenantId: String) {
        mutableState.update {
            it.copy(
                selectedTenantId = tenantId,
                selectedInvoiceId = null,
                draftSettings = null,
                selectedChargeIds = emptySet(),
                message = null,
                errorMessage = null,
            )
        }
        observeCharges(tenantId)
    }

    fun toggleCharge(chargeId: String, selected: Boolean) {
        mutableState.update { current ->
            val selectedIds = if (selected) current.selectedChargeIds + chargeId
            else current.selectedChargeIds - chargeId
            val charges = current.charges.filter { it.chargeId in selectedIds }
            val defaultCoverageDate = current.issueDate
            current.copy(
                selectedChargeIds = selectedIds,
                dueDate = charges.maxOfOrNull { it.dueDate }?.toString() ?: current.dueDate,
                coveredStartDate = charges.mapNotNull { it.periodStartDate }.minOrNull()?.toString()
                    ?: charges.minOfOrNull { it.dueDate }?.toString() ?: defaultCoverageDate,
                coveredEndDate = charges.mapNotNull { it.periodEndDate }.maxOrNull()?.toString()
                    ?: charges.maxOfOrNull { it.dueDate }?.toString() ?: defaultCoverageDate,
                errorMessage = null,
            )
        }
    }

    fun startNewDraft() {
        val today = today()
        mutableState.update {
            it.copy(
                selectedInvoiceId = null,
                selectedChargeIds = emptySet(),
                issueDate = today,
                dueDate = today,
                coveredStartDate = today,
                coveredEndDate = today,
                voidReason = "",
                message = null,
                errorMessage = null,
            )
        }
    }

    fun editDraft(invoice: Invoice) {
        if (invoice.status != InvoiceStatus.DRAFT) return
        mutableState.update {
            it.copy(
                selectedTenantId = invoice.tenantId,
                selectedInvoiceId = invoice.id,
                draftSettings = invoice.settings,
                selectedChargeIds = invoice.lines.filterNot { line -> line.deleted }
                    .map { line -> line.chargeId }.toSet(),
                issueDate = invoice.issueDate.toString(),
                dueDate = invoice.dueDate.toString(),
                coveredStartDate = invoice.coveredStartDate.toString(),
                coveredEndDate = invoice.coveredEndDate.toString(),
                errorMessage = null,
                message = null,
            )
        }
        observeCharges(invoice.tenantId)
    }

    fun updateDates(
        issueDate: String = state.value.issueDate,
        dueDate: String = state.value.dueDate,
        coveredStartDate: String = state.value.coveredStartDate,
        coveredEndDate: String = state.value.coveredEndDate,
    ) {
        mutableState.update {
            it.copy(
                issueDate = issueDate,
                dueDate = dueDate,
                coveredStartDate = coveredStartDate,
                coveredEndDate = coveredEndDate,
            )
        }
    }

    fun updateSettings(settings: InvoiceSettings) {
        mutableState.update { it.copy(settings = settings, errorMessage = null) }
    }

    fun saveDraft() {
        val current = state.value
        val tenantId = current.selectedTenantId
            ?: return showError("Select a tenant before creating an invoice.")
        val issueDate = parseDate(current.issueDate, "Issue date") ?: return
        val dueDate = parseDate(current.dueDate, "Due date") ?: return
        val start = parseDate(current.coveredStartDate, "Coverage start") ?: return
        val end = parseDate(current.coveredEndDate, "Coverage end") ?: return
        viewModelScope.launch {
            setSaving(true)
            try {
                if (current.selectedInvoiceId == null) {
                    val created = repository.createDraft(
                        actorUserId = userId,
                        propertyId = propertyId,
                        tenancyId = tenancyId,
                        tenantId = tenantId,
                        chargeIds = current.selectedChargeIds.toList(),
                        issueDate = issueDate,
                        dueDate = dueDate,
                        coveredStartDate = start,
                        coveredEndDate = end,
                        settings = current.settings.copy(currencyCode = current.property?.currencyCode ?: "PHP"),
                    )
                    mutableState.update {
                        it.copy(selectedInvoiceId = created.id, draftSettings = created.settings)
                    }
                } else {
                    repository.updateDraft(
                        actorUserId = userId,
                        invoiceId = current.selectedInvoiceId,
                        chargeIds = current.selectedChargeIds.toList(),
                        issueDate = issueDate,
                        dueDate = dueDate,
                        coveredStartDate = start,
                        coveredEndDate = end,
                        settings = (current.draftSettings ?: current.settings).copy(
                            currencyCode = current.property?.currencyCode ?: "PHP",
                        ),
                    )
                }
                mutableState.update {
                    it.copy(
                        isSaving = false,
                        message = "Draft saved on this device and queued for sync.",
                        errorMessage = null,
                    )
                }
            } catch (exception: CancellationException) {
                throw exception
            } catch (exception: Exception) {
                showError(exception.message ?: "Invoice draft could not be saved.")
            }
        }
    }

    fun saveSettings() {
        val current = state.value
        viewModelScope.launch {
            setSaving(true)
            try {
                repository.saveSettings(
                    userId,
                    propertyId,
                    current.settings.copy(currencyCode = current.property?.currencyCode ?: "PHP"),
                )
                mutableState.update {
                    it.copy(
                        isSaving = false,
                        message = "Property invoice defaults saved locally and queued for sync.",
                        errorMessage = null,
                    )
                }
            } catch (exception: CancellationException) {
                throw exception
            } catch (exception: Exception) {
                showError(exception.message ?: "Invoice settings could not be saved.")
            }
        }
    }

    fun uploadAsset(assetType: String, mimeType: String, bytes: ByteArray) {
        viewModelScope.launch {
            setSaving(true)
            try {
                val id = repository.uploadAsset(userId, propertyId, assetType, mimeType, bytes)
                val settings = if (assetType == "logo") {
                    state.value.settings.copy(logoAssetId = id)
                } else {
                    state.value.settings.copy(signatureAssetId = id)
                }
                mutableState.update { it.copy(settings = settings, isSaving = false) }
                repository.saveSettings(
                    userId,
                    propertyId,
                    settings.copy(currencyCode = state.value.property?.currencyCode ?: "PHP"),
                )
                mutableState.update { it.copy(message = "$assetType uploaded to the private property folder.") }
            } catch (exception: CancellationException) {
                throw exception
            } catch (exception: Exception) {
                showError(exception.message ?: "Invoice image could not be uploaded.")
            }
        }
    }

    fun issue(invoice: Invoice) {
        viewModelScope.launch {
            setSaving(true)
            try {
                val issued = repository.issue(userId, invoice.id)
                mutableState.update {
                    it.copy(
                        isSaving = false,
                        message = "Issued ${issued.invoiceNumber}.",
                        errorMessage = null,
                    )
                }
            } catch (exception: CancellationException) {
                throw exception
            } catch (exception: Exception) {
                showError(exception.message ?: "Invoice could not be issued.")
            }
        }
    }

    fun updateVoidReason(value: String) {
        mutableState.update { it.copy(voidReason = value) }
    }

    fun void(invoice: Invoice, replacementInvoiceId: String?) {
        val reason = state.value.voidReason.trim()
        if (reason.isBlank()) return showError("Enter a reason to void this invoice.")
        viewModelScope.launch {
            setSaving(true)
            try {
                repository.void(userId, invoice.id, reason, replacementInvoiceId)
                mutableState.update {
                    it.copy(isSaving = false, message = "${invoice.invoiceNumber} voided; its number is retained.")
                }
            } catch (exception: CancellationException) {
                throw exception
            } catch (exception: Exception) {
                showError(exception.message ?: "Invoice could not be voided.")
            }
        }
    }

    fun createPreview(invoice: Invoice, cacheDirectory: File) {
        viewModelScope.launch {
            setSaving(true)
            try {
                var logoBytes: ByteArray? = null
                var signatureBytes: ByteArray? = null
                var brandingUnavailable = false
                invoice.settings.logoAssetId?.let { assetId ->
                    try {
                        logoBytes = repository.downloadAsset(userId, propertyId, assetId).bytes
                    } catch (exception: IOException) {
                        brandingUnavailable = true
                    }
                }
                invoice.settings.signatureAssetId?.let { assetId ->
                    try {
                        signatureBytes = repository.downloadAsset(userId, propertyId, assetId).bytes
                    } catch (exception: IOException) {
                        brandingUnavailable = true
                    }
                }
                val tenantName = state.value.tenants.firstOrNull { it.id == invoice.tenantId }?.displayName
                    ?: "Tenant"
                val file = pdfRenderer.render(
                    cacheDirectory,
                    invoice,
                    state.value.property?.name ?: "Property",
                    tenantName,
                    logoBytes,
                    signatureBytes,
                )
                val bitmap = pdfRenderer.preview(file)
                mutableState.update {
                    it.copy(
                        isSaving = false,
                        selectedInvoiceId = invoice.id,
                        previewPath = file.absolutePath,
                        previewBitmap = bitmap,
                        message = if (brandingUnavailable) {
                            "Preview is offline; unavailable logo or signature was omitted."
                        } else {
                            "PDF preview ready."
                        },
                        errorMessage = null,
                    )
                }
            } catch (exception: CancellationException) {
                throw exception
            } catch (exception: Exception) {
                showError(exception.message ?: "Invoice PDF preview could not be generated.")
            }
        }
    }

    private fun observeCharges(tenantId: String) {
        chargeJob?.cancel()
        chargeJob = viewModelScope.launch {
            repository.observeInvoiceCharges(propertyId, tenancyId, tenantId).collect { charges ->
                mutableState.update { current ->
                    current.copy(
                        charges = charges,
                        selectedChargeIds = current.selectedChargeIds.intersect(charges.map { it.chargeId }.toSet()),
                    )
                }
            }
        }
    }

    private fun parseDate(value: String, label: String): LocalDate? = try {
        LocalDate.parse(value)
    } catch (_: DateTimeParseException) {
        showError("$label must use YYYY-MM-DD.")
        null
    }

    private fun today(): String = state.value.property?.let {
        LocalDate.now(ZoneId.of(it.timeZoneId)).toString()
    } ?: LocalDate.now().toString()

    private fun setSaving(value: Boolean) {
        mutableState.update { it.copy(isSaving = value, errorMessage = null) }
    }

    private fun showError(message: String) {
        mutableState.update { it.copy(isSaving = false, errorMessage = message) }
    }
}
