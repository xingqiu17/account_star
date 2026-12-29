package com.asterfall.accountbook.domain.rule

import com.asterfall.accountbook.domain.model.BillSyncProvider
import com.asterfall.accountbook.domain.model.StructuredCapture
import com.asterfall.accountbook.domain.model.TransactionType
import com.asterfall.accountbook.domain.model.TransactionType.EXPENSE
import com.asterfall.accountbook.domain.model.TransactionType.INCOME
import com.asterfall.accountbook.domain.result.AppResult

// 过滤的行仍保留时间与状态摘要，以便识别整屏未动账及后续状态变化。
class BillRow internal constructor(
    val minuteEpoch: Long,
    val marker: String,
    val capture: StructuredCapture?,
    internal val sequenceGroup: String
)

class BillPage internal constructor(
    val provider: BillSyncProvider,
    internal val entries: List<BillRow>
) {
    val rows = entries.filter { it.capture != null }
    val pageMarkers = entries.map { it.marker }
}

internal object BillFields {
    private val amount = Regex(
        "(支出|收入)?\\s*([+-]?)\\s*[¥￥]?\\s*([+-]?)((?:\\d{1,3}(?:,\\d{3})+|\\d+)(?:\\.\\d{1,2})?)元?"
    )
    private val refund = Regex("退款|退回|退还")
    private val transfer = Regex("^(?:(?:微信)?转账[-—](?:转给|来自)?|扫二维码付款-给|微信红包-)")
    private val status = Regex("已(?:全额|部分)?(?:退款|退还)|对方已退还|已收款|成功|失败|取消|关闭|处理中|冻结|待支付")
    private val separator = Regex("，|(?<!\\d),|,(?!\\d{3}(?:[.,元]|$))")
    private val header = setOf("账单", "筛选", "全部交易", "全部", "交易记录", "支出", "收入")

    fun split(line: String) = line.split(separator).map { it.trim() }
    fun isAmount(line: String) = amount.matches(line)

    fun explicitAmount(line: String) = isAmount(line) &&
        (line.startsWith("支出") || line.startsWith("收入") || '+' in line || '-' in line)

    private fun direction(match: MatchResult, balanceYield: Boolean): TransactionType? {
        val (label, before, after) = match.destructured
        val sign = before + after
        return when {
            sign.length > 1 || label + sign in setOf("收入-", "支出+") -> null
            sign == "-" || label == "支出" -> EXPENSE
            sign == "+" || label == "收入" || balanceYield -> INCOME
            else -> null
        }
    }

    private fun fallback(
        provider: BillSyncProvider,
        type: TransactionType,
        isRefund: Boolean
    ): String {
        val platform = if (provider == BillSyncProvider.WECHAT) "微信" else "支付宝"
        return platform + when {
            isRefund -> "退款"
            type == INCOME -> "收款"
            else -> "支出"
        }
    }

    fun row(
        provider: BillSyncProvider,
        title: String,
        price: String,
        minute: Long,
        details: String
    ): BillRow? {
        val match = amount.matchEntire(price)?.takeUnless {
            title.isBlank() || title in header || isAmount(title)
        }
        val balanceYield = provider == BillSyncProvider.ALIPAY && title == "余额宝收益"
        val type = match?.let { direction(it, balanceYield) }
        if (match == null || type == null) {
            // 无方向的支付宝金额只保留行标记，不据此虚构收入。
            return if (match != null && provider == BillSyncProvider.ALIPAY) {
                val marker = sha256("$provider|$minute|$title|$price|$details")
                BillRow(minute, marker, null, marker)
            } else {
                null
            }
        }
        val digits = match.groupValues.last().replace(",", "")
        val fen = (AmountRules.parse(digits) as? AppResult.Success)?.data?.fen
        val text = "$title\n$details"
        val ignored = CaptureInternalTransferRules.shouldIgnore(text) ||
            CaptureAmountParser.foreign.containsMatchIn(text)
        val isRefund = type == INCOME && refund.containsMatchIn(text)
        val counterparty = title.replace(transfer, "")
        val name = if (isRefund) NameRules.refundMerchant(counterparty) else counterparty
        val merchant = NameRules.captureName(name)
        val defaultName = fallback(provider, type, isRefund)
        val capture = fen?.takeUnless { ignored }?.let {
            StructuredCapture(
                type,
                it,
                BillTime.dateAt(minute),
                merchant,
                defaultName,
                isRefund = isRefund
            )
        }
        val state = status.findAll(details).map { it.value }.distinct().joinToString()
        val marker = sha256("$provider|$minute|$type|$isRefund|$fen|$title|$ignored|$state")
        // 同质待完成行也保留位置，状态变化只影响标记，不改变其他交易的序号。
        val group = "$type|$isRefund|$minute|$fen|${NameRules.normalize(merchant ?: defaultName)}"
        return BillRow(minute, marker, capture, group)
    }
}
