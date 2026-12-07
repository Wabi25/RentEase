package com.wabi25.rentease.core.domain.property

import com.wabi25.rentease.core.model.Property
import com.wabi25.rentease.core.model.PropertyDraft
import com.wabi25.rentease.core.model.PropertyMember
import com.wabi25.rentease.core.model.RentalUnit
import com.wabi25.rentease.core.model.RentalUnitDraft
import java.time.DateTimeException
import java.time.ZoneId
import java.util.Currency
import javax.inject.Inject
import kotlinx.coroutines.flow.Flow

class ObservePropertiesUseCase @Inject constructor(
    private val repository: PropertyRepository,
) {
    operator fun invoke(userId: String): Flow<List<Property>> = repository.observeProperties(userId)
}

class ObserveArchivedPropertiesUseCase @Inject constructor(
    private val repository: PropertyRepository,
) {
    operator fun invoke(userId: String): Flow<List<Property>> =
        repository.observeArchivedProperties(userId)
}

class ObservePropertyUseCase @Inject constructor(
    private val repository: PropertyRepository,
) {
    operator fun invoke(propertyId: String): Flow<Property?> = repository.observeProperty(propertyId)
}

class ObservePropertyMembersUseCase @Inject constructor(
    private val repository: PropertyRepository,
) {
    operator fun invoke(propertyId: String): Flow<List<PropertyMember>> =
        repository.observeMembers(propertyId)
}

class ObserveUnitsUseCase @Inject constructor(
    private val repository: PropertyRepository,
) {
    operator fun invoke(propertyId: String): Flow<List<RentalUnit>> =
        repository.observeUnits(propertyId)
}

class CreatePropertyUseCase @Inject constructor(
    private val repository: PropertyRepository,
) {
    suspend operator fun invoke(ownerUserId: String, draft: PropertyDraft): Property {
        val normalized = draft.normalized()
        validatePropertyDraft(normalized)
        return repository.createProperty(ownerUserId, normalized)
    }
}

class UpdatePropertyUseCase @Inject constructor(
    private val repository: PropertyRepository,
) {
    suspend operator fun invoke(actorUserId: String, propertyId: String, draft: PropertyDraft): Property {
        val normalized = draft.normalized()
        validatePropertyDraft(normalized)
        return repository.updateProperty(actorUserId, propertyId, normalized)
    }
}

class ArchivePropertyUseCase @Inject constructor(
    private val repository: PropertyRepository,
) {
    suspend operator fun invoke(actorUserId: String, propertyId: String) =
        repository.archiveProperty(actorUserId, propertyId)
}

class RestorePropertyUseCase @Inject constructor(
    private val repository: PropertyRepository,
) {
    suspend operator fun invoke(actorUserId: String, propertyId: String) =
        repository.restoreProperty(actorUserId, propertyId)
}

class CreateUnitUseCase @Inject constructor(
    private val repository: PropertyRepository,
) {
    suspend operator fun invoke(
        actorUserId: String,
        propertyId: String,
        draft: RentalUnitDraft,
    ): RentalUnit {
        validateUnitDraft(draft)
        return repository.createUnit(actorUserId, propertyId, draft.normalized())
    }
}

class UpdateUnitUseCase @Inject constructor(
    private val repository: PropertyRepository,
) {
    suspend operator fun invoke(
        actorUserId: String,
        unitId: String,
        draft: RentalUnitDraft,
    ): RentalUnit {
        validateUnitDraft(draft)
        return repository.updateUnit(actorUserId, unitId, draft.normalized())
    }
}

class RequestPropertySyncUseCase @Inject constructor(
    private val repository: PropertyRepository,
) {
    operator fun invoke(userId: String) = repository.requestSync(userId)
}

fun validatePropertyDraft(draft: PropertyDraft) {
    require(draft.name.isNotBlank()) { "Property name is required." }
    require(draft.currencyCode == draft.currencyCode.uppercase()) { "Choose a valid ISO currency." }
    try {
        Currency.getInstance(draft.currencyCode)
    } catch (exception: IllegalArgumentException) {
        throw IllegalArgumentException("Choose a valid ISO currency.", exception)
    }
    try {
        ZoneId.of(draft.timeZoneId)
    } catch (exception: DateTimeException) {
        throw IllegalArgumentException("Choose a valid IANA time zone.", exception)
    }
}

fun validateUnitDraft(draft: RentalUnitDraft) {
    require(draft.name.isNotBlank()) { "Unit name is required." }
    require(draft.monthlyDefaultRentMinor?.let { it >= 0L } ?: true) {
        "Default rent cannot be negative."
    }
}

private fun PropertyDraft.normalized() = copy(
    name = name.trim(),
    street = street.normalizedOptional(),
    city = city.normalizedOptional(),
    region = region.normalizedOptional(),
    postalCode = postalCode.normalizedOptional(),
    currencyCode = currencyCode.trim().uppercase(),
    timeZoneId = timeZoneId.trim(),
)

private fun RentalUnitDraft.normalized() = copy(
    name = name.trim(),
)

private fun String?.normalizedOptional(): String? = this?.trim()?.takeIf(String::isNotEmpty)
