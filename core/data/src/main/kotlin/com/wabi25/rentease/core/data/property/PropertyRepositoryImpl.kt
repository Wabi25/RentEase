package com.wabi25.rentease.core.data.property

import androidx.room.withTransaction
import com.wabi25.rentease.core.database.PropertyDao
import com.wabi25.rentease.core.database.PropertyEntity
import com.wabi25.rentease.core.database.PropertyMemberDao
import com.wabi25.rentease.core.database.PropertyMemberEntity
import com.wabi25.rentease.core.database.RentEaseDatabase
import com.wabi25.rentease.core.database.RentalUnitDao
import com.wabi25.rentease.core.database.RentalUnitEntity
import com.wabi25.rentease.core.database.SyncOutboxDao
import com.wabi25.rentease.core.database.SyncOutboxEntity
import com.wabi25.rentease.core.domain.property.PropertyRepository
import com.wabi25.rentease.core.domain.property.PropertyArchivedException
import com.wabi25.rentease.core.domain.property.PropertyCurrencyInUseException
import com.wabi25.rentease.core.model.Property
import com.wabi25.rentease.core.model.PropertyDraft
import com.wabi25.rentease.core.model.PropertyMember
import com.wabi25.rentease.core.domain.property.PropertyNotFoundException
import com.wabi25.rentease.core.domain.property.PropertyPermissionException
import com.wabi25.rentease.core.domain.property.UnitNotFoundException
import com.wabi25.rentease.core.model.PropertyRole
import com.wabi25.rentease.core.model.RentalUnit
import com.wabi25.rentease.core.model.RentalUnitDraft
import com.wabi25.rentease.core.sync.property.PropertySyncScheduler
import java.util.UUID
import javax.inject.Inject
import javax.inject.Singleton
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.map
import org.json.JSONObject

