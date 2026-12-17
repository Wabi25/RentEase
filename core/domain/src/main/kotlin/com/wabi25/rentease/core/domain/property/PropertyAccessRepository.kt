package com.wabi25.rentease.core.domain.property

data class PropertyAccessMember(
    val id: String,
    val email: String,
    val displayName: String,
    val role: String,
    val createdAt: String,
)

data class PropertyInvitation(
    val id: String,
    val email: String,
    val role: String,
    val expiresAt: String,
    val status: String,
)

interface PropertyAccessRepository {
    suspend fun listMembers(actorUserId: String, propertyId: String): List<PropertyAccessMember>

    suspend fun setMemberRole(
        actorUserId: String,
        propertyId: String,
        email: String,
        role: String,
    )

    suspend fun removeMember(actorUserId: String, propertyId: String, email: String)

    suspend fun listInvites(actorUserId: String, propertyId: String): List<PropertyInvitation>

    suspend fun createInvite(
        actorUserId: String,
        propertyId: String,
        email: String,
        role: String,
    )

    suspend fun revokeInvite(actorUserId: String, propertyId: String, inviteId: String)

    suspend fun createAccessCode(actorUserId: String, propertyId: String): String
}
