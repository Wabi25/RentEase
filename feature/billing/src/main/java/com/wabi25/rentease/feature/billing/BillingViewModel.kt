package com.wabi25.rentease.feature.billing

import androidx.lifecycle.SavedStateHandle
import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import com.wabi25.rentease.core.domain.billing.CreateAdjustmentUseCase
import com.wabi25.rentease.core.domain.billing.CreateAdditionalChargeRuleUseCase
import com.wabi25.rentease.core.domain.billing.ObserveAdditionalChargeRulesUseCase
import com.wabi25.rentease.core.domain.billing.ObserveChargesUseCase
import com.wabi25.rentease.core.domain.billing.ObserveTenantChargeBalancesUseCase
import com.wabi25.rentease.core.domain.billing.PauseAdditionalChargeRuleUseCase
import com.wabi25.rentease.core.domain.billing.PostDraftChargeUseCase
import com.wabi25.rentease.core.domain.billing.ReversePostedChargeUseCase
import com.wabi25.rentease.core.domain.billing.ReviseAdditionalChargeRuleUseCase
import com.wabi25.rentease.core.domain.billing.UpdateDraftChargeUseCase
import com.wabi25.rentease.core.domain.property.ObservePropertyUseCase
import com.wabi25.rentease.core.domain.property.ObservePropertyMembersUseCase
import com.wabi25.rentease.core.domain.property.formatMinorUnits
import com.wabi25.rentease.core.domain.property.parseMinorUnits
import com.wabi25.rentease.core.domain.property.parseSignedMinorUnits
import com.wabi25.rentease.core.domain.tenant.ObserveRentSchedulesUseCase
import com.wabi25.rentease.core.domain.tenant.ObserveRentShareVersionsUseCase
import com.wabi25.rentease.core.domain.tenant.ObserveTenancyTenantLinksUseCase
import com.wabi25.rentease.core.domain.tenant.ObserveTenancyUseCase
import com.wabi25.rentease.core.domain.tenant.ObserveTenantsUseCase
import com.wabi25.rentease.core.domain.tenant.ReviseRentScheduleUseCase
import com.wabi25.rentease.core.domain.tenant.UpdateTenantMoveOutDateUseCase
import com.wabi25.rentease.core.model.AdditionalChargeRule
import com.wabi25.rentease.core.model.AdditionalChargeRuleDraft
import com.wabi25.rentease.core.model.BillingCadence
import com.wabi25.rentease.core.model.ChargeAllocation
import com.wabi25.rentease.core.model.ChargeEntry
import com.wabi25.rentease.core.model.DraftCharge
import com.wabi25.rentease.core.model.Property
import com.wabi25.rentease.core.model.PropertyMember
import com.wabi25.rentease.core.model.PropertyRole
import com.wabi25.rentease.core.model.RentScheduleVersion
import com.wabi25.rentease.core.model.Tenant
import com.wabi25.rentease.core.model.TenantChargeBalance
import com.wabi25.rentease.core.model.Tenancy
import com.wabi25.rentease.core.model.TenancyTenantLink
import com.wabi25.rentease.core.model.TenantRentShareVersion
import com.wabi25.rentease.core.model.RentScheduleDraft
import dagger.hilt.android.lifecycle.HiltViewModel
import java.time.LocalDate
import java.time.ZoneId
import javax.inject.Inject
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.launch

