package com.asterfall.accountbook.domain.rule

import com.asterfall.accountbook.domain.result.AppError
import com.asterfall.accountbook.domain.result.AppResult
import org.junit.Assert.assertEquals
import org.junit.Test

class NameRulesTest {
    @Test
    fun validatesOriginalCodePointsBeforeTrimming() {
        val limit = "a".repeat(99) + "🍜"
        assertEquals(AppResult.Success(limit), NameRules.entry(limit))
        assertEquals(AppResult.Failure(AppError.NAME_TOO_LONG), NameRules.entry("$limit "))
        val category = "🍜".repeat(20)
        assertEquals(AppResult.Success(category), NameRules.category(category))
        assertEquals(AppResult.Failure(AppError.NAME_TOO_LONG), NameRules.category(" $category"))
    }

    @Test
    fun keepsOriginalSpellingAndOnlyFoldsAsciiForMatching() {
        val raw = "\u00a0　KFC  Éİ店　 "
        assertEquals(AppResult.Success(raw), NameRules.entry(raw))
        assertEquals("kfc  Éİ店", NameRules.normalize(raw))
        assertEquals("KFC  Éİ店", NameRules.suggestion(raw))
        assertEquals(AppResult.Failure(AppError.EMPTY_NAME), NameRules.category(" \u00a0　"))
        listOf("\n", "\t", "\r", "\u0000", "\u0085", "\u2028", "\u2029").forEach {
            assertEquals(
                AppResult.Failure(AppError.INVALID_NAME_CHARACTER),
                NameRules.entry("a${it}b")
            )
        }
    }
}
