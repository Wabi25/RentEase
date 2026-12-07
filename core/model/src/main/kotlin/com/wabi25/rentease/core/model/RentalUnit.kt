package com.wabi25.rentease.core.model

data class RentalUnit(
    val id: String,
    val propertyId: String,
    val name: String,
    val monthlyDefaultRentMinor: Long?,
    val createdAtEpochMillis: Long,
    val updatedAtEpochMillis: Long,
)

data class RentalUnitDraft(
    val name: String,
    val monthlyDefaultRentMinor: Long?,
)