data class BillingUiState(
    val property: Property? = null,
    val canManage: Boolean = false,
    val tenancy: Tenancy? = null,
    val tenants: List<Tenant> = emptyList(),
    val links: List<TenancyTenantLink> = emptyList(),
    val tenantMoveOutDates: Map<String, String> = emptyMap(),
    val schedules: List<RentScheduleVersion> = emptyList(),
    val rentShareVersions: List<TenantRentShareVersion> = emptyList(),
    val rules: List<AdditionalChargeRule> = emptyList(),
    val charges: List<DraftCharge> = emptyList(),
    val balances: List<TenantChargeBalance> = emptyList(),
    val isLoading: Boolean = true,
    val isSaving: Boolean = false,
    val showRuleForm: Boolean = false,
    val editingRuleId: String? = null,
    val ruleDescription: String = "",
    val ruleAmount: String = "",
    val ruleCadence: BillingCadence = BillingCadence.MONTHLY,
    val ruleDueDate: String = "",
    val ruleEffectiveDate: String = "",
    val showScheduleForm: Boolean = false,
    val scheduleAmount: String = "",
    val scheduleCadence: BillingCadence = BillingCadence.MONTHLY,
    val scheduleDueDate: String = "",
    val schedulePeriodStartDate: String = "",
    val scheduleEffectiveDate: String = "",
    val scheduleShares: Map<String, String> = emptyMap(),
    val editingChargeId: String? = null,
    val chargeDescription: String = "",
    val chargeAmount: String = "",
    val chargeAllocations: Map<String, String> = emptyMap(),
    val correctionChargeId: String? = null,
    val correctionAmount: String = "",
    val correctionReason: String = "",
    val correctionAllocations: Map<String, String> = emptyMap(),
    val message: String? = null,
    val errorMessage: String? = null,
)

