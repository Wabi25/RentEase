package com.wabi25.rentease.core.data.tenant

import androidx.room.withTransaction
import com.wabi25.rentease.core.database.AdditionalChargeRuleDao
import com.wabi25.rentease.core.database.AdditionalChargeRuleEntity
import com.wabi25.rentease.core.database.ChargeEntryDao
import com.wabi25.rentease.core.database.ChargeEntryEntity
import com.wabi25.rentease.core.database.ChargeTenantAllocationDao
import com.wabi25.rentease.core.database.ChargeTenantAllocationEntity
import com.wabi25.rentease.core.database.PropertyDao
import com.wabi25.rentease.core.database.PropertyMemberDao
import com.wabi25.rentease.core.database.RentEaseDatabase
import com.wabi25.rentease.core.database.RentScheduleDao
import com.wabi25.rentease.core.database.SyncOutboxDao
import com.wabi25.rentease.core.database.TenantRentShareDao
import com.wabi25.rentease.core.database.TenancyDao
import com.wabi25.rentease.core.database.TenancyTenantLinkDao
import com.wabi25.rentease.core.domain.billing.BillingPeriod
import com.wabi25.rentease.core.domain.billing.BillingRepository
import com.wabi25.rentease.core.domain.billing.ChargeAlreadyPostedException
import com.wabi25.rentease.core.domain.billing.ChargeAlreadyReversedException
import com.wabi25.rentease.core.domain.billing.ChargeNotFoundException
import com.wabi25.rentease.core.domain.billing.ChargeNotPostableException
import com.wabi25.rentease.core.domain.billing.ChargeRuleNotFoundException
import com.wabi25.rentease.core.domain.billing.ParticipantRentShare
import com.wabi25.rentease.core.domain.billing.billingPeriod
import com.wabi25.rentease.core.domain.billing.calculateRentChargeAmounts
import com.wabi25.rentease.core.domain.billing.dueDateAt
import com.wabi25.rentease.core.domain.billing.postedChargeBalances
import com.wabi25.rentease.core.domain.billing.validateAllocations
import com.wabi25.rentease.core.model.AdditionalChargeRule
import com.wabi25.rentease.core.model.AdditionalChargeRuleDraft
import com.wabi25.rentease.core.model.BillingCadence
import com.wabi25.rentease.core.model.ChargeAllocation
import com.wabi25.rentease.core.model.ChargeEntry
import com.wabi25.rentease.core.model.ChargeKind
import com.wabi25.rentease.core.model.ChargeStatus
import com.wabi25.rentease.core.model.PropertyRole
import com.wabi25.rentease.core.model.DraftCharge
import com.wabi25.rentease.core.sync.property.PropertySyncScheduler
import java.time.LocalDate
import java.time.ZoneId
import java.util.UUID
import javax.inject.Inject
import javax.inject.Singleton
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.map

