package com.asterfall.accountbook.domain.rule

import com.asterfall.accountbook.domain.model.TransactionType
import com.asterfall.accountbook.domain.result.AppResult

internal object CaptureAmountParser {
    data class Movement(val type: TransactionType, val amountFen: Long, val isRefund: Boolean)

    internal val foreign = Regex(
        "USD|HKD|EUR|JPY|GBP|AUD|CAD|SGD|KRW|CHF|THB|MOP|TWD|NZD|外币|美元|美金|港币|港元|欧元|日元|" +
            "日币|英镑|澳元|澳币|加元|新加坡元|韩元|韩币|法郎|泰铢|澳门元|台币|[$＄€£₩]",
        RegexOption.IGNORE_CASE
    )
    private const val NUMBER = "(?:[0-9]{1,3}(?:,[0-9]{3})+|[0-9]+)(?:[.][0-9]{1,2})?"
    private const val CURRENCY_TAG = "[(（](?:人民币|RMB|CNY)[)）]"
    private val amount = Regex(
        "(?:人民币|[¥￥]|RMB|CNY|$CURRENCY_TAG)\\s*([+-]?$NUMBER)(?![0-9]|[.,][0-9])\\s*元?" +
            "|(?<![0-9.,+/－-])([+-]?$NUMBER)\\s*元",
        RegexOption.IGNORE_CASE
    )
    private const val SUFFIX = "(?:[（(][^()（）\\r\\n]{1,20}[）)]|发生额|金额|人民币|为|共计|合计|" +
        "成功|已到账|到账|一笔|[:：\\s])*+"
    private val noise = Regex("(?:尾号|余额|额度|优惠|立减|手续费|服务费|原订单|原交易|原支付|原价)$SUFFIX$")
    private const val INCOME = "来账|代发|工资|结息|分红|报销|奖金|冲正|退税|退款|退回|入账|收入|" +
        "收款(?!方|人|商户|账户|账号|银行|行)|到账|收到|转入|存入|汇入|收钱"
    private const val EXPENSE = "刷卡(?!金|礼|活动|优惠)|取款|取现(?!额度)|扣收|划扣|缴款|缴费|网银在线|" +
        "快捷交易|银联代付|消费(?!金(?!额)|券|额度)|支出|支取|代扣|扣划|" +
        "付款(?!方|人)|扣款|扣费|转出|汇出|发出|转账给|已转账|转账成功|支付(?!宝|公司)|" +
        "(?:话费|水费|电费|水电|交通卡|公交卡|校园卡|会员)充值"
    private val receipt = Regex(
        "(?:收到|收款|入账|到账)(?:(?!消费|支出|扣款|转出|支付)[^，。；\\n0-9]){0,20}?(?:付款|转账|红包|退款)"
    )
    private val counterpartyField = Regex(
        "(?:对方户名|对方名称|对方账户|对手方|交易对方|商户(?:名称|名)?|交易商户|消费商户|商家|收款方|付款方|对方)" +
            "[:：\\s]+[^，,。；;【\\r\\n]+"
    )
    private val nonVerbProxy = Regex(
        "(?:微信支付|财付通支付)(?=\\s*(?:$INCOME|$EXPENSE|已|凭证|助手|服务|通知|[，,。；;\\r\\n]|$))"
    )
    private val direction = Regex("($INCOME)|($EXPENSE|向[^，。；\\n]+?转账)")
    private val adjacent = Regex("($INCOME|$EXPENSE)$SUFFIX$")
    private val refund = Regex("(?:部分)?退款|退回")

    private val paymentMethod = Regex("(?:付款|支付|扣款)(?:方式|渠道)|微信支付(?=[:：])")
    private val actualPaid = Regex("(?:实付金额|实付款|实付|实际支付|实际付款)[:：\\s]*$")

    fun parse(text: String, wallet: Boolean = false): Movement? {
        if (foreign.containsMatchIn(text)) return null
        // 付款方式不是交易方向。先切开商户和渠道字段，避免吞掉相邻的金额。
        val fields = if (wallet) text.replace(paymentMethod, "\n") else text
        val cleaned = fields.removePrefix("微信支付\n").replace(counterpartyField, "")
        val context = cleaned.replace(receipt, "入账")
        val preferPaid = wallet && !refund.containsMatchIn(cleaned)
        return choose(options(context, preferPaid))?.let { chosen ->
            val money = AmountRules.parse(chosen.number) as? AppResult.Success
            val type = type(context, chosen)
            if (money != null && type != null) {
                Movement(type, money.data.fen, refund.containsMatchIn(cleaned))
            } else {
                null
            }
        }
    }

    private fun options(text: String, preferPaid: Boolean): List<Option> {
        var start = 0
        return amount.findAll(text).mapNotNull { match ->
            val context = text.substring(start, match.range.first).trimEnd()
            start = match.range.last + 1
            if (noise.containsMatchIn(context)) return@mapNotNull null
            val number = match.groupValues.drop(1).first { it.isNotEmpty() }.replace(",", "")
            val verb = adjacent.find(context)?.groupValues?.get(1)
            val sign = when (number.first()) {
                '+' -> TransactionType.INCOME
                '-' -> TransactionType.EXPENSE
                else -> null
            }
            val paid = preferPaid && actualPaid.containsMatchIn(context)
            Option(number.trimStart('+', '-'), verb, sign, paid)
        }.toList()
    }

    private data class Option(
        val number: String,
        val verb: String?,
        val sign: TransactionType?,
        val paid: Boolean
    )

    private fun choose(options: List<Option>): Option? {
        val paid = options.filter { it.paid }
        if (paid.isNotEmpty()) return paid.singleOrNull()
        val direct = options.filter { it.verb != null }
        val refunds = direct.filter { refund.matches(it.verb.orEmpty()) }
        return refunds.ifEmpty { direct.ifEmpty { options } }.singleOrNull()
    }

    private fun type(text: String, chosen: Option): TransactionType? {
        val context = text.replace(nonVerbProxy, "").replace("原付款", "").replace("原支付", "")
        val inferred = direction.findAll(context).map {
            if (it.groups[1] != null) TransactionType.INCOME else TransactionType.EXPENSE
        }.plus(listOfNotNull(chosen.sign)).distinct().singleOrNull()
        return when {
            !refund.containsMatchIn(text) -> inferred

            refund.matches(
                chosen.verb.orEmpty()
            ) && chosen.sign != TransactionType.EXPENSE -> TransactionType.INCOME

            else -> inferred?.takeIf { it == TransactionType.INCOME }
        }
    }
}
