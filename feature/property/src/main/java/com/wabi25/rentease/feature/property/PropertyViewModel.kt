package com.wabi25.rentease.feature.property

import android.database.sqlite.SQLiteException
import androidx.lifecycle.SavedStateHandle
import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import com.wabi25.rentease.core.domain.property.ArchivePropertyUseCase
import com.wabi25.rentease.core.domain.property.CreatePropertyUseCase
import com.wabi25.rentease.core.domain.property.CreateUnitUseCase
import com.wabi25.rentease.core.domain.property.PropertyArchivedException
import com.wabi25.rentease.core.domain.property.PropertyCurrencyInUseException
import com.wabi25.rentease.core.domain.property.ObserveArchivedPropertiesUseCase
import com.wabi25.rentease.core.domain.property.ObservePropertyMembersUseCase
import com.wabi25.rentease.core.domain.property.ObservePropertyUseCase
import com.wabi25.rentease.core.domain.property.ObservePropertiesUseCase
import com.wabi25.rentease.core.domain.property.ObserveUnitsUseCase
import com.wabi25.rentease.core.domain.property.RequestPropertySyncUseCase
import com.wabi25.rentease.core.domain.property.RestorePropertyUseCase
import com.wabi25.rentease.core.domain.property.UpdatePropertyUseCase
import com.wabi25.rentease.core.domain.property.UpdateUnitUseCase
import com.wabi25.rentease.core.domain.property.formatMinorUnits
import com.wabi25.rentease.core.domain.property.parseMinorUnits
import com.wabi25.rentease.core.model.Property
import com.wabi25.rentease.core.model.PropertyDraft
import com.wabi25.rentease.core.model.PropertyRole
import com.wabi25.rentease.core.model.RentalUnit
import com.wabi25.rentease.core.model.RentalUnitDraft
import dagger.hilt.android.lifecycle.HiltViewModel
import java.time.ZoneId
import javax.inject.Inject
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.collectLatest
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.launch

enum class PropertyPage {
    OVERVIEW,
    PROPERTY_FORM,
    ARCHIVED,
    UNITS,
    UNIT_FORM,
}

data class PropertyUiState(
    val isLoading: Boolean = true,
    val activeProperties: List<Property> = emptyList(),
    val archivedProperties: List<Property> = emptyList(),
    val selectedPropertyId: String? = null,
    val selectedProperty: Property? = null,
    val selectedRole: PropertyRole? = null,
    val units: List<RentalUnit> = emptyList(),
    val page: PropertyPage = PropertyPage.OVERVIEW,
    val propertyDraft: PropertyDraft? = null,
    val editingPropertyId: String? = null,
    val unitName: String = "",
    val unitRentText: String = "",
    val editingUnitId: String? = null,
    val showArchiveConfirmation: Boolean = false,
    val isSaving: Boolean = false,
    val message: String? = null,
    val errorMessage: String? = null,
) {
    val canManageSelectedProperty: Boolean
        get() = selectedRole == PropertyRole.OWNER || selectedRole == PropertyRole.ADMIN

    val canChangeSelectedCurrency: Boolean
        get() = units.none { it.monthlyDefaultRentMinor != null }
}

