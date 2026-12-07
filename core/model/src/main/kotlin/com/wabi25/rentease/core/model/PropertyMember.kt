package com.wabi25.rentease.core.model

data class PropertyMember(
    val propertyId: String,
    val userId: String,
    val role: PropertyRole,
    val createdAtEpochMillis: Long,
)

enum class PropertyRole {
    OWNER,
    ADMIN,
    VIEWER,
    TENANT,
}
