package com.wabi25.rentease.feature.tenant

import androidx.lifecycle.SavedStateHandle
import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import com.wabi25.rentease.core.domain.billing.firstPeriodEndDate
import com.wabi25.rentease.core.domain.property.ObservePropertyUseCase
import com.wabi25.rentease.core.domain.property.ObservePropertyMembersUseCase
import com.wabi25.rentease.core.domain.property.ObserveUnitsUseCase
import com.wabi25.rentease.core.domain.property.parseMinorUnits
import com.wabi25.rentease.core.domain.tenant.CreateTenancyUseCase
import com.wabi25.rentease.core.domain.tenant.CreateTenantUseCase
import com.wabi25.rentease.core.domain.tenant.ObserveTenanciesUseCase
import com.wabi25.rentease.core.domain.tenant.ObserveTenantsUseCase
import com.wabi25.rentease.core.domain.tenant.EndTenancyUseCase
import com.wabi25.rentease.core.domain.tenant.UpdateTenantUseCase
import com.wabi25.rentease.core.model.BillingCadence
import com.wabi25.rentease.core.model.Property
import com.wabi25.rentease.core.model.PropertyRole
import com.wabi25.rentease.core.model.RentalUnit
import com.wabi25.rentease.core.model.Tenant
import com.wabi25.rentease.core.model.TenantDraft
import com.wabi25.rentease.core.model.TenancyDraft
import com.wabi25.rentease.core.model.TenancyTenantDraft
import com.wabi25.rentease.core.model.RentScheduleDraft
import com.wabi25.rentease.core.model.Tenancy
import dagger.hilt.android.lifecycle.HiltViewModel
import java.time.LocalDate
import java.time.ZoneId
import javax.inject.Inject
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.launch

data class TenantUiState(
    val property: Property? = null,
    val canManage: Boolean = false,
    val tenants: List<Tenant> = emptyList(),
    val units: List<RentalUnit> = emptyList(),
    val tenancies: List<Tenancy> = emptyList(),
    val isLoading: Boolean = true,
    val isSaving: Boolean = false,
    val showTenantForm: Boolean = false,
    val showTenancyForm: Boolean = false,
    val editingTenantId: String? = null,
    val tenantName: String = "",
    val tenantEmail: String = "",
    val tenantPhone: String = "",
    val moveInDate: String = "",
    val moveOutDate: String = "",
    val selectedUnitId: String? = null,
    val selectedTenantShares: Map<String, String> = emptyMap(),
    val participantMoveInDates: Map<String, String> = emptyMap(),
    val participantMoveOutDates: Map<String, String> = emptyMap(),
    val endingTenancyId: String? = null,
    val tenancyEndDate: String = "",
    val rentAmount: String = "",
    val cadence: BillingCadence = BillingCadence.MONTHLY,
    val firstDueDate: String = "",
    val firstPeriodStartDate: String = "",
    val message: String? = null,
    val errorMessage: String? = null,
)

