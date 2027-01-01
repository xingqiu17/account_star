package com.asterfall.accountbook.domain.rule

import com.asterfall.accountbook.domain.model.CaptureChannel
import com.asterfall.accountbook.domain.model.CaptureSourceRole
import com.asterfall.accountbook.domain.model.CaptureSourceTransport
import com.asterfall.accountbook.domain.model.Money
import com.asterfall.accountbook.domain.model.ParsedCapture
import com.asterfall.accountbook.domain.model.ProxyTarget
import com.asterfall.accountbook.domain.model.RawCaptureSignal
import com.asterfall.accountbook.domain.model.StructuredCapture
import com.asterfall.accountbook.domain.model.TradeRefKind
import com.asterfall.accountbook.domain.model.TransactionType
import com.asterfall.accountbook.domain.model.conflictsWith
import com.asterfall.accountbook.domain.result.AppResult
import java.time.DateTimeException
import java.time.LocalDate
import java.time.MonthDay

private fun RawCaptureSignal.senderKey() = when (channel) {
    CaptureChannel.BANK_SMS, CaptureChannel.BANK_SMS_NOTIFICATION ->
        BankCatalog.normalizeSender(sourceKey).takeIf(BankCatalog::isValidCustomSender)

    else -> null
}

class CaptureMessageParser(private val calendar: LedgerCalendar) {
    fun parse(signal: RawCaptureSignal): ParsedCapture? {
        val result = signal.structured
        return when {
            result != null -> {
                val labels = listOfNotNull(
                    result.merchantName,
                    result.defaultName
                ).joinToString("\n")
                if (CaptureInternalTransferRules.shouldIgnore(labels) ||
                    result.tradeRefs.conflictsWith(signal.tradeRefs)
                ) {
                    return null
                }
                val merged = result.copy(tradeRefs = result.tradeRefs + signal.tradeRefs)
                parsed(signal, merged, ProxyTarget.NONE)
            }

            signal.channel.transport == CaptureSourceTransport.ACCESSIBILITY ||
                signal.channel.transport == CaptureSourceTransport.BILL_SYNC -> null

            else -> CaptureTradeRefs.extract(
                "${signal.title}\n${signal.body}"
            )?.let { (text, refs) ->
                if (refs.conflictsWith(signal.tradeRefs)) {
                    null
                } else {
                    parseMessage(signal.copy(tradeRefs = refs + signal.tradeRefs), text)
                }
            }
        }
    }

    private fun parseMessage(signal: RawCaptureSignal, raw: String): ParsedCapture? {
        val wallet = signal.channel.role == CaptureSourceRole.PAYMENT_APP
        val text = if (wallet) WeChatTextNormalizer.normalize(raw) else raw
        val filtered = text.replace(tailDisclaimer, "")
        val movement = if (signal.isTransaction(filtered) && !isIgnored(filtered)) {
            CaptureAmountParser.parse(filtered, wallet)
        } else {
            null
        }
        val date = transactionDate(text, signal.timestampMillis)
        if (movement == null || date == null) return null
        val merchant = merchant(if (wallet) text.replace(walletMethod, "\n") else text)
        val target = if (merchant == null && signal.channel.role == CaptureSourceRole.BANK) {
            proxyTarget(text)
        } else {
            ProxyTarget.NONE
        }
        val result = StructuredCapture(
            movement.type,
            movement.amountFen,
            date,
            merchant,
            fallback(signal, movement.type),
            tradeRefs = signal.tradeRefs,
            isRefund = movement.isRefund ||
                signal.tradeRefs.any { it.kind == TradeRefKind.REFUND_NO }
        )
        return parsed(signal, result, target)
    }

