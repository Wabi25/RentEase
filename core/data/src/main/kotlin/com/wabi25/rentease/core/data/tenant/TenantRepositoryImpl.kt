package com.wabi25.rentease.core.data.tenant

import androidx.room.withTransaction
import com.wabi25.rentease.core.database.RentEaseDatabase
import com.wabi25.rentease.core.database.SyncOutboxDao
import com.wabi25.rentease.core.database.TenantDao
import com.wabi25.rentease.core.domain.tenant.TenantRepository
import com.wabi25.rentease.core.model.Tenant
import com.wabi25.rentease.core.model.TenantDraft
import com.wabi25.rentease.core.sync.property.PropertySyncScheduler
import java.util.UUID
import javax.inject.Inject
import javax.inject.Singleton
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.map

@Singleton
class TenantRepositoryImpl @Inject constructor(
    private val database: RentEaseDatabase,
    private val tenantDao: TenantDao,
    private val outboxDao: SyncOutboxDao,
    private val managerAccess: PropertyManagerAccess,
    private val syncScheduler: PropertySyncScheduler,
) : TenantRepository {
    override fun observeTenants(propertyId: String): Flow<List<Tenant>> =
        tenantDao.observeForProperty(propertyId).map { tenants -> tenants.map { it.toModel() } }

    override suspend fun createTenant(
        actorUserId: String,
        propertyId: String,
        draft: TenantDraft,
    ): Tenant {
        managerAccess.requireManager(actorUserId, propertyId)
        val now = System.currentTimeMillis()
        val tenant = Tenant(
            id = UUID.randomUUID().toString(),
            propertyId = propertyId,
            displayName = draft.displayName,
            email = draft.email,
            phone = draft.phone,
            createdAtEpochMillis = now,
            updatedAtEpochMillis = now,
        )
        val entity = tenant.toEntity()
        database.withTransaction {
            tenantDao.upsert(entity)
            outboxDao.enqueue(entity.toOutbox(actorUserId, now))
        }
        syncScheduler.enqueue(actorUserId)
        return tenant
    }

    override suspend fun updateTenant(
        actorUserId: String,
        tenantId: String,
        draft: TenantDraft,
    ): Tenant {
        val current = tenantDao.getById(tenantId)
            ?: throw IllegalStateException("Tenant was not found.")
        managerAccess.requireManager(actorUserId, current.propertyId)
        val now = System.currentTimeMillis()
        val updated = current.copy(
            displayName = draft.displayName,
            email = draft.email,
            phone = draft.phone,
            updatedAtEpochMillis = now,
        )
        database.withTransaction {
            tenantDao.upsert(updated)
            outboxDao.enqueue(updated.toOutbox(actorUserId, now))
        }
        syncScheduler.enqueue(actorUserId)
        return updated.toModel()
    }
}
