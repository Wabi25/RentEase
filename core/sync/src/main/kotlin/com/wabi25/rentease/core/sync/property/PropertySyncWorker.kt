package com.wabi25.rentease.core.sync.property

import android.content.Context
import android.util.Log
import androidx.hilt.work.HiltWorker
import androidx.room.withTransaction
import androidx.work.CoroutineWorker
import androidx.work.WorkerParameters
import com.wabi25.rentease.core.database.PropertyDao
import com.wabi25.rentease.core.database.PropertyEntity
import com.wabi25.rentease.core.database.PropertyMemberDao
import com.wabi25.rentease.core.database.PropertyMemberEntity
import com.wabi25.rentease.core.database.RentalUnitDao
import com.wabi25.rentease.core.database.RentalUnitEntity
import com.wabi25.rentease.core.database.RentEaseDatabase
import com.wabi25.rentease.core.database.TenantDao
import com.wabi25.rentease.core.database.TenantEntity
import com.wabi25.rentease.core.database.TenancyDao
import com.wabi25.rentease.core.database.TenancyEntity
import com.wabi25.rentease.core.database.TenancyTenantLinkDao
import com.wabi25.rentease.core.database.TenancyTenantLinkEntity
import com.wabi25.rentease.core.database.TenantRentShareDao
import com.wabi25.rentease.core.database.TenantRentShareVersionEntity
import com.wabi25.rentease.core.database.RentScheduleDao
import com.wabi25.rentease.core.database.RentScheduleVersionEntity
import com.wabi25.rentease.core.database.AdditionalChargeRuleDao
import com.wabi25.rentease.core.database.AdditionalChargeRuleEntity
import com.wabi25.rentease.core.database.ChargeEntryDao
import com.wabi25.rentease.core.database.ChargeEntryEntity
import com.wabi25.rentease.core.database.ChargeTenantAllocationDao
import com.wabi25.rentease.core.database.ChargeTenantAllocationEntity
import com.wabi25.rentease.core.database.InvoiceEntity
import com.wabi25.rentease.core.database.InvoiceLineEntity
import com.wabi25.rentease.core.database.InvoiceSettingsEntity
import com.wabi25.rentease.core.database.InvoiceSyncCursorEntity
import com.wabi25.rentease.core.database.BackendCacheDao
import com.wabi25.rentease.core.database.BackendCacheEntity
import com.wabi25.rentease.core.database.SyncOutboxDao
import com.wabi25.rentease.core.database.SyncOutboxEntity
import com.wabi25.rentease.core.domain.backend.BackendRepository
import com.wabi25.rentease.core.domain.backend.BackendRequest
import com.wabi25.rentease.core.sync.auth.GoogleIdTokenProvider
import dagger.assisted.Assisted
import dagger.assisted.AssistedInject
import java.io.IOException
import kotlinx.coroutines.CancellationException
import org.json.JSONObject
import org.json.JSONArray

