package com.asterfall.accountbook.domain.rule

import com.asterfall.accountbook.domain.result.AppError
import com.asterfall.accountbook.domain.result.AppResult

object NameRules {
    private const val ENTRY_LIMIT = 100
    private const val CATEGORY_LIMIT = 20

    fun entry(raw: String): AppResult<String> = validate(raw, ENTRY_LIMIT)

    internal fun captureName(raw: String): String? {
        val clean = suggestion(raw.filterNot { it.category in forbidden })
        val length = minOf(ENTRY_LIMIT, clean.codePointCount(0, clean.length))
        val name = suggestion(clean.substring(0, clean.offsetByCodePoints(0, length)))
        return (entry(name) as? AppResult.Success)?.data
    }

    private val refundWords = Regex("(?:已)?(?:部分|全额)?(?:退款|退回|退还)(?:成功|到账)?")

    internal fun refundMerchant(raw: String): String =
        raw.replace(refundWords, "").trim { it.isWhitespace() || it in "-—:：()（）" }

    fun category(raw: String): AppResult<String> = validate(raw, CATEGORY_LIMIT)

    fun searchKeyword(raw: String): AppResult<String> {
        val result = entry(raw)
        return if (result is AppResult.Failure && result.error != AppError.EMPTY_NAME) {
            result
        } else {
            AppResult.Success(normalize(raw))
        }
    }

    private fun validate(raw: String, limit: Int): AppResult<String> = when {
        raw.codePointCount(0, raw.length) > limit -> AppResult.Failure(AppError.NAME_TOO_LONG)

        raw.any {
            it.category in forbidden
        } -> AppResult.Failure(AppError.INVALID_NAME_CHARACTER)

        suggestion(raw).isEmpty() -> AppResult.Failure(AppError.EMPTY_NAME)

        else -> AppResult.Success(raw)
    }

    private val forbidden =
        setOf(CharCategory.CONTROL, CharCategory.LINE_SEPARATOR, CharCategory.PARAGRAPH_SEPARATOR)

    // 只去掉首尾 Zs，保存时始终使用原文。
    fun suggestion(raw: String): String = raw.trim { it.category == CharCategory.SPACE_SEPARATOR }

    fun normalize(raw: String): String = buildString {
        for (char in suggestion(raw)) {
            append(
                if (char in
                    'A'..'Z'
                ) {
                    char.lowercaseChar()
                } else {
                    char
                }
            )
        }
    }
}
