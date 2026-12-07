package com.wabi25.rentease.core.data.invoice

import com.wabi25.rentease.core.domain.invoice.InvoiceRepository
import dagger.Binds
import dagger.Module
import dagger.hilt.InstallIn
import dagger.hilt.components.SingletonComponent
import javax.inject.Singleton

@Module
@InstallIn(SingletonComponent::class)
abstract class InvoiceDataModule {
    @Binds
    @Singleton
    abstract fun bindInvoiceRepository(repository: InvoiceRepositoryImpl): InvoiceRepository
}
