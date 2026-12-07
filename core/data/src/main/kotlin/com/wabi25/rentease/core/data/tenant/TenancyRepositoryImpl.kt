package com.wabi25.rentease.core.data.tenant

import androidx.room.withTransaction
import com.wabi25.rentease.core.database.RentEaseDatabase
import com.wabi25.rentease.core.database.RentScheduleDao
import com.wabi25.rentease.core.database.RentScheduleVersionEntity
import com.wabi25.rentease.core.database.RentalUnitDao
import com.wabi25.rentease.core.database.SyncOutboxDao
import com.wabi25.rentease.core.database.TenantDao
import com.wabi25.rentease.core.database.TenantRentShareDao
import com.wabi25.rentease.core.database.TenantRentShareVersionEntity
import com.wabi25.rentease.core.database.TenancyDao
import com.wabi25.rentease.core.database.TenancyEntity
import com.wabi25.rentease.core.database.TenancyTenantLinkDao
import com.wabi25.rentease.core.database.TenancyTenantLinkEntity
import com.wabi25.rentease.core.domain.tenant.TenancyNotFoundException
import com.wabi25.rentease.core.domain.tenant.TenancyRepository
import com.wabi25.rentease.core.domain.tenant.TenantNotFoundException
import com.wabi25.rentease.core.model.RentScheduleDraft
import com.wabi25.rentease.core.model.RentScheduleVersion
import com.wabi25.rentease.core.model.Tenancy
import com.wabi25.rentease.core.model.TenancyDraft
import com.wabi25.rentease.core.model.TenancyTenantDraft
import com.wabi25.rentease.core.model.TenancyTenantLink
import com.wabi25.rentease.core.model.TenantRentShareVersion
import com.wabi25.rentease.core.sync.property.PropertySyncScheduler
import java.time.LocalDate
import java.util.UUID
import javax.inject.Inject
import javax.inject.Singleton
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.map

