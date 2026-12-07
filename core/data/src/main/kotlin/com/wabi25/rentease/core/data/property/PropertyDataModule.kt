package com.wabi25.rentease.core.data.property

import com.wabi25.rentease.core.domain.property.PropertyRepository
import dagger.Binds
import dagger.Module
import dagger.hilt.InstallIn
import dagger.hilt.components.SingletonComponent
import javax.inject.Singleton

@Module
@InstallIn(SingletonComponent::class)
abstract class PropertyDataModule {
    @Binds
    @Singleton
    abstract fun bindPropertyRepository(repository: PropertyRepositoryImpl): PropertyRepository
}
