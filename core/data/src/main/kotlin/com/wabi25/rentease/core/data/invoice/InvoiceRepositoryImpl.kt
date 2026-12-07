package com.wabi25.rentease.core.data.invoice

import android.util.Base64
import androidx.room.withTransaction
import com.wabi25.rentease.core.database.ChargeEntryDao
import com.wabi25.rentease.core.database.ChargeTenantAllocationDao
import com.wabi25.rentease.core.database.InvoiceDao
import com.wabi25.rentease.core.database.InvoiceEntity
import com.wabi25.rentease.core.database.InvoiceAssetDao
import com.wabi25.rentease.core.database.InvoiceAssetEntity
import com.wabi25.rentease.core.database.InvoiceLineDao
import com.wabi25.rentease.core.database.InvoiceLineEntity
import com.wabi25.rentease.core.database.InvoiceSettingsDao
import com.wabi25.rentease.core.database.InvoiceSettingsEntity
import com.wabi25.rentease.core.database.InvoiceSyncCursorEntity
import com.wabi25.rentease.core.database.PropertyDao
import com.wabi25.rentease.core.database.PropertyMemberDao
import com.wabi25.rentease.core.database.RentEaseDatabase
import com.wabi25.rentease.core.database.SyncOutboxDao
import com.wabi25.rentease.core.database.SyncOutboxEntity
import com.wabi25.rentease.core.database.TenancyDao
import com.wabi25.rentease.core.database.TenantDao
import com.wabi25.rentease.core.domain.auth.GoogleIdentityTokenProvider
import com.wabi25.rentease.core.domain.backend.BackendRepository
import com.wabi25.rentease.core.domain.backend.BackendRequest
import com.wabi25.rentease.core.domain.backend.BackendRequestException
import com.wabi25.rentease.core.domain.invoice.InvoiceImmutableException
import com.wabi25.rentease.core.domain.invoice.InvoiceIssuanceException
import com.wabi25.rentease.core.domain.invoice.InvoiceNotFoundException
import com.wabi25.rentease.core.domain.invoice.InvoiceRepository
import com.wabi25.rentease.core.domain.invoice.InvoiceTotals
import com.wabi25.rentease.core.sync.property.PropertySyncScheduler
import com.wabi25.rentease.core.model.ChargeStatus
import com.wabi25.rentease.core.model.Invoice
import com.wabi25.rentease.core.model.InvoiceChargeOption
import com.wabi25.rentease.core.model.InvoiceCurrencyDisplay
import com.wabi25.rentease.core.model.InvoiceLine
import com.wabi25.rentease.core.model.InvoicePaperSize
import com.wabi25.rentease.core.model.InvoiceSettings
import com.wabi25.rentease.core.model.InvoiceStatus
import com.wabi25.rentease.core.model.InvoiceTemplate
import java.io.IOException
import java.time.LocalDate
import java.time.ZoneId
import java.util.UUID
import javax.inject.Inject
import javax.inject.Singleton
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.flatMapLatest
import kotlinx.coroutines.flow.flow
import kotlinx.coroutines.flow.flowOf
import kotlinx.coroutines.flow.map
import org.json.JSONArray
import org.json.JSONObject

