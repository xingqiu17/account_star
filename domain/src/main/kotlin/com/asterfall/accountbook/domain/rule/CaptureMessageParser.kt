package com.asterfall.accountbook.domain.rule

import com.asterfall.accountbook.domain.model.CaptureChannel
import com.asterfall.accountbook.domain.model.CaptureSourceRole
import com.asterfall.accountbook.domain.model.ParsedCapture
import com.asterfall.accountbook.domain.model.ProxyTarget
import com.asterfall.accountbook.domain.model.RawCaptureSignal
import com.asterfall.accountbook.domain.model.TransactionType
import java.security.MessageDigest
import java.time.DateTimeException
import java.time.LocalDate
import java.time.MonthDay

class CaptureMessageParser(private val calendar: LedgerCalendar) {
    fun parse(signal: RawCaptureSignal): ParsedCapture? {
        val text = "${signal.title}\n${signal.body}"
        val filtered = text.replace(tailDisclaimer, "")
        val movement = if (signal.isTransaction(filtered) && !ignored.containsMatchIn(filtered)) {
            CaptureAmountParser.parse(filtered)
        } else {
            null
        }
        val date = transactionDate(signal)?.takeIf(calendar::canRecord)
        if (movement == null || date == null) return null
        val merchant = merchant(text)
        val target = if (merchant == null && signal.channel.role == CaptureSourceRole.BANK) {
            proxyTarget(text)
        } else {
            ProxyTarget.NONE
        }
        val name = merchant ?: fallback(signal, movement.type)
        val normalized = NameRules.normalize(name)
        return ParsedCapture(
            movement.type, movement.amountFen, date, name, normalized, merchant != null,
            target != ProxyTarget.NONE, target, signal.channel, signal.bankCode,
            fingerprint(signal, movement, normalized), signal.timestampMillis
        )
    }

    private fun RawCaptureSignal.isTransaction(text: String) = when (channel) {
        CaptureChannel.WECHAT_NOTIFICATION -> wechatTitle.containsMatchIn(title.trim())

        CaptureChannel.ALIPAY_NOTIFICATION -> alipayMovement.containsMatchIn(text) &&
            !chat.containsMatchIn(text)

        else -> true
    }

    private fun transactionDate(signal: RawCaptureSignal): LocalDate? {
        val match = datePattern.find(signal.body) ?: return calendar.dateAt(signal.timestampMillis)
        val (year, month, day) = match.destructured
        return try {
            val md = MonthDay.of(month.toInt(), day.toInt())
            if (year.isNotEmpty()) {
                LocalDate.of(year.toInt(), md.month, md.dayOfMonth)
            } else {
                val today = calendar.today()
                (today.year downTo LedgerCalendar.FIRST_DATE.year).firstOrNull {
                    md.isValidYear(it) && md.atYear(it) <= today
                }?.let(md::atYear)
            }
        } catch (_: DateTimeException) {
            null
        }
    }

    private fun merchant(text: String): String? = merchantPatterns.asSequence()
        .flatMap { it.findAll(text) }
        .map { it.groupValues[1].trim().replace(proxyPrefix, "") }
        .filterNot { placeholder.matches(it) || datePattern.containsMatchIn(it) }
        .mapNotNull(NameRules::captureName)
        .firstOrNull()

    private fun proxyTarget(text: String) = when {
        "财付通" in text || "微信支付" in text -> ProxyTarget.WECHAT
        "支付宝" in text -> ProxyTarget.ALIPAY
        "网联" in text -> ProxyTarget.GENERIC
        else -> ProxyTarget.NONE
    }

    private fun fallback(signal: RawCaptureSignal, type: TransactionType): String {
        val income = type == TransactionType.INCOME
        return when (signal.channel) {
            CaptureChannel.WECHAT_NOTIFICATION -> if (income) "微信收款" else "微信支付"

            CaptureChannel.ALIPAY_NOTIFICATION -> if (income) "支付宝收款" else "支付宝支出"

            else -> {
                val source = if (signal.bankCode == "CMB") "招行卡" else "银行卡"
                source + if (income) "收入" else "支出"
            }
        }
    }

