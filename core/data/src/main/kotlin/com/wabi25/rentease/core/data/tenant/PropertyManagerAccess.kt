package com.wabi25.rentease.core.data.tenant

import com.wabi25.rentease.core.database.PropertyDao
import com.wabi25.rentease.core.database.PropertyMemberDao
import com.wabi25.rentease.core.domain.property.PropertyArchivedException
import com.wabi25.rentease.core.domain.property.PropertyNotFoundException
import com.wabi25.rentease.core.domain.property.PropertyPermissionException
import com.wabi25.rentease.core.model.PropertyRole
import javax.inject.Inject
import javax.inject.Singleton

@Singleton
class PropertyManagerAccess @Inject constructor(
    private val propertyDao: PropertyDao,
    private val memberDao: PropertyMemberDao,
) {
    suspend fun requireManager(actorUserId: String, propertyId: String, allowArchived: Boolean = false) {
        val member = memberDao.get(propertyId, actorUserId) ?: throw PropertyPermissionException()
        val role = try {
            PropertyRole.valueOf(member.role)
        } catch (exception: IllegalArgumentException) {
            throw IllegalStateException("Unknown property member role: ${member.role}", exception)
        }
        if (role == PropertyRole.VIEWER || role == PropertyRole.TENANT) throw PropertyPermissionException()

        val property = propertyDao.getById(propertyId) ?: throw PropertyNotFoundException()
        if (!allowArchived && property.archivedAtEpochMillis != null) {
            throw PropertyArchivedException()
        }
    }
}
