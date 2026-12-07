package com.wabi25.rentease.core.data.tenant

import com.wabi25.rentease.core.domain.billing.BillingRepository
import com.wabi25.rentease.core.domain.tenant.TenancyRepository
import com.wabi25.rentease.core.domain.tenant.TenantRepository
import dagger.Binds
import dagger.Module
import dagger.hilt.InstallIn
import dagger.hilt.components.SingletonComponent
import javax.inject.Singleton

@Module
@InstallIn(SingletonComponent::class)
abstract class TenantBillingDataModule {
    @Binds
    @Singleton
    abstract fun bindTenantRepository(repository: TenantRepositoryImpl): TenantRepository

    @Binds
    @Singleton
    abstract fun bindTenancyRepository(repository: TenancyRepositoryImpl): TenancyRepository

    @Binds
    @Singleton
    abstract fun bindBillingRepository(repository: BillingRepositoryImpl): BillingRepository
}