@Singleton
class BillingRepositoryImpl @Inject constructor(
    private val database: RentEaseDatabase,
    private val propertyDao: PropertyDao,
    private val propertyMemberDao: PropertyMemberDao,
    private val tenancyDao: TenancyDao,
    private val linkDao: TenancyTenantLinkDao,
    private val shareDao: TenantRentShareDao,
    private val rentScheduleDao: RentScheduleDao,
    private val ruleDao: AdditionalChargeRuleDao,
    private val chargeDao: ChargeEntryDao,
    private val allocationDao: ChargeTenantAllocationDao,
    private val outboxDao: SyncOutboxDao,
    private val managerAccess: PropertyManagerAccess,
    private val syncScheduler: PropertySyncScheduler,
) : BillingRepository {
    override fun observeAdditionalChargeRules(tenancyId: String): Flow<List<AdditionalChargeRule>> =
        ruleDao.observeForTenancy(tenancyId).map { rules -> rules.map(AdditionalChargeRuleEntity::toModel) }

    override fun observeCharges(propertyId: String): Flow<List<DraftCharge>> =
        combine(
            chargeDao.observeForProperty(propertyId),
            allocationDao.observeForProperty(propertyId),
        ) { entries, allocations ->
            val allocationsByCharge = allocations.groupBy(ChargeTenantAllocationEntity::chargeId)
            entries.map { entry ->
                DraftCharge(
                    charge = entry.toModel(),
                    allocations = allocationsByCharge[entry.id].orEmpty().map(ChargeTenantAllocationEntity::toModel),
                )
            }
        }

    override fun observeTenantChargeBalances(propertyId: String) =
        combine(
            chargeDao.observeForProperty(propertyId),
            allocationDao.observeForProperty(propertyId),
        ) { entries, allocations ->
            postedChargeBalances(
                entries = entries.map(ChargeEntryEntity::toModel),
                allocations = allocations.map(ChargeTenantAllocationEntity::toModel),
            )
        }

    override suspend fun createAdditionalChargeRule(
        actorUserId: String,
        tenancyId: String,
        draft: AdditionalChargeRuleDraft,
    ): AdditionalChargeRule {
        val tenancy = tenancyDao.getById(tenancyId) ?: throw com.wabi25.rentease.core.domain.tenant.TenancyNotFoundException()
        managerAccess.requireManager(actorUserId, tenancy.propertyId)
        val now = System.currentTimeMillis()
        val rule = draft.toEntity(
            id = UUID.randomUUID().toString(),
            seriesId = UUID.randomUUID().toString(),
            tenancyId = tenancyId,
            createdAt = now,
        )
        database.withTransaction {
            ruleDao.insert(rule)
            outboxDao.enqueue(rule.toOutbox(tenancy.propertyId, actorUserId, now))
        }
        syncScheduler.enqueue(actorUserId)
        return rule.toModel()
    }

    override suspend fun reviseAdditionalChargeRule(
        actorUserId: String,
        ruleId: String,
        draft: AdditionalChargeRuleDraft,
    ): AdditionalChargeRule {
        val current = ruleDao.getById(ruleId) ?: throw ChargeRuleNotFoundException()
        val tenancy = tenancyDao.getById(current.tenancyId)
            ?: throw com.wabi25.rentease.core.domain.tenant.TenancyNotFoundException()
        managerAccess.requireManager(actorUserId, tenancy.propertyId)
        val effectiveDate = draft.effectiveFromDate
        val currentStart = LocalDate.parse(current.effectiveFromDate)
        require(current.effectiveToDate == null) {
            "Revise the latest active version of a charge rule."
        }
        require(effectiveDate > currentStart) {
            "A charge rule revision must take effect after the current version begins."
        }
        val versions = ruleDao.getForTenancy(current.tenancyId)
            .filter { it.seriesId == current.seriesId }
        require(versions.none { LocalDate.parse(it.effectiveFromDate) >= effectiveDate }) {
            "Charge rule revisions must be entered in chronological order."
        }
        val now = System.currentTimeMillis()
        val updatedCurrent = current.copy(effectiveToDate = effectiveDate.minusDays(1).toString())
        val revision = draft.toEntity(
            id = UUID.randomUUID().toString(),
            seriesId = current.seriesId,
            tenancyId = current.tenancyId,
            createdAt = now,
        )
        database.withTransaction {
            ruleDao.update(updatedCurrent)
            ruleDao.insert(revision)
            outboxDao.enqueue(updatedCurrent.toOutbox(tenancy.propertyId, actorUserId, now))
            outboxDao.enqueue(revision.toOutbox(tenancy.propertyId, actorUserId, now))
        }
        syncScheduler.enqueue(actorUserId)
        return revision.toModel()
    }

    override suspend fun pauseAdditionalChargeRule(actorUserId: String, ruleId: String, effectiveDate: LocalDate) {
        val current = ruleDao.getById(ruleId) ?: throw ChargeRuleNotFoundException()
        val tenancy = tenancyDao.getById(current.tenancyId)
            ?: throw com.wabi25.rentease.core.domain.tenant.TenancyNotFoundException()
        managerAccess.requireManager(actorUserId, tenancy.propertyId)
        val start = LocalDate.parse(current.effectiveFromDate)
        require(effectiveDate >= start) { "A charge rule cannot be paused before it takes effect." }
        val versions = ruleDao.getForTenancy(current.tenancyId)
            .filter { it.seriesId == current.seriesId }
        require(versions.none { LocalDate.parse(it.effectiveFromDate) > start }) {
            "Pause the latest version of a charge rule."
        }
        val updated = current.copy(effectiveToDate = effectiveDate.minusDays(1).toString())
        val now = System.currentTimeMillis()
        database.withTransaction {
            ruleDao.update(updated)
            outboxDao.enqueue(updated.toOutbox(tenancy.propertyId, actorUserId, now))
        }
        syncScheduler.enqueue(actorUserId)
    }

    override suspend fun updateDraftCharge(
        actorUserId: String,
        chargeId: String,
        description: String,
        amountMinor: Long,
        allocations: List<ChargeAllocation>,
    ): ChargeEntry {
        val current = chargeDao.getById(chargeId) ?: throw ChargeNotFoundException()
        if (current.status != ChargeStatus.DRAFT.name) throw ChargeAlreadyPostedException()
        managerAccess.requireManager(actorUserId, current.propertyId)
        validateDraftAllocations(current, amountMinor, allocations)
        val updated = current.copy(description = description.trim(), amountMinor = amountMinor)
        val now = System.currentTimeMillis()
        val oldAllocations = allocationDao.getForCharge(chargeId)
        val removedAllocationTombstones = oldAllocations.map { it.copy(amountMinor = 0L) }
        database.withTransaction {
            chargeDao.update(updated)
            allocationDao.deleteForCharge(chargeId)
            val entities = allocations.map { allocation ->
                allocation.copy(chargeId = chargeId).toEntity()
            }
            if (entities.isNotEmpty()) allocationDao.insertAll(entities)
            outboxDao.enqueue(updated.toOutbox(actorUserId, now))
            removedAllocationTombstones.forEach {
                outboxDao.enqueue(it.toOutbox(current.propertyId, actorUserId, now))
            }
            entities.forEach { outboxDao.enqueue(it.toOutbox(current.propertyId, actorUserId, now)) }
        }
        syncScheduler.enqueue(actorUserId)
        return updated.toModel()
    }

    override suspend fun postDraftCharge(actorUserId: String, chargeId: String): ChargeEntry {
        val current = chargeDao.getById(chargeId) ?: throw ChargeNotFoundException()
        if (current.status != ChargeStatus.DRAFT.name) throw ChargeAlreadyPostedException()
        managerAccess.requireManager(actorUserId, current.propertyId)
        val allocations = allocationDao.getForCharge(chargeId)
        try {
            validateAllocations(current.amountMinor, allocations.map(ChargeTenantAllocationEntity::toModel))
        } catch (exception: IllegalArgumentException) {
            throw ChargeNotPostableException(exception.message ?: "Allocate the full charge before posting.")
        }
        val posted = current.copy(
            status = ChargeStatus.POSTED.name,
            postedAtEpochMillis = System.currentTimeMillis(),
        )
        database.withTransaction {
            chargeDao.update(posted)
            outboxDao.enqueue(posted.toOutbox(actorUserId, posted.postedAtEpochMillis!!))
        }
        syncScheduler.enqueue(actorUserId)
        return posted.toModel()
    }

    override suspend fun reversePostedCharge(actorUserId: String, chargeId: String, reason: String): ChargeEntry {
        val original = chargeDao.getById(chargeId) ?: throw ChargeNotFoundException()
        managerAccess.requireManager(actorUserId, original.propertyId)
        if (original.status != ChargeStatus.POSTED.name) {
            throw ChargeNotPostableException("Only a posted charge can be reversed.")
        }
        if (original.kind == ChargeKind.REVERSAL.name) {
            throw ChargeNotPostableException("A reversal cannot itself be reversed.")
        }
        if (chargeDao.hasReversal(chargeId)) throw ChargeAlreadyReversedException()
        val now = System.currentTimeMillis()
        val reversal = ChargeEntryEntity(
            id = "reversal-$chargeId",
            propertyId = original.propertyId,
            tenancyId = original.tenancyId,
            scheduleVersionId = original.scheduleVersionId,
            occurrenceKey = null,
            kind = ChargeKind.REVERSAL.name,
            status = ChargeStatus.POSTED.name,
            description = "Reversal: ${original.description}",
            amountMinor = Math.negateExact(original.amountMinor),
            dueDate = propertyLocalDate(original.propertyId).toString(),
            periodStartDate = original.periodStartDate,
            periodEndDate = original.periodEndDate,
            originalChargeId = original.id,
            correctionReason = reason.trim(),
            createdAtEpochMillis = now,
            postedAtEpochMillis = now,
        )
        val reversalAllocations = allocationDao.getForCharge(chargeId).map { allocation ->
            allocation.copy(
                chargeId = reversal.id,
                amountMinor = Math.negateExact(allocation.amountMinor),
            )
        }
        database.withTransaction {
            if (chargeDao.hasReversal(chargeId)) throw ChargeAlreadyReversedException()
            chargeDao.insert(reversal)
            if (reversalAllocations.isNotEmpty()) allocationDao.insertAll(reversalAllocations)
            outboxDao.enqueue(reversal.toOutbox(actorUserId, now))
            reversalAllocations.forEach {
                outboxDao.enqueue(it.toOutbox(original.propertyId, actorUserId, now))
            }
        }
        syncScheduler.enqueue(actorUserId)
        return reversal.toModel()
    }

    override suspend fun createAdjustment(
        actorUserId: String,
        chargeId: String,
        amountMinor: Long,
        reason: String,
        allocations: List<ChargeAllocation>,
    ): ChargeEntry {
        val original = chargeDao.getById(chargeId) ?: throw ChargeNotFoundException()
        managerAccess.requireManager(actorUserId, original.propertyId)
        if (original.status != ChargeStatus.POSTED.name || original.kind == ChargeKind.REVERSAL.name) {
            throw ChargeNotPostableException("Adjustments require an original posted charge.")
        }
        validateAllocations(amountMinor, allocations)
        require(allocations.all { allocation ->
            if (amountMinor > 0) allocation.amountMinor >= 0L else allocation.amountMinor <= 0L
        }) { "Adjustment allocations must use the same sign as the adjustment." }
        validateAllocationTenants(original.tenancyId, allocations.map(ChargeAllocation::tenantId))
        val now = System.currentTimeMillis()
        val adjustment = ChargeEntryEntity(
            id = UUID.randomUUID().toString(),
            propertyId = original.propertyId,
            tenancyId = original.tenancyId,
            scheduleVersionId = original.scheduleVersionId,
            occurrenceKey = null,
            kind = ChargeKind.ADJUSTMENT.name,
            status = ChargeStatus.POSTED.name,
            description = "Adjustment: ${original.description}",
            amountMinor = amountMinor,
            dueDate = propertyLocalDate(original.propertyId).toString(),
            periodStartDate = original.periodStartDate,
            periodEndDate = original.periodEndDate,
            originalChargeId = original.id,
            correctionReason = reason.trim(),
            createdAtEpochMillis = now,
            postedAtEpochMillis = now,
        )
        val adjustmentAllocations = allocations.map { allocation ->
            allocation.copy(chargeId = adjustment.id).toEntity()
        }
        database.withTransaction {
            chargeDao.insert(adjustment)
            allocationDao.insertAll(adjustmentAllocations)
            outboxDao.enqueue(adjustment.toOutbox(actorUserId, now))
            adjustmentAllocations.forEach {
                outboxDao.enqueue(it.toOutbox(original.propertyId, actorUserId, now))
            }
        }
        syncScheduler.enqueue(actorUserId)
        return adjustment.toModel()
    }

    override suspend fun generateDueDrafts(userId: String, leadDays: Long): Int {
        require(userId.isNotBlank()) { "A signed-in user is required to generate charges." }
        require(leadDays in 0..31) { "Charge draft lead time must be between zero and 31 days." }
        var createdCount = 0
        propertyDao.getAllForUser(userId)
            .filter { it.archivedAtEpochMillis == null }
            .forEach { property ->
                val member = propertyMemberDao.get(property.id, userId)
                    ?: throw IllegalStateException("Property membership is missing.")
                val role = try {
                    PropertyRole.valueOf(member.role)
                } catch (exception: IllegalArgumentException) {
                    throw IllegalStateException("Unknown property member role: ${member.role}", exception)
                }
                if (role == PropertyRole.VIEWER || role == PropertyRole.TENANT) return@forEach
                val localDate = LocalDate.now(ZoneId.of(property.timeZoneId)).plusDays(leadDays)
                val tenancies = tenancyDao.getForProperty(property.id)
                tenancies.forEach { tenancy ->
                    val schedules = rentScheduleDao.getForTenancy(tenancy.id)
                    schedules.forEach { schedule ->
                        createdCount += generateRentDraftsForSchedule(userId, property.id, tenancy, schedule, localDate)
                    }
                    val rules = ruleDao.getForTenancy(tenancy.id)
                    rules.forEach { rule ->
                        createdCount += generateAdditionalDraftsForRule(userId, property.id, tenancy.id, rule, localDate)
                    }
                }
            }
        if (createdCount > 0) syncScheduler.enqueue(userId)
        return createdCount
    }

    private suspend fun generateRentDraftsForSchedule(
        userId: String,
        propertyId: String,
        tenancy: com.wabi25.rentease.core.database.TenancyEntity,
        scheduleEntity: com.wabi25.rentease.core.database.RentScheduleVersionEntity,
        localDate: LocalDate,
    ): Int {
        val schedule = scheduleEntity.toModel()
        var occurrence = 0
        var created = 0
        val effectiveFrom = LocalDate.parse(scheduleEntity.effectiveFromDate)
        val effectiveTo = scheduleEntity.effectiveToDate?.let(LocalDate::parse)
        while (true) {
            val period = billingPeriod(schedule, occurrence)
            if (period.dueDate.isAfter(localDate)) break
            if (!period.dueDate.isBefore(effectiveFrom) && (effectiveTo == null || !period.dueDate.isAfter(effectiveTo))) {
                val occurrenceKey = "rent:${schedule.id}:${period.dueDate}"
                if (!chargeDao.hasOccurrence(occurrenceKey)) {
                    val allocations = rentAllocations(tenancy, period, schedule.amountPerCycleMinor)
                    if (allocations != null && allocations.first > 0L) {
                        val now = System.currentTimeMillis()
                        val charge = ChargeEntryEntity(
                            id = UUID.randomUUID().toString(),
                            propertyId = propertyId,
                            tenancyId = tenancy.id,
                            scheduleVersionId = schedule.id,
                            occurrenceKey = occurrenceKey,
                            kind = ChargeKind.RENT.name,
                            status = ChargeStatus.DRAFT.name,
                            description = "Rent (${period.startDate} to ${period.endDate})",
                            amountMinor = allocations.first,
                            dueDate = period.dueDate.toString(),
                            periodStartDate = period.startDate.toString(),
                            periodEndDate = period.endDate.toString(),
                            originalChargeId = null,
                            correctionReason = null,
                            createdAtEpochMillis = now,
                            postedAtEpochMillis = null,
                        )
                        val allocationEntities = allocations.second.map { (tenantId, amount) ->
                            ChargeTenantAllocationEntity(charge.id, tenantId, amount)
                        }
                        database.withTransaction {
                            if (!chargeDao.hasOccurrence(occurrenceKey)) {
                                chargeDao.insert(charge)
                                if (allocationEntities.isNotEmpty()) allocationDao.insertAll(allocationEntities)
                                outboxDao.enqueue(charge.toOutbox(userId, now))
                                allocationEntities.forEach {
                                    outboxDao.enqueue(it.toOutbox(propertyId, userId, now))
                                }
                                created++
                            }
                        }
                    }
                }
            }
            occurrence = Math.addExact(occurrence, 1)
        }
        return created
    }

    private suspend fun rentAllocations(
        tenancy: com.wabi25.rentease.core.database.TenancyEntity,
        period: BillingPeriod,
        amountPerCycleMinor: Long,
    ): Pair<Long, Map<String, Long>>? {
        val model = tenancy.toModel()
        val links = linkDao.getForTenancy(tenancy.id)
        val linkIds = links.associateBy(com.wabi25.rentease.core.database.TenancyTenantLinkEntity::id)
        val versions = shareDao.getForTenancy(tenancy.id)
        val shares = links.mapNotNull { link ->
            val version = versions
                .filter { it.tenancyTenantLinkId == link.id &&
                    LocalDate.parse(it.effectiveFromDate) <= period.startDate &&
                    (it.effectiveToDate == null || LocalDate.parse(it.effectiveToDate) >= period.startDate)
                }
                .maxByOrNull { it.effectiveFromDate }
                ?: return@mapNotNull null
            val participantStart = maxOf(LocalDate.parse(link.moveInDate), model.moveInDate)
            val participantEnd = listOfNotNull(
                link.moveOutDate?.let(LocalDate::parse),
                model.moveOutDate,
            ).minOrNull()
            ParticipantRentShare(
                tenantId = link.tenantId,
                amountPerCycleMinor = version.amountPerCycleMinor,
                moveInDate = participantStart,
                moveOutDate = participantEnd,
            )
        }
        check(shares.size == linkIds.size) {
            "A rent share is missing for a tenancy participant during ${period.startDate}."
        }
        val amounts = calculateRentChargeAmounts(
            amountPerCycleMinor = amountPerCycleMinor,
            period = period,
            tenancyMoveInDate = model.moveInDate,
            tenancyMoveOutDate = model.moveOutDate,
            participantShares = shares,
        )
        return amounts?.let { it.totalMinor to it.tenantAllocations }
    }

    private suspend fun propertyLocalDate(propertyId: String): LocalDate {
        val property = propertyDao.getById(propertyId)
            ?: throw IllegalStateException("Charge property was not found.")
        return LocalDate.now(ZoneId.of(property.timeZoneId))
    }

    private suspend fun generateAdditionalDraftsForRule(
        userId: String,
        propertyId: String,
        tenancyId: String,
        rule: AdditionalChargeRuleEntity,
        localDate: LocalDate,
    ): Int {
        val ruleModel = rule.toModel()
        val effectiveFrom = ruleModel.effectiveFromDate
        val effectiveTo = ruleModel.effectiveToDate
        val count = if (ruleModel.cadence == BillingCadence.ONE_OFF) 1 else Int.MAX_VALUE
        var occurrence = 0
        var created = 0
        while (occurrence < count) {
            val dueDate = dueDateAt(ruleModel.firstDueDate, ruleModel.cadence, occurrence)
            if (dueDate.isAfter(localDate)) break
            if (!dueDate.isBefore(effectiveFrom) && (effectiveTo == null || !dueDate.isAfter(effectiveTo))) {
                val occurrenceKey = "additional:${rule.id}:$dueDate"
                if (!chargeDao.hasOccurrence(occurrenceKey)) {
                    val now = System.currentTimeMillis()
                    val charge = ChargeEntryEntity(
                        id = UUID.randomUUID().toString(),
                        propertyId = propertyId,
                        tenancyId = tenancyId,
                        scheduleVersionId = rule.id,
                        occurrenceKey = occurrenceKey,
                        kind = ChargeKind.ADDITIONAL.name,
                        status = ChargeStatus.DRAFT.name,
                        description = rule.description,
                        amountMinor = rule.amountPerOccurrenceMinor,
                        dueDate = dueDate.toString(),
                        periodStartDate = null,
                        periodEndDate = null,
                        originalChargeId = null,
                        correctionReason = null,
                        createdAtEpochMillis = now,
                        postedAtEpochMillis = null,
                    )
                    database.withTransaction {
                        if (!chargeDao.hasOccurrence(occurrenceKey)) {
                            chargeDao.insert(charge)
                            outboxDao.enqueue(charge.toOutbox(userId, now))
                            created++
                        }
                    }
                }
            }
            if (ruleModel.cadence == BillingCadence.ONE_OFF) break
            occurrence = Math.addExact(occurrence, 1)
        }
        return created
    }

    private suspend fun validateDraftAllocations(
        charge: ChargeEntryEntity,
        amountMinor: Long,
        allocations: List<ChargeAllocation>,
    ) {
        require(amountMinor > 0L) { "Draft charge must be greater than zero." }
        require(allocations.all { it.amountMinor >= 0L }) { "Draft allocations cannot be negative." }
        validateAllocations(amountMinor, allocations)
        val tenancy = tenancyDao.getById(charge.tenancyId)
            ?: throw com.wabi25.rentease.core.domain.tenant.TenancyNotFoundException()
        val chargeStart = charge.periodStartDate?.let(LocalDate::parse) ?: LocalDate.parse(charge.dueDate)
        val chargeEnd = charge.periodEndDate?.let(LocalDate::parse) ?: LocalDate.parse(charge.dueDate)
        val tenancyStart = LocalDate.parse(tenancy.moveInDate)
        val tenancyEnd = tenancy.moveOutDate?.let(LocalDate::parse)
        val allowedTenantIds = linkDao.getForTenancy(charge.tenancyId)
            .filter { link ->
                val start = maxOf(chargeStart, tenancyStart, LocalDate.parse(link.moveInDate))
                val end = listOfNotNull(
                    chargeEnd,
                    tenancyEnd,
                    link.moveOutDate?.let(LocalDate::parse),
                ).minOrNull() ?: chargeEnd
                !end.isBefore(start)
            }
            .map { it.tenantId }
            .toSet()
        require(allocations.all { it.tenantId in allowedTenantIds }) {
            "Charge allocations must belong to tenants occupying the tenancy during the charge period."
        }
    }

    private suspend fun validateAllocationTenants(tenancyId: String, tenantIds: List<String>) {
        require(tenantIds.distinct().size == tenantIds.size) { "A tenant can be allocated only once per charge." }
        val knownTenantIds = linkDao.getForTenancy(tenancyId).map { it.tenantId }.toSet()
        require(tenantIds.all { it in knownTenantIds }) {
            "Charge allocations must belong to tenants in this tenancy."
        }
    }
}

private fun AdditionalChargeRuleDraft.toEntity(
    id: String,
    seriesId: String,
    tenancyId: String,
    createdAt: Long,
) = AdditionalChargeRuleEntity(
    id = id,
    seriesId = seriesId,
    tenancyId = tenancyId,
    description = description.trim(),
    amountPerOccurrenceMinor = amountPerOccurrenceMinor,
    cadence = cadence.name,
    firstDueDate = firstDueDate.toString(),
    effectiveFromDate = effectiveFromDate.toString(),
    effectiveToDate = null,
    createdAtEpochMillis = createdAt,
)
