package com.asterfall.accountbook.feature.capture

import com.asterfall.accountbook.domain.model.AutoCaptureConfig
import com.asterfall.accountbook.domain.model.CaptureChannel
import com.asterfall.accountbook.domain.model.RawCaptureSignal

internal object AccessibilityBillExtractor {
    const val WECHAT = "com.tencent.mm"
    const val ALIPAY = "com.eg.android.AlipayGphone"
    private val navigation = setOf("返回", "关闭", "微信支付", "支付宝", "微信红包", "转账", "更多")
    private val excluded = Regex(
        "朋友圈|通讯录|发现\\n我|聊天|群聊|按住.*说话|发送消息|发消息|表情|扫一扫|首页|小程序|朋友权限|聊天记录|" +
            "支付失败|付款失败|交易关闭|交易失败|等待付款|待支付|待收款|待领取|处理中|已取消|已退回|请确认|" +
            "(?:信用卡|花呗|白条|借呗)[\\s\\S]{0,20}?(?:自动|主动|分期|提前|账单)?还款|" +
            "(?:零钱通|余额宝)[\\s\\S]{0,16}?转[入出]|" +
            "(?:转入|转出|转账|汇入|汇出)[\\s\\S]{0,12}?(?:至|到|向|给)?[\\s\\S]{0,6}?本人(?:账户|银行卡|名下|卡)|" +
            "本人[\\s\\S]{0,12}?互转"
    )
    private val statusLabel = Regex("^(?:交易状态|当前状态|订单状态|状态)(?:[:：]\\s*(.*))?$")
    private val settledStatus = Regex("成功|完成|已到账|已收款|已收钱|已存入|已退款|已转账|对方已收")
    private val unsettledLine = Regex(
        "^(?:已关闭|交易已关闭|交易关闭|失败|交易失败|支付失败|付款失败|已取消|已撤销|已撤回|" +
            "未完成|未支付|未付款|待支付|待付款|待确认|待收款|待领取|待到账|等待付款|等待买家付款|处理中|退款中|银行处理中)$"
    )
    private val heading = Regex(
        "^(?:微信|支付宝)?(?:支付成功|付款成功|已收款|收款到账|收款成功|已存入零钱|转账结果|转账成功|" +
            "红包结果|红包已领取|已领取红包|退款到账|退款成功|账单详情)(?:$|[：: ￥¥+0-9-])"
    )
    private val amount = Regex("(?:[¥￥]|人民币|CNY|RMB)\\s*[+-]?[0-9]|[0-9]\\s*元")
    private val merchant = Regex("(?m)^(商家|商户|商户名称|收款方|付款方|对方)\\n")

    fun supports(pkg: String) = pkg == WECHAT || pkg == ALIPAY

    fun enabled(pkg: String, config: AutoCaptureConfig) = config.masterEnabled &&
        config.accessibilityEnabled && when (pkg) {
            WECHAT -> config.wechatAccessibilityEnabled
            ALIPAY -> config.alipayAccessibilityEnabled
            else -> false
        }

    fun extract(pkg: String, nodes: List<String>, now: Long): RawCaptureSignal? {
        if (!supports(pkg)) return null
        val channel = if (pkg == WECHAT) {
            CaptureChannel.WECHAT_ACCESSIBILITY
        } else {
            CaptureChannel.ALIPAY_ACCESSIBILITY
        }
        val lines = nodes.flatMap { it.lines() }.map { it.trim() }.filter { it.isNotEmpty() }
        val text = lines.joinToString("\n")
        val title = lines.firstOrNull { it !in navigation }.orEmpty()
        val result = heading.containsMatchIn(title) &&
            !excluded.containsMatchIn(text) &&
            !hasUnsettledStatus(lines)
        return if (result && amount.containsMatchIn(text)) {
            RawCaptureSignal(channel, pkg, "", normalize(text), now)
        } else {
            null
        }
    }

    private fun hasUnsettledStatus(lines: List<String>) = lines.indices.any { index ->
        val line = lines[index]
        val match = statusLabel.matchEntire(line)
        val value = match?.groupValues?.get(1)?.trim()
            ?.ifEmpty { lines.getOrNull(index + 1).orEmpty() }
        unsettledLine.matches(line) ||
            (value != null && (value.isEmpty() || !settledStatus.containsMatchIn(value)))
    }

    private fun normalize(text: String): String {
        // 补齐支付应用的结果页术语；方向冲突、外币和内部流转仍由领域解析器拒绝。
        return text.replace(merchant, "$1：")
            .replace("已存入零钱", "收款到账")
            .replace("已收款", "收款到账")
            .replace("收款成功", "收款到账")
            .replace("退款到账", "退款成功")
            .replace("已领取红包", "收到红包")
            .replace("-¥", "¥-").replace("-￥", "￥-")
            .replace("+¥", "¥+").replace("+￥", "￥+")
    }
}

internal class AccessibilityPageTracker {
    private var currentKey: String? = null
    private var currentPkg: String? = null
    private var currentWindowId = -1
    private var currentClass: String? = null
    private var lastSignature: Int? = null
    private var seq = 0L

    @Synchronized
    fun onWindowStateChanged(pkg: String, windowId: Int, className: String?) {
        val windowChanged = windowId != -1 && currentWindowId != -1 && windowId != currentWindowId
        val classChanged = !className.isNullOrBlank() &&
            !currentClass.isNullOrBlank() &&
            className != currentClass &&
            !isTransientOverlay(className)
        if (pkg != currentPkg || windowChanged || classChanged) {
            currentKey = null
            lastSignature = null
            currentPkg = pkg
            currentWindowId = windowId
            if (!className.isNullOrBlank() && !isTransientOverlay(className)) {
                currentClass = className
            }
        }
    }

    @Synchronized
    fun accept(pkg: String, windowId: Int, signal: RawCaptureSignal?): RawCaptureSignal? {
        if (signal == null) {
            currentKey = null
            lastSignature = null
            return null
        }
        val windowMismatch = windowId != -1 && currentWindowId != -1 && windowId != currentWindowId
        if (currentKey == null || pkg != currentPkg || windowMismatch) {
            seq++
            currentKey = "a11y:$pkg:$windowId:$seq"
            currentPkg = pkg
            currentWindowId = windowId
            lastSignature = null
        }
        val signature = pkg.hashCode() xor signal.body.hashCode()
        return if (signature == lastSignature) {
            null
        } else {
            lastSignature = signature
            signal.copy(stableEventKey = currentKey)
        }
    }

    @Synchronized
    fun reset() {
        currentKey = null
        currentPkg = null
        currentWindowId = -1
        currentClass = null
        lastSignature = null
    }

    private fun isTransientOverlay(className: String) =
        "Dialog" in className || "Popup" in className ||
            "FrameLayout" in className || "LinearLayout" in className
}
