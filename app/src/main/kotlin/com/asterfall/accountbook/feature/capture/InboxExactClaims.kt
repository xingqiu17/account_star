package com.asterfall.accountbook.feature.capture

import android.content.Context
import android.provider.Telephony.Sms
import com.asterfall.accountbook.domain.rule.CaptureCatchUpPolicy
import com.asterfall.accountbook.domain.rule.CaptureDedupPolicy.WINDOW_MILLIS

// 精确身份优先于正文兜底；独立时间窗查询不受当前水位、扫描行数和入账上限限制。
internal suspend fun List<InboxRow>.preSettleExactClaims(
    query: (LongRange) -> Set<String>?,
    settle: suspend (Set<String>) -> Boolean
): Boolean {
    val dates = mapNotNull { it.fallbackDate }
    if (dates.isEmpty()) return true
    val window = (dates.min() - WINDOW_MILLIS)..(dates.max() + WINDOW_MILLIS)
    val hashes = query(window)
    return hashes != null && (hashes.isEmpty() || settle(hashes))
}

internal fun Context.exactInboxHashes(window: LongRange): Set<String>? = contentResolver.query(
    Sms.Inbox.CONTENT_URI,
    arrayOf(Sms.ADDRESS, Sms.DATE_SENT, Sms.BODY),
    "${Sms.DATE_SENT} > 0 AND ${Sms.DATE} BETWEEN ? AND ?",
    arrayOf(window.first.toString(), window.last.toString()),
    null
)?.use { rows ->
    val address = rows.getColumnIndexOrThrow(Sms.ADDRESS)
    val sent = rows.getColumnIndexOrThrow(Sms.DATE_SENT)
    val body = rows.getColumnIndexOrThrow(Sms.BODY)
    buildSet {
        while (rows.moveToNext()) {
            val sender = rows.getString(address).orEmpty()
            val text = rows.getString(body).orEmpty()
            add(CaptureCatchUpPolicy.smsEventKey(sender, rows.getLong(sent), text))
        }
    }
}
