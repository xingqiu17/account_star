package com.asterfall.accountbook.feature.capture

import android.graphics.Rect
import android.view.accessibility.AccessibilityNodeInfo
import com.asterfall.accountbook.domain.model.BillSyncProvider
import com.asterfall.accountbook.domain.rule.WeChatNavNavigator
import com.asterfall.accountbook.domain.rule.WeChatNavNavigator.Step
import com.asterfall.accountbook.domain.rule.WeChatTextNormalizer

internal const val WECHAT_PACKAGE = "com.tencent.mm"
internal const val ALIPAY_PACKAGE = "com.eg.android.AlipayGphone"
internal val BillSyncProvider.targetPackage
    get() = if (this == BillSyncProvider.WECHAT) WECHAT_PACKAGE else ALIPAY_PACKAGE

internal object BillGuard {
    private val sensitive = Regex(
        "密[码碼]|指[纹紋]|[人刷][脸臉]|面容|身[份分][验驗][证證]|[验驗][证證][码碼]|" +
            "安全提示|安全警告|安全提醒|安全[验驗][证證]|[风風][险險]提示|" +
            "password|passcode|fingerprint|face id|verify identity",
        RegexOption.IGNORE_CASE
    )

    fun safe(text: CharSequence) = text.length <= TEXT_LIMIT && !sensitive.containsMatchIn(text)

    fun matches(expected: String, actual: String?, window: Int, pinned: Int?) =
        (expected == WECHAT_PACKAGE || expected == ALIPAY_PACKAGE) && actual == expected &&
            window >= 0 && (pinned == null || window == pinned)

    fun allowed(alive: Boolean, authorized: Boolean, locked: Boolean) =
        alive && authorized && !locked

    fun withinLimit(depth: Int, count: Int) = depth <= MAX_DEPTH && count <= MAX_NODES

    private const val MAX_DEPTH = 45
    private const val MAX_NODES = 2500
    private const val TEXT_LIMIT = 512
}

// 导航点击后旧窗口可能短暂保留；只放行一次跳转，进入账单后固定窗口。
internal class BillWindow {
    private var current: Int? = null
    private var moving = false
    val pinned get() = current.takeUnless { moving }

    fun permits(id: Int) = id >= 0 && (pinned == null || pinned == id)

    fun observe(id: Int) {
        check(permits(id))
        if (current != id) moving = false
        current = id
    }

    fun expectNavigation() {
        check(current != null)
        moving = true
    }

    fun arrived() {
        check(current != null)
        moving = false
    }

    fun reset() {
        current = null
        moving = false
    }
}

internal data class ScreenLabel(val x: Int, val y: Int, val text: String) {
    override fun toString() = "ScreenLabel($x,$y)"
}

internal class BillFrame(val window: Int) {
    private val labels = linkedSetOf<ScreenLabel>()
    private val descriptions = linkedSetOf<ScreenLabel>()
    private val actionable = mutableSetOf<ScreenLabel>()
    val lines get() = labels.map { it.text }
    val rows get() = descriptions.map { it.text }

    fun add(label: ScreenLabel, description: Boolean, clickable: Boolean = false) {
        labels += label
        if (description) descriptions += label
        if (clickable) actionable += label
    }

    fun unique(match: (String) -> Boolean) = labels.singleOrNull { match(it.text) }

    fun onToolbar(anchor: ScreenLabel) = labels.singleOrNull {
        it.y == anchor.y && it.x < anchor.x && it.text != "返回"
    }

    fun navigationStep(navigator: WeChatNavNavigator, height: Int) = navigator.next(lines) {
        navigationTarget(Step.SERVICES, height) != null
    }

    fun navigationTarget(step: Step, height: Int): ScreenLabel? {
        val target = unique { step.matches(WeChatTextNormalizer.normalize(it)) }
            ?.takeIf { it in actionable && height > 0 } ?: return null
        return target.takeIf {
            when (step) {
                Step.ME -> bottomTabs(height, it)
                Step.SERVICES -> it.y >= 0 && it.y < height * BOTTOM_REGION && bottomTabs(height)
                Step.BILL -> it.y in 0..(height * TOP_REGION).toInt()
                else -> true
            }
        }
    }

    private fun bottomTabs(height: Int, target: ScreenLabel? = null): Boolean {
        val tabs = WeChatNavNavigator.tabs.mapNotNull { tab ->
            labels.singleOrNull {
                it.y >= height * BOTTOM_REGION && it.y < height &&
                    WeChatTextNormalizer.normalize(it.text) == tab
            }
        }
        return tabs.size >= WeChatNavNavigator.MIN_TABS &&
            (target == null || tabs.last() == target) &&
            tabs.maxOf { it.y } - tabs.minOf { it.y } <= height * TAB_TOLERANCE &&
            tabs.zipWithNext().all { (a, b) -> a.x < b.x }
    }

    fun unchanged(other: BillFrame) = window == other.window && labels == other.labels &&
        actionable == other.actionable

    private companion object {
        const val TOP_REGION = 0.25f
        const val BOTTOM_REGION = 0.8f
        const val TAB_TOLERANCE = 0.05f
    }
}

// 主线程单帧预检。整棵树通过后才向解析器交付不可操作的文本与坐标，不跨帧持有节点。
internal class AccessibilityNodes(
    private val expected: String,
    window: Int,
    private val stillActive: () -> Boolean
) {
    private val frame = BillFrame(window)
    private var count = 0

    fun collect(root: AccessibilityNodeInfo): BillFrame {
        visit(root, 0, null)
        return frame
    }

    @Suppress("DEPRECATION")
    private fun visit(node: AccessibilityNodeInfo, depth: Int, parentButton: Rect?) {
        try {
            check(BillGuard.withinLimit(depth, ++count) && stillActive())
            check(
                BillGuard.matches(
                    expected,
                    node.packageName?.toString(),
                    node.windowId,
                    frame.window
                )
            )
            check(!node.isPassword)
            if (node.isEditable) return
            val bounds = Rect()
            node.getBoundsInScreen(bounds)
            val visible = node.isVisibleToUser && !bounds.isEmpty
            val button = when {
                !node.isEnabled -> null
                node.isClickable && visible -> bounds
                else -> parentButton
            }
            val clickable = button?.contains(bounds.centerX(), bounds.centerY()) == true
            append(node.contentDescription, bounds, visible, true, clickable)
            append(node.text, bounds, visible, false, clickable)
            for (index in 0 until node.childCount) {
                visit(checkNotNull(node.getChild(index)), depth + 1, button)
            }
        } finally {
            node.recycle()
        }
    }

    private fun append(
        value: CharSequence?,
        bounds: Rect,
        visible: Boolean,
        description: Boolean,
        clickable: Boolean
    ) {
        if (value == null) return
        check(BillGuard.safe(value))
        if (visible && value.isNotBlank()) {
            val label = ScreenLabel(bounds.centerX(), bounds.centerY(), value.toString().trim())
            frame.add(label, description, clickable)
        }
    }
}