@Singleton
class PropertyRepositoryImpl @Inject constructor(
    private val database: RentEaseDatabase,
    private val propertyDao: PropertyDao,
    private val memberDao: PropertyMemberDao,
    private val unitDao: RentalUnitDao,
    private val outboxDao: SyncOutboxDao,
    private val syncScheduler: PropertySyncScheduler,
) : PropertyRepository {
    override fun observeProperties(userId: String): Flow<List<Property>> =
        propertyDao.observeActiveForUser(userId).map { properties -> properties.map(PropertyEntity::toModel) }

    override fun observeArchivedProperties(userId: String): Flow<List<Property>> =
        propertyDao.observeArchivedForUser(userId).map { properties -> properties.map(PropertyEntity::toModel) }

    override fun observeProperty(propertyId: String): Flow<Property?> =
        propertyDao.observeById(propertyId).map { it?.toModel() }

    override fun observeMembers(propertyId: String): Flow<List<PropertyMember>> =
        memberDao.observeForProperty(propertyId).map { members -> members.map(PropertyMemberEntity::toModel) }

    override fun observeUnits(propertyId: String): Flow<List<RentalUnit>> =
        unitDao.observeForProperty(propertyId).map { units -> units.map(RentalUnitEntity::toModel) }

    override suspend fun createProperty(ownerUserId: String, draft: PropertyDraft): Property {
        require(ownerUserId.isNotBlank()) { "A signed-in user is required to create a property." }
        val now = System.currentTimeMillis()
        val property = Property(
            id = UUID.randomUUID().toString(),
            name = draft.name,
            street = draft.street,
            city = draft.city,
            region = draft.region,
            postalCode = draft.postalCode,
            currencyCode = draft.currencyCode,
            timeZoneId = draft.timeZoneId,
            archivedAtEpochMillis = null,
            createdAtEpochMillis = now,
            updatedAtEpochMillis = now,
        )
        val ownerMember = PropertyMember(
            propertyId = property.id,
            userId = ownerUserId,
            role = PropertyRole.OWNER,
            createdAtEpochMillis = now,
        )

        database.withTransaction {
            propertyDao.upsert(property.toEntity())
            memberDao.upsert(ownerMember.toEntity())
            outboxDao.enqueue(property.toOutboxEntry(ownerUserId, now, "createProperty"))
        }
        syncScheduler.enqueue(ownerUserId)
        return property
    }

    override suspend fun updateProperty(
        actorUserId: String,
        propertyId: String,
        draft: PropertyDraft,
    ): Property {
        requireManager(propertyId, actorUserId)
        val current = propertyDao.getById(propertyId) ?: throw PropertyNotFoundException()
        if (current.archivedAtEpochMillis != null) throw PropertyArchivedException()
        if (current.currencyCode != draft.currencyCode &&
            unitDao.getForProperty(propertyId).any { it.monthlyDefaultRentMinor != null }
        ) {
            throw PropertyCurrencyInUseException()
        }
        val updated = current.toModel().copy(
            name = draft.name,
            street = draft.street,
            city = draft.city,
            region = draft.region,
            postalCode = draft.postalCode,
            currencyCode = draft.currencyCode,
            timeZoneId = draft.timeZoneId,
            updatedAtEpochMillis = System.currentTimeMillis(),
        )
        writeProperty(actorUserId, updated, "updateProperty")
        return updated
    }

    override suspend fun archiveProperty(actorUserId: String, propertyId: String) {
        requireManager(propertyId, actorUserId)
        val current = propertyDao.getById(propertyId) ?: throw PropertyNotFoundException()
        if (current.archivedAtEpochMillis != null) return
        writeProperty(
            actorUserId,
            current.toModel().copy(
                archivedAtEpochMillis = System.currentTimeMillis(),
                updatedAtEpochMillis = System.currentTimeMillis(),
            ),
            "archiveProperty",
        )
    }

    override suspend fun restoreProperty(actorUserId: String, propertyId: String) {
        requireManager(propertyId, actorUserId)
        val current = propertyDao.getById(propertyId) ?: throw PropertyNotFoundException()
        if (current.archivedAtEpochMillis == null) return
        writeProperty(
            actorUserId,
            current.toModel().copy(
                archivedAtEpochMillis = null,
                updatedAtEpochMillis = System.currentTimeMillis(),
            ),
            "restoreProperty",
        )
    }

    override suspend fun createUnit(
        actorUserId: String,
        propertyId: String,
        draft: RentalUnitDraft,
    ): RentalUnit {
        requireManager(propertyId, actorUserId)
        val property = propertyDao.getById(propertyId) ?: throw PropertyNotFoundException()
        if (property.archivedAtEpochMillis != null) throw PropertyArchivedException()
        val now = System.currentTimeMillis()
        val unit = RentalUnit(
            id = UUID.randomUUID().toString(),
            propertyId = propertyId,
            name = draft.name,
            monthlyDefaultRentMinor = draft.monthlyDefaultRentMinor,
            createdAtEpochMillis = now,
            updatedAtEpochMillis = now,
        )
        database.withTransaction {
            unitDao.upsert(unit.toEntity())
            outboxDao.enqueue(unit.toOutboxEntry(actorUserId, now))
        }
        syncScheduler.enqueue(actorUserId)
        return unit
    }

    override suspend fun updateUnit(
        actorUserId: String,
        unitId: String,
        draft: RentalUnitDraft,
    ): RentalUnit {
        val current = unitDao.getById(unitId) ?: throw UnitNotFoundException()
        requireManager(current.propertyId, actorUserId)
        val property = propertyDao.getById(current.propertyId) ?: throw PropertyNotFoundException()
        if (property.archivedAtEpochMillis != null) throw PropertyArchivedException()
        val updated = current.toModel().copy(
            name = draft.name,
            monthlyDefaultRentMinor = draft.monthlyDefaultRentMinor,
            updatedAtEpochMillis = System.currentTimeMillis(),
        )
        database.withTransaction {
            unitDao.upsert(updated.toEntity())
            outboxDao.enqueue(updated.toOutboxEntry(actorUserId, updated.updatedAtEpochMillis))
        }
        syncScheduler.enqueue(actorUserId)
        return updated
    }

    override fun requestSync(userId: String) {
        if (userId.isNotBlank()) syncScheduler.enqueue(userId)
    }

    private suspend fun writeProperty(actorUserId: String, property: Property, operation: String) {
        database.withTransaction {
            propertyDao.upsert(property.toEntity())
            outboxDao.enqueue(
                property.toOutboxEntry(actorUserId, property.updatedAtEpochMillis, operation),
            )
        }
        syncScheduler.enqueue(actorUserId)
    }

    private suspend fun requireManager(propertyId: String, userId: String) {
        val member = memberDao.get(propertyId, userId) ?: throw PropertyPermissionException()
        val role = try {
            PropertyRole.valueOf(member.role)
        } catch (exception: IllegalArgumentException) {
            throw IllegalStateException("Unknown property member role: ${member.role}", exception)
        }
        if (role == PropertyRole.VIEWER || role == PropertyRole.TENANT) throw PropertyPermissionException()
    }
}

