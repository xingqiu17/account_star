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
        PAYMENT(EXPENSE, "支付宝支出", Regex("(?:扫码|付款码|网购|订单|商家)?(?:支付|付款|消费|扣款)成功")),
        RECEIPT(INCOME, "支付宝收款", Regex("(?:收款码|转账)?收款成功|收款已?到账|转账已?到账|已?收到转账")),
        TRANSFER(EXPENSE, "支付宝转账", Regex("转账成功|已转账|转出成功")),
        REFUND(INCOME, "支付宝退款", Regex("退款成功|退款已?到账|退款成功[，, ]*已到账"))
    }

    private val live = Regex(
        "完成|回首页|知道了|我知道了|返回(?:商家|商户|首页|支付宝|应用|原应用|购物平台|淘宝)|" +
            "继续(?:收款|付款|转账)|(?:支付|付款|收款|转账|退款)结果"
    )
    private val excluded = Regex(
        "账单详情|全部账单|账单列表|交易记录|收支明细|我的账单|账单分类|对此订单有疑问|查看往来记录|" +
            "交易详情|订单详情|历史账单|收款记录|转账记录|失败|取消|关闭|处理中|支付中|退款中|未成功|未到账|" +
            "待(?:支付|付款|收款|到账|确认|领取)|未支付|未付款|未完成|预计|撤销|撤回|尚未|将于|" +
            "余额宝收益|还款|理财|基金|黄金|定期|提现|充值|外汇|卢布|卢比|越南盾|马币|林吉特|₽|₹"
    )
    private const val MERCHANT = "商户名称|商家名称|商户|商家|收款方|付款方|收款人|付款人|转账给|付款给|对方户名|对方名称"
    private val merchant = Regex("(?m)^(?:$MERCHANT)(?:[：: ]+|\\n)[ \\t]*([^，,；;\\n]+)")
    private val merchantLabel = Regex("(?:$MERCHANT)[:：]?")
    private val methodLabel = Regex("(?:支付|付款)方式[:：]?")
    private const val SETTLE_EVENT = "(?:交易|转账|付款|支付|收款|完成|到账)"
    private val fieldLabel = Regex(
        "(?:支付方式|付款方式|(?:转账|付款|商品)说明|备注|留言|(?:$SETTLE_EVENT|创建|下单)(?:日期|时间)|账单分类|" +
            "交易单号|交易号|订单号|商户单号|流水号|交易流水号)(?: .*)?|.*[:：].*"
    )
    private val refundLabel = Regex("(?:申请退款|退款申请)金额")
    private val methodField = Regex("(?:支付|付款)方式[:： ]+[^，,；;\\n]+")
    private val amountLabel = Regex("(?:金额|费|余额|额度)[:：]?$")
    private val placeholder = Regex("支付宝(?:支出|转账|收款|退款)?|未知|无|匿名|.*[＊*].*|.*[¥￥].*|[0-9 -]+")
    private val credited = Regex("退款已?到账(?!时间|日期|账户)|实际到账|到账金额|已到账")
    private val inlineAmount = Regex("[：: ]*(?=[¥￥+−0-9-]|人民币|RMB|CNY)")
    private const val DATE = "(?:日期|时间)[:：\\s]*(\\d{4})[-年/](\\d{1,2})[-月/](\\d{1,2})日?"
    private val tradeDate = Regex("(?:原(?:交易|订单|支付|付款)?)?$SETTLE_EVENT$DATE")

    private val otherPage = Regex(
        "收款码|付款码|扫一扫|首页|支付宝首页|全部账单|账单列表|账单详情|交易记录|收款记录|转账记录|" +
            "交易详情|订单详情|转账详情|我的账单|(?:支付确认|确认支付|确认付款|付款确认|确认转账|立即付款)页?"
    )

    internal fun isResultField(label: String, line: String): Boolean {
        if (merchant.matches(line) || merchantLabel.matches(line) || methodField.matches(line)) {
            return true
        }
        return (merchantLabel.matches(label) || methodLabel.matches(label)) &&
            !amountLabel.containsMatchIn(line) && !AlipayAmounts.isField(line)
    }

    private fun titleOf(line: String) = inlineAmount.split(line, limit = 2).first()

    // 混合帧不入账，但仍有成功标题时保留原事件键，避免刷新后重复消费。
    fun isNonResultPage(lines: List<String>) = hasOtherPage(lines) && lines.none { line ->
        val title = titleOf(line.trim())
        title.endsWith("成功") || Scene.entries.any { it.title.matches(title) }
    }

    private fun hasOtherPage(lines: List<String>): Boolean {
        val other = lines.withIndex().any { (i, raw) ->
            val line = raw.trim()
            val previous = lines.getOrNull(i - 1).orEmpty().trim()
            val method = line == "付款码" && methodLabel.matches(previous)
            otherPage.matches(line) && !method
        }
        return other || AlipayBillPageParser.looksLikeBillPage(lines)
    }

    fun extract(lines: List<String>, today: LocalDate): StructuredCapture? {
        val raw = lines.joinToString("\n") { it.trim() }
        return CaptureTradeRefs.extract(raw)?.let { (text, refs) ->
            // 原单与创建时间不代表本次结算；本次支付或退款到账仍须发生在今天。
            val dates = tradeDate.findAll(text).filterNot { it.value.startsWith("原") }
            if (dates.any { dateOf(it) != today }) return@let null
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
            StructuredCapture(
                scene.type,
                amount,
                today,
                merchantName(text),
                scene.fallback,
                refs,
                refund
            )
        }
    }

    private fun merchantName(text: String) = merchant.findAll(text)
        .map { it.groupValues[1].trim() }
        .filterNot { fieldLabel.matches(it) || merchantLabel.matches(it) }
        .filterNot { placeholder.matches(it) || live.matches(it) || AlipayAmounts.isField(it) }
        .mapNotNull(NameRules::captureName).distinct().singleOrNull()

    private fun scene(text: String): Scene? {
        val lines = text.lines().map { it.trim() }
        val status = text.replace(refundLabel, "退款金额")
        val invalid = excluded.containsMatchIn(text) ||
            CaptureAmountParser.foreign.containsMatchIn(text) ||
            CaptureInternalTransferRules.shouldIgnore(status)
        if (invalid || hasOtherPage(lines) || lines.none(live::matches)) {
            return null
        }
        val titles = lines.map(::titleOf)
        val result = Scene.entries.singleOrNull { scene -> titles.any(scene.title::matches) }
        return result?.takeUnless { it == Scene.REFUND && !credited.containsMatchIn(text) }
    }

    private fun dateOf(match: MatchResult): LocalDate? {
        val (year, month, day) = match.destructured
        return try {
            LocalDate.of(year.toInt(), month.toInt(), day.toInt())
        } catch (_: DateTimeException) {
            null
        }
    }
}
