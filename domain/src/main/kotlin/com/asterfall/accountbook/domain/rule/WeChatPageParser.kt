package com.asterfall.accountbook.domain.rule

import com.asterfall.accountbook.domain.model.CaptureChannel
import com.asterfall.accountbook.domain.model.RawCaptureSignal
import com.asterfall.accountbook.domain.model.StructuredCapture
import com.asterfall.accountbook.domain.model.TransactionType.EXPENSE
import java.util.UUID

data class PendingWeChatCheckout(
    val capture: StructuredCapture,
    val createdAt: Long,
    val stableEventKey: String
)

// 每个监听会话串行使用一个实例；切出、锁屏、撤权或断连时服务同步调用 clear。
class WeChatPageParser {
    var pending: PendingWeChatCheckout? = null
        private set
    private var result: RawCaptureSignal? = null

    fun clear() {
        pending = null
        result = null
    }

    // 编辑/失败帧在防抖前处理，不能让旧收银台等到下一次成功提示。
    fun cancelIfNeeded(nodes: List<String>): Boolean {
        val cancelled = nodes.any { cancel.containsMatchIn(WeChatTextNormalizer.normalize(it)) }
        if (cancelled) clear()
        return cancelled
    }

    fun onPage(nodes: List<String>, now: Long): RawCaptureSignal? {
        val lines = WeChatPageFields.lines(nodes)
        val text = lines.joinToString("\n")
        return when {
            lines.any(WeChatTextNormalizer::chatControl) -> {
                result = null
                null
            }

            cancel.containsMatchIn(text) || WeChatPageFields.historyPage(text) -> {
                clear()
                null
            }

            WeChatPageFields.blocked(text, now) -> {
                pending = null
                null
            }

            else -> parsePage(lines, now)
        }
    }

    private fun parsePage(lines: List<String>, now: Long): RawCaptureSignal? {
        val checkout = activeCheckout(now)
        val scene = WeChatScene.from(lines)
        return when {
            scene != null -> WeChatPageFields.parse(lines, scene, now)?.let {
                success(it, checkout, now)
            }

            else -> {
                // 品牌、金额和付款方式也会出现在成功页缺标题的过渡帧，不能据此重置事件键。
                val explicit = lines.any(checkoutAction::matches)
                if (explicit || WeChatPageFields.compactCheckout(lines)) {
                    rememberCheckout(lines, checkout, now, explicit)
                } else if (lines.any { it in navigation }) {
                    result = null
                }
                null
            }
        }
    }

    // 仅由顶部成功 Toast 调用；聊天窗只可提供名称，不能消费令牌。
    fun onToast(text: String, now: Long, chatTitle: String? = null): RawCaptureSignal? {
        val checkout = activeCheckout(now)
        val successToast = WeChatTextNormalizer.normalize(text.trim()) in toast
        if (checkout == null || cancelIfNeeded(listOf(text)) || !successToast) {
            return null
        }
        val friend = chatTitle?.takeUnless(CaptureInternalTransferRules::shouldIgnore)
        val name = checkout.capture.merchantName ?: friend?.let(WeChatPageFields::merchantName)
        return success(checkout.capture.copy(merchantName = name), checkout, now)
    }

    private fun activeCheckout(now: Long): PendingWeChatCheckout? {
        pending = pending?.takeIf { now - it.createdAt in 0..CHECKOUT_MILLIS }
        return pending
    }

    private fun rememberCheckout(
        lines: List<String>,
        old: PendingWeChatCheckout?,
        now: Long,
        explicit: Boolean
    ) {
        val capture = WeChatPageFields.parse(lines, WeChatScene.PAYMENT, now) ?: return
        if (!explicit && result?.structured?.samePayment(capture) == true) return
        result = null
        pending =
            if (old?.capture == capture) old else PendingWeChatCheckout(capture, now, newKey())
    }

    private fun success(
        capture: StructuredCapture,
        checkout: PendingWeChatCheckout?,
        now: Long
    ): RawCaptureSignal {
        pending = null
        val paired = checkout?.takeIf {
            capture.type == EXPENSE && capture.amountFen == it.capture.amountFen
        }
        val previous = result?.takeIf { it.structured?.samePayment(capture) == true }
        val name =
            capture.merchantName ?: paired?.capture?.merchantName
                ?: previous?.structured?.merchantName
        val key = paired?.stableEventKey ?: previous?.stableEventKey ?: newKey()
        return RawCaptureSignal(
            CaptureChannel.WECHAT_ACCESSIBILITY_PAGE,
            "com.tencent.mm",
            "",
            "",
            previous?.timestampMillis ?: now,
            stableEventKey = key,
            receivedAtMillis = now,
            structured = capture.copy(
                transactionDate = BillTime.dateAt(previous?.timestampMillis ?: now),
                merchantName = name
            )
        ).also { result = it }
    }

    private fun StructuredCapture.samePayment(other: StructuredCapture) =
        type == other.type && amountFen == other.amountFen && isRefund == other.isRefund &&
            (
                merchantName == null || other.merchantName == null ||
                    merchantName == other.merchantName
                )

    private fun newKey() = sha256("wechat-page|${UUID.randomUUID()}")

    private companion object {
        const val CHECKOUT_MILLIS = 15_000L
        val cancel = Regex("[塞放]钱进红包|(?:新增|添加)转账说明|失败|取消|未成功|已关闭")
        val checkoutAction = Regex("确认支付|立即支付|使用密码|确认付款|指纹支付|面容支付|确认转账")
        val toast = setOf("付款成功", "支付成功", "转账成功", "已发送", "已传送")
        val navigation = setOf("通讯录", "发现", "收付款", "扫一扫", "付款码", "收款码")
    }
}
