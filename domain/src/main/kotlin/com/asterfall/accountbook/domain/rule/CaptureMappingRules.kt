package com.asterfall.accountbook.domain.rule

import com.asterfall.accountbook.domain.model.CaptureMapping
import com.asterfall.accountbook.domain.model.CaptureMappingDraft
import com.asterfall.accountbook.domain.model.Category
import com.asterfall.accountbook.domain.model.ParsedCapture
import com.asterfall.accountbook.domain.model.ResolvedCaptureTarget
import com.asterfall.accountbook.domain.model.TransactionType
import com.asterfall.accountbook.domain.model.ValidatedCaptureMapping
import com.asterfall.accountbook.domain.result.AppError
import com.asterfall.accountbook.domain.result.AppResult

object CaptureMappingRules {
    fun validate(draft: CaptureMappingDraft): AppResult<ValidatedCaptureMapping> {
        val source = NameRules.entry(draft.sourceName)
        val target = draft.targetName?.takeUnless { NameRules.suggestion(it).isEmpty() }
        val checked = target?.let(NameRules::entry)
        return when {
            source is AppResult.Failure -> source

            checked is AppResult.Failure -> checked

            target == null && draft.targetCategoryId == null ->
                AppResult.Failure(AppError.MAPPING_EMPTY_TARGET)

            else -> AppResult.Success(
                ValidatedCaptureMapping(
                    draft.id,
                    draft.type,
                    draft.sourceName,
                    NameRules.normalize(draft.sourceName),
                    target,
                    draft.targetCategoryId
                )
            )
        }
    }

    fun acceptsCategory(
        type: TransactionType,
        category: Category,
        previousCategoryId: Long? = null
    ) = category.type == type && !SystemCategories.isSystemHidden(category) &&
        (category.isEnabled || category.id == previousCategoryId)

    fun resolve(
        entry: ParsedCapture,
        mapping: CaptureMapping?,
        category: Category?,
        undefinedCategoryId: Long
    ): ResolvedCaptureTarget {
        val match = mapping?.takeIf {
            entry.hasMerchantName && entry.type == it.type &&
                entry.normalizedName == it.normalizedSourceName
        }
        val target = category?.takeIf {
            it.id == match?.targetCategoryId && acceptsCategory(entry.type, it)
        }
        return ResolvedCaptureTarget(
            match?.targetName ?: entry.name,
            target?.id ?: undefinedCategoryId
        )
    }
}