@HiltViewModel
class PropertyViewModel @Inject constructor(
    savedStateHandle: SavedStateHandle,
    private val observeProperties: ObservePropertiesUseCase,
    private val observeArchivedProperties: ObserveArchivedPropertiesUseCase,
    private val observeProperty: ObservePropertyUseCase,
    private val observePropertyMembers: ObservePropertyMembersUseCase,
    private val observeUnits: ObserveUnitsUseCase,
    private val createProperty: CreatePropertyUseCase,
    private val updateProperty: UpdatePropertyUseCase,
    private val archiveProperty: ArchivePropertyUseCase,
    private val restoreProperty: RestorePropertyUseCase,
    private val createUnit: CreateUnitUseCase,
    private val updateUnit: UpdateUnitUseCase,
    private val requestPropertySync: RequestPropertySyncUseCase,
) : ViewModel() {
    private val userId: String = checkNotNull(savedStateHandle["userId"])
    private val selectedPropertyId = MutableStateFlow<String?>(null)
    private val mutableState = MutableStateFlow(PropertyUiState())
    val state = mutableState.asStateFlow()

    init {
        requestPropertySync(userId)
        viewModelScope.launch {
            combine(
                observeProperties(userId),
                observeArchivedProperties(userId),
            ) { active, archived -> active to archived }
                .collect { (active, archived) ->
                    mutableState.value = mutableState.value.copy(
                        activeProperties = active,
                        archivedProperties = archived,
                        isLoading = false,
                    )
                    val selectedId = selectedPropertyId.value
                    if (selectedId == null || active.none { it.id == selectedId }) {
                        val nextId = active.firstOrNull()?.id
                        selectedPropertyId.value = nextId
                        mutableState.value = state.value.copy(selectedPropertyId = nextId)
                    }
                }
        }
        observeSelection()
    }

    @OptIn(ExperimentalCoroutinesApi::class)
    private fun observeSelection() {
        viewModelScope.launch {
            selectedPropertyId
                .collectLatest { propertyId ->
                    if (propertyId == null) {
                        mutableState.value = state.value.copy(
                            selectedPropertyId = null,
                            selectedProperty = null,
                            selectedRole = null,
                            units = emptyList(),
                        )
                        return@collectLatest
                    }
                    combine(
                        observeProperty(propertyId),
                        observeUnits(propertyId),
                        observePropertyMembers(propertyId),
                    ) { property, units, members ->
                        Triple(property, units, members)
                    }.collect { (property, units, members) ->
                        mutableState.value = mutableState.value.copy(
                            selectedPropertyId = propertyId,
                            selectedProperty = property,
                            selectedRole = members.firstOrNull { it.userId == userId }?.role,
                            units = units,
                        )
                    }
                }
        }
    }

    fun selectProperty(propertyId: String) {
        if (state.value.activeProperties.any { it.id == propertyId }) {
            selectedPropertyId.value = propertyId
            mutableState.value = state.value.copy(selectedPropertyId = propertyId, message = null)
        }
    }

    fun openNewProperty() {
        mutableState.value = state.value.copy(
            page = PropertyPage.PROPERTY_FORM,
            editingPropertyId = null,
            propertyDraft = PropertyDraft(
                name = "",
                street = "",
                city = "",
                region = "",
                postalCode = "",
                currencyCode = "PHP",
                timeZoneId = ZoneId.systemDefault().id,
            ),
            errorMessage = null,
        )
    }

    fun openEditProperty() {
        val property = state.value.selectedProperty ?: return
        if (!state.value.canManageSelectedProperty) return
        mutableState.value = state.value.copy(
            page = PropertyPage.PROPERTY_FORM,
            editingPropertyId = property.id,
            propertyDraft = property.toDraft(),
            errorMessage = null,
        )
    }

    fun updatePropertyDraft(transform: (PropertyDraft) -> PropertyDraft) {
        val current = state.value.propertyDraft ?: return
        mutableState.value = state.value.copy(propertyDraft = transform(current), errorMessage = null)
    }

    fun saveProperty() {
        val draft = state.value.propertyDraft ?: return
        if (state.value.isSaving) return
        viewModelScope.launch {
            mutableState.value = state.value.copy(isSaving = true, errorMessage = null)
            try {
                val editingId = state.value.editingPropertyId
                val property = if (editingId == null) {
                    createProperty(userId, draft)
                } else {
                    updateProperty(userId, editingId, draft)
                }
                selectedPropertyId.value = property.id
                mutableState.value = state.value.copy(
                    page = PropertyPage.OVERVIEW,
                    editingPropertyId = null,
                    propertyDraft = null,
                    isSaving = false,
                    message = if (editingId == null) "Property created." else "Property updated.",
                )
            } catch (exception: CancellationException) {
                throw exception
            } catch (exception: IllegalArgumentException) {
                showError(exception.message ?: "Check the property details and try again.")
            } catch (exception: IllegalStateException) {
                showError(exception.message ?: "The property could not be saved.")
            } catch (exception: SQLiteException) {
                showError("Property could not be saved locally: ${exception.localizedMessage}")
            }
        }
    }

    fun openArchivedProperties() {
        mutableState.value = state.value.copy(page = PropertyPage.ARCHIVED, errorMessage = null)
    }

    fun openOverview() {
        mutableState.value = state.value.copy(
            page = PropertyPage.OVERVIEW,
            propertyDraft = null,
            editingPropertyId = null,
            editingUnitId = null,
            errorMessage = null,
        )
    }

    fun requestArchive() {
        if (state.value.canManageSelectedProperty && state.value.selectedProperty != null) {
            mutableState.value = state.value.copy(showArchiveConfirmation = true)
        }
    }

    fun dismissArchiveConfirmation() {
        mutableState.value = state.value.copy(showArchiveConfirmation = false)
    }

    fun confirmArchive() {
        val propertyId = state.value.selectedProperty?.id ?: return
        if (!state.value.canManageSelectedProperty) return
        viewModelScope.launch {
            mutableState.value = state.value.copy(showArchiveConfirmation = false)
            try {
                archiveProperty(userId, propertyId)
                mutableState.value = state.value.copy(message = "Property archived.")
            } catch (exception: CancellationException) {
                throw exception
            } catch (exception: IllegalStateException) {
                showError(exception.message ?: "Property could not be archived.")
            } catch (exception: SQLiteException) {
                showError("Property could not be archived locally: ${exception.localizedMessage}")
            }
        }
    }

    fun restore(propertyId: String) {
        viewModelScope.launch {
            try {
                restoreProperty(userId, propertyId)
                selectedPropertyId.value = propertyId
                mutableState.value = state.value.copy(selectedPropertyId = propertyId)
                mutableState.value = state.value.copy(
                    page = PropertyPage.OVERVIEW,
                    message = "Property restored.",
                )
            } catch (exception: CancellationException) {
                throw exception
            } catch (exception: IllegalStateException) {
                showError(exception.message ?: "Property could not be restored.")
            } catch (exception: SQLiteException) {
                showError("Property could not be restored locally: ${exception.localizedMessage}")
            }
        }
    }

    fun openUnits() {
        if (state.value.selectedProperty != null) {
            mutableState.value = state.value.copy(page = PropertyPage.UNITS, errorMessage = null)
        }
    }

    fun openNewUnit() {
        if (!state.value.canManageSelectedProperty) return
        mutableState.value = state.value.copy(
            page = PropertyPage.UNIT_FORM,
            editingUnitId = null,
            unitName = "",
            unitRentText = "",
            errorMessage = null,
        )
    }

    fun openEditUnit(unit: RentalUnit) {
        if (!state.value.canManageSelectedProperty) return
        val currencyCode = state.value.selectedProperty?.currencyCode ?: return
        mutableState.value = state.value.copy(
            page = PropertyPage.UNIT_FORM,
            editingUnitId = unit.id,
            unitName = unit.name,
            unitRentText = unit.monthlyDefaultRentMinor?.let {
                formatMinorUnits(it, currencyCode)
            }.orEmpty(),
            errorMessage = null,
        )
    }

    fun updateUnitName(name: String) {
        mutableState.value = state.value.copy(unitName = name, errorMessage = null)
    }

    fun updateUnitRent(text: String) {
        mutableState.value = state.value.copy(unitRentText = text, errorMessage = null)
    }

    fun saveUnit() {
        val property = state.value.selectedProperty ?: return
        if (state.value.isSaving || !state.value.canManageSelectedProperty) return
        viewModelScope.launch {
            mutableState.value = state.value.copy(isSaving = true, errorMessage = null)
            try {
                val draft = RentalUnitDraft(
                    name = state.value.unitName,
                    monthlyDefaultRentMinor = parseMinorUnits(
                        state.value.unitRentText,
                        property.currencyCode,
                    ),
                )
                val editingId = state.value.editingUnitId
                if (editingId == null) {
                    createUnit(userId, property.id, draft)
                } else {
                    updateUnit(userId, editingId, draft)
                }
                mutableState.value = state.value.copy(
                    page = PropertyPage.UNITS,
                    editingUnitId = null,
                    unitName = "",
                    unitRentText = "",
                    isSaving = false,
                    message = if (editingId == null) "Unit added." else "Unit updated.",
                )
            } catch (exception: CancellationException) {
                throw exception
            } catch (exception: IllegalArgumentException) {
                showError(exception.message ?: "Check the unit details and try again.")
            } catch (exception: ArithmeticException) {
                showError("Enter an amount that can be represented in this currency.")
            } catch (exception: IllegalStateException) {
                showError(exception.message ?: "Unit could not be saved.")
            } catch (exception: SQLiteException) {
                showError("Unit could not be saved locally: ${exception.localizedMessage}")
            }
        }
    }

    private fun showError(message: String) {
        mutableState.value = state.value.copy(isSaving = false, errorMessage = message)
    }

    private fun Property.toDraft() = PropertyDraft(
        name = name,
        street = street.orEmpty(),
        city = city.orEmpty(),
        region = region.orEmpty(),
        postalCode = postalCode.orEmpty(),
        currencyCode = currencyCode,
        timeZoneId = timeZoneId,
    )
}