@Singleton
class TenancyRepositoryImpl @Inject constructor(
    private val database: RentEaseDatabase,
    private val unitDao: RentalUnitDao,
    private val tenantDao: TenantDao,
    private val tenancyDao: TenancyDao,
    private val linkDao: TenancyTenantLinkDao,
    private val shareDao: TenantRentShareDao,
    private val rentScheduleDao: RentScheduleDao,
    private val outboxDao: SyncOutboxDao,
    private val managerAccess: PropertyManagerAccess,
    private val syncScheduler: PropertySyncScheduler,
) : TenancyRepository {
    override fun observeTenancies(propertyId: String): Flow<List<Tenancy>> =
        tenancyDao.observeForProperty(propertyId).map { rows -> rows.map(TenancyEntity::toModel) }

    override fun observeTenancy(tenancyId: String): Flow<Tenancy?> =
        tenancyDao.observeById(tenancyId).map { it?.toModel() }

    override fun observeTenantLinks(tenancyId: String): Flow<List<TenancyTenantLink>> =
        linkDao.observeForTenancy(tenancyId).map { rows -> rows.map(TenancyTenantLinkEntity::toModel) }

    override fun observeRentShareVersions(tenancyId: String): Flow<List<TenantRentShareVersion>> =
        shareDao.observeForTenancy(tenancyId).map { rows -> rows.map(TenantRentShareVersionEntity::toModel) }

    override fun observeRentSchedules(tenancyId: String): Flow<List<RentScheduleVersion>> =
        rentScheduleDao.observeForTenancy(tenancyId).map { rows -> rows.map(RentScheduleVersionEntity::toModel) }

    override suspend fun createTenancy(
        actorUserId: String,
        propertyId: String,
        draft: TenancyDraft,
        participants: List<TenancyTenantDraft>,
        schedule: RentScheduleDraft,
    ): Tenancy {
        managerAccess.requireManager(actorUserId, propertyId)
        val unit = unitDao.getById(draft.unitId)
            ?: throw IllegalArgumentException("Select a unit in this property.")
        require(unit.propertyId == propertyId) { "Selected unit belongs to another property." }

        val tenantRows = participants.map { participant ->
            tenantDao.getById(participant.tenantId)
                ?: throw TenantNotFoundException()
        }
        require(tenantRows.all { it.propertyId == propertyId }) {
            "All tenants in a tenancy must belong to this property."
        }

        val now = System.currentTimeMillis()
        val tenancyId = UUID.randomUUID().toString()
        val tenancy = Tenancy(
            id = tenancyId,
            propertyId = propertyId,
            unitId = draft.unitId,
            moveInDate = draft.moveInDate,
            moveOutDate = draft.moveOutDate,
            createdAtEpochMillis = now,
            updatedAtEpochMillis = now,
        )
        val linkRows = participants.map { participant ->
            TenancyTenantLinkEntity(
                id = UUID.randomUUID().toString(),
                tenancyId = tenancyId,
                tenantId = participant.tenantId,
                moveInDate = participant.moveInDate.toString(),
                moveOutDate = participant.moveOutDate?.toString(),
            )
        }
        val linksByTenantId = linkRows.associateBy(TenancyTenantLinkEntity::tenantId)
        val shareRows = participants.map { participant ->
            val link = linksByTenantId.getValue(participant.tenantId)
            TenantRentShareVersionEntity(
                id = UUID.randomUUID().toString(),
                tenancyTenantLinkId = link.id,
                effectiveFromDate = schedule.effectiveFromDate.toString(),
                effectiveToDate = null,
                amountPerCycleMinor = participant.rentSharePerCycleMinor,
            )
        }
        val scheduleRow = schedule.toEntity(
            id = UUID.randomUUID().toString(),
            seriesId = UUID.randomUUID().toString(),
            tenancyId = tenancyId,
            createdAt = now,
        )
        database.withTransaction {
            tenancyDao.upsert(tenancy.toEntity())
            linkDao.upsertAll(linkRows)
            shareDao.upsertAll(shareRows)
            rentScheduleDao.insert(scheduleRow)
            outboxDao.enqueue(tenancy.toEntity().toOutbox(actorUserId, now))
            linkRows.forEach { link ->
                outboxDao.enqueue(link.toOutbox(propertyId, actorUserId, now))
            }
            shareRows.forEach { share ->
                outboxDao.enqueue(share.toOutbox(propertyId, tenancyId, actorUserId, now))
            }
            outboxDao.enqueue(scheduleRow.toOutbox(propertyId, actorUserId, now))
        }
        syncScheduler.enqueue(actorUserId)
        return tenancy
    }

    override suspend fun updateRentShares(
        actorUserId: String,
        tenancyId: String,
        effectiveFromDate: LocalDate,
        sharesPerCycleMinor: Map<String, Long>,
    ) {
        val tenancy = tenancyDao.getById(tenancyId) ?: throw TenancyNotFoundException()
        managerAccess.requireManager(actorUserId, tenancy.propertyId)
        val schedule = scheduleInEffect(tenancyId, effectiveFromDate)
        val activeLinks = activeLinks(tenancyId, effectiveFromDate)
        val now = System.currentTimeMillis()
        database.withTransaction {
            val changes = prepareShareSet(
                tenancyId = tenancyId,
                effectiveFromDate = effectiveFromDate,
                activeLinks = activeLinks,
                sharesPerCycleMinor = sharesPerCycleMinor,
                expectedTotalMinor = schedule.amountPerCycleMinor,
            )
            persistShareSet(changes, tenancy.propertyId, tenancyId, actorUserId, now)
        }
        syncScheduler.enqueue(actorUserId)
    }

    override suspend fun reviseRentSchedule(
        actorUserId: String,
        tenancyId: String,
        draft: RentScheduleDraft,
        sharesPerCycleMinor: Map<String, Long>,
    ) {
        val tenancy = tenancyDao.getById(tenancyId) ?: throw TenancyNotFoundException()
        managerAccess.requireManager(actorUserId, tenancy.propertyId)
        require(!draft.effectiveFromDate.isBefore(LocalDate.parse(tenancy.moveInDate))) {
            "Rent schedule changes cannot predate the tenancy."
        }
        val versions = rentScheduleDao.getForTenancy(tenancyId)
        val current = versions
            .filter { version ->
                LocalDate.parse(version.effectiveFromDate) <= draft.effectiveFromDate &&
                    (version.effectiveToDate == null ||
                        LocalDate.parse(version.effectiveToDate) >= draft.effectiveFromDate)
            }
            .maxByOrNull { it.effectiveFromDate }
            ?: throw IllegalStateException("No rent schedule is active on the selected effective date.")
        require(draft.effectiveFromDate > LocalDate.parse(current.effectiveFromDate)) {
            "A rent schedule change must take effect after the current schedule begins."
        }
        require(versions.none { LocalDate.parse(it.effectiveFromDate) >= draft.effectiveFromDate }) {
            "Rent schedule changes must be entered in chronological order."
        }
        val activeLinks = activeLinks(tenancyId, draft.effectiveFromDate)
        val now = System.currentTimeMillis()
        val effectiveTo = draft.effectiveFromDate.minusDays(1).toString()
        val updatedCurrent = current.copy(effectiveToDate = effectiveTo)
        val newVersion = draft.toEntity(
            id = UUID.randomUUID().toString(),
            seriesId = current.seriesId,
            tenancyId = tenancyId,
            createdAt = now,
        )
        database.withTransaction {
            val changes = prepareShareSet(
                tenancyId = tenancyId,
                effectiveFromDate = draft.effectiveFromDate,
                activeLinks = activeLinks,
                sharesPerCycleMinor = sharesPerCycleMinor,
                expectedTotalMinor = draft.amountPerCycleMinor,
            )
            rentScheduleDao.update(updatedCurrent)
            rentScheduleDao.insert(newVersion)
            outboxDao.enqueue(updatedCurrent.toOutbox(tenancy.propertyId, actorUserId, now))
            outboxDao.enqueue(newVersion.toOutbox(tenancy.propertyId, actorUserId, now))
            persistShareSet(changes, tenancy.propertyId, tenancyId, actorUserId, now)
        }
        syncScheduler.enqueue(actorUserId)
    }

    override suspend fun endTenancy(actorUserId: String, tenancyId: String, moveOutDate: LocalDate) {
        val current = tenancyDao.getById(tenancyId) ?: throw TenancyNotFoundException()
        managerAccess.requireManager(actorUserId, current.propertyId)
        val model = current.toModel()
        require(!moveOutDate.isBefore(model.moveInDate)) {
            "Move-out date cannot be before tenancy move-in."
        }
        val links = linkDao.getForTenancy(tenancyId)
        require(links.none { moveOutDate.isBefore(LocalDate.parse(it.moveInDate)) }) {
            "Move-out date cannot be before a co-tenant's move-in date."
        }
        val now = System.currentTimeMillis()
        val updatedTenancy = current.copy(
            moveOutDate = moveOutDate.toString(),
            updatedAtEpochMillis = now,
        )
        val updatedLinks = links.map { link ->
            val existingOut = link.moveOutDate?.let(LocalDate::parse)
            val newOut = existingOut?.let { minOf(it, moveOutDate) } ?: moveOutDate
            link.copy(moveOutDate = newOut.toString())
        }
        database.withTransaction {
            tenancyDao.upsert(updatedTenancy)
            linkDao.upsertAll(updatedLinks)
            outboxDao.enqueue(updatedTenancy.toOutbox(actorUserId, now))
            updatedLinks.forEach { outboxDao.enqueue(it.toOutbox(current.propertyId, actorUserId, now)) }
        }
        syncScheduler.enqueue(actorUserId)
    }

    override suspend fun updateTenantMoveOutDate(
        actorUserId: String,
        tenancyId: String,
        tenantId: String,
        moveOutDate: LocalDate?,
    ) {
        val tenancy = tenancyDao.getById(tenancyId) ?: throw TenancyNotFoundException()
        managerAccess.requireManager(actorUserId, tenancy.propertyId)
        val link = linkDao.get(tenancyId, tenantId)
            ?: throw IllegalArgumentException("Tenant is not part of this tenancy.")
        val moveInDate = LocalDate.parse(link.moveInDate)
        require(moveOutDate == null || !moveOutDate.isBefore(moveInDate)) {
            "Tenant move-out date cannot be before their move-in."
        }
        val tenancyMoveOut = tenancy.moveOutDate?.let(LocalDate::parse)
        require(tenancyMoveOut == null || moveOutDate == null || !moveOutDate.isAfter(tenancyMoveOut)) {
            "Tenant move-out date cannot be after the tenancy ends."
        }
        val updated = link.copy(moveOutDate = moveOutDate?.toString())
        val now = System.currentTimeMillis()
        database.withTransaction {
            linkDao.upsert(updated)
            outboxDao.enqueue(updated.toOutbox(tenancy.propertyId, actorUserId, now))
        }
        syncScheduler.enqueue(actorUserId)
    }

    private suspend fun prepareShareSet(
        tenancyId: String,
        effectiveFromDate: LocalDate,
        activeLinks: List<TenancyTenantLinkEntity>,
        sharesPerCycleMinor: Map<String, Long>,
        expectedTotalMinor: Long,
    ): ShareSetChanges {
        val activeTenantIds = activeLinks.map(TenancyTenantLinkEntity::tenantId).toSet()
        require(sharesPerCycleMinor.keys == activeTenantIds) {
            "Provide one rent share for every tenant active on the effective date."
        }
        require(sharesPerCycleMinor.values.all { it >= 0L }) {
            "Tenant rent shares cannot be negative."
        }
        val sharesTotal = sharesPerCycleMinor.values.fold(java.math.BigInteger.ZERO) { total, amount ->
            total.add(java.math.BigInteger.valueOf(amount))
        }
        require(sharesTotal == java.math.BigInteger.valueOf(expectedTotalMinor)) {
            "Tenant rent shares must sum exactly to the scheduled rent."
        }

        val allVersions = shareDao.getForTenancy(tenancyId)
        val byLinkId = allVersions.groupBy(TenantRentShareVersionEntity::tenancyTenantLinkId)
        val updates = mutableListOf<TenantRentShareVersionEntity>()
        val inserts = mutableListOf<TenantRentShareVersionEntity>()
        activeLinks.forEach { link ->
            val versions = byLinkId[link.id].orEmpty()
            val current = versions
                .filter { LocalDate.parse(it.effectiveFromDate) < effectiveFromDate }
                .maxByOrNull { it.effectiveFromDate }
            val existingAtDate = versions.firstOrNull {
                LocalDate.parse(it.effectiveFromDate) == effectiveFromDate
            }
            val next = versions
                .filter { LocalDate.parse(it.effectiveFromDate) > effectiveFromDate }
                .minByOrNull { it.effectiveFromDate }
            val effectiveTo = next?.let {
                LocalDate.parse(it.effectiveFromDate).minusDays(1).toString()
            }
            if (current != null &&
                (current.effectiveToDate == null ||
                    LocalDate.parse(current.effectiveToDate) >= effectiveFromDate)
            ) {
                updates += current.copy(effectiveToDate = effectiveFromDate.minusDays(1).toString())
            }
            val version = existingAtDate?.copy(
                effectiveToDate = effectiveTo,
                amountPerCycleMinor = sharesPerCycleMinor.getValue(link.tenantId),
            ) ?: TenantRentShareVersionEntity(
                id = UUID.randomUUID().toString(),
                tenancyTenantLinkId = link.id,
                effectiveFromDate = effectiveFromDate.toString(),
                effectiveToDate = effectiveTo,
                amountPerCycleMinor = sharesPerCycleMinor.getValue(link.tenantId),
            )
            if (existingAtDate == null) inserts += version else updates += version
        }
        return ShareSetChanges(updates, inserts)
    }

    private suspend fun persistShareSet(
        changes: ShareSetChanges,
        propertyId: String,
        tenancyId: String,
        actorUserId: String,
        now: Long,
    ) {
        changes.updates.forEach { shareDao.update(it) }
        shareDao.upsertAll(changes.inserts)
        changes.updates.forEach { outboxDao.enqueue(it.toOutbox(propertyId, tenancyId, actorUserId, now)) }
        changes.inserts.forEach { outboxDao.enqueue(it.toOutbox(propertyId, tenancyId, actorUserId, now)) }
    }

    private data class ShareSetChanges(
        val updates: List<TenantRentShareVersionEntity>,
        val inserts: List<TenantRentShareVersionEntity>,
    )

    private suspend fun scheduleInEffect(
        tenancyId: String,
        onDate: LocalDate,
    ): RentScheduleVersionEntity {
        return rentScheduleDao.getForTenancy(tenancyId)
            .filter { version ->
                LocalDate.parse(version.effectiveFromDate) <= onDate &&
                    (version.effectiveToDate == null || LocalDate.parse(version.effectiveToDate) >= onDate)
            }
            .maxByOrNull { it.effectiveFromDate }
            ?: throw IllegalStateException("No rent schedule is active on the selected date.")
    }

    private suspend fun activeLinks(tenancyId: String, onDate: LocalDate): List<TenancyTenantLinkEntity> {
        val tenancy = tenancyDao.getById(tenancyId) ?: throw TenancyNotFoundException()
        return linkDao.getForTenancy(tenancyId).filter { link ->
            val start = maxOf(LocalDate.parse(link.moveInDate), LocalDate.parse(tenancy.moveInDate))
            val end = listOfNotNull(
                link.moveOutDate?.let(LocalDate::parse),
                tenancy.moveOutDate?.let(LocalDate::parse),
            ).minOrNull()
            !start.isAfter(onDate) && (end == null || !end.isBefore(onDate))
        }
    }
}

private fun RentScheduleDraft.toEntity(
    id: String,
    seriesId: String,
    tenancyId: String,
    createdAt: Long,
) = RentScheduleVersionEntity(
    id = id,
    seriesId = seriesId,
    tenancyId = tenancyId,
    amountPerCycleMinor = amountPerCycleMinor,
    cadence = cadence.name,
    firstDueDate = firstDueDate.toString(),
    firstPeriodStartDate = firstPeriodStartDate.toString(),
    firstPeriodEndDate = firstPeriodEndDate.toString(),
    effectiveFromDate = effectiveFromDate.toString(),
    effectiveToDate = null,
    createdAtEpochMillis = createdAt,
)