@HiltViewModel
class BillingViewModel @Inject constructor(
    savedStateHandle: SavedStateHandle,
    observeProperty: ObservePropertyUseCase,
    observePropertyMembers: ObservePropertyMembersUseCase,
    observeTenancy: ObserveTenancyUseCase,
    observeTenants: ObserveTenantsUseCase,
    observeLinks: ObserveTenancyTenantLinksUseCase,
    observeSchedules: ObserveRentSchedulesUseCase,
    observeRentShares: ObserveRentShareVersionsUseCase,
    observeRules: ObserveAdditionalChargeRulesUseCase,
    observeCharges: ObserveChargesUseCase,
    observeBalances: ObserveTenantChargeBalancesUseCase,
    private val createRule: CreateAdditionalChargeRuleUseCase,
    private val reviseRule: ReviseAdditionalChargeRuleUseCase,
    private val pauseRule: PauseAdditionalChargeRuleUseCase,
    private val updateDraft: UpdateDraftChargeUseCase,
    private val postDraft: PostDraftChargeUseCase,
    private val reversePostedCharge: ReversePostedChargeUseCase,
    private val createAdjustment: CreateAdjustmentUseCase,
    private val reviseRentSchedule: ReviseRentScheduleUseCase,
    private val updateTenantMoveOutDate: UpdateTenantMoveOutDateUseCase,
) : ViewModel() {
    private val userId: String = checkNotNull(savedStateHandle["userId"])
    private val propertyId: String = checkNotNull(savedStateHandle["propertyId"])
    private val tenancyId: String = checkNotNull(savedStateHandle["tenancyId"])
    private val mutableState = MutableStateFlow(BillingUiState())
    val state = mutableState.asStateFlow()

    init {
        viewModelScope.launch {
            val baseState = combine(
                observeProperty(propertyId),
                observePropertyMembers(propertyId),
                observeTenancy(tenancyId),
                observeTenants(propertyId),
                observeLinks(tenancyId),
            ) { property, members, tenancy, tenants, links ->
                BaseBillingState(property, members, tenancy, tenants, links)
            }
            val billingData = combine(
                observeSchedules(tenancyId),
                observeRentShares(tenancyId),
                observeRules(tenancyId),
                observeCharges(propertyId),
                observeBalances(propertyId),
            ) { schedules, shares, rules, charges, balances ->
                BillingDataState(schedules, shares, rules, charges, balances)
            }
            combine(baseState, billingData) { base, data ->
                state.value.copy(
                    property = base.property,
                    canManage = base.members.firstOrNull { it.userId == userId }?.role?.let {
                        it == PropertyRole.OWNER || it == PropertyRole.ADMIN
                    } == true,
                    tenancy = base.tenancy,
                    tenants = base.tenants,
                    links = base.links,
                    tenantMoveOutDates = base.links.associate { link ->
                        link.tenantId to (state.value.tenantMoveOutDates[link.tenantId]
                            ?: link.moveOutDate?.toString().orEmpty())
                    },
                    schedules = data.schedules,
                    rentShareVersions = data.rentShareVersions,
                    rules = data.rules,
                    charges = data.charges.filter { it.charge.tenancyId == tenancyId },
                    balances = data.balances,
                    isLoading = false,
                )
            }.collect { next ->
                val today = next.property?.let { LocalDate.now(ZoneId.of(it.timeZoneId)).toString() }.orEmpty()
                mutableState.value = next.copy(
                    ruleDueDate = next.ruleDueDate.ifBlank { today },
                    ruleEffectiveDate = next.ruleEffectiveDate.ifBlank { today },
                )
            }
        }
    }

    fun openNewRule() {
        mutableState.value = state.value.copy(
            showRuleForm = true,
            editingRuleId = null,
            ruleDescription = "",
            ruleAmount = "",
            ruleCadence = BillingCadence.MONTHLY,
            message = null,
            errorMessage = null,
        )
    }

    fun openScheduleRevision() {
        val current = state.value
        val property = current.property ?: return
        val tenancy = current.tenancy ?: return
        val latestSchedule = current.schedules.lastOrNull() ?: return
        val today = LocalDate.now(ZoneId.of(property.timeZoneId))
        val effectiveDate = maxOf(today, tenancy.moveInDate)
        val shares = current.links
            .filter { link ->
                !link.moveInDate.isAfter(effectiveDate) &&
                    link.moveOutDate?.isBefore(effectiveDate) != true
            }
            .mapNotNull { link ->
                current.rentShareVersions
                    .filter { share ->
                        share.tenancyTenantLinkId == link.id &&
                            !share.effectiveFromDate.isAfter(effectiveDate) &&
                        share.effectiveToDate?.isBefore(effectiveDate) != true
                    }
                    .maxByOrNull(TenantRentShareVersion::effectiveFromDate)
                    ?.let { link.tenantId to formatMinorUnits(it.amountPerCycleMinor, property.currencyCode) }
            }
            .toMap()
        val dateText = effectiveDate.toString()
        mutableState.value = current.copy(
            showScheduleForm = true,
            scheduleAmount = formatMinorUnits(latestSchedule.amountPerCycleMinor, property.currencyCode),
            scheduleCadence = latestSchedule.cadence,
            scheduleDueDate = dateText,
            schedulePeriodStartDate = dateText,
            scheduleEffectiveDate = dateText,
            scheduleShares = shares,
            errorMessage = null,
        )
    }

    fun setTenantMoveOutDate(tenantId: String, value: String) {
        mutableState.value = state.value.copy(
            tenantMoveOutDates = state.value.tenantMoveOutDates + (tenantId to value),
            errorMessage = null,
        )
    }

    fun saveTenantMoveOutDate(tenantId: String) = runSave {
        val date = state.value.tenantMoveOutDates[tenantId]
            ?.takeIf(String::isNotBlank)
            ?.let(LocalDate::parse)
        updateTenantMoveOutDate(userId, tenancyId, tenantId, date)
        mutableState.value = state.value.copy(message = "Tenant occupancy updated.")
    }

    fun updateScheduleForm(
        amount: String? = null,
        cadence: BillingCadence? = null,
        dueDate: String? = null,
        periodStartDate: String? = null,
        effectiveDate: String? = null,
    ) {
        mutableState.value = state.value.copy(
            scheduleAmount = amount ?: state.value.scheduleAmount,
            scheduleCadence = cadence ?: state.value.scheduleCadence,
            scheduleDueDate = dueDate ?: state.value.scheduleDueDate,
            schedulePeriodStartDate = periodStartDate ?: state.value.schedulePeriodStartDate,
            scheduleEffectiveDate = effectiveDate ?: state.value.scheduleEffectiveDate,
            errorMessage = null,
        )
    }

    fun updateScheduleShare(tenantId: String, amount: String) {
        mutableState.value = state.value.copy(
            scheduleShares = state.value.scheduleShares + (tenantId to amount),
            errorMessage = null,
        )
    }

    fun saveScheduleRevision() = runSave {
        val current = state.value
        val property = current.property ?: error("Property is unavailable.")
        val tenancy = current.tenancy ?: error("Tenancy is unavailable.")
        val amount = parseMinorUnits(current.scheduleAmount, property.currencyCode)
            ?: throw IllegalArgumentException("Enter a valid rent amount.")
        val effectiveDate = LocalDate.parse(current.scheduleEffectiveDate)
        val shares = current.scheduleShares.mapValues { (_, text) ->
            parseMinorUnits(text, property.currencyCode)
                ?: throw IllegalArgumentException("Enter every tenant's rent share.")
        }
        val schedule = RentScheduleDraft(
            amountPerCycleMinor = amount,
            cadence = current.scheduleCadence,
            firstDueDate = LocalDate.parse(current.scheduleDueDate),
            firstPeriodStartDate = LocalDate.parse(current.schedulePeriodStartDate),
            firstPeriodEndDate = com.wabi25.rentease.core.domain.billing.firstPeriodEndDate(
                LocalDate.parse(current.scheduleDueDate),
                current.scheduleCadence,
            ),
            effectiveFromDate = effectiveDate,
        )
        reviseRentSchedule(userId, tenancy.id, schedule, shares)
        mutableState.value = state.value.copy(
            showScheduleForm = false,
            message = "Rent schedule revised.",
        )
    }

    fun editRule(rule: AdditionalChargeRule) {
        val currency = state.value.property?.currencyCode ?: return
        mutableState.value = state.value.copy(
            showRuleForm = true,
            editingRuleId = rule.id,
            ruleDescription = rule.description,
            ruleAmount = formatMinorUnits(rule.amountPerOccurrenceMinor, currency),
            ruleCadence = rule.cadence,
            ruleDueDate = today(),
            ruleEffectiveDate = today(),
            message = null,
            errorMessage = null,
        )
    }

    private data class BaseBillingState(
        val property: Property?,
        val members: List<PropertyMember>,
        val tenancy: Tenancy?,
        val tenants: List<Tenant>,
        val links: List<TenancyTenantLink>,
    )

    private data class BillingDataState(
        val schedules: List<RentScheduleVersion>,
        val rentShareVersions: List<TenantRentShareVersion>,
        val rules: List<AdditionalChargeRule>,
        val charges: List<DraftCharge>,
        val balances: List<TenantChargeBalance>,
    )

    fun updateRuleForm(
        description: String? = null,
        amount: String? = null,
        cadence: BillingCadence? = null,
        dueDate: String? = null,
        effectiveDate: String? = null,
    ) {
        mutableState.value = state.value.copy(
            ruleDescription = description ?: state.value.ruleDescription,
            ruleAmount = amount ?: state.value.ruleAmount,
            ruleCadence = cadence ?: state.value.ruleCadence,
            ruleDueDate = dueDate ?: state.value.ruleDueDate,
            ruleEffectiveDate = effectiveDate ?: state.value.ruleEffectiveDate,
            errorMessage = null,
        )
    }

    fun saveRule() = runSave {
        val current = state.value
        val currency = current.property?.currencyCode ?: error("Property is unavailable.")
        val amount = parseMinorUnits(current.ruleAmount, currency)
            ?: throw IllegalArgumentException("Enter a valid charge amount.")
        val dueDate = LocalDate.parse(current.ruleDueDate)
        val effectiveDate = LocalDate.parse(current.ruleEffectiveDate)
        val draft = AdditionalChargeRuleDraft(
            description = current.ruleDescription,
            amountPerOccurrenceMinor = amount,
            cadence = current.ruleCadence,
            firstDueDate = dueDate,
            effectiveFromDate = effectiveDate,
        )
        val editingId = current.editingRuleId
        if (editingId == null) createRule(userId, tenancyId, draft) else reviseRule(userId, editingId, draft)
        mutableState.value = state.value.copy(showRuleForm = false, editingRuleId = null, message = "Charge rule saved.")
    }

    fun pauseRule(ruleId: String) = runSave {
        pauseRule(userId, ruleId, LocalDate.parse(state.value.ruleEffectiveDate))
        mutableState.value = state.value.copy(message = "Charge rule paused.")
    }

    fun beginEditCharge(item: DraftCharge) {
        val currency = state.value.property?.currencyCode ?: return
        mutableState.value = state.value.copy(
            editingChargeId = item.charge.id,
            chargeDescription = item.charge.description,
            chargeAmount = formatMinorUnits(item.charge.amountMinor, currency),
            chargeAllocations = item.allocations.associate { it.tenantId to formatMinorUnits(it.amountMinor, currency) },
            correctionChargeId = null,
            errorMessage = null,
        )
    }

    fun updateChargeForm(description: String? = null, amount: String? = null) {
        mutableState.value = state.value.copy(
            chargeDescription = description ?: state.value.chargeDescription,
            chargeAmount = amount ?: state.value.chargeAmount,
            errorMessage = null,
        )
    }

    fun updateChargeAllocation(tenantId: String, amount: String) {
        mutableState.value = state.value.copy(
            chargeAllocations = state.value.chargeAllocations + (tenantId to amount),
            errorMessage = null,
        )
    }

    fun saveDraftCharge() = runSave {
        val current = state.value
        val chargeId = current.editingChargeId ?: return@runSave
        val currency = current.property?.currencyCode ?: error("Property is unavailable.")
        val amount = parseMinorUnits(current.chargeAmount, currency)
            ?: throw IllegalArgumentException("Enter a valid charge amount.")
        val allocations = parseAllocations(current.chargeAllocations, currency, chargeId)
        updateDraft(userId, chargeId, current.chargeDescription, amount, allocations)
        mutableState.value = state.value.copy(editingChargeId = null, message = "Draft charge updated.")
    }

    fun postCharge(chargeId: String) = runSave {
        postDraft(userId, chargeId)
        mutableState.value = state.value.copy(message = "Charge posted.")
    }

    fun startCorrection(charge: ChargeEntry) {
        mutableState.value = state.value.copy(
            correctionChargeId = charge.id,
            correctionAmount = "",
            correctionReason = "",
            correctionAllocations = emptyMap(),
            editingChargeId = null,
            errorMessage = null,
        )
    }

    fun updateCorrectionForm(amount: String? = null, reason: String? = null) {
        mutableState.value = state.value.copy(
            correctionAmount = amount ?: state.value.correctionAmount,
            correctionReason = reason ?: state.value.correctionReason,
            errorMessage = null,
        )
    }

    fun updateCorrectionAllocation(tenantId: String, amount: String) {
        mutableState.value = state.value.copy(
            correctionAllocations = state.value.correctionAllocations + (tenantId to amount),
            errorMessage = null,
        )
    }

    fun reverseCharge(chargeId: String) = runSave {
        val reason = state.value.correctionReason
        reversePostedCharge(userId, chargeId, reason)
        mutableState.value = state.value.copy(correctionChargeId = null, message = "Charge reversed.")
    }

    fun saveAdjustment() = runSave {
        val current = state.value
        val chargeId = current.correctionChargeId ?: return@runSave
        val currency = current.property?.currencyCode ?: error("Property is unavailable.")
        val amount = parseSignedMinorUnits(current.correctionAmount, currency)
            ?: throw IllegalArgumentException("Enter a non-zero signed adjustment amount.")
        val allocations = parseAllocations(current.correctionAllocations, currency, chargeId)
        createAdjustment(userId, chargeId, amount, current.correctionReason, allocations)
        mutableState.value = state.value.copy(correctionChargeId = null, message = "Adjustment posted.")
    }

    private fun parseAllocations(
        values: Map<String, String>,
        currency: String,
        chargeId: String,
    ): List<ChargeAllocation> = values.mapNotNull { (tenantId, text) ->
        val amount = parseSignedMinorUnits(text, currency) ?: return@mapNotNull null
        ChargeAllocation(chargeId, tenantId, amount)
    }

    private fun runSave(action: suspend () -> Unit) {
        if (state.value.isSaving) return
        viewModelScope.launch {
            mutableState.value = state.value.copy(isSaving = true, errorMessage = null)
            try {
                action()
                mutableState.value = state.value.copy(isSaving = false)
            } catch (exception: CancellationException) {
                throw exception
            } catch (exception: Exception) {
                mutableState.value = state.value.copy(
                    isSaving = false,
                    errorMessage = exception.message ?: "The change could not be saved.",
                )
            }
        }
    }

    private fun today(): String = state.value.property?.let {
        LocalDate.now(ZoneId.of(it.timeZoneId)).toString()
    } ?: LocalDate.now().toString()
}