    private fun parsed(
        signal: RawCaptureSignal,
        result: StructuredCapture,
        target: ProxyTarget
    ): ParsedCapture? {
        val name = result.merchantName ?: result.defaultName
        val date = result.transactionDate
        val named = result.merchantName != null
        if (!calendar.canRecord(date) || result.amountFen !in 1..Money.MAX_FEN ||
            NameRules.entry(name) !is AppResult.Success
        ) {
            return null
        }
        val normalized = NameRules.normalize(name)
        val eventKey = signal.stableEventKey?.takeIf { it.isNotBlank() }
        val legacyKey = signal.notificationRepostKey
        val changed = result.tradeRefs.isNotEmpty() || result.isRefund
        val legacyFingerprint = legacyKey?.takeIf { changed }?.let {
            fingerprint(signal, result, normalized, legacyKey = it)
        }
        return ParsedCapture(
            result.type, result.amountFen, date, name, normalized, named,
            target != ProxyTarget.NONE, target, signal.channel, signal.bankCode,
            fingerprint(signal, result, normalized),
            signal.timestampMillis, eventKey, signal.senderKey(),
            signal.receivedAtMillis ?: signal.timestampMillis, result.tradeRefs, result.isRefund,
            refundSmsKey = if (result.isRefund) signal.refundSmsKey() else null,
            legacyNotificationKey = legacyKey,
            legacyExactFingerprint = legacyFingerprint
        )
    }

    private fun RawCaptureSignal.isTransaction(text: String) = when (channel) {
        CaptureChannel.WECHAT_NOTIFICATION -> wechatTransaction(text, independentSender)

        CaptureChannel.ALIPAY_NOTIFICATION ->
            alipayMovement.containsMatchIn(text) && !chat.containsMatchIn(text) &&
                !alipaySummary.containsMatchIn(text)

        else -> true
    }

    private fun transactionDate(text: String, timestamp: Long): LocalDate? {
        val match = datePattern.find(text.substringAfter('\n')) ?: return calendar.dateAt(timestamp)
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
        return when (signal.channel.provider) {
            ProxyTarget.WECHAT -> if (income) "微信收款" else "微信支付"

            ProxyTarget.ALIPAY -> when {
                !income -> "支付宝支出"
                signal.title.trim() == "交易提醒" -> "支付宝收入"
                else -> "支付宝收款"
            }

            else -> {
                val bank = BankCatalog.presets.find { it.code == signal.bankCode }
                val source = (bank?.shortName ?: "银行") + "卡"
                source + if (income) "收入" else "支出"
            }
        }
    }

    private fun fingerprint(
        signal: RawCaptureSignal,
        movement: StructuredCapture,
        normalized: String,
        legacyKey: String? = null
    ): String {
        // 等额部分退款可能复用正文和通知 ID，只认原投递或本次退款单号。
        val repost = signal.notificationRepostKey.takeUnless { movement.isRefund }
        val key = legacyKey ?: repost ?: signal.stableEventKey?.takeIf { it.isNotBlank() }
            ?: (signal.timestampMillis / CaptureDedupPolicy.WINDOW_MILLIS).toString()
        val fields = listOf(
            signal.channel,
            if (signal.channel.transport == CaptureSourceTransport.DIRECT_SMS) {
                BankCatalog.normalizeSender(signal.sourceKey)
            } else {
                signal.sourceKey
            },
            key,
            movement.type,
            movement.amountFen,
            normalized
        )
        if (legacyKey != null) return sha256(fields.joinToString("|"))
        val suffix = movement.tradeRefs.sortedBy { it.kind }.joinToString("") {
            "|${it.kind}|${it.sha256}"
        }
        return sha256(fields.joinToString("|") + suffix)
    }

    private fun isIgnored(text: String) = ignored.containsMatchIn(text) ||
        CaptureInternalTransferRules.shouldIgnore(text)