@HiltViewModel
class TenantViewModel @Inject constructor(
    savedStateHandle: SavedStateHandle,
    observeProperty: ObservePropertyUseCase,
    observePropertyMembers: ObservePropertyMembersUseCase,
    observeTenants: ObserveTenantsUseCase,
    observeUnits: ObserveUnitsUseCase,
    observeTenancies: ObserveTenanciesUseCase,
    private val createTenant: CreateTenantUseCase,
    private val updateTenant: UpdateTenantUseCase,
    private val createTenancy: CreateTenancyUseCase,
    private val endTenancy: EndTenancyUseCase,
) : ViewModel() {
    private val userId: String = checkNotNull(savedStateHandle["userId"])
    private val propertyId: String = checkNotNull(savedStateHandle["propertyId"])
    private val mutableState = MutableStateFlow(TenantUiState())
    val state = mutableState.asStateFlow()

    init {
        viewModelScope.launch {
            combine(
                observeProperty(propertyId),
                observePropertyMembers(propertyId),
                observeTenants(propertyId),
                observeUnits(propertyId),
                observeTenancies(propertyId),
            ) { property, members, tenants, units, tenancies ->
                TenantUiState(
                    property = property,
                    canManage = members.firstOrNull { it.userId == userId }?.role?.let {
                        it == PropertyRole.OWNER || it == PropertyRole.ADMIN
                    } == true,
                    tenants = tenants,
                    units = units,
                    tenancies = tenancies,
                    isLoading = false,
                    selectedUnitId = state.value.selectedUnitId ?: units.firstOrNull()?.id,
                    tenantName = state.value.tenantName,
                    tenantEmail = state.value.tenantEmail,
                    tenantPhone = state.value.tenantPhone,
                    showTenantForm = state.value.showTenantForm,
                    showTenancyForm = state.value.showTenancyForm,
                    editingTenantId = state.value.editingTenantId,
                    moveInDate = state.value.moveInDate,
                    moveOutDate = state.value.moveOutDate,
                    selectedTenantShares = state.value.selectedTenantShares,
                    participantMoveInDates = state.value.participantMoveInDates,
                    participantMoveOutDates = state.value.participantMoveOutDates,
                    endingTenancyId = state.value.endingTenancyId,
                    tenancyEndDate = state.value.tenancyEndDate,
                    rentAmount = state.value.rentAmount,
                    cadence = state.value.cadence,
                    firstDueDate = state.value.firstDueDate,
                    firstPeriodStartDate = state.value.firstPeriodStartDate,
                    message = state.value.message,
                    errorMessage = state.value.errorMessage,
                )
            }.collect { next ->
                val property = next.property
                val today = property?.let { LocalDate.now(ZoneId.of(it.timeZoneId)).toString() }.orEmpty()
                mutableState.value = next.copy(
                    moveInDate = next.moveInDate.ifBlank { today },
                    firstDueDate = next.firstDueDate.ifBlank { today },
                    firstPeriodStartDate = next.firstPeriodStartDate.ifBlank { today },
                )
            }

        }
    }

    fun openNewTenant() {
        mutableState.value = state.value.copy(
            showTenantForm = true,
            editingTenantId = null,
            tenantName = "",
            tenantEmail = "",
            tenantPhone = "",
            message = null,
            errorMessage = null,
        )
    }

    fun openTenancyForm() {
        val current = state.value
        val selectedUnit = current.units.firstOrNull { it.id == current.selectedUnitId }
        val suggestedRent = selectedUnit?.monthlyDefaultRentMinor?.let { amount ->
            com.wabi25.rentease.core.domain.property.formatMinorUnits(
                amount,
                current.property?.currencyCode ?: "PHP",
            )
        }.orEmpty()
        mutableState.value = current.copy(
            showTenancyForm = !current.showTenancyForm,
            rentAmount = if (current.rentAmount.isBlank()) suggestedRent else current.rentAmount,
            errorMessage = null,
        )
    }

    fun beginEndingTenancy(tenancy: Tenancy) {
        val today = state.value.property?.let { LocalDate.now(ZoneId.of(it.timeZoneId)) } ?: LocalDate.now()
        mutableState.value = state.value.copy(
            endingTenancyId = tenancy.id,
            tenancyEndDate = today.toString(),
            errorMessage = null,
        )
    }

    fun setTenancyEndDate(value: String) {
        mutableState.value = state.value.copy(tenancyEndDate = value, errorMessage = null)
    }

    fun cancelEndingTenancy() {
        mutableState.value = state.value.copy(endingTenancyId = null, tenancyEndDate = "")
    }

    fun confirmEndTenancy(tenancyId: String) {
        if (state.value.isSaving) return
        viewModelScope.launch {
            mutableState.value = state.value.copy(isSaving = true, errorMessage = null)
            try {
                endTenancy(userId, tenancyId, LocalDate.parse(state.value.tenancyEndDate))
                mutableState.value = state.value.copy(
                    isSaving = false,
                    endingTenancyId = null,
                    tenancyEndDate = "",
                    message = "Tenancy ended.",
                )
            } catch (exception: CancellationException) {
                throw exception
            } catch (exception: Exception) {
                fail(exception)
            }
        }
    }

    fun editTenant(tenant: Tenant) {
        mutableState.value = state.value.copy(
            showTenantForm = true,
            editingTenantId = tenant.id,
            tenantName = tenant.displayName,
            tenantEmail = tenant.email.orEmpty(),
            tenantPhone = tenant.phone.orEmpty(),
            message = null,
            errorMessage = null,
        )
    }

    fun closeTenantForm() {
        mutableState.value = state.value.copy(showTenantForm = false, editingTenantId = null)
    }

    fun updateTenantForm(name: String? = null, email: String? = null, phone: String? = null) {
        mutableState.value = state.value.copy(
            tenantName = name ?: state.value.tenantName,
            tenantEmail = email ?: state.value.tenantEmail,
            tenantPhone = phone ?: state.value.tenantPhone,
            errorMessage = null,
        )
    }

    fun saveTenant() {
        if (state.value.isSaving) return
        viewModelScope.launch {
            mutableState.value = state.value.copy(isSaving = true, errorMessage = null)
            try {
                val draft = TenantDraft(
                    displayName = state.value.tenantName,
                    email = state.value.tenantEmail,
                    phone = state.value.tenantPhone,
                )
                val editingId = state.value.editingTenantId
                if (editingId == null) createTenant(userId, propertyId, draft)
                else updateTenant(userId, editingId, draft)
                mutableState.value = state.value.copy(
                    isSaving = false,
                    showTenantForm = false,
                    editingTenantId = null,
                    tenantName = "",
                    tenantEmail = "",
                    tenantPhone = "",
                    message = if (editingId == null) "Tenant added." else "Tenant updated.",
                )
            } catch (exception: CancellationException) {
                throw exception
            } catch (exception: Exception) {
                fail(exception)
            }
        }
    }

    fun setMoveInDate(value: String) = updateTenancyForm(moveInDate = value)
    fun setMoveOutDate(value: String) = updateTenancyForm(moveOutDate = value)
    fun setUnit(unitId: String) {
        val unit = state.value.units.firstOrNull { it.id == unitId }
        val suggestedRent = unit?.monthlyDefaultRentMinor?.let { minor ->
            com.wabi25.rentease.core.domain.property.formatMinorUnits(
                minor,
                state.value.property?.currencyCode ?: "PHP",
            )
        }.orEmpty()
        mutableState.value = state.value.copy(
            selectedUnitId = unitId,
            rentAmount = if (state.value.rentAmount.isBlank()) suggestedRent else state.value.rentAmount,
        )
    }
    fun setRentAmount(value: String) = updateTenancyForm(rentAmount = value)
    fun setCadence(value: BillingCadence) = updateTenancyForm(cadence = value)
    fun setFirstDueDate(value: String) = updateTenancyForm(firstDueDate = value)
    fun setFirstPeriodStartDate(value: String) = updateTenancyForm(firstPeriodStartDate = value)
    fun setTenantSelected(tenantId: String, selected: Boolean) {
        val shares = state.value.selectedTenantShares.toMutableMap()
        val moveIns = state.value.participantMoveInDates.toMutableMap()
        val moveOuts = state.value.participantMoveOutDates.toMutableMap()
        if (selected) {
            shares.putIfAbsent(tenantId, "")
            moveIns.putIfAbsent(tenantId, state.value.moveInDate)
        } else {
            shares.remove(tenantId)
            moveIns.remove(tenantId)
            moveOuts.remove(tenantId)
        }
        mutableState.value = state.value.copy(
            selectedTenantShares = shares,
            participantMoveInDates = moveIns,
            participantMoveOutDates = moveOuts,
            errorMessage = null,
        )
    }
    fun setTenantShare(tenantId: String, value: String) {
        mutableState.value = state.value.copy(
            selectedTenantShares = state.value.selectedTenantShares + (tenantId to value),
            errorMessage = null,
        )
    }

    fun setParticipantMoveIn(tenantId: String, value: String) {
        mutableState.value = state.value.copy(
            participantMoveInDates = state.value.participantMoveInDates + (tenantId to value),
            errorMessage = null,
        )
    }

    fun setParticipantMoveOut(tenantId: String, value: String) {
        mutableState.value = state.value.copy(
            participantMoveOutDates = state.value.participantMoveOutDates + (tenantId to value),
            errorMessage = null,
        )
    }

    private fun updateTenancyForm(
        moveInDate: String = state.value.moveInDate,
        moveOutDate: String = state.value.moveOutDate,
        rentAmount: String = state.value.rentAmount,
        cadence: BillingCadence = state.value.cadence,
        firstDueDate: String = state.value.firstDueDate,
        firstPeriodStartDate: String = state.value.firstPeriodStartDate,
    ) {
        mutableState.value = state.value.copy(
            moveInDate = moveInDate,
            moveOutDate = moveOutDate,
            rentAmount = rentAmount,
            cadence = cadence,
            firstDueDate = firstDueDate,
            firstPeriodStartDate = firstPeriodStartDate,
            errorMessage = null,
        )
    }

    fun createTenancy() {
        if (state.value.isSaving) return
        viewModelScope.launch {
            mutableState.value = state.value.copy(isSaving = true, errorMessage = null)
            try {
                val current = state.value
                val currencyCode = current.property?.currencyCode ?: error("Property is unavailable.")
                val rentMinor = parseMinorUnits(current.rentAmount, currencyCode)
                    ?: throw IllegalArgumentException("Enter the rent using the property's currency.")
                val moveIn = LocalDate.parse(current.moveInDate)
                val firstDue = LocalDate.parse(current.firstDueDate)
                val firstPeriodStart = LocalDate.parse(current.firstPeriodStartDate)
                val periodEnd = firstPeriodEndDate(firstDue, current.cadence)
                val participants = current.selectedTenantShares.map { (tenantId, amount) ->
                    val share = parseMinorUnits(amount, currencyCode)
                        ?: throw IllegalArgumentException("Enter a valid rent share for each selected tenant.")
                    TenancyTenantDraft(
                        tenantId = tenantId,
                        moveInDate = LocalDate.parse(current.participantMoveInDates[tenantId] ?: current.moveInDate),
                        moveOutDate = current.participantMoveOutDates[tenantId]
                            ?.takeIf(String::isNotBlank)
                            ?.let(LocalDate::parse),
                        rentSharePerCycleMinor = share,
                    )
                }
                createTenancy(
                    userId,
                    propertyId,
                    TenancyDraft(
                        unitId = current.selectedUnitId ?: throw IllegalArgumentException("Select a unit."),
                        moveInDate = moveIn,
                        moveOutDate = current.moveOutDate.takeIf(String::isNotBlank)?.let(LocalDate::parse),
                    ),
                    participants,
                    RentScheduleDraft(
                        amountPerCycleMinor = rentMinor,
                        cadence = current.cadence,
                        firstDueDate = firstDue,
                        firstPeriodStartDate = firstPeriodStart,
                        firstPeriodEndDate = periodEnd,
                        effectiveFromDate = moveIn,
                    ),
                )
                mutableState.value = state.value.copy(
                    isSaving = false,
                    showTenancyForm = false,
                    selectedTenantShares = emptyMap(),
                    participantMoveInDates = emptyMap(),
                    participantMoveOutDates = emptyMap(),
                    moveOutDate = "",
                    message = "Tenancy created.",
                )
            } catch (exception: CancellationException) {
                throw exception
            } catch (exception: Exception) {
                fail(exception)
            }
        }
    }

    private fun fail(exception: Exception) {
        mutableState.value = state.value.copy(
            isSaving = false,
            errorMessage = exception.message ?: "The change could not be saved.",
        )
    }
}
