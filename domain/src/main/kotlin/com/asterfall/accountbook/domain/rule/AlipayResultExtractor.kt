package com.asterfall.accountbook.domain.rule

import com.asterfall.accountbook.domain.model.StructuredCapture
import com.asterfall.accountbook.domain.model.TransactionType
import com.asterfall.accountbook.domain.model.TransactionType.EXPENSE
import com.asterfall.accountbook.domain.model.TransactionType.INCOME
import java.time.DateTimeException
import java.time.LocalDate

object AlipayResultExtractor {
    const val PACKAGE = "com.eg.android.AlipayGphone"

    private enum class Scene(val type: TransactionType, val fallback: String, val title: Regex) {
        PAYMENT(EXPENSE, "支付宝支出", Regex("(?:扫码|付款码|网购|订单|商家)?(?:支付|付款|消费)成功")),
        RECEIPT(INCOME, "支付宝收款", Regex("(?:收款码|转账)?收款成功|收款已?到账|转账已?到账|已?收到转账")),
        TRANSFER(EXPENSE, "支付宝转账", Regex("转账成功|已转账|转出成功")),
        REFUND(INCOME, "支付宝退款", Regex("退款成功|退款已?到账|退款成功[，, ]*已到账"))
    }

    private val live = Regex("完成|知道了|我知道了|返回(?:商家|商户|首页|支付宝)|继续(?:收款|付款|转账)|(?:支付|付款|收款|转账|退款)结果")
    private val excluded = Regex(
        "账单详情|全部账单|账单列表|交易记录|收支明细|我的账单|账单分类|对此订单有疑问|查看往来记录|" +
            "交易详情|订单详情|历史账单|收款记录|转账记录|失败|取消|关闭|处理中|支付中|退款中|未成功|未到账|" +
            "待(?:支付|付款|收款|到账|确认|领取)|未支付|未付款|未完成|预计|撤销|撤回|尚未|将于|" +
            "余额宝|本人|自己账户|还款|理财|基金|黄金|定期|提现|充值|外汇|卢布|卢比|越南盾|马币|林吉特|₽|₹"
    )
    private const val MERCHANT = "商户名称|商家名称|商户|商家|收款方|付款方|收款人|付款人|转账给|付款给|对方户名|对方名称"
    private val merchant = Regex("(?m)^(?:$MERCHANT)(?:[：: ]+|\\n)\\s*([^，,；;\\n]+)")
    private val merchantLabel = Regex("(?:$MERCHANT)[:：]?")
    private val methodLabel = Regex("(?:支付|付款)方式[:：]?")
    private val methodField = Regex("(?:支付|付款)方式[:： ]+[^，,；;\\n]+")
    private val amountLabel = Regex("(?:金额|费|余额|额度)[:：]?$")
    private val placeholder = Regex("支付宝(?:支出|转账|收款|退款)?|未知|无|匿名|.*[＊*].*|.*[¥￥].*|[0-9 -]+")
    private val credited = Regex("退款已?到账(?!时间|日期|账户)|实际到账|到账金额|已到账")
    private val inlineAmount = Regex("[：: ]*(?=[¥￥+−0-9-]|人民币|RMB|CNY)")
    private val creditDate = Regex("到账(?:日期|时间)[:：\\s]*(\\d{4})[-年/](\\d{1,2})[-月/](\\d{1,2})日?")

    private val otherPage = Regex(
        "收款码|付款码|扫一扫|首页|支付宝首页|全部账单|账单列表|账单详情|交易记录|收款记录|转账记录|" +
            "交易详情|订单详情|我的账单|(?:支付确认|确认支付|确认付款|付款确认)页?"
    )

    internal fun isResultField(label: String, line: String): Boolean {
        if (merchant.matches(line) || merchantLabel.matches(line) || methodField.matches(line)) {
            return true
        }
        return (merchantLabel.matches(label) || methodLabel.matches(label)) &&
            !amountLabel.containsMatchIn(line) && !AlipayAmounts.isField(line)
    }

    private fun titleOf(line: String) = inlineAmount.split(line, limit = 2).first()

    // 刷新中即使缺金额或完成按钮，结果标题、付款方式的字段值也不能作为离页证据。
    fun isNonResultPage(lines: List<String>): Boolean {
        var other = false
        var method = false
        for (raw in lines) {
            val line = raw.trim()
            val title = titleOf(line)
            if (Scene.entries.any { it.title.matches(title) } || (method && line == "付款码")) {
                return false
            }
            other = other || otherPage.matches(line)
            method = methodLabel.matches(line)
        }
        return other
    }

    fun extract(lines: List<String>, today: LocalDate): StructuredCapture? {
        val raw = lines.joinToString("\n") { it.trim() }
        return CaptureTradeRefs.extract(raw)?.let { (text, refs) ->
            val scene = scene(text) ?: return@let null
            val refund = scene == Scene.REFUND
            val amounts = text.lines().joinToString("\n") { line ->
                val title = titleOf(line)
                if (scene.title.matches(title)) {
                    line.removePrefix(title).trimStart('：', ':', ' ')
                } else {
                    line
                }
            }
            val amount = AlipayAmounts.actual(amounts, scene.type, refund) ?: return@let null
            val date = if (refund) creditedOn(text, today) ?: return@let null else today
            StructuredCapture(
                scene.type,
                amount,
                date,
                merchantName(text),
                scene.fallback,
                refs,
                refund
            )
        }
    }

    private fun merchantName(text: String) = merchant.findAll(text)
        .map { it.groupValues[1].trim() }
        .filterNot { placeholder.matches(it) || live.matches(it) || AlipayAmounts.isField(it) }
        .mapNotNull(NameRules::captureName).distinct().singleOrNull()

    private fun scene(text: String): Scene? {
        val lines = text.lines().map { it.trim() }
        if (lines.none(live::matches) || excluded.containsMatchIn(text) ||
            CaptureAmountParser.foreign.containsMatchIn(text)
        ) {
            return null
        }
        val titles = lines.map(::titleOf)
        val result = Scene.entries.singleOrNull { scene -> titles.any(scene.title::matches) }
        return result?.takeUnless { it == Scene.REFUND && !credited.containsMatchIn(text) }
    }

    private fun creditedOn(text: String, today: LocalDate): LocalDate? {
        val match = creditDate.find(text) ?: return today
        val (year, month, day) = match.destructured
        return try {
            LocalDate.of(year.toInt(), month.toInt(), day.toInt()).takeIf { it <= today }
        } catch (_: DateTimeException) {
            null
        }
    }
}
