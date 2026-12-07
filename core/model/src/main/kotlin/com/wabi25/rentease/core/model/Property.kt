package com.wabi25.rentease.core.model

data class Property(
    val id: String,
    val name: String,
    val street: String?,
    val city: String?,
    val region: String?,
    val postalCode: String?,
    val currencyCode: String,
    val timeZoneId: String,
    val archivedAtEpochMillis: Long?,
    val createdAtEpochMillis: Long,
    val updatedAtEpochMillis: Long,
)

data class PropertyDraft(
    val name: String,
    val street: String?,
    val city: String?,
    val region: String?,
    val postalCode: String?,
    val currencyCode: String,
    val timeZoneId: String,
)
