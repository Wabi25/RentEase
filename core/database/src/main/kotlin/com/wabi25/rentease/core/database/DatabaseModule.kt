package com.wabi25.rentease.core.database

import android.content.Context
import androidx.room.Room
import dagger.Module
import dagger.Provides
import dagger.hilt.InstallIn
import dagger.hilt.android.qualifiers.ApplicationContext
import dagger.hilt.components.SingletonComponent
import javax.inject.Singleton

@Module
@InstallIn(SingletonComponent::class)
object DatabaseModule {
    @Provides
    @Singleton
    fun provideDatabase(@ApplicationContext context: Context): RentEaseDatabase =
        Room.databaseBuilder(context, RentEaseDatabase::class.java, "rentease.db")
            .addMigrations(
                RentEaseDatabase.MIGRATION_1_2,
                RentEaseDatabase.MIGRATION_2_3,
                RentEaseDatabase.MIGRATION_3_4,
                RentEaseDatabase.MIGRATION_4_5,
            )
            .build()

    @Provides
    fun providePropertyDao(database: RentEaseDatabase): PropertyDao = database.propertyDao()

    @Provides
    fun providePropertyMemberDao(database: RentEaseDatabase): PropertyMemberDao =
        database.propertyMemberDao()

    @Provides
    fun provideRentalUnitDao(database: RentEaseDatabase): RentalUnitDao = database.rentalUnitDao()

    @Provides
    fun provideSyncOutboxDao(database: RentEaseDatabase): SyncOutboxDao =
        database.syncOutboxDao()

    @Provides
    fun provideTenantDao(database: RentEaseDatabase): TenantDao = database.tenantDao()

    @Provides
    fun provideTenancyDao(database: RentEaseDatabase): TenancyDao = database.tenancyDao()

    @Provides
    fun provideTenancyTenantLinkDao(database: RentEaseDatabase): TenancyTenantLinkDao =
        database.tenancyTenantLinkDao()

    @Provides
    fun provideTenantRentShareDao(database: RentEaseDatabase): TenantRentShareDao =
        database.tenantRentShareDao()

    @Provides
    fun provideRentScheduleDao(database: RentEaseDatabase): RentScheduleDao =
        database.rentScheduleDao()

    @Provides
    fun provideAdditionalChargeRuleDao(database: RentEaseDatabase): AdditionalChargeRuleDao =
        database.additionalChargeRuleDao()

    @Provides
    fun provideChargeEntryDao(database: RentEaseDatabase): ChargeEntryDao =
        database.chargeEntryDao()

    @Provides
    fun provideChargeTenantAllocationDao(database: RentEaseDatabase): ChargeTenantAllocationDao =
        database.chargeTenantAllocationDao()

    @Provides
    fun provideInvoiceDao(database: RentEaseDatabase): InvoiceDao = database.invoiceDao()

    @Provides
    fun provideInvoiceLineDao(database: RentEaseDatabase): InvoiceLineDao = database.invoiceLineDao()

    @Provides
    fun provideInvoiceSettingsDao(database: RentEaseDatabase): InvoiceSettingsDao =
        database.invoiceSettingsDao()

    @Provides
    fun provideInvoiceSyncCursorDao(database: RentEaseDatabase): InvoiceSyncCursorDao =
        database.invoiceSyncCursorDao()

    @Provides
    fun provideInvoiceAssetDao(database: RentEaseDatabase): InvoiceAssetDao = database.invoiceAssetDao()

    @Provides
    @Singleton
    fun provideBackendCacheDao(provider: BackendCacheDatabaseProvider): BackendCacheDao = provider
}
