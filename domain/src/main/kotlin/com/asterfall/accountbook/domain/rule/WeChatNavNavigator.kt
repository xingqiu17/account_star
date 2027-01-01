package com.asterfall.accountbook.domain.rule

class WeChatNavNavigator {
    enum class Step { ME, SERVICES, WALLET, BILL, ARRIVED, WAIT, REJECT }

    private var lastClick: Step? = null

    // 可从微信复用的任一已知页面开始；首次点击后只能等待原页退出或进入紧邻的下一页。
    fun next(nodes: List<String>, serviceTargetVerified: () -> Boolean = { false }): Step {
        val labels = nodes.map(WeChatTextNormalizer::control).toSet()
        if (labels.isBillPage()) return Step.ARRIVED
        val step = labels.identify(serviceTargetVerified)
        val last = lastClick
        return when {
            step == Step.WAIT || step == last -> Step.WAIT
            last != null && step.ordinal != last.ordinal + 1 -> Step.REJECT
            else -> step.also { lastClick = it }
        }
    }

    private fun Set<String>.identify(serviceTargetVerified: () -> Boolean): Step {
        val anchors = mapTo(mutableSetOf()) { it.substringBeforeAnySeparator() }
        val onProfile = ("服务" in this || "支付" in this) && matches(profile)
        return when {
            hasNoise() -> Step.REJECT
            isWallet(anchors) -> Step.BILL
            any { it in billLabels } -> Step.REJECT
            "钱包" in anchors && anchors.matches(services) -> Step.WALLET
            count { it in tabs } < MIN_TABS -> Step.WAIT
            onProfile -> if (serviceTargetVerified()) Step.SERVICES else Step.WAIT
            "我" in this -> Step.ME
            else -> Step.WAIT
        }
    }

    private fun Set<String>.hasNoise() = any {
        WeChatTextNormalizer.chatControl(it) || it in miniProgramControls || it == "聊天"
    }

    private fun Set<String>.isBillPage() = "全部交易" in this &&
        none(WeChatTextNormalizer::chatControl) &&
        any { it == "账单" || it == "筛选" || summary.matches(it) }

    private fun Set<String>.isWallet(anchors: Set<String>) =
        "收付款" !in anchors && any { it == "账单" || it == "查看账单" } && anchors.matches(wallet)

    private fun String.substringBeforeAnySeparator() = takeWhile { it !in "¥￥ ，," }
    private fun Set<String>.matches(anchors: Set<String>) = count { it in anchors } >= MIN_ANCHORS

    companion object {
        const val MIN_TABS = 3
        val tabs = listOf("微信", "通讯录", "发现", "我")
        private const val MIN_ANCHORS = 2
        private val miniProgramControls = setOf("小程序", "重新进入小程序", "添加到我的小程序", "关于小程序", "转发给朋友")
        private val profile = setOf("收藏", "设置", "卡包", "表情", "朋友圈")
        private val services = setOf("收付款", "金融理财", "生活服务", "交通出行", "腾讯服务")
        private val wallet = setOf("零钱", "银行卡", "支付分", "安全保障", "消费者保护", "零钱通")
        private val billLabels = setOf("账单", "全部交易", "账单详情", "交易详情", "筛选", "全部账单")
        private val summary = Regex("(?:支出|收入)[ ¥￥0-9].*")
    }
}
