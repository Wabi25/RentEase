package com.wabi25.rentease.core.domain.property

import com.wabi25.rentease.core.model.Property
import com.wabi25.rentease.core.model.PropertyDraft
import com.wabi25.rentease.core.model.PropertyMember
import com.wabi25.rentease.core.model.RentalUnit
import com.wabi25.rentease.core.model.RentalUnitDraft
import kotlinx.coroutines.flow.Flow

interface PropertyRepository {
    fun observeProperties(userId: String): Flow<List<Property>>

    fun observeArchivedProperties(userId: String): Flow<List<Property>>

    fun observeProperty(propertyId: String): Flow<Property?>

    fun observeMembers(propertyId: String): Flow<List<PropertyMember>>

    fun observeUnits(propertyId: String): Flow<List<RentalUnit>>

    suspend fun createProperty(ownerUserId: String, draft: PropertyDraft): Property

    suspend fun updateProperty(actorUserId: String, propertyId: String, draft: PropertyDraft): Property

    suspend fun archiveProperty(actorUserId: String, propertyId: String)

    suspend fun restoreProperty(actorUserId: String, propertyId: String)

    suspend fun createUnit(actorUserId: String, propertyId: String, draft: RentalUnitDraft): RentalUnit

    suspend fun updateUnit(actorUserId: String, unitId: String, draft: RentalUnitDraft): RentalUnit

    fun requestSync(userId: String)
}

class PropertyNotFoundException : IllegalStateException("Property was not found.")

class UnitNotFoundException : IllegalStateException("Unit was not found.")

class PropertyPermissionException : IllegalStateException("You do not have permission to change this property.")

class PropertyArchivedException : IllegalStateException("Restore this property before editing it.")

class PropertyCurrencyInUseException :
    IllegalStateException("Clear the units' default rents before changing the property currency.")
