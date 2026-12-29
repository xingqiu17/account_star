package com.asterfall.accountbook.domain.rule

import java.time.DateTimeException
import java.time.Instant
import java.time.LocalDate
import java.time.ZoneOffset

internal object BillTime {
    private val beijing = ZoneOffset.ofHours(8)
    private val day = Regex("(?:(\\d{4})[-年/])?(\\d{1,2})[-月/](\\d{1,2})日?")
    private val clock = Regex("(\\d{1,2})[:点时](\\d{1,2})分?")
    val timestamp = Regex("(?:今天|昨天|前天|${day.pattern})\\s*${clock.pattern}")

    fun dateAt(at: Long): LocalDate = LocalDate.ofInstant(Instant.ofEpochMilli(at), beijing)

    fun minute(text: String, now: Long): Long? {
        val match = timestamp.matchEntire(text.trim()) ?: return null
        val (year, month, day) = match.destructured
        val (hour, minute) = match.groupValues.takeLast(2)
        val today = dateAt(now)
        return try {
            val date = when {
                text.startsWith("今天") -> today

                text.startsWith("昨天") -> today.minusDays(1)

                text.startsWith("前天") -> today.minusDays(2)

                else -> {
                    val recent = LocalDate.of(
                        year.toIntOrNull() ?: today.year,
                        month.toInt(),
                        day.toInt()
                    )
                    if (year.isEmpty() && recent > today) recent.minusYears(1) else recent
                }
            }
            date.atTime(hour.toInt(), minute.toInt()).toInstant(beijing).toEpochMilli()
                .takeIf { it <= now }
        } catch (_: DateTimeException) {
            null
        }
    }
}
