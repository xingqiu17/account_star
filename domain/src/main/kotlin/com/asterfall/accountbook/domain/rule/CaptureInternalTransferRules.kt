package com.asterfall.accountbook.domain.rule

object CaptureInternalTransferRules {
    private const val FUND = "(?:零钱通|余额宝|朝朝宝)"
    private const val CREDIT = "(?:信用卡|花呗|白条|借呗|微粒贷|网商贷)"
    private const val WALLET = "(?:零钱|余额|微信钱包|支付宝账户|微信零钱|支付宝余额)"
    private val transfer = Regex(
        "$CREDIT.{0,20}还款|还款.{0,18}$CREDIT|" +
            "提现|$WALLET[-:，,]*充值|充值(?:到|至|自|从)?$WALLET"
    )

    private const val SELF_ACCOUNT = "(?:本人|自己|同名|我的)的?(?:账户|银行卡|名下|卡)"
    private const val TARGET = "(?:$SELF_ACCOUNT|$FUND)"
    private const val FIELD_SEP = "(?:[:：][ \\t]*\\n?[ \\t]*|\\n[ \\t]*|[ \\t]+)"

    // 只认同一子句内的资金指向或明确对方目标字段，排除付款方式与外部收入的入账账户。
    private val selfTransfer = Regex(
        "$FUND(?:(?!收款方|付款方|付款方式|支付方式)[^，,。；;\\n]){0,16}转[入出]|" +
            "转[入出](?:(?!收款方|付款方|付款方式|支付方式)[^，,。；;\\n]){0,16}$FUND|" +
            "(?:本人|自己|同名)(?:(?!收款方|付款方|付款方式|支付方式)[\\p{L}0-9 \\t]){0,12}(?:互转|账户间转账|卡间转账)|" +
            "(?:转入|转出|转账|汇入|汇出|划转|转给|转到|转至)(?:[ \\t]*(?:到|至|给))?" +
            "(?:[:：][ \\t]*\\n?[ \\t]*|\\n[ \\t]*|[ \\t]*)$TARGET|" +
            "(?:收款方|收款人|对方户名|对方名称|对方账户)$FIELD_SEP$TARGET"
    )
    private val unsettled = Regex(
        "失败|未成功|取消|关闭|撤回|撤销|冻结|免押|预授权|无实际扣款|未扣款|无需付款|" +
            "(?:实付|实际付款|实际扣款|支付金额)[:¥￥]*0+(?:\\.0+)?元|" +
            "请(?:确认收款|领取)|未确认收款|等?待(?:你|您|对方)?(?:收款|确认|领取)|" +
            "待(?:支付|付款|到账)|未(?:支付|付款|完成|到账)|" +
            "处理中|支付中|退款中|退款申请|申请退款|发起退款|退款(?:正在|已在)?处理|预计.*到账"
    )
    private val statusLine = Regex("(?:交易状态|当前状态|订单状态)\\s*[:：\\n]\\s*([^\\r\\n]+)")
    private val settled = Regex("成功|完成|已到账|已确认收款|已收款|已收钱|已存入|已退款|已转账|对方已收|已全额退款|已退还")
    private val loneWalletAction = Regex(
        "(?:^|[，,。;；\\n])充值(?:$|[，,。;；\\n¥￥0-9])|(?m)^[ \\t]*确认收款[ \\t]*$"
    )
    private val spaces = Regex("\\s+")

    fun shouldIgnore(text: String): Boolean {
        val normalized = WeChatTextNormalizer.normalize(text)
        val compact = normalized.replace(spaces, "")
        return selfTransfer.containsMatchIn(normalized) ||
            transfer.containsMatchIn(compact) || unsettled.containsMatchIn(compact) ||
            loneWalletAction.containsMatchIn(normalized) ||
            statusLine.findAll(normalized).any { !settled.containsMatchIn(it.groupValues[1]) }
    }
}
