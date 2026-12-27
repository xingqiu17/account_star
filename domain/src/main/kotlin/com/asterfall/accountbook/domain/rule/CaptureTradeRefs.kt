package com.asterfall.accountbook.domain.rule

import com.asterfall.accountbook.domain.model.TradeRefDigest
import com.asterfall.accountbook.domain.model.TradeRefKind
import java.security.MessageDigest
import java.text.Normalizer

internal object CaptureTradeRefs {
    private val field = Regex(
        "(原)?(?:支付宝|商户|商家)?(退款交易号|退款订单号|退款流水号|退款单号|退单号|退款编号|退款号|" +
            "交易流水号|交易号|订单编号|订单号|支付单号|商户单号)" +
            "\\s*[:：]?\\s*([a-zA-Z0-9Ａ-Ｚａ-ｚ０-９_*＊-]+)"
    )
    private val valid = Regex("[A-Z0-9][A-Z0-9_-]{3,127}")

    // 先剥离标识字段，避免订单号被误作户名、日期或金额。
    fun extract(text: String): Pair<String, Set<TradeRefDigest>>? {
        val refs = mutableMapOf<TradeRefKind, TradeRefDigest>()
        for (match in field.findAll(text)) {
            // 原交易引用只剥离，不作为本次退款的标识。
            val (original, label, raw) = match.destructured
            val id = Normalizer.normalize(raw, Normalizer.Form.NFKC).uppercase()
            if (original.isNotEmpty() || !valid.matches(id)) continue
            val kind = when {
                label.startsWith("退") -> TradeRefKind.REFUND_NO
                label == "交易号" || label == "交易流水号" -> TradeRefKind.TRADE_NO
                else -> TradeRefKind.ORDER_NO
            }
            val digest = TradeRefDigest(kind, sha256(id))
            val old = refs.put(kind, digest)
            if (old != null && old != digest) return null
        }
        return text.replace(field, "\n") to refs.values.toSet()
    }
}

internal fun sha256(value: String): String =
    MessageDigest.getInstance("SHA-256").digest(value.toByteArray()).toHexString()
