package com.asterfall.accountbook.feature.capture

import android.Manifest
import android.content.Context
import android.content.pm.PackageManager
import android.provider.BaseColumns
import android.provider.Telephony.Sms
import com.asterfall.accountbook.domain.model.AutoCaptureOutcome
import com.asterfall.accountbook.domain.model.CaptureCatchUpCursor
import com.asterfall.accountbook.domain.model.CaptureChannel
import com.asterfall.accountbook.domain.model.RawCaptureSignal
import com.asterfall.accountbook.domain.rule.CaptureCatchUpPolicy
import com.asterfall.accountbook.domain.rule.CaptureCatchUpPolicy.MAX_CATCH_UP_SAVES_PER_SOURCE
import com.asterfall.accountbook.domain.rule.CaptureCatchUpPolicy.MAX_SMS_SCAN_ROWS
import com.asterfall.accountbook.domain.rule.allowedSms

internal class InboxRow(
    val id: Long,
    private val sender: String,
    private val body: String,
    private val date: Long,
    private val sent: Long
) {
    val fallbackDate get() = date.takeIf { sent <= 0 }

    fun signal(cursor: CaptureCatchUpCursor): RawCaptureSignal {
        val time = sent.takeIf { it > 0 } ?: date
        val event = CaptureCatchUpPolicy.smsEventKey(sender, time, body)
        return RawCaptureSignal(
            CaptureChannel.BANK_SMS,
            sender,
            "",
            body,
            time,
            if (sent > 0) event else CaptureCatchUpPolicy.inboxKey(id, event),
            catchUp = cursor,
            fallbackSmsDate = sent <= 0,
            receivedAtMillis = date
        )
    }
}

internal fun latestInboxId(count: Int?, first: () -> Long?): Long? = when (count) {
    null -> null
    0 -> 0L
    else -> first()
}

private fun Context.latestInboxId(): Long? = contentResolver.query(
    Sms.Inbox.CONTENT_URI,
    arrayOf(BaseColumns._ID),
    null,
    null,
    "${BaseColumns._ID} DESC LIMIT 1"
).use { rows ->
    latestInboxId(rows?.count) { if (rows?.moveToFirst() == true) rows.getLong(0) else null }
}

internal suspend fun scanInbox(
    cursor: CaptureCatchUpCursor,
    next: () -> InboxRow?,
    ingest: suspend (RawCaptureSignal) -> AutoCaptureOutcome,
    advance: suspend (Long) -> Boolean
): Boolean {
    var last = cursor.lastSmsId
    var saved = 0
    var success = true
    var scanned = 0
    while (success && saved < MAX_CATCH_UP_SAVES_PER_SOURCE && scanned < MAX_SMS_SCAN_ROWS) {
        val row = next() ?: break
        scanned++
        when (ingest(row.signal(cursor))) {
            is AutoCaptureOutcome.Failed -> success = false
            is AutoCaptureOutcome.Saved -> saved++
            AutoCaptureOutcome.DuplicateSkipped, AutoCaptureOutcome.Ignored -> Unit
        }
        if (success) last = row.id
    }
    return (last == cursor.lastSmsId || advance(last)) && success
}

internal enum class InboxAction { STOP, ANCHOR, SCAN }

internal fun inboxAction(lastId: Long, latest: Long?) = when {
    latest == null -> InboxAction.STOP
    lastId < 0 || latest < lastId -> InboxAction.ANCHOR
    else -> InboxAction.SCAN
}

internal suspend fun Context.catchUpSms(
    cursor: CaptureCatchUpCursor,
    anchorOnly: Boolean
): Boolean {
    val cutoff = CaptureCatchUpPolicy.cutoffMillis(
        System.currentTimeMillis(),
        cursor.since[CaptureChannel.BANK_SMS] ?: 0
    )
    val granted =
        checkSelfPermission(Manifest.permission.READ_SMS) == PackageManager.PERMISSION_GRANTED
    val anchored = anchorOnly && cursor.lastSmsId >= 0
    if (cutoff == null || !granted || anchored) return false
    val latest = latestInboxId()
    return when (inboxAction(cursor.lastSmsId, latest)) {
        InboxAction.STOP -> false

        InboxAction.ANCHOR -> captureDependencies().repository().advanceSms(
            cursor,
            requireNotNull(latest)
        )

        InboxAction.SCAN -> readInbox(cursor, cutoff)
    }
}

private suspend fun Context.readInbox(cursor: CaptureCatchUpCursor, cutoff: Long): Boolean {
    val dependencies = captureDependencies()
    val config = dependencies.settings().strictConfig()
    if (!config.masterEnabled || config.sourceRevision != cursor.generation) return false
    return contentResolver.query(
        Sms.Inbox.CONTENT_URI,
        arrayOf(BaseColumns._ID, Sms.ADDRESS, Sms.BODY, Sms.DATE, Sms.DATE_SENT),
        "${BaseColumns._ID} > ? AND ${Sms.DATE} >= ?",
        arrayOf(cursor.lastSmsId.toString(), cutoff.toString()),
        "${BaseColumns._ID} ASC LIMIT $MAX_SMS_SCAN_ROWS"
    )?.use { rows ->
        val address = rows.getColumnIndexOrThrow(Sms.ADDRESS)
        val body = rows.getColumnIndexOrThrow(Sms.BODY)
        val date = rows.getColumnIndexOrThrow(Sms.DATE)
        val sent = rows.getColumnIndexOrThrow(Sms.DATE_SENT)
        val batch = buildList {
            while (size < MAX_SMS_SCAN_ROWS && rows.moveToNext()) {
                add(
                    InboxRow(
                        rows.getLong(0),
                        rows.getString(address).orEmpty(),
                        rows.getString(body).orEmpty(),
                        rows.getLong(date),
                        rows.getLong(sent)
                    )
                )
            }
        }
        val ready = batch.preSettleExactClaims(::exactInboxHashes) {
            dependencies.repository().preSettleExactClaims(cursor, it)
        }
        val iterator = batch.iterator()
        ready &&
            scanInbox(cursor, { if (iterator.hasNext()) iterator.next() else null }, { signal ->
                if (config.allowedSms(signal) == null) {
                    AutoCaptureOutcome.Ignored
                } else {
                    ingest(signal, cursor.epoch)
                }
            }) { dependencies.repository().advanceSms(cursor, it) }
    } ?: false
}