    private fun fingerprint(
        signal: RawCaptureSignal,
        movement: CaptureAmountParser.Movement,
        normalized: String
    ): String {
        val key = signal.stableEventKey?.takeIf { it.isNotBlank() }
            ?: (signal.timestampMillis / CaptureDedupPolicy.WINDOW_MILLIS).toString()
        val fields = listOf(
            signal.channel,
            signal.sourceKey,
            key,
            movement.type,
            movement.amountFen,
            normalized
        )
        val bytes = fields.joinToString("|").toByteArray()
        return MessageDigest.getInstance("SHA-256").digest(bytes).toHexString()
    }

    private companion object {
        val wechatTitle = Regex("^微信(?:支付(?:凭证|助手)?|收款助手|收款|红包|转账)(?:$|[:：\\s])")
        val alipayMovement = Regex(
            "账单|(?:支付(?!宝)|付款|扣款|转账|交易|退款)(?:成功|完成)|已(?:支付|付款|扣款|转账)|" +
                "实际付款|付款给|收款到账|已到账|入账|(?:收到|发出).{0,20}(?:红包|转账|付款)|转[入出]"
        )
        val chat = Regex("聊天|好友消息|群消息|推广|领券|红包活动|立减")
        val tailDisclaimer = Regex(
            "(?:[，,。；;\\s]+)(?:详情|详询|如需)?(?:请|可)?(?:登录|关注)[^，,。；;\\r\\n]{0,20}" +
                "(?:查看|查询|了解|详情|明细|余额)[^。；;\\r\\n]*"
        )
        val ignored = Regex(
            "请(?:向|给|于)?.*(?:付款|支付|转账)|将于|即将|预计.*(?:扣款|扣除|支付|到期|到账)|" +
                "预约|自动续费提醒|扣款提醒|待支付|待确认|未付款|未支付|未完成|请求|催付|待收款|待领取|" +
                "(?:支付|付款|扣款|交易|转账|退款)[^，。；\\n]{0,20}(?:失败|未成功|已取消|已关闭|已撤回)|" +
                "验证码|动态码|动态密码|登录|营销|广告|优惠券|限时优惠|满[0-9]+元?减|余额查询|查询余额|账单提醒|" +
                "退款申请|申请退款|退款中|退款(?:正在|已在)?处理中?|发起退款|预计.*到账|待到账|待付款|" +
                "充值|提现|(?:零钱通|余额宝).*转[入出]|转[入出](?:零钱通|余额宝)|" +
                "(?:信用卡|花呗|白条).*还款|还款至信用卡|本人.*互转|本人账户间转账|转入本人账户|" +
                "(?:交易|支付|付款|扣款|转账|退款)(?:已)?(?:关闭|失败)"
        )
        val datePattern = Regex(
            "(?<![0-9-/])(?:([0-9]{4})[-年/])?([0-9]{1,2})[-月/]([0-9]{1,2})日?(?![0-9/-])"
        )
        const val PROXY = "(?:财付通(?:支付)?|微信支付|支付宝|网联)"
        val proxyPrefix = Regex("^(?:$PROXY\\s*[-—*＊:：]\\s*)+")
        val placeholder = Regex("$PROXY(?:支付|代扣|支付科技有限公司|网络技术有限公司)?|未知|无|微信")
        val merchantPatterns = listOf(
            Regex(
                "(?:对方户名|对方名称|对方账户|对手方|商户(?:名称|名)?|交易商户|消费商户|商家|收款方|交易对方|付款方)" +
                    "[:： ]+([^，,。；;【\\r\\n]+?)(?=\\s*(?:金额|余额|消费|支出|付款|扣款|[，,。；;【\\r\\n]|$))"
            ),
            Regex("(?:向|在|给)([^，,。；;【\\r\\n]+?)(?:成功)?(?:付款|支付(?!宝)|消费|转账)"),
            Regex("(?:付款|转账)给([^，,。；;【\\r\\n]+?)(?=\\s*(?:[¥￥]|[0-9.]+元|[，,。；;【\\r\\n]|$))"),
            Regex("$PROXY[-—*＊]([^，,。；;【\\r\\n]+?)(?=消费|支出|扣款|[，,。；;【\\r\\n]|$)")
        )
    }
}