    private companion object {
        fun wechatTransaction(text: String, independentSender: Boolean): Boolean {
            if (chat.containsMatchIn(text)) return false
            val heading = text.substringBefore('\n').trim()
            val message = text.substringAfter('\n', "").trimStart()
            return when (heading) {
                "服务通知" -> wechatResult.containsMatchIn(message)

                "微信" -> !independentSender && officialPrefix.containsMatchIn(message) &&
                    wechatResult.containsMatchIn(message)

                else -> wechatTitle.containsMatchIn(heading)
            }
        }

        val officialPrefix = Regex("^微信(?:支付|收款助手|收款商业版)[:：]")
        val walletMethod = Regex("[ \\t]*(?:支付|付款|扣款)(?:方式|渠道)[:： ]*")
        val wechatTitle = Regex("^微信(?:支付(?:凭证|助手)?|收款助手|收款商业版|收款|红包|转账)(?:$|[:：\\s])")
        val wechatResult = Regex(
            "微信(?:支付|收款|退款|转账)[\\s\\S]{0,24}(?:成功|完成|到账|已付款|已支付|收到|已向)|收到微信转账"
        )
        val alipaySummary = Regex(
            "花呗账单|信用卡账单|月账单|本月(?:收入|支出)|收益提醒|收益[\\s\\S]*?(?:到账|元)|" +
                "额度(?:提醒|调整|到期|查询|变更|提升|恢复)|查询(?:可用)?额度|^(?:花呗|可用|剩余)?额度\\s"
        )
        val alipayMovement = Regex(
            "^交易提醒\\s+[你您]有一笔\\s*[0-9,.]+\\s*元的(?:支出|收入)" +
                "(?:[，,。]\\s*(?:(?:点此|点击)查看详情|点击领取\\d+个支付宝积分))?[。.]?\\s*$|" +
                "(?:支付(?!宝)|付款|扣款|消费|转账|交易|退款)(?:成功|完成)|已(?:支付|付款|扣款|转账)|" +
                "已向[^，。；\\n]{1,60}(?:付款|支付|转账)|" +
                "实际付款|付款给|收款成功|收款到账|退款到账|已到账|入账|(?:收到|发出).{0,20}(?:红包|转账|付款)|转[入出]|充值成功"
        )
        val chat = Regex("聊天|好友消息|群消息|推广|领券|红包活动|立减活动|满减活动")
        val tailDisclaimer = Regex(
            "(?:[，,。；;\\s]+)(?:详情|详询|如需)?(?:请|可)?(?:登录|关注)[^，,。；;\\r\\n]{0,20}" +
                "(?:查看|查询|了解|详情|明细|余额)[^。；;\\r\\n]*"
        )
        val ignored = Regex(
            "请(?:向|给|于)?.*(?:付款|支付|转账)|将于|即将|预计.*(?:扣款|扣除|支付|到期|到账)|" +
                "预约|自动续费提醒|扣款提醒|请求|催付|" +
                "待使用|待激活|待兑换|刷卡金|立减金|消费金(?!额)|体验金|红包金|代金券|抵扣券|" +
                "验证码|动态码|动态密码|登录(?!手机银行查)|营销|广告|优惠券|限时优惠|满[0-9]+元?减|" +
                "余额查询|查询余额|账单提醒"
        )
        val datePattern = Regex(
            "(?<![0-9-/])(?:([0-9]{4})[-年/])?([0-9]{1,2})[-月/]([0-9]{1,2})日?(?![0-9/-])"
        )
        const val PROXY = "(?:财付通(?:支付)?|微信支付|支付宝|网联)"
        val proxyPrefix = Regex("^(?:$PROXY\\s*[-—*＊:：]\\s*)+")
        val placeholder = Regex("$PROXY(?:支付|代扣|支付科技有限公司|网络技术有限公司)?|未知|无|微信")
        val merchantPatterns = listOf(
            Regex("[（(]$PROXY[-—*＊]([^）)\\r\\n]+)[）)]"),
            Regex(
                "(?:对方户名|对方名称|对方账户|对手方|商户(?:名称|名)?|交易商户|消费商户|商家|收款方|交易对方|付款方|对方)" +
                    "[:： ]+([^，,。；;【\\r\\n]+?)(?=\\s*(?:金额|余额|消费|支出|付款|扣款|[，,。；;【\\r\\n]|$))"
            ),
            Regex("(?:向|在|给)([^，,。；;【\\r\\n]+?)(?:成功)?(?:付款|支付(?!宝)|消费|转账)"),
            Regex("(?:付款|转账)给([^，,。；;【\\r\\n]+?)(?=\\s*(?:[¥￥]|[0-9.]+元|[，,。；;【\\r\\n]|$))"),
            Regex("$PROXY[-—*＊]([^，,。；;【\\r\\n]+?)(?=消费|支出|扣款|[，,。；;【\\r\\n]|$)")
        )
    }
}
