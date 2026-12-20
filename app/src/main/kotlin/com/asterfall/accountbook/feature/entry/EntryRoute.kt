package com.asterfall.accountbook.feature.entry

import com.asterfall.accountbook.domain.model.Category
import com.asterfall.accountbook.domain.repository.LedgerHandle
import com.asterfall.accountbook.domain.usecase.ledger.EntryMode
import java.time.LocalDate
import java.time.YearMonth

internal data class EntryRoute(
    val handle: LedgerHandle,
    val today: LocalDate,
    val browsing: YearMonth,
    val mode: EntryMode,
    val initialCategories: List<Category>? = null
)
