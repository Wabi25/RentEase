package com.wabi25.rentease.core.domain.property

import java.math.BigDecimal
import java.math.RoundingMode
import java.util.Currency

fun parseMinorUnits(amount: String, currencyCode: String): Long? {
    val normalized = amount.trim()
    if (normalized.isEmpty()) return null

    val currency = Currency.getInstance(currencyCode)
    val fractionDigits = currency.defaultFractionDigits
    require(fractionDigits >= 0) { "This currency does not define a supported minor-unit scale." }

    val value = BigDecimal(normalized)
    require(value.signum() >= 0) { "Default rent cannot be negative." }
    return value
        .movePointRight(fractionDigits)
        .setScale(0, RoundingMode.UNNECESSARY)
        .longValueExact()
}

fun parseSignedMinorUnits(amount: String, currencyCode: String): Long? {
    val normalized = amount.trim()
    if (normalized.isEmpty()) return null

    val currency = Currency.getInstance(currencyCode)
    val fractionDigits = currency.defaultFractionDigits
    require(fractionDigits >= 0) { "This currency does not define a supported minor-unit scale." }
    return BigDecimal(normalized)
        .movePointRight(fractionDigits)
        .setScale(0, RoundingMode.UNNECESSARY)
        .longValueExact()
}

fun formatMinorUnits(amount: Long, currencyCode: String): String {
    val fractionDigits = Currency.getInstance(currencyCode).defaultFractionDigits
    require(fractionDigits >= 0) { "This currency does not define a supported minor-unit scale." }
    return BigDecimal.valueOf(amount, fractionDigits)
        .setScale(fractionDigits)
        .toPlainString()
}