private fun Property.toEntity() = PropertyEntity(
    id = id,
    name = name,
    street = street,
    city = city,
    region = region,
    postalCode = postalCode,
    currencyCode = currencyCode,
    timeZoneId = timeZoneId,
    archivedAtEpochMillis = archivedAtEpochMillis,
    createdAtEpochMillis = createdAtEpochMillis,
    updatedAtEpochMillis = updatedAtEpochMillis,
)

private fun PropertyEntity.toModel() = Property(
    id = id,
    name = name,
    street = street,
    city = city,
    region = region,
    postalCode = postalCode,
    currencyCode = currencyCode,
    timeZoneId = timeZoneId,
    archivedAtEpochMillis = archivedAtEpochMillis,
    createdAtEpochMillis = createdAtEpochMillis,
    updatedAtEpochMillis = updatedAtEpochMillis,
)

private fun PropertyMember.toEntity() = PropertyMemberEntity(
    propertyId = propertyId,
    userId = userId,
    role = role.name,
    createdAtEpochMillis = createdAtEpochMillis,
)

private fun PropertyMemberEntity.toModel() = PropertyMember(
    propertyId = propertyId,
    userId = userId,
    role = try {
        PropertyRole.valueOf(role)
    } catch (exception: IllegalArgumentException) {
        throw IllegalStateException("Unknown property member role: $role", exception)
    },
    createdAtEpochMillis = createdAtEpochMillis,
)

private fun RentalUnit.toEntity() = RentalUnitEntity(
    id = id,
    propertyId = propertyId,
    name = name,
    monthlyDefaultRentMinor = monthlyDefaultRentMinor,
    createdAtEpochMillis = createdAtEpochMillis,
    updatedAtEpochMillis = updatedAtEpochMillis,
)

private fun RentalUnitEntity.toModel() = RentalUnit(
    id = id,
    propertyId = propertyId,
    name = name,
    monthlyDefaultRentMinor = monthlyDefaultRentMinor,
    createdAtEpochMillis = createdAtEpochMillis,
    updatedAtEpochMillis = updatedAtEpochMillis,
)

private fun Property.toOutboxEntry(ownerUserId: String, atMillis: Long, operation: String) = SyncOutboxEntity(
    ownerUserId = ownerUserId,
    resourcePath = "properties/$id",
    payloadJson = JSONObject()
        .put("operation", operation)
        .put("id", id)
        .put("name", name)
        .put("street", street ?: JSONObject.NULL)
        .put("city", city ?: JSONObject.NULL)
        .put("region", region ?: JSONObject.NULL)
        .put("postalCode", postalCode ?: JSONObject.NULL)
        .put("currencyCode", currencyCode)
        .put("timeZoneId", timeZoneId)
        .put("archivedAtEpochMillis", archivedAtEpochMillis ?: JSONObject.NULL)
        .put("createdAtEpochMillis", createdAtEpochMillis)
        .put("updatedAtEpochMillis", updatedAtEpochMillis)
        .toString(),
    createdAtEpochMillis = atMillis,
)

private fun RentalUnit.toOutboxEntry(ownerUserId: String, atMillis: Long) = SyncOutboxEntity(
    ownerUserId = ownerUserId,
    resourcePath = "properties/$propertyId/units/$id",
    payloadJson = JSONObject()
        .put("id", id)
        .put("propertyId", propertyId)
        .put("name", name)
        .put("monthlyDefaultRentMinor", monthlyDefaultRentMinor ?: JSONObject.NULL)
        .put("createdAtEpochMillis", createdAtEpochMillis)
        .put("updatedAtEpochMillis", updatedAtEpochMillis)
        .toString(),
    createdAtEpochMillis = atMillis,
)
