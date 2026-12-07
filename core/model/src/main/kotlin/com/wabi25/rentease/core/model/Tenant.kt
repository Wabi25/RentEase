package com.wabi25.rentease.core.model

data class Tenant(
    val id: String,
    val propertyId: String,
    val displayName: String,
    val email: String?,
    val phone: String?,
    val createdAtEpochMillis: Long,
    val updatedAtEpochMillis: Long,
)

data class TenantDraft(
    val displayName: String,
    val email: String?,
    val phone: String?,
)