@HiltWorker
class PropertySyncWorker @AssistedInject constructor(
    @Assisted appContext: Context,
    @Assisted workerParameters: WorkerParameters,
    private val database: RentEaseDatabase,
    private val propertyDao: PropertyDao,
    private val memberDao: PropertyMemberDao,
    private val rentalUnitDao: RentalUnitDao,
    private val tenantDao: TenantDao,
    private val tenancyDao: TenancyDao,
    private val tenancyTenantLinkDao: TenancyTenantLinkDao,
    private val tenantRentShareDao: TenantRentShareDao,
    private val rentScheduleDao: RentScheduleDao,
    private val additionalChargeRuleDao: AdditionalChargeRuleDao,
    private val chargeEntryDao: ChargeEntryDao,
    private val chargeTenantAllocationDao: ChargeTenantAllocationDao,
    private val outboxDao: SyncOutboxDao,
    private val backendCacheDao: BackendCacheDao,
    private val backendRepository: BackendRepository,
    private val idTokenProvider: GoogleIdTokenProvider,
) : CoroutineWorker(appContext, workerParameters) {
    override suspend fun doWork(): Result {
        val userId = inputData.getString(USER_ID_KEY)
            ?: return Result.failure()
        return try {
            val idToken = idTokenProvider.requestAuthorizedToken(userId)
                ?: return Result.failure()
            val entries = outboxDao.getPendingProperties(userId, MAX_BATCH_SIZE)
            val remoteBefore = fetchProperties(userId, idToken)
            syncProperties(userId, entries, remoteBefore)
            removeProvisionedOwnerOutbox(userId, remoteBefore)

            var changed = false
            entries.forEach { entry ->
                val endpoint = entry.endpoint(remoteBefore)
                    ?: return Result.failure()
                val propertyId = entry.resourcePath.toPropertyId()
                    ?: return Result.failure()
                val response = backendRepository.execute(
                    BackendRequest(
                        endpoint = endpoint,
                        idToken = idToken,
                        actorId = userId,
                        propertyId = propertyId,
                        payloadJson = entry.payloadJson,
                        clientRequestId = entry.clientRequestId,
                        mutating = true,
                    ),
                )
                if (!response.ok) {
                    Log.w(
                        TAG,
                        "Apps Script $endpoint was rejected (${response.errorCode ?: response.httpStatus}).",
                    )
                    return if (response.errorCode in RETRYABLE_CODES || response.httpStatus >= 500) {
                        Result.retry()
                    } else {
                        Result.failure()
                    }
                }
                outboxDao.delete(entry.sequence)
                changed = true
            }

            val remoteProperties = if (changed) fetchProperties(userId, idToken) else remoteBefore
            if (changed) syncProperties(userId, emptyList(), remoteProperties)
            val tenantEntries = outboxDao.getPendingTenantBilling(userId, MAX_BATCH_SIZE)
            tenantEntries.forEach { entry ->
                val propertyId = entry.resourcePath.tenantBillingPropertyId()
                    ?: return Result.failure()
                if (remoteProperties.none { it.entity.id == propertyId }) {
                    Log.w(TAG, "Tenant/billing outbox entry references an unavailable property.")
                    return Result.retry()
                }
                val payload = JSONObject()
                    .put("resourcePath", entry.resourcePath)
                    .put("record", JSONObject(entry.payloadJson))
                val response = backendRepository.execute(
                    BackendRequest(
                        endpoint = "syncTenantBilling",
                        idToken = idToken,
                        actorId = userId,
                        propertyId = propertyId,
                        payloadJson = payload.toString(),
                        clientRequestId = entry.clientRequestId,
                        mutating = true,
                    ),
                )
                if (!response.ok) {
                    Log.w(
                        TAG,
                        "Apps Script syncTenantBilling was rejected (${response.errorCode ?: response.httpStatus}).",
                    )
                    return if (response.errorCode in RETRYABLE_CODES || response.httpStatus >= 500) {
                        Result.retry()
                    } else {
                        Result.failure()
                    }
                }
                outboxDao.delete(entry.sequence)
            }

            val invoiceEntries = outboxDao.getPendingInvoices(userId, MAX_BATCH_SIZE)
            invoiceEntries.forEach { entry ->
                val propertyId = entry.resourcePath.invoicePropertyId()
                    ?: return Result.failure()
                if (remoteProperties.none { it.entity.id == propertyId }) {
                    Log.w(TAG, "Invoice outbox entry references an unavailable property.")
                    return Result.retry()
                }
                val endpoint = entry.resourcePath.invoiceEndpoint()
                    ?: return Result.failure()
                val response = backendRepository.execute(
                    BackendRequest(
                        endpoint = endpoint,
                        idToken = idToken,
                        actorId = userId,
                        propertyId = propertyId,
                        payloadJson = entry.payloadJson,
                        clientRequestId = entry.clientRequestId,
                        mutating = true,
                    ),
                )
                if (!response.ok) {
                    Log.w(
                        TAG,
                        "Apps Script $endpoint was rejected (${response.errorCode ?: response.httpStatus}).",
                    )
                    return if (response.errorCode in RETRYABLE_CODES || response.httpStatus >= 500) {
                        Result.retry()
                    } else {
                        Result.failure()
                    }
                }
                outboxDao.delete(entry.sequence)
            }

            remoteProperties.forEach { property ->
                syncTenantBillingSnapshot(userId, idToken, property.entity.id)
                syncInvoiceRecords(userId, idToken, property.entity.id)
                syncAccessPaymentNotifications(userId, idToken, property.entity.id)
            }
            if (outboxDao.getPendingProperties(userId, 1).isEmpty() &&
                outboxDao.getPendingTenantBilling(userId, 1).isEmpty() &&
                outboxDao.getPendingInvoices(userId, 1).isEmpty()
            ) {
                Result.success()
            } else {
                Result.retry()
            }
        } catch (exception: CancellationException) {
            throw exception
        } catch (exception: IOException) {
            Log.w(TAG, "Apps Script sync is temporarily unavailable.", exception)
            Result.retry()
        } catch (exception: RetryableBackendException) {
            Log.w(TAG, "Apps Script property list is temporarily unavailable.", exception)
            Result.retry()
        } catch (exception: Exception) {
            Log.e(TAG, "Apps Script property sync failed.", exception)
            Result.failure()
        }
    }

    private suspend fun fetchProperties(userId: String, idToken: String): List<RemoteProperty> {
        val response = backendRepository.execute(
            BackendRequest(
                endpoint = "listMyProperties",
                idToken = idToken,
                actorId = userId,
            ),
        )
        if (!response.ok) {
            Log.w(
                TAG,
                "Apps Script listMyProperties was rejected (${response.errorCode ?: response.httpStatus}).",
            )
            if (response.errorCode in RETRYABLE_CODES || response.httpStatus >= 500) {
                throw RetryableBackendException("listMyProperties was temporarily rejected.")
            }
            throw IllegalStateException("Apps Script could not list the signed-in user's properties.")
        }
        val properties = JSONObject(response.responseJson)
            .getJSONObject("data")
            .getJSONArray("properties")
        return (0 until properties.length()).map { index ->
            val property = properties.getJSONObject(index)
            RemoteProperty(
                entity = PropertyEntity(
                    id = property.getString("id"),
                    name = property.getString("name"),
                    street = property.nullableString("street"),
                    city = property.nullableString("city"),
                    region = property.nullableString("region"),
                    postalCode = property.nullableString("postalCode"),
                    currencyCode = property.getString("currencyCode"),
                    timeZoneId = property.getString("timeZoneId"),
                    archivedAtEpochMillis = property.nullableLong("archivedAtEpochMillis"),
                    createdAtEpochMillis = property.optLong("createdAtEpochMillis"),
                    updatedAtEpochMillis = property.optLong("updatedAtEpochMillis"),
                ),
                role = property.getString("role").uppercase(),
            )
        }
    }

    private suspend fun syncProperties(
        userId: String,
        pending: List<SyncOutboxEntity>,
        remote: List<RemoteProperty>,
    ) {
        val pendingCreates = pending
            .filter { it.payloadJson.operationOrNull() == "createProperty" }
            .mapNotNull { it.resourcePath.toPropertyId() }
            .toSet()
        database.withTransaction {
            val preserved = memberDao.getForUser(userId)
                .filter { it.propertyId in pendingCreates }
            propertyDao.upsertAll(remote.map(RemoteProperty::entity))
            memberDao.deleteForUser(userId)
            memberDao.upsertAll(
                (remote.map { item ->
                    PropertyMemberEntity(
                        propertyId = item.entity.id,
                        userId = userId,
                        role = item.role,
                        createdAtEpochMillis = item.entity.createdAtEpochMillis,
                    )
                } + preserved).distinctBy { it.propertyId to it.userId },
            )
        }
    }

    private suspend fun syncTenantBillingSnapshot(
        userId: String,
        idToken: String,
        propertyId: String,
    ) {
        val response = backendRepository.execute(
            BackendRequest(
                endpoint = "listTenantBillingRecords",
                idToken = idToken,
                actorId = userId,
                propertyId = propertyId,
            ),
        )
        if (!response.ok) {
            Log.w(
                TAG,
                "Apps Script listTenantBillingRecords was rejected (${response.errorCode ?: response.httpStatus}).",
            )
            if (response.errorCode in RETRYABLE_CODES || response.httpStatus >= 500) {
                throw RetryableBackendException("Tenant/billing snapshot was temporarily rejected.")
            }
            throw IllegalStateException("Apps Script could not load tenant/billing records.")
        }

        val records = JSONObject(response.responseJson).getJSONObject("data").getJSONObject("records")
        val units = records.getJSONArray("units").objects().map { row ->
            RentalUnitEntity(
                id = row.getString("id"),
                propertyId = propertyId,
                name = row.getString("name"),
                monthlyDefaultRentMinor = row.nullableLong("monthlyDefaultRentMinor"),
                createdAtEpochMillis = row.optLong("createdAtEpochMillis"),
                updatedAtEpochMillis = row.optLong("updatedAtEpochMillis"),
            )
        }
        val tenants = records.getJSONArray("tenants").objects().map { row ->
            TenantEntity(
                id = row.getString("id"),
                propertyId = propertyId,
                displayName = row.getString("displayName"),
                email = row.nullableString("email"),
                phone = row.nullableString("phone"),
                createdAtEpochMillis = row.optLong("createdAtEpochMillis"),
                updatedAtEpochMillis = row.optLong("updatedAtEpochMillis"),
            )
        }
        val tenancies = records.getJSONArray("tenancies").objects().map { row ->
            TenancyEntity(
                id = row.getString("id"),
                propertyId = propertyId,
                unitId = row.getString("unitId"),
                moveInDate = row.getString("moveInDate"),
                moveOutDate = row.nullableString("moveOutDate"),
                createdAtEpochMillis = row.optLong("createdAtEpochMillis"),
                updatedAtEpochMillis = row.optLong("updatedAtEpochMillis"),
            )
        }
        val links = records.getJSONArray("tenancyTenantLinks").objects().map { row ->
            TenancyTenantLinkEntity(
                id = row.getString("id"),
                tenancyId = row.getString("tenancyId"),
                tenantId = row.getString("tenantId"),
                moveInDate = row.getString("moveInDate"),
                moveOutDate = row.nullableString("moveOutDate"),
            )
        }
        val rentShares = records.getJSONArray("tenantRentShareVersions").objects().map { row ->
            TenantRentShareVersionEntity(
                id = row.getString("id"),
                tenancyTenantLinkId = row.getString("tenancyTenantLinkId"),
                effectiveFromDate = row.getString("effectiveFromDate"),
                effectiveToDate = row.nullableString("effectiveToDate"),
                amountPerCycleMinor = row.getLong("amountPerCycleMinor"),
            )
        }
        val schedules = records.getJSONArray("rentScheduleVersions").objects().map { row ->
            RentScheduleVersionEntity(
                id = row.getString("id"),
                seriesId = row.getString("seriesId"),
                tenancyId = row.getString("tenancyId"),
                amountPerCycleMinor = row.getLong("amountPerCycleMinor"),
                cadence = row.getString("cadence"),
                firstDueDate = row.getString("firstDueDate"),
                firstPeriodStartDate = row.getString("firstPeriodStartDate"),
                firstPeriodEndDate = row.getString("firstPeriodEndDate"),
                effectiveFromDate = row.getString("effectiveFromDate"),
                effectiveToDate = row.nullableString("effectiveToDate"),
                createdAtEpochMillis = row.optLong("createdAtEpochMillis"),
            )
        }
        val chargeRules = records.getJSONArray("additionalChargeRuleVersions").objects().map { row ->
            AdditionalChargeRuleEntity(
                id = row.getString("id"),
                seriesId = row.getString("seriesId"),
                tenancyId = row.getString("tenancyId"),
                description = row.getString("description"),
                amountPerOccurrenceMinor = row.getLong("amountPerOccurrenceMinor"),
                cadence = row.getString("cadence"),
                firstDueDate = row.getString("firstDueDate"),
                effectiveFromDate = row.getString("effectiveFromDate"),
                effectiveToDate = row.nullableString("effectiveToDate"),
                createdAtEpochMillis = row.optLong("createdAtEpochMillis"),
            )
        }
        val charges = records.getJSONArray("chargeEntries").objects().map { row ->
            ChargeEntryEntity(
                id = row.getString("id"),
                propertyId = propertyId,
                tenancyId = row.getString("tenancyId"),
                scheduleVersionId = row.nullableString("scheduleVersionId"),
                occurrenceKey = row.nullableString("occurrenceKey"),
                kind = row.getString("kind"),
                status = row.getString("status"),
                description = row.getString("description"),
                amountMinor = row.getLong("amountMinor"),
                dueDate = row.getString("dueDate"),
                periodStartDate = row.nullableString("periodStartDate"),
                periodEndDate = row.nullableString("periodEndDate"),
                originalChargeId = row.nullableString("originalChargeId"),
                correctionReason = row.nullableString("correctionReason"),
                createdAtEpochMillis = row.optLong("createdAtEpochMillis"),
                postedAtEpochMillis = row.nullableLong("postedAtEpochMillis"),
            )
        }
        val allocations = records.getJSONArray("chargeTenantAllocations").objects().map { row ->
            ChargeTenantAllocationEntity(
                chargeId = row.getString("chargeId"),
                tenantId = row.getString("tenantId"),
                amountMinor = row.getLong("amountMinor"),
            )
        }

        database.withTransaction {
            suspend fun <T> withoutPending(
                collection: String,
                records: List<T>,
                id: (T) -> String,
            ): List<T> = records.filter { record ->
                val path = "properties/$propertyId/$collection/${id(record)}"
                !outboxDao.hasPending(path)
            }
            rentalUnitDao.upsertAll(withoutPending("units", units, RentalUnitEntity::id))
            tenantDao.upsertAll(withoutPending("tenants", tenants, TenantEntity::id))
            tenancyDao.upsertAll(withoutPending("tenancies", tenancies, TenancyEntity::id))
            tenancyTenantLinkDao.upsertAll(
                withoutPending("tenancyTenantLinks", links, TenancyTenantLinkEntity::id),
            )
            tenantRentShareDao.upsertAll(
                withoutPending("tenantRentShareVersions", rentShares, TenantRentShareVersionEntity::id),
            )
            rentScheduleDao.upsertAll(
                withoutPending("rentScheduleVersions", schedules, RentScheduleVersionEntity::id),
            )
            additionalChargeRuleDao.upsertAll(
                withoutPending(
                    "additionalChargeRuleVersions",
                    chargeRules,
                    AdditionalChargeRuleEntity::id,
                ),
            )
            chargeEntryDao.upsertAll(withoutPending("chargeEntries", charges, ChargeEntryEntity::id))
            val syncedAllocations = allocations.filter { allocation ->
                val path = "properties/$propertyId/chargeTenantAllocations/" +
                    "${allocation.chargeId}_${allocation.tenantId}"
                !outboxDao.hasPending(path)
            }
            val remoteAllocations = syncedAllocations.map { it.chargeId to it.tenantId }.toSet()
            chargeTenantAllocationDao.getForProperty(propertyId)
                .filterNot { (it.chargeId to it.tenantId) in remoteAllocations }
                .forEach { allocation ->
                    val path = "properties/$propertyId/chargeTenantAllocations/" +
                        "${allocation.chargeId}_${allocation.tenantId}"
                    if (!outboxDao.hasPending(path)) {
                        chargeTenantAllocationDao.delete(allocation.chargeId, allocation.tenantId)
                    }
                }
            chargeTenantAllocationDao.upsertAll(syncedAllocations)
        }
    }

    private suspend fun syncInvoiceRecords(userId: String, idToken: String, propertyId: String) {
        val invoiceDao = database.invoiceDao()
        val lineDao = database.invoiceLineDao()
        val settingsDao = database.invoiceSettingsDao()
        val cursorDao = database.invoiceSyncCursorDao()
        val cursor = cursorDao.get(propertyId)?.updatedAtEpochMillis
        val payload = JSONObject()
        if (cursor != null) payload.put("sinceEpochMillis", cursor)
        val response = backendRepository.execute(
            BackendRequest(
                endpoint = "listInvoiceRecords",
                idToken = idToken,
                actorId = userId,
                propertyId = propertyId,
                payloadJson = payload.toString(),
            ),
        )
        if (!response.ok) {
            Log.w(
                TAG,
                "Apps Script listInvoiceRecords was rejected (${response.errorCode ?: response.httpStatus}).",
            )
            if (response.errorCode in RETRYABLE_CODES || response.httpStatus >= 500) {
                throw RetryableBackendException("Invoice snapshot was temporarily rejected.")
            }

            throw IllegalStateException("Apps Script could not load invoice records.")
        }

        val data = JSONObject(response.responseJson).getJSONObject("data")
        val records = data.getJSONObject("records")
        val invoices = records.getJSONArray("invoices").objects().map { row ->
            InvoiceEntity(
                id = row.getString("id"),
                propertyId = propertyId,
                tenancyId = row.getString("tenancyId"),
                tenantId = row.getString("tenantId"),
                invoiceNumber = row.nullableString("invoiceNumber"),
                status = row.getString("status"),
                issueDate = row.getString("issueDate"),
                dueDate = row.getString("dueDate"),
                coveredStartDate = row.getString("coveredStartDate"),
                coveredEndDate = row.getString("coveredEndDate"),
                totalAmountMinor = row.optLong("totalAmountMinor"),
                settingsJson = row.optString("settingsJson"),
                voidReason = row.nullableString("voidReason"),
                replacementInvoiceId = row.nullableString("replacementInvoiceId"),
                generationKey = row.nullableString("generationKey"),
                createdAtEpochMillis = row.optLong("createdAtEpochMillis"),
                updatedAtEpochMillis = row.optLong("updatedAtEpochMillis"),
                deleted = row.optBoolean("deleted"),
            )
        }
        val lines = records.getJSONArray("invoiceLines").objects().map { row ->
            InvoiceLineEntity(
                id = row.getString("id"),
                invoiceId = row.getString("invoiceId"),
                chargeId = row.getString("chargeId"),
                tenantId = row.getString("tenantId"),
                amountMinor = row.getLong("amountMinor"),
                description = row.optString("description"),
                updatedAtEpochMillis = row.optLong("updatedAtEpochMillis"),
                deleted = row.optBoolean("deleted"),
            )
        }
        val settings = data.getJSONObject("settings")
        val nextCursor = data.optLong("nextCursorEpochMillis", System.currentTimeMillis())
        val settingsPath = "properties/$propertyId/invoiceSettings/current"
        database.withTransaction {
            val localInvoices = invoices.filterNot { outboxDao.hasPending(invoicePath(propertyId, it.id)) }
            val pendingInvoiceIds = invoices
                .filter { outboxDao.hasPending(invoicePath(propertyId, it.id)) }
                .mapTo(mutableSetOf(), InvoiceEntity::id)
            invoiceDao.upsertAll(localInvoices)
            lineDao.upsertAll(lines.filter { it.invoiceId !in pendingInvoiceIds })
            if (!outboxDao.hasPending(settingsPath)) {
                settingsDao.upsert(
                    InvoiceSettingsEntity(
                        propertyId = propertyId,
                        settingsJson = settings.toString(),
                        updatedAtEpochMillis = settings.optLong(
                            "updatedAtEpochMillis",
                            nextCursor,
                        ),
                    ),
                )
            }
            cursorDao.upsert(InvoiceSyncCursorEntity(propertyId, nextCursor))
        }
    }

    private suspend fun syncAccessPaymentNotifications(userId: String, idToken: String, propertyId: String) {
        val snapshots = listOf(
            "listAccessRequests" to "access-requests",
            "listPaymentRecords" to "payment-records",
            "listNotifications" to "notifications",
        ).map { (endpoint, type) ->
            val response = backendRepository.execute(
                BackendRequest(
                    endpoint = endpoint,
                    idToken = idToken,
                    actorId = userId,
                    propertyId = propertyId,
                ),
            )
            if (!response.ok) {
                Log.w(TAG, "Apps Script $endpoint was rejected (${response.errorCode ?: response.httpStatus}).")
                if (response.errorCode in RETRYABLE_CODES || response.httpStatus >= 500) {
                    throw RetryableBackendException("$endpoint snapshot was temporarily rejected.")
                }
                throw IllegalStateException("Apps Script could not load $endpoint.")
            }
            val data = JSONObject(response.responseJson).getJSONObject("data")
            BackendCacheEntity(
                propertyId = propertyId,
                recordType = type,
                recordId = "snapshot",
                payloadJson = data.toString(),
                updatedAtEpochMillis = System.currentTimeMillis(),
            )
        }
        backendCacheDao.upsertAll(snapshots)
    }

    private suspend fun removeProvisionedOwnerOutbox(
        userId: String,
        remote: List<RemoteProperty>,
    ) {
        val ownerPropertyIds = remote.filter { it.role == "OWNER" }
            .mapTo(mutableSetOf()) { it.entity.id }
        outboxDao.getPendingPropertyMembers(userId, MAX_BATCH_SIZE).forEach { entry ->
            val role = JSONObject(entry.payloadJson).optString("role").uppercase()
            val propertyId = entry.resourcePath.toMemberPropertyId()
            if (role == "OWNER" && propertyId in ownerPropertyIds) {
                outboxDao.delete(entry.sequence)
            }
        }
    }

    private fun SyncOutboxEntity.endpoint(remote: List<RemoteProperty>): String? {
        val operation = JSONObject(payloadJson).optString("operation")
        if (operation in PROPERTY_MUTATIONS) return operation
        if (operation.isNotBlank()) return null
        val propertyId = resourcePath.toPropertyId() ?: return null
        return if (remote.any { it.entity.id == propertyId }) "updateProperty" else "createProperty"
    }

    private fun String.toPropertyId(): String? {
        val parts = split('/')
        return if (parts.size == 2 && parts[0] == "properties") parts[1] else null
    }

    private fun String.toMemberPropertyId(): String? {
        val parts = split('/')
        return if (parts.size == 4 && parts[0] == "users" &&
            parts[2] == "propertyMembers"
        ) parts[3] else null
    }

    private fun String.tenantBillingPropertyId(): String? {
        val parts = split('/')
        return if (parts.size == 4 && parts[0] == "properties" &&
            parts[2] in TENANT_BILLING_COLLECTIONS
        ) {
            parts[1]
        } else {
            null
        }
    }

    private fun String.invoicePropertyId(): String? {
        val parts = split('/')
        return if (parts.size == 4 && parts[0] == "properties" &&
            parts[2] in INVOICE_COLLECTIONS
        ) parts[1] else null
    }

    private fun String.invoiceEndpoint(): String? {
        val parts = split('/')
        return when {
            parts.size == 4 && parts[2] == "invoices" -> "saveInvoiceDraft"
            parts.size == 4 && parts[2] == "invoiceSettings" && parts[3] == "current" ->
                "saveInvoiceSettings"
            else -> null
        }
    }

    private fun invoicePath(propertyId: String, invoiceId: String) =
        "properties/$propertyId/invoices/$invoiceId"

    private fun JSONArray.objects(): List<JSONObject> =
        (0 until length()).map(::getJSONObject)

    private fun String.operationOrNull(): String? =
        runCatching { JSONObject(this).optString("operation").takeIf(String::isNotBlank) }.getOrNull()

    private fun JSONObject.nullableString(key: String): String? =
        if (isNull(key)) null else optString(key).takeIf(String::isNotBlank)

    private fun JSONObject.nullableLong(key: String): Long? =
        if (isNull(key) || optString(key).isBlank()) null else optLong(key)

    private data class RemoteProperty(
        val entity: PropertyEntity,
        val role: String,
    )

    private class RetryableBackendException(message: String) : IllegalStateException(message)

    companion object {
        const val USER_ID_KEY = "user_id"
        private const val TAG = "PropertySyncWorker"
        private const val MAX_BATCH_SIZE = 50
        private val PROPERTY_MUTATIONS = setOf(
            "createProperty",
            "updateProperty",
            "archiveProperty",
            "restoreProperty",
        )
        private val TENANT_BILLING_COLLECTIONS = setOf(
            "units",
            "tenants",
            "tenancies",
            "tenancyTenantLinks",
            "tenantRentShareVersions",
            "rentScheduleVersions",
            "additionalChargeRuleVersions",
            "chargeEntries",
            "chargeTenantAllocations",
        )
        private val INVOICE_COLLECTIONS = setOf("invoices", "invoiceSettings")
        private val RETRYABLE_CODES = setOf("RATE_LIMITED", "AUTH_PROVIDER_UNAVAILABLE")
    }
}
