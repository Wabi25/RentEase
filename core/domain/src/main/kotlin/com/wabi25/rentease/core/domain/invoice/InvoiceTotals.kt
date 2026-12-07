package com.wabi25.rentease.core.domain.invoice

import com.wabi25.rentease.core.model.InvoiceLine

object InvoiceTotals {
    fun total(lines: List<InvoiceLine>): Long =
        lines.filterNot(InvoiceLine::deleted)
            .fold(0L) { total, line -> Math.addExact(total, line.amountMinor) }
}
