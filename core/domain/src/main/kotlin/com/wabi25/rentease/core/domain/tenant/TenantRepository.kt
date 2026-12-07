package com.wabi25.rentease.core.domain.tenant

import com.wabi25.rentease.core.model.Tenant
import com.wabi25.rentease.core.model.TenantDraft
import kotlinx.coroutines.flow.Flow

interface TenantRepository {
    fun observeTenants(propertyId: String): Flow<List<Tenant>>

    suspend fun createTenant(actorUserId: String, propertyId: String, draft: TenantDraft): Tenant

    suspend fun updateTenant(actorUserId: String, tenantId: String, draft: TenantDraft): Tenant
}
