package com.asterfall.accountbook.domain.rule

import com.asterfall.accountbook.domain.model.BillSyncProvider.ALIPAY

object AlipayBillPageParser {
    private val time = Regex("\\d{1,2}:\\d{2}")

    private val headers = setOf("收支分析", "筛选", "全部", "全部交易", "搜索交易记录", "账单", "我的账单")
    private val month = Regex("(?:本月|(?:\\d{4}年)?\\d{1,2}月)(?:[ ，,].*)?")
    private val summary = Regex("(?:本月)?(?:支出|收入)[: ¥￥0-9].*")
    private val empty = setOf("暂无账单", "暂无交易记录")

    fun looksLikeBillPage(nodes: List<String>): Boolean {
        val lines = nodes.map { WeChatTextNormalizer.normalize(it.trim()) }
        return lines.any { it in headers } && lines.any {
            month.matches(it) || summary.matches(it) || it in empty ||
                (BillFields.isAmount(it) && !it.all(Char::isDigit)) ||
                (
                    BillTime.timestamp.containsMatchIn(it) &&
                        BillFields.split(it).any(BillFields::isAmount)
                    )
        }
    }

    fun parse(nodes: List<String>, now: Long): BillPage {
        val lines = nodes.map { WeChatTextNormalizer.normalize(it.trim()) }
        val packed = lines.mapNotNull { compressed(it, now) }
        return BillPage(ALIPAY, packed.ifEmpty { nativeRows(lines, now) })
    }

    // XRiverActivity：标题本身可以含逗号，从金额列定位，保留千分位。
    private fun compressed(line: String, now: Long): BillRow? {
        val fields = BillFields.split(line)
        val minute = BillTime.minute(fields.last(), now)
        val price = fields.indexOfFirst(BillFields::isAmount)
        if (price < 1 || minute == null) return null
        val title = fields.take(price).joinToString("，")
        return BillFields.row(
            ALIPAY,
            title,
            fields.drop(price).takeWhile(BillFields::isAmount).preferredAmount(),
            minute,
            fields.drop(price + 1).joinToString("\n")
        )
    }

    // BillMainListActivity：同一金额可同时出现带符号文本与「支出…元」朗读节点。
    private fun nativeRows(lines: List<String>, now: Long): List<BillRow> {
        val rows = mutableListOf<BillRow>()
        var start = 0
        for ((index, line) in lines.withIndex()) {
            val split = time.matches(line)
            if (!split && !BillTime.timestamp.matches(line)) continue
            val stamp = if (split) "${lines.getOrNull(index - 1)} $line" else line
            val fields = lines.subList(start, index)
            start = index + 1
            BillTime.minute(stamp, now)?.let { nativeRow(fields, it) }?.let(rows::add)
        }
        return rows
    }

    private fun nativeRow(fields: List<String>, minute: Long): BillRow? {
        val price = fields.indexOfLast(BillFields::isAmount)
        var first = price
        while (first > 0 && BillFields.isAmount(fields[first - 1])) first--
        val title = fields.getOrNull(first - 1) ?: return null
        val details = fields.drop(price + 1).joinToString("\n")
        val amount = fields.subList(first, price + 1).preferredAmount()
        return BillFields.row(ALIPAY, title, amount, minute, details)
    }

    private fun List<String>.preferredAmount() = lastOrNull(BillFields::explicitAmount) ?: last()
}