@Singleton
class InvoiceRepositoryImpl @Inject constructor(
    private val database: RentEaseDatabase,
    private val invoiceDao: InvoiceDao,
    private val invoiceLineDao: InvoiceLineDao,
    private val assetDao: InvoiceAssetDao,
    private val settingsDao: InvoiceSettingsDao,
    private val propertyDao: PropertyDao,
    private val memberDao: PropertyMemberDao,
    private val tenancyDao: TenancyDao,
    private val tenantDao: TenantDao,
    private val chargeDao: ChargeEntryDao,
    private val allocationDao: ChargeTenantAllocationDao,
    private val outboxDao: SyncOutboxDao,
    private val backendRepository: BackendRepository,
    private val tokenProvider: GoogleIdentityTokenProvider,
    private val syncScheduler: PropertySyncScheduler,
) : InvoiceRepository {
    @OptIn(ExperimentalCoroutinesApi::class)
    override fun observeInvoices(propertyId: String, tenancyId: String): Flow<List<Invoice>> =
        invoiceDao.observeForTenancy(propertyId, tenancyId).flatMapLatest { invoices ->
            if (invoices.isEmpty()) {
                flowOf(emptyList())
            } else {
                combine(invoices.map { invoiceLineDao.observeForInvoice(it.id) }) { lineLists ->
                    invoices.mapIndexed { index, invoice ->
                        invoice.toModel(lineLists[index])
                    }
                }
            }
        }

    override fun observeInvoiceCharges(
        propertyId: String,
        tenancyId: String,
        tenantId: String,
    ): Flow<List<InvoiceChargeOption>> = combine(
        chargeDao.observeForProperty(propertyId),
        allocationDao.observeForProperty(propertyId),
    ) { charges, allocations ->
        val chargesById = charges.associateBy { it.id }
        allocations.mapNotNull { allocation ->
            val charge = chargesById[allocation.chargeId] ?: return@mapNotNull null
            if (charge.tenancyId != tenancyId || allocation.tenantId != tenantId) {
                return@mapNotNull null
            }
            InvoiceChargeOption(
                chargeId = charge.id,
                tenantId = tenantId,
                description = charge.description,
                amountMinor = allocation.amountMinor,
                dueDate = LocalDate.parse(charge.dueDate),
                periodStartDate = charge.periodStartDate?.let(LocalDate::parse),
                periodEndDate = charge.periodEndDate?.let(LocalDate::parse),
                status = ChargeStatus.valueOf(charge.status),
            )
        }.sortedBy(InvoiceChargeOption::dueDate)
    }

    @OptIn(ExperimentalCoroutinesApi::class)
    override fun observeSettings(propertyId: String): Flow<InvoiceSettings> = flow {
        val currencyCode = propertyDao.getById(propertyId)?.currencyCode ?: "PHP"
        emit(currencyCode)
    }.flatMapLatest { currencyCode ->
        settingsDao.observe(propertyId).map { entity ->
            entity?.settingsJson?.let(::parseSettings) ?: InvoiceSettings(currencyCode = currencyCode)
        }
    }

    override suspend fun createDraft(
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
    ): Invoice {
        requireManager(actorUserId, propertyId)
        require(dueDate >= issueDate) { "Invoice due date cannot precede its issue date." }
        require(coveredEndDate >= coveredStartDate) { "Invoice coverage dates are invalid." }
        val tenancy = tenancyDao.getById(tenancyId)
            ?: throw InvoiceNotFoundException()
        require(tenancy.propertyId == propertyId) { "Tenancy belongs to another property." }
        require(tenantDao.getById(tenantId)?.propertyId == propertyId) {
            "Tenant belongs to another property."
        }
        val lines = makeLines(propertyId, tenancyId, tenantId, chargeIds)
        val now = System.currentTimeMillis()
        val invoice = InvoiceEntity(
            id = UUID.randomUUID().toString(),
            propertyId = propertyId,
            tenancyId = tenancyId,
            tenantId = tenantId,
            invoiceNumber = null,
            status = InvoiceStatus.DRAFT.name,
            issueDate = issueDate.toString(),
            dueDate = dueDate.toString(),
            coveredStartDate = coveredStartDate.toString(),
            coveredEndDate = coveredEndDate.toString(),
            totalAmountMinor = InvoiceTotals.total(lines.map { it.toModel() }),
            settingsJson = settings.toJson().toString(),
            voidReason = null,
            replacementInvoiceId = null,
            generationKey = null,
            createdAtEpochMillis = now,
            updatedAtEpochMillis = now,
            deleted = false,
        )
        val persistedLines = persistDraft(actorUserId, invoice, lines)
        return invoice.toModel(persistedLines)
    }

    override suspend fun updateDraft(
        actorUserId: String,
        invoiceId: String,
        chargeIds: List<String>,
        issueDate: LocalDate,
        dueDate: LocalDate,
        coveredStartDate: LocalDate,
        coveredEndDate: LocalDate,
        settings: InvoiceSettings,
    ): Invoice {
        val existing = invoiceDao.getById(invoiceId) ?: throw InvoiceNotFoundException()
        requireManager(actorUserId, existing.propertyId)
        if (existing.status != InvoiceStatus.DRAFT.name || existing.deleted) {
            throw InvoiceImmutableException()
        }
        require(dueDate >= issueDate) { "Invoice due date cannot precede its issue date." }
        require(coveredEndDate >= coveredStartDate) { "Invoice coverage dates are invalid." }
        val lines = makeLines(existing.propertyId, existing.tenancyId, existing.tenantId, chargeIds)
        val oldLines = invoiceLineDao.getForInvoice(invoiceId).associateBy { it.chargeId to it.tenantId }
        val now = System.currentTimeMillis()
        val retainedLines = lines.map { line ->
            oldLines[line.chargeId to line.tenantId]?.let { line.copy(id = it.id) } ?: line
        }
        val updated = existing.copy(
            issueDate = issueDate.toString(),
            dueDate = dueDate.toString(),
            coveredStartDate = coveredStartDate.toString(),
            coveredEndDate = coveredEndDate.toString(),
            totalAmountMinor = InvoiceTotals.total(retainedLines.map { it.toModel() }),
            settingsJson = settings.toJson().toString(),
            updatedAtEpochMillis = now,
        )
        val persistedLines = persistDraft(actorUserId, updated, retainedLines)
        return updated.toModel(persistedLines)
    }

    override suspend fun saveSettings(
        actorUserId: String,
        propertyId: String,
        settings: InvoiceSettings,
    ) {
        requireManager(actorUserId, propertyId)
        val now = System.currentTimeMillis()
        val resourcePath = "properties/$propertyId/invoiceSettings/current"
        database.withTransaction {
            settingsDao.upsert(InvoiceSettingsEntity(propertyId, settings.toJson().toString(), now))
            outboxDao.enqueue(
                SyncOutboxEntity(
                    ownerUserId = actorUserId,
                    resourcePath = resourcePath,
                    payloadJson = JSONObject().put("settings", settings.toJson()).toString(),
                    createdAtEpochMillis = now,
                ),
            )
        }
        syncScheduler.enqueue(actorUserId)
    }

    override suspend fun uploadAsset(
        actorUserId: String,
        propertyId: String,
        assetType: String,
        mimeType: String,
        bytes: ByteArray,
    ): String {
        requireManager(actorUserId, propertyId)
        require(assetType in setOf("logo", "signature")) { "Asset must be a logo or signature." }
        require(mimeType in setOf("image/png", "image/jpeg")) { "Only PNG and JPEG assets are supported." }
        require(bytes.isNotEmpty() && bytes.size <= MAX_ASSET_BYTES) { "Invoice image must be under 1 MiB." }
        val response = executeMutation(
            actorUserId = actorUserId,
            propertyId = propertyId,
            endpoint = "saveInvoiceAsset",
            payload = JSONObject()
                .put("assetType", assetType)
                .put("mimeType", mimeType)
                .put("base64Data", Base64.encodeToString(bytes, Base64.NO_WRAP)),
        )
        val data = response.getJSONObject("data")
        val assetId = data.getString("assetId")
        assetDao.upsert(InvoiceAssetEntity(propertyId, assetId, mimeType, bytes))
        return assetId
    }

    override suspend fun downloadAsset(
        actorUserId: String,
        propertyId: String,
        assetId: String,
    ): com.wabi25.rentease.core.domain.invoice.InvoiceAsset {
        requireManagerOrViewer(actorUserId, propertyId)
        assetDao.get(propertyId, assetId)?.let {
            return com.wabi25.rentease.core.domain.invoice.InvoiceAsset(it.mimeType, it.bytes)
        }
        val idToken = tokenProvider.requestAuthorizedToken(actorUserId)
            ?: throw IOException("Sign in again before loading invoice assets.")
        val response = backendRepository.execute(
            BackendRequest(
                endpoint = "getInvoiceAsset",
                idToken = idToken,
                actorId = actorUserId,
                propertyId = propertyId,
                payloadJson = JSONObject().put("assetId", assetId).toString(),
            ),
        )
        requireBackendSuccess(response, "Invoice asset could not be loaded.")
        val data = responseData(response).getJSONObject("data")
        val bytes = Base64.decode(data.getString("base64Data"), Base64.DEFAULT)
        require(bytes.isNotEmpty() && bytes.size <= MAX_ASSET_BYTES) {
            "Invoice asset is invalid or too large."
        }
        val asset = com.wabi25.rentease.core.domain.invoice.InvoiceAsset(
            mimeType = data.getString("mimeType"),
            bytes = bytes,
        )
        assetDao.upsert(InvoiceAssetEntity(propertyId, assetId, asset.mimeType, bytes))
        return asset
    }

    override suspend fun issue(actorUserId: String, invoiceId: String): Invoice {
        val invoice = invoiceDao.getById(invoiceId) ?: throw InvoiceNotFoundException()
        requireManager(actorUserId, invoice.propertyId)
        if (invoice.status == InvoiceStatus.ISSUED.name) {
            return invoice.toModel(invoiceLineDao.getForInvoice(invoiceId))
        }
        if (invoice.status != InvoiceStatus.DRAFT.name || invoice.deleted) {
            throw InvoiceIssuanceException("Only an active invoice draft can be issued.")
        }
        val lines = invoiceLineDao.getForInvoice(invoiceId).filterNot(InvoiceLineEntity::deleted)
        if (lines.isEmpty()) throw InvoiceIssuanceException("Add at least one charge before issuing.")
        val idToken = tokenProvider.requestAuthorizedToken(actorUserId)
            ?: throw IOException("Sign in again before issuing this invoice.")
        val draftPayload = draftPayload(invoice, lines)
        val draftSync = backendRepository.execute(
            BackendRequest(
                endpoint = "saveInvoiceDraft",
                idToken = idToken,
                actorId = actorUserId,
                propertyId = invoice.propertyId,
                payloadJson = draftPayload.toString(),
                clientRequestId = UUID.randomUUID().toString(),
                mutating = true,
            ),
        )
        requireBackendSuccess(draftSync, "Invoice draft could not be synchronized.")
        val response = backendRepository.execute(
            BackendRequest(
                endpoint = "issueInvoice",
                idToken = idToken,
                actorId = actorUserId,
                propertyId = invoice.propertyId,
                payloadJson = JSONObject().put("invoiceId", invoiceId).toString(),
                clientRequestId = UUID.randomUUID().toString(),
                mutating = true,
            ),
        )
        requireBackendSuccess(response, "Invoice could not be issued.")
        val serverInvoice = responseData(response).getJSONObject("data")
        val updated = invoice.copy(
            invoiceNumber = serverInvoice.optString("invoiceNumber").takeIf(String::isNotBlank),
            status = serverInvoice.getString("status"),
            totalAmountMinor = serverInvoice.getLong("totalAmountMinor"),
            updatedAtEpochMillis = serverInvoice.optLong("updatedAtEpochMillis", System.currentTimeMillis()),
        )
        database.withTransaction {
            invoiceDao.upsert(updated)
            outboxDao.deleteForResource(invoicePath(invoice))
        }
        syncScheduler.enqueue(actorUserId)
        return updated.toModel(lines)
    }

    override suspend fun void(
        actorUserId: String,
        invoiceId: String,
        reason: String,
        replacementInvoiceId: String?,
    ): Invoice {
        val invoice = invoiceDao.getById(invoiceId) ?: throw InvoiceNotFoundException()
        requireManager(actorUserId, invoice.propertyId)
        require(reason.isNotBlank()) { "A reason is required to void an invoice." }
        if (replacementInvoiceId != null) {
            val replacement = invoiceDao.getById(replacementInvoiceId) ?: throw InvoiceNotFoundException()
            require(
                replacement.propertyId == invoice.propertyId &&
                    replacement.tenancyId == invoice.tenancyId &&
                    replacement.tenantId == invoice.tenantId &&
                    replacement.status == InvoiceStatus.DRAFT.name &&
                    !replacement.deleted,
            ) { "Replacement must be a draft for the same tenant and tenancy." }
            val replacementLines = invoiceLineDao.getForInvoice(replacement.id)
                .filterNot(InvoiceLineEntity::deleted)
            require(replacementLines.isNotEmpty()) { "Replacement draft needs at least one charge line." }
            executeMutation(
                actorUserId = actorUserId,
                propertyId = invoice.propertyId,
                endpoint = "saveInvoiceDraft",
                payload = draftPayload(replacement, replacementLines),
            )
        }
        val payload = JSONObject()
            .put("invoiceId", invoiceId)
            .put("reason", reason.trim())
        replacementInvoiceId?.let { payload.put("replacementInvoiceId", it) }
        val response = executeMutation(
            actorUserId = actorUserId,
            propertyId = invoice.propertyId,
            endpoint = "voidInvoice",
            payload = payload,
        )
        val data = response.getJSONObject("data")
        val updated = invoice.copy(
            status = data.getString("status"),
            voidReason = data.optString("voidReason").takeIf(String::isNotBlank),
            replacementInvoiceId = data.optString("replacementInvoiceId").takeIf(String::isNotBlank),
            updatedAtEpochMillis = data.optLong("updatedAtEpochMillis", System.currentTimeMillis()),
        )
        invoiceDao.upsert(updated)
        return updated.toModel(invoiceLineDao.getForInvoice(invoiceId))
    }

    override suspend fun generateUpcomingDrafts(actorUserId: String, leadDays: Long): Int {
        require(leadDays in 0..31) { "Invoice lead time must be between zero and 31 days." }
        var created = 0
        propertyDao.getAllForUser(actorUserId)
            .filter { it.archivedAtEpochMillis == null }
            .forEach { property ->
                val role = memberDao.get(property.id, actorUserId)?.role
                if (role !in MANAGER_ROLES) return@forEach
                val today = LocalDate.now(ZoneId.of(property.timeZoneId))
                val latestDate = today.plusDays(leadDays)
                val charges = chargeDao.getForProperty(property.id)
                    .filter { it.status == ChargeStatus.DRAFT.name && it.dueDate in today.toString()..latestDate.toString() }
                val allocations = allocationDao.getForProperty(property.id)
                val activeLines = invoiceLineDao.getActiveForProperty(property.id)
                val activeInvoices = invoiceDao.getAllForProperty(property.id)
                    .filter { it.status != InvoiceStatus.VOID.name && !it.deleted }
                val activeInvoiceIds = activeInvoices.mapTo(mutableSetOf(), InvoiceEntity::id)
                val allocated = activeLines.filter { it.invoiceId in activeInvoiceIds }
                    .mapTo(mutableSetOf()) { it.chargeId to it.tenantId }
                val existingKeys = invoiceDao.getAllForProperty(property.id)
                    .mapNotNullTo(mutableSetOf()) { it.generationKey }
                val chargesById = charges.associateBy { it.id }
                val dueGroups = allocations.mapNotNull { allocation ->
                    val charge = chargesById[allocation.chargeId] ?: return@mapNotNull null
                    if ((charge.id to allocation.tenantId) in allocated) return@mapNotNull null
                    Triple(charge.tenancyId, allocation.tenantId, charge.dueDate)
                }.distinct()
                    .groupBy { Triple(it.first, it.second, it.third) }

                dueGroups.forEach { (group, _) ->
                    val (tenancyId, tenantId, dueDateText) = group
                    val generationKey = "auto:$tenancyId:$tenantId:$dueDateText"
                    if (generationKey in existingKeys) return@forEach
                    val groupLines = allocations.filter { allocation ->
                        val charge = chargesById[allocation.chargeId] ?: return@filter false
                        charge.tenancyId == tenancyId && charge.dueDate == dueDateText &&
                            allocation.tenantId == tenantId &&
                            (charge.id to allocation.tenantId) !in allocated
                    }
                    if (groupLines.isEmpty()) return@forEach
                    val groupCharges = groupLines.mapNotNull { chargesById[it.chargeId] }
                    if (tenancyDao.getById(tenancyId) == null) return@forEach
                    val start = groupCharges.mapNotNull { it.periodStartDate }.minOrNull()
                        ?: groupCharges.minOf { it.dueDate }
                    val end = groupCharges.mapNotNull { it.periodEndDate }.maxOrNull()
                        ?: groupCharges.maxOf { it.dueDate }
                    val now = System.currentTimeMillis()
                    val settings = settingsDao.get(property.id)?.settingsJson
                        ?: InvoiceSettings(currencyCode = property.currencyCode).toJson().toString()
                    val invoice = InvoiceEntity(
                        id = UUID.nameUUIDFromBytes(generationKey.toByteArray()).toString(),
                        propertyId = property.id,
                        tenancyId = tenancyId,
                        tenantId = tenantId,
                        invoiceNumber = null,
                        status = InvoiceStatus.DRAFT.name,
                        issueDate = today.toString(),
                        dueDate = dueDateText,
                        coveredStartDate = start,
                        coveredEndDate = end,
                        totalAmountMinor = groupLines.fold(0L) { total, line ->
                            Math.addExact(total, line.amountMinor)
                        },
                        settingsJson = settings,
                        voidReason = null,
                        replacementInvoiceId = null,
                        generationKey = generationKey,
                        createdAtEpochMillis = now,
                        updatedAtEpochMillis = now,
                        deleted = false,
                    )
                    val lines = groupLines.map { allocation ->
                        val charge = chargesById.getValue(allocation.chargeId)
                        InvoiceLineEntity(
                            id = UUID.nameUUIDFromBytes(
                                "$generationKey:${charge.id}".toByteArray(),
                            ).toString(),
                            invoiceId = invoice.id,
                            chargeId = charge.id,
                            tenantId = tenantId,
                            amountMinor = allocation.amountMinor,
                            description = charge.description,
                            updatedAtEpochMillis = now,
                            deleted = false,
                        )
                    }
                    database.withTransaction {
                        if (invoiceDao.getByGenerationKey(generationKey) == null) {
                            invoiceDao.upsert(invoice)
                            invoiceLineDao.upsertAll(lines)
                            outboxDao.enqueue(
                                SyncOutboxEntity(
                                    ownerUserId = actorUserId,
                                    resourcePath = invoicePath(invoice),
                                    payloadJson = draftPayload(invoice, lines).toString(),
                                    createdAtEpochMillis = now,
                                ),
                            )
                            created++
                        }
                    }
                }
            }
        if (created > 0) syncScheduler.enqueue(actorUserId)
        return created
    }

    private suspend fun makeLines(
        propertyId: String,
        tenancyId: String,
        tenantId: String,
        chargeIds: List<String>,
    ): List<InvoiceLineEntity> {
        val uniqueIds = chargeIds.distinct()
        require(uniqueIds.size == chargeIds.size) { "A charge can appear only once per invoice." }
        val now = System.currentTimeMillis()
        val result = uniqueIds.map { chargeId ->
            val charge = chargeDao.getById(chargeId)
                ?: throw InvoiceIssuanceException("A selected charge was not found.")
            require(charge.propertyId == propertyId && charge.tenancyId == tenancyId) {
                "A selected charge belongs to another tenancy."
            }
            val allocation = allocationDao.getForCharge(chargeId)
                .singleOrNull { it.tenantId == tenantId }
                ?: throw InvoiceIssuanceException("A selected charge has no allocation for this tenant.")
            InvoiceLineEntity(
                id = UUID.randomUUID().toString(),
                invoiceId = "",
                chargeId = chargeId,
                tenantId = tenantId,
                amountMinor = allocation.amountMinor,
                description = charge.description,
                updatedAtEpochMillis = now,
                deleted = false,
            )
        }
        return result
    }

    private suspend fun persistDraft(
        actorUserId: String,
        invoice: InvoiceEntity,
        lines: List<InvoiceLineEntity>,
    ): List<InvoiceLineEntity> {
        val updatedLines = lines.map { it.copy(invoiceId = invoice.id) }
        val resourcePath = invoicePath(invoice)
        val now = System.currentTimeMillis()
        lateinit var persistedLines: List<InvoiceLineEntity>
        database.withTransaction {
            invoiceDao.upsert(invoice)
            val oldLines = invoiceLineDao.getForInvoice(invoice.id).associateBy { it.chargeId to it.tenantId }
            persistedLines = updatedLines.map { current ->
                    oldLines[current.chargeId to current.tenantId]?.let { current.copy(id = it.id) } ?: current
                }
            val retained = persistedLines.mapTo(mutableSetOf()) { it.chargeId to it.tenantId }
            val removed = oldLines.values
                .filter { (it.chargeId to it.tenantId) !in retained && !it.deleted }
                .map { it.copy(deleted = true, updatedAtEpochMillis = now) }
            invoiceLineDao.upsertAll(persistedLines + removed)
            outboxDao.enqueue(
                SyncOutboxEntity(
                    ownerUserId = actorUserId,
                    resourcePath = resourcePath,
                    payloadJson = draftPayload(invoice, updatedLines).toString(),
                    createdAtEpochMillis = now,
                ),
            )
        }
        syncScheduler.enqueue(actorUserId)
        return persistedLines
    }

    private suspend fun requireManager(actorUserId: String, propertyId: String) {
        require(actorUserId.isNotBlank()) { "A signed-in manager is required." }
        val role = memberDao.get(propertyId, actorUserId)?.role
        require(role in MANAGER_ROLES) { "Invoice access requires an owner or admin role." }
    }

    private suspend fun requireManagerOrViewer(actorUserId: String, propertyId: String) {
        require(actorUserId.isNotBlank()) { "A signed-in property member is required." }
        val role = memberDao.get(propertyId, actorUserId)?.role
        require(role in setOf("OWNER", "ADMIN", "VIEWER")) {
            "Invoice access requires an owner, admin, or viewer role."
        }
    }

    private suspend fun executeMutation(
        actorUserId: String,
        propertyId: String,
        endpoint: String,
        payload: JSONObject,
    ): JSONObject {
        val idToken = tokenProvider.requestAuthorizedToken(actorUserId)
            ?: throw IOException("Sign in again before changing invoice data.")
        val response = backendRepository.execute(
            BackendRequest(
                endpoint = endpoint,
                idToken = idToken,
                actorId = actorUserId,
                propertyId = propertyId,
                payloadJson = payload.toString(),
                clientRequestId = UUID.randomUUID().toString(),
                mutating = true,
            ),
        )
        requireBackendSuccess(response, "Invoice request was rejected.")
        return responseData(response)
    }

    private fun requireBackendSuccess(response: com.wabi25.rentease.core.domain.backend.BackendResponse, message: String) {
        if (!response.ok) {
            val code = response.errorCode ?: "HTTP_${response.httpStatus}"
            val detail = runCatching {
                JSONObject(response.responseJson).getJSONObject("error").optString("message")
            }.getOrNull().orEmpty()
            throw BackendRequestException(code, response.httpStatus, detail.ifBlank { message })
        }
    }

    private fun responseData(response: com.wabi25.rentease.core.domain.backend.BackendResponse): JSONObject =
        JSONObject(response.responseJson)

    private fun draftPayload(invoice: InvoiceEntity, lines: List<InvoiceLineEntity>): JSONObject {
        val settings = JSONObject(invoice.settingsJson)
        val invoiceJson = JSONObject()
            .put("id", invoice.id)
            .put("propertyId", invoice.propertyId)
            .put("tenancyId", invoice.tenancyId)
            .put("tenantId", invoice.tenantId)
            .put("status", InvoiceStatus.DRAFT.name)
            .put("issueDate", invoice.issueDate)
            .put("dueDate", invoice.dueDate)
            .put("coveredStartDate", invoice.coveredStartDate)
            .put("coveredEndDate", invoice.coveredEndDate)
            .put("settings", settings)
        invoice.generationKey?.let { invoiceJson.put("generationKey", it) }
        if (invoice.deleted) invoiceJson.put("deleted", true)
        val lineArray = JSONArray()
        lines.filterNot(InvoiceLineEntity::deleted).forEach { line ->
            lineArray.put(
                JSONObject()
                    .put("chargeId", line.chargeId)
                    .put("tenantId", line.tenantId)
                    .put("amountMinor", line.amountMinor),
            )
        }
        return JSONObject().put("invoice", invoiceJson).put("lines", lineArray)
    }

    private fun invoicePath(invoice: InvoiceEntity) =
        "properties/${invoice.propertyId}/invoices/${invoice.id}"

    private fun InvoiceEntity.toModel(lines: List<InvoiceLineEntity> = emptyList()): Invoice =
        Invoice(
            id = id,
            propertyId = propertyId,
            tenancyId = tenancyId,
            tenantId = tenantId,
            invoiceNumber = invoiceNumber,
            status = InvoiceStatus.valueOf(status),
            issueDate = LocalDate.parse(issueDate),
            dueDate = LocalDate.parse(dueDate),
            coveredStartDate = LocalDate.parse(coveredStartDate),
            coveredEndDate = LocalDate.parse(coveredEndDate),
            totalAmountMinor = totalAmountMinor,
            settings = parseSettings(settingsJson),
            voidReason = voidReason,
            replacementInvoiceId = replacementInvoiceId,
            generationKey = generationKey,
            createdAtEpochMillis = createdAtEpochMillis,
            updatedAtEpochMillis = updatedAtEpochMillis,
            deleted = deleted,
            lines = lines.map { it.toModel() },
        )

    private fun InvoiceLineEntity.toModel() = InvoiceLine(
        id = id,
        invoiceId = invoiceId,
        chargeId = chargeId,
        tenantId = tenantId,
        amountMinor = amountMinor,
        description = description,
        deleted = deleted,
    )

    private fun InvoiceSettings.toJson() = JSONObject()
        .put("template", template.name)
        .put("accentColor", accentColor)
        .put("currencyDisplay", currencyDisplay.name)
        .put("currencyCode", currencyCode)
        .put("contactName", contactName)
        .put("contactEmail", contactEmail)
        .put("contactPhone", contactPhone)
        .put("paymentInstructions", paymentInstructions)
        .put("qrText", qrText)
        .put("footer", footer)
        .put("paperSize", paperSize.name)
        .put("logoAssetId", logoAssetId)
        .put("signatureAssetId", signatureAssetId)

    private fun parseSettings(json: String): InvoiceSettings {
        val value = JSONObject(json)
        return InvoiceSettings(
            template = InvoiceTemplate.valueOf(value.getString("template")),
            accentColor = value.getString("accentColor"),
            currencyDisplay = InvoiceCurrencyDisplay.valueOf(value.getString("currencyDisplay")),
            currencyCode = value.getString("currencyCode"),
            contactName = value.optString("contactName"),
            contactEmail = value.optString("contactEmail"),
            contactPhone = value.optString("contactPhone"),
            paymentInstructions = value.optString("paymentInstructions"),
            qrText = value.optString("qrText"),
            footer = value.optString("footer"),
            paperSize = InvoicePaperSize.valueOf(value.getString("paperSize")),
            logoAssetId = value.optString("logoAssetId").takeIf(String::isNotBlank),
            signatureAssetId = value.optString("signatureAssetId").takeIf(String::isNotBlank),
        )
    }

    private companion object {
        const val MAX_ASSET_BYTES = 1024 * 1024
        val MANAGER_ROLES = setOf("OWNER", "ADMIN")
    }
}
