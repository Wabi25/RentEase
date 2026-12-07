package com.wabi25.rentease.core.domain.tenant

import com.wabi25.rentease.core.model.Tenant
import com.wabi25.rentease.core.model.TenantDraft
import com.wabi25.rentease.core.domain.billing.normalizeTenantDraft
import javax.inject.Inject
import kotlinx.coroutines.flow.Flow

class ObserveTenantsUseCase @Inject constructor(
    private val repository: TenantRepository,
) {
    operator fun invoke(propertyId: String): Flow<List<Tenant>> = repository.observeTenants(propertyId)
}

class CreateTenantUseCase @Inject constructor(
    private val repository: TenantRepository,
) {
    suspend operator fun invoke(actorUserId: String, propertyId: String, draft: TenantDraft): Tenant =
        repository.createTenant(actorUserId, propertyId, normalizeTenantDraft(draft))
}

class UpdateTenantUseCase @Inject constructor(
    private val repository: TenantRepository,
) {
    suspend operator fun invoke(actorUserId: String, tenantId: String, draft: TenantDraft): Tenant =
        repository.updateTenant(actorUserId, tenantId, normalizeTenantDraft(draft))
}
