package com.asterfall.accountbook.data.database

import com.asterfall.accountbook.domain.model.LedgerTotals
import com.asterfall.accountbook.domain.repository.LedgerHandle
import com.asterfall.accountbook.domain.repository.StatisticsRepository
import com.asterfall.accountbook.domain.rule.MonthRange
import java.time.LocalDate
import kotlinx.coroutines.flow.map

class RoomStatisticsRepository : StatisticsRepository {
    override fun monthly(handle: LedgerHandle, range: MonthRange) =
        handle.session.database.statistics()
            .monthly(range.start.toString(), range.endExclusive.toString())
            .map { LedgerTotals(it.income, it.expense) }

    override fun daily(handle: LedgerHandle, range: MonthRange) =
        handle.session.database.statistics()
            .daily(range.start.toString(), range.endExclusive.toString())
            .map { rows ->
                rows.associate { LocalDate.parse(it.day) to LedgerTotals(it.income, it.expense) }
            }
}
