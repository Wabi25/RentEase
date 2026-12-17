package com.wabi25.rentease.feature.property

import androidx.lifecycle.SavedStateHandle
import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import com.wabi25.rentease.core.domain.property.ObservePropertyMembersUseCase
import com.wabi25.rentease.core.domain.property.PropertyAccessMember
import com.wabi25.rentease.core.domain.property.PropertyAccessRepository
import com.wabi25.rentease.core.domain.property.PropertyInvitation
import com.wabi25.rentease.core.domain.property.RequestPropertySyncUseCase
import com.wabi25.rentease.core.domain.auth.ObserveAuthUserUseCase
import com.wabi25.rentease.core.domain.backend.BackendProvider
import com.wabi25.rentease.core.domain.backend.BackendProviderSelection
import com.wabi25.rentease.core.model.PropertyRole
import dagger.hilt.android.lifecycle.HiltViewModel
import javax.inject.Inject
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.collect
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch

data class PropertyAccessUiState(
    val propertyId: String = "",
    val currentUserId: String = "",
    val currentUserEmail: String? = null,
    val currentRole: PropertyRole? = null,
    val members: List<PropertyAccessMember> = emptyList(),
    val invitations: List<PropertyInvitation> = emptyList(),
    val inviteEmail: String = "",
    val inviteRole: String = "viewer",
    val backendProvider: BackendProvider = BackendProvider.DEMO,
    val tenantAccessCode: String? = null,
    val isLoading: Boolean = true,
    val isSaving: Boolean = false,
    val message: String? = null,
    val errorMessage: String? = null,
) {
    val canManageAccess: Boolean
        get() = currentRole == PropertyRole.OWNER || currentRole == PropertyRole.ADMIN
}

@HiltViewModel
class PropertyAccessViewModel @Inject constructor(
    savedStateHandle: SavedStateHandle,
    private val observeAuthUser: ObserveAuthUserUseCase,
    private val observePropertyMembers: ObservePropertyMembersUseCase,
    private val requestPropertySync: RequestPropertySyncUseCase,
    private val accessRepository: PropertyAccessRepository,
    private val backendProviderSelection: BackendProviderSelection,
) : ViewModel() {
    private val userId: String = checkNotNull(savedStateHandle["userId"])
    private val propertyId: String = checkNotNull(savedStateHandle["propertyId"])
    private val mutableState = MutableStateFlow(
        PropertyAccessUiState(propertyId = propertyId, currentUserId = userId),
    )
    val state = mutableState.asStateFlow()
    private var didInitialLoad = false

    init {
        requestPropertySync(userId)
        viewModelScope.launch {
            backendProviderSelection.selectedProvider.collect { provider ->
                mutableState.update { it.copy(backendProvider = provider) }
            }
        }
        viewModelScope.launch {
            observeAuthUser().collect { user ->
                mutableState.update { it.copy(currentUserEmail = user?.email) }
            }
        }
        viewModelScope.launch {
            observePropertyMembers(propertyId).collect { members ->
                val role = members.firstOrNull { it.userId == userId }?.role
                mutableState.update { it.copy(currentRole = role) }
                if (!didInitialLoad && role != null) {
                    didInitialLoad = true
                    refresh()
                }
            }
        }
    }

    fun updateInviteEmail(value: String) {
        mutableState.update { it.copy(inviteEmail = value, errorMessage = null) }
    }

    fun updateInviteRole(value: String) {
        if (value in allowedGrantRoles()) {
            mutableState.update { it.copy(inviteRole = value, errorMessage = null) }
        }
    }

    fun refresh() {
        viewModelScope.launch {
            mutableState.update { it.copy(isLoading = true, errorMessage = null) }
            try {
                val members = accessRepository.listMembers(userId, propertyId)
                val invites = if (state.value.canManageAccess) {
                    accessRepository.listInvites(userId, propertyId)
                } else {
                    emptyList()
                }
                mutableState.update {
                    it.copy(members = members, invitations = invites, isLoading = false)
                }
            } catch (exception: CancellationException) {
                throw exception
            } catch (exception: Exception) {
                mutableState.update {
                    it.copy(
                        isLoading = false,
                        errorMessage = exception.message ?: "Property access could not be loaded.",
                    )
                }
            }
        }
    }

    fun setMemberRole(member: PropertyAccessMember, role: String) {
        if (!canChange(member)) return
        performMutation("Member role updated.") {
            accessRepository.setMemberRole(userId, propertyId, member.email, role)
        }
    }

    fun removeMember(member: PropertyAccessMember) {
        if (!canChange(member)) return
        performMutation("Member access removed.") {
            accessRepository.removeMember(userId, propertyId, member.email)
        }
    }

    fun sendInvite() {
        val current = state.value
        if (!current.canManageAccess || current.inviteEmail.isBlank() ||
            current.inviteRole !in allowedGrantRoles()
        ) return
        performMutation("Invitation sent to ${current.inviteEmail.trim()}.") {
            accessRepository.createInvite(
                userId,
                propertyId,
                current.inviteEmail.trim(),
                current.inviteRole,
            )
        }
    }

    fun revokeInvite(invite: PropertyInvitation) {
        if (!state.value.canManageAccess || invite.status != "ACTIVE") return
        performMutation("Invitation revoked.") {
            accessRepository.revokeInvite(userId, propertyId, invite.id)
        }
    }

    fun createTenantAccessCode() {
        if (!state.value.canManageAccess || state.value.backendProvider != BackendProvider.SUPABASE) return
        if (state.value.isSaving) return
        viewModelScope.launch {
            mutableState.update { it.copy(isSaving = true, errorMessage = null, message = null) }
            try {
                val code = accessRepository.createAccessCode(userId, propertyId)
                mutableState.update {
                    it.copy(
                        isSaving = false,
                        tenantAccessCode = code,
                        message = "Share this code and the property ID with the tenant.",
                    )
                }
            } catch (exception: CancellationException) {
                throw exception
            } catch (exception: Exception) {
                mutableState.update {
                    it.copy(
                        isSaving = false,
                        errorMessage = exception.message ?: "An access code could not be created.",
                    )
                }
            }
        }
    }

    fun canChange(member: PropertyAccessMember): Boolean {
        if (!state.value.canManageAccess ||
            state.value.currentUserEmail.isNullOrBlank() ||
            member.email.equals(state.value.currentUserEmail, ignoreCase = true) ||
            member.role.equals("owner", ignoreCase = true)
        ) return false
        return state.value.currentRole == PropertyRole.OWNER ||
            member.role.equals("viewer", ignoreCase = true) ||
            member.role.equals("tenant", ignoreCase = true)
    }

    private fun allowedGrantRoles(): Set<String> = when (state.value.currentRole) {
        PropertyRole.OWNER -> setOf("admin", "viewer", "tenant")
        PropertyRole.ADMIN -> setOf("viewer", "tenant")
        else -> emptySet()
    }

    private fun performMutation(successMessage: String, action: suspend () -> Unit) {
        if (state.value.isSaving) return
        viewModelScope.launch {
            mutableState.update { it.copy(isSaving = true, errorMessage = null, message = null) }
            try {
                action()
                mutableState.update {
                    it.copy(
                        isSaving = false,
                        message = successMessage,
                        inviteEmail = if (successMessage.startsWith("Invitation sent")) "" else it.inviteEmail,
                    )
                }
                refresh()
            } catch (exception: CancellationException) {
                throw exception
            } catch (exception: Exception) {
                mutableState.update {
                    it.copy(
                        isSaving = false,
                        errorMessage = exception.message ?: "The access change could not be saved.",
                    )
                }
            }
        }
    }
}
