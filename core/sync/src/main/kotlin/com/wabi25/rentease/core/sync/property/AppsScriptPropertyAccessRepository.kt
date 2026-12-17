package com.wabi25.rentease.core.sync.property

import com.wabi25.rentease.core.domain.auth.GoogleIdentityTokenProvider
import com.wabi25.rentease.core.domain.backend.BackendRepository
import com.wabi25.rentease.core.domain.backend.BackendRequest
import com.wabi25.rentease.core.domain.backend.BackendRequestException
import com.wabi25.rentease.core.domain.property.PropertyAccessMember
import com.wabi25.rentease.core.domain.property.PropertyAccessRepository
import com.wabi25.rentease.core.domain.property.PropertyInvitation
import dagger.Binds
import dagger.Module
import dagger.hilt.InstallIn
import dagger.hilt.components.SingletonComponent
import java.util.UUID
import javax.inject.Inject
import javax.inject.Singleton
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import org.json.JSONArray
import org.json.JSONObject

@Singleton
class AppsScriptPropertyAccessRepository @Inject constructor(
    private val backendRepository: BackendRepository,
    private val tokenProvider: GoogleIdentityTokenProvider,
) : PropertyAccessRepository {
    override suspend fun listMembers(
        actorUserId: String,
        propertyId: String,
    ): List<PropertyAccessMember> = withContext(Dispatchers.IO) {
        val members = execute(actorUserId, propertyId, "listMembers").optJSONArray("members")
            ?: throw IllegalStateException("Apps Script response is missing the members list.")
        members.mapObjects("members").map { member ->
            PropertyAccessMember(
                id = member.required("id", "member"),
                email = member.required("email", "member"),
                displayName = member.optString("displayName"),
                role = member.required("role", "member"),
                createdAt = member.required("createdAt", "member"),
            )
        }
    }

    override suspend fun setMemberRole(
        actorUserId: String,
        propertyId: String,
        email: String,
        role: String,
    ) {
        execute(
            actorUserId,
            propertyId,
            "setMemberRole",
            JSONObject().put("targetEmail", email).put("role", role),
            mutating = true,
        )
    }

    override suspend fun removeMember(actorUserId: String, propertyId: String, email: String) {
        execute(
            actorUserId,
            propertyId,
            "removeMember",
            JSONObject().put("targetEmail", email),
            mutating = true,
        )
    }

    override suspend fun listInvites(
        actorUserId: String,
        propertyId: String,
    ): List<PropertyInvitation> = withContext(Dispatchers.IO) {
        val invites = execute(actorUserId, propertyId, "listInvites").optJSONArray("invites")
            ?: throw IllegalStateException("Apps Script response is missing the invitations list.")
        invites.mapObjects("invites").map { invite ->
            PropertyInvitation(
                id = invite.required("id", "invite"),
                email = invite.required("email", "invite"),
                role = invite.required("role", "invite"),
                expiresAt = invite.required("expiresAt", "invite"),
                status = invite.required("status", "invite"),
            )
        }
    }

    override suspend fun createInvite(
        actorUserId: String,
        propertyId: String,
        email: String,
        role: String,
    ) {
        execute(
            actorUserId,
            propertyId,
            "createInvite",
            JSONObject().put("email", email).put("role", role),
            mutating = true,
        )
    }

    override suspend fun revokeInvite(actorUserId: String, propertyId: String, inviteId: String) {
        execute(
            actorUserId,
            propertyId,
            "revokeInvite",
            JSONObject().put("inviteId", inviteId),
            mutating = true,
        )
    }

    override suspend fun createAccessCode(actorUserId: String, propertyId: String): String =
        execute(
            actorUserId,
            propertyId,
            "createAccessCode",
            mutating = true,
        ).optString("code").takeIf(String::isNotBlank)
            ?: throw IllegalStateException("Backend response is missing its access code.")

    private suspend fun execute(
        actorUserId: String,
        propertyId: String,
        endpoint: String,
        payload: JSONObject = JSONObject(),
        mutating: Boolean = false,
    ): JSONObject {
        val idToken = tokenProvider.requestAuthorizedToken(actorUserId)
            ?: throw IllegalStateException("A fresh Google sign-in token is required.")
        val response = backendRepository.execute(
            BackendRequest(
                endpoint = endpoint,
                idToken = idToken,
                actorId = actorUserId,
                propertyId = propertyId,
                payloadJson = payload.toString(),
                clientRequestId = if (mutating) UUID.randomUUID().toString() else null,
                mutating = mutating,
            ),
        )
        if (!response.ok) {
            throw BackendRequestException(
                code = response.errorCode ?: "BACKEND_REQUEST_FAILED",
                httpStatus = response.httpStatus,
                message = "The selected backend rejected $endpoint (${response.errorCode ?: response.httpStatus}).",
            )
        }
        return JSONObject(response.responseJson).optJSONObject("data")
            ?: throw IllegalStateException("Apps Script response is missing its data object.")
    }

    private fun JSONArray.mapObjects(name: String): List<JSONObject> =
        (0 until length()).map { index ->
            optJSONObject(index) ?: throw IllegalStateException("Apps Script returned a malformed $name entry.")
        }

    private fun JSONObject.required(field: String, recordName: String): String =
        optString(field).takeIf(String::isNotBlank)
            ?: throw IllegalStateException("Apps Script returned a $recordName without $field.")
}

@Module
@InstallIn(SingletonComponent::class)
abstract class PropertyAccessRepositoryModule {
    @Binds
    @Singleton
    abstract fun bindPropertyAccessRepository(
        repository: AppsScriptPropertyAccessRepository,
    ): PropertyAccessRepository
}
