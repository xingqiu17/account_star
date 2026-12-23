package com.asterfall.accountbook.domain.rule

import java.time.Clock
import java.time.Instant
import java.time.LocalDate
import java.time.YearMonth
import java.time.ZoneOffset

class LedgerCalendar(private val clock: Clock) {
    // 业务自然日固定使用 UTC+8，操作时间仍取原始 Unix 毫秒。
    fun today(): LocalDate = LocalDate.ofInstant(clock.instant(), BEIJING)

    fun dateAt(timestampMillis: Long): LocalDate =
        LocalDate.ofInstant(Instant.ofEpochMilli(timestampMillis), BEIJING)

    fun nowMillis(): Long = clock.millis()

    fun untilTomorrowMillis(): Long =
        today().plusDays(1).atStartOfDay().toInstant(BEIJING).toEpochMilli() - nowMillis()

    fun canRecord(date: LocalDate): Boolean = date in FIRST_DATE..today()

    fun canBrowse(month: YearMonth): Boolean =
        month in YearMonth.from(FIRST_DATE)..YearMonth.from(today())

    companion object {
        val FIRST_DATE: LocalDate = LocalDate.of(2000, 1, 1)
        private val BEIJING = ZoneOffset.ofHours(8)
    }
}

data class MonthRange(val month: YearMonth) {
    val start: LocalDate = month.atDay(1)
    val endExclusive: LocalDate = month.plusMonths(1).atDay(1)
}
