package com.asterfall.accountbook.domain

import com.asterfall.accountbook.domain.model.CaptureChannel
import com.asterfall.accountbook.domain.model.CaptureMapping
import com.asterfall.accountbook.domain.model.CaptureMappingDraft
import com.asterfall.accountbook.domain.model.Category
import com.asterfall.accountbook.domain.model.ParsedCapture
import com.asterfall.accountbook.domain.model.ProxyTarget
import com.asterfall.accountbook.domain.model.ResolvedCaptureTarget
import com.asterfall.accountbook.domain.model.TransactionType.EXPENSE
import com.asterfall.accountbook.domain.model.TransactionType.INCOME
import com.asterfall.accountbook.domain.result.AppError
import com.asterfall.accountbook.domain.result.AppResult
import com.asterfall.accountbook.domain.rule.CaptureMappingRules
import java.time.LocalDate
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class CaptureMappingRulesTest {
    private val draft = CaptureMappingDraft(null, EXPENSE, " Shop ", "午饭", 2)
    private val mapping = CaptureMapping(1, EXPENSE, " Shop ", "shop", "午饭", 2)
    private val category = Category(2, EXPENSE, "餐饮", "meal", false, true)
    private val entry = ParsedCapture(
        EXPENSE, 100, LocalDate.of(2026, 1, 1), "SHOP", "shop", true, false,
        ProxyTarget.NONE, CaptureChannel.BANK_SMS, "CMB", "hash", 1
    )

    @Test
    fun validationRequiresSourceAndAtLeastOneTarget() {
        val result = CaptureMappingRules.validate(draft.copy(targetName = " ")) as AppResult.Success
        assertEquals("shop", result.data.normalizedSourceName)
        assertEquals(null, result.data.targetName)
        listOf(
            draft.copy(sourceName = " ") to AppError.EMPTY_NAME,
            draft.copy(sourceName = "a\tb") to AppError.INVALID_NAME_CHARACTER,
            draft.copy(targetName = "\n") to AppError.INVALID_NAME_CHARACTER,
            draft.copy(targetName = "😀".repeat(101)) to AppError.NAME_TOO_LONG,
            draft.copy(targetName = " ", targetCategoryId = null) to AppError.MAPPING_EMPTY_TARGET
        ).forEach { (input, error) ->
            assertEquals(AppResult.Failure(error), CaptureMappingRules.validate(input))
        }
        val limit = draft.copy(sourceName = "😀".repeat(100), targetCategoryId = null)
        assertTrue(CaptureMappingRules.validate(limit) is AppResult.Success)
    }

    @Test
    fun onlyExactRealMerchantAndTypeCanMatch() {
        listOf(
            entry.copy(hasMerchantName = false),
            entry.copy(type = INCOME),
            entry.copy(name = "Shop A", normalizedName = "shop a")
        ).forEach {
            assertEquals(
                ResolvedCaptureTarget(it.name, 3),
                CaptureMappingRules.resolve(it, mapping, category, 3)
            )
        }
        val onlyCategory = mapping.copy(targetName = null)
        assertEquals(
            ResolvedCaptureTarget("SHOP", 2),
            CaptureMappingRules.resolve(entry, onlyCategory, category, 3)
        )
    }

    @Test
    fun disabledTargetCanBeKeptButCannotBeSelectedOrApplied() {
        val disabled = category.copy(isEnabled = false)
        assertTrue(CaptureMappingRules.acceptsCategory(EXPENSE, disabled, 2))
        assertFalse(CaptureMappingRules.acceptsCategory(EXPENSE, disabled, 1))
        listOf(
            disabled,
            category.copy(iconKey = "undefined"),
            category.copy(type = INCOME)
        ).forEach {
            assertFalse(CaptureMappingRules.acceptsCategory(EXPENSE, it))
            assertEquals(
                ResolvedCaptureTarget("午饭", 3),
                CaptureMappingRules.resolve(entry, mapping, it, 3)
            )
        }
        assertEquals(
            ResolvedCaptureTarget("午饭", 2),
            CaptureMappingRules.resolve(entry, mapping, category, 3)
        )
    }
}
