package com.asterfall.accountbook.domain.rule

import com.asterfall.accountbook.domain.model.StructuredCapture
import com.asterfall.accountbook.domain.model.TransactionType
import com.asterfall.accountbook.domain.model.TransactionType.EXPENSE
import com.asterfall.accountbook.domain.model.TransactionType.INCOME
import com.asterfall.accountbook.domain.result.AppResult

internal enum class WeChatScene(
    val type: TransactionType,
    val fallback: String,
    val headline: Regex
) {
    PAYMENT(EXPENSE, "微信支付", Regex("(?:支付|付款|转账|发红包|发送红包|红包|红包发送|红包发放)成功|红包已发送")),
    RECEIPT(INCOME, "微信收款", Regex("收款成功|已收款|收款到账|转账已?到账|已存入零钱|红包领取成功")),
    REFUND(INCOME, "微信退款", Regex("退款成功|退款已?到账|已收到退款"));

    companion object {
        fun from(lines: List<String>) =
            entries.singleOrNull { scene -> lines.any(scene.headline::matches) }
    }
}

internal object WeChatPageFields {
    private val history = Regex(
        "(?:转账|红包|收款|付款|支付|账单|交易|订单)详情|查看往来记录|对此订单有疑问|常见问题|账单分类|申请电子凭证|全部账单|" +
            "账单列表|全部交易|交易记录|历史账单|收支明细|收款记录|转账记录|账单服务|交易单号|商户单号|昨天|前天"
    )
    private val calendarDate = Regex("(?:\\d{4}[-年/])?\\d{1,2}[-月/]\\d{1,2}日?")
    private val inlineAmount = Regex("(?<=成功)[: ]*(?=[¥￥])")
    private val merchant = Regex(
        "(?m)^(?:(?:商户名称|商家名称|商户|商家|收款方|付款方|转账人|收款人|付款人)[: \\n]+|" +
            "(?:转账给|付款给|微信(?:红包|转账)-)[: ]*)([^\\n]+)$|" +
            "^向(.+?)转账$|^(.+?)的红包$|^待\\s*(.+?)\\s*确认收款$"
    )
    private val amount = Regex(
        "(?:(?:实际付款|实付|支付金额|转账金额|收款金额|退款金额)[: ]*)?([+\\-]?)[¥￥]?\\s*" +
            "((?:\\d{1,3}(?:,\\d{3})+|\\d+)(?:\\.\\d{1,2})?)元?"
    )
    private val incidental = Regex(".*(?:余额|手续费|服务费|优惠|原价|抵扣|额度):?")
    private val brand = Regex("Weixin Pay|WeChat Pay", RegexOption.IGNORE_CASE)
    private val notName = Regex(".*(?:方式|银行|零钱|余额|完成|成功|金额|红包|支付|转账|收款|到账|退款|优惠|[:¥￥]).*")

    fun lines(nodes: List<String>) = nodes.flatMap { node ->
        WeChatTextNormalizer.normalize(node).lines().flatMap { inlineAmount.split(it.trim()) }
    }

    fun merchantName(raw: String) = NameRules.captureName(raw)?.takeUnless(brand::matches)

    fun historyPage(text: String) = history.containsMatchIn(text)

    fun blocked(text: String, now: Long): Boolean =
        CaptureInternalTransferRules.shouldIgnore(text) ||
            CaptureAmountParser.foreign.containsMatchIn(text) ||
            calendarDate.findAll(text).any {
                val at = BillTime.minute("${it.value} 00:00", now)
                at == null || BillTime.dateAt(at) != BillTime.dateAt(now)
            }

    fun parse(lines: List<String>, scene: WeChatScene, now: Long): StructuredCapture? {
        val fen = lines.mapIndexedNotNull { index, line ->
            val previous = lines.getOrNull(index - 1).orEmpty()
            if (incidental.matches(previous) ||
                line.all(Char::isDigit)
            ) {
                return@mapIndexedNotNull null
            }
            val match = amount.matchEntire(line) ?: return@mapIndexedNotNull null
            val (sign, digits) = match.destructured
            val invalidSign = if (scene.type == EXPENSE) "+" else "-"
            val money = AmountRules.parse(digits.replace(",", "")) as? AppResult.Success
            if (sign == invalidSign) 0L else money?.data?.fen ?: 0L
        }.distinct().singleOrNull()?.takeIf { it > 0 } ?: return null
        val fields = merchant.find(lines.joinToString("\n"))?.groupValues
        val name = fields?.drop(1)?.firstOrNull { it.isNotEmpty() }
            ?: adjacentName(lines.filterNot(brand::matches), scene)
        return StructuredCapture(
            scene.type,
            fen,
            BillTime.dateAt(now),
            name?.takeUnless { amount.matches(it) }?.let(::merchantName),
            scene.fallback,
            isRefund = scene == WeChatScene.REFUND
        )
    }

    private fun adjacentName(lines: List<String>, scene: WeChatScene): String? {
        val headline = lines.indexOfFirst(scene.headline::matches)
        val adjacent = lines.getOrNull(headline + 1)
        if (headline < 0 || adjacent == null) return null
        val name = if (amount.matches(adjacent)) lines.getOrNull(headline + 2) else adjacent
        return name?.takeUnless { notName.matches(it) || it == "知道了" || it.startsWith("返回聊天") }
    }
}
