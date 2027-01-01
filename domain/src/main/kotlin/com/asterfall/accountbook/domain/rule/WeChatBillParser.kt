package com.asterfall.accountbook.domain.rule

import com.asterfall.accountbook.domain.model.BillSyncProvider.WECHAT

object WeChatBillRowParser {
    fun parse(descriptions: List<String>, now: Long) = BillPage(
        WECHAT,
        descriptions.mapNotNull { compressed(WeChatTextNormalizer.normalize(it), now) }
    )

    private fun compressed(line: String, now: Long): BillRow? {
        val time = BillTime.timestamp.find(line)
        val minute = time?.let { BillTime.minute(it.value, now) }
        if (time == null || minute == null) return null
        val title = line.substring(0, time.range.first).trim(' ', ',', '，', '\n')
        val rest = BillFields.split(line.substring(time.range.last + 1)).filter { it.isNotBlank() }
        return rest.firstOrNull(BillFields::isAmount)?.let { price ->
            BillFields.row(WECHAT, title, price, minute, rest.joinToString("\n"))
        }
    }
}

object WeChatBillParser {
    fun parse(nodes: List<String>, now: Long, descriptions: List<String> = nodes): BillPage {
        val packed = WeChatBillRowParser.parse(descriptions, now)
        if (packed.entries.isNotEmpty()) return packed
        // 部分版本把整行放在 text，只有导航按钮带 contentDescription。
        val textRows = if (descriptions === nodes) packed else WeChatBillRowParser.parse(nodes, now)
        return if (textRows.entries.isNotEmpty()) textRows else flatPage(flatLines(nodes), now)
    }

    private fun flatPage(lines: List<String>, now: Long): BillPage {
        val times = lines.indices.filter { BillTime.timestamp.matches(lines[it]) }
        val first = times.firstOrNull() ?: return BillPage(WECHAT, emptyList())
        val offset = when {
            lines.getOrNull(first + 1)?.let(BillFields::isAmount) == true -> 1
            lines.getOrNull(first - 1)?.startsWithSign() == true -> 2
            else -> 0
        }
        val rows = times.mapIndexedNotNull { index, time ->
            val minute = BillTime.minute(lines[time], now) ?: return@mapIndexedNotNull null
            val end = times.getOrNull(index + 1)?.minus(offset) ?: lines.size
            val start = time - offset
            if (start < 0 || end <= start) return@mapIndexedNotNull null
            val fields = lines.subList(start, end).filterNot(BillTime.timestamp::matches)
            val price = fields.firstOrNull(BillFields::isAmount) ?: return@mapIndexedNotNull null
            BillFields.row(WECHAT, fields.first(), price, minute, fields.joinToString("\n"))
        }
        return BillPage(WECHAT, rows)
    }

    private fun String.startsWithSign() = startsWith('+') || startsWith('-')

    private fun flatLines(nodes: List<String>): List<String> = buildList {
        for (node in nodes) {
            val line = WeChatTextNormalizer.normalize(node.trim())
            val combined = "${lastOrNull()} $line"
            if (BillTime.timestamp.matches(combined)) {
                removeAt(lastIndex)
                add(combined)
            } else if (line.isNotEmpty()) {
                add(line)
            }
        }
    }
}
