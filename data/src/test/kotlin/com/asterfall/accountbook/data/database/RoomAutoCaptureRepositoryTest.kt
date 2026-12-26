package com.asterfall.accountbook.data.database

import com.asterfall.accountbook.data.database.entity.TransactionEntity
import com.asterfall.accountbook.domain.model.AutoCaptureConfig
import com.asterfall.accountbook.domain.model.AutoCaptureOutcome
import com.asterfall.accountbook.domain.model.CaptureCatchUpCursor
import com.asterfall.accountbook.domain.model.CaptureChannel
import com.asterfall.accountbook.domain.model.CaptureMapping
import com.asterfall.accountbook.domain.model.Category
import com.asterfall.accountbook.domain.model.ParsedCapture
import com.asterfall.accountbook.domain.model.RawCaptureSignal
import com.asterfall.accountbook.domain.model.TransactionType
import com.asterfall.accountbook.domain.model.UndoCaptureResult
import com.asterfall.accountbook.domain.result.AppError
import com.asterfall.accountbook.domain.rule.CaptureCatchUpPolicy
import com.asterfall.accountbook.domain.rule.CaptureMappingRules
import com.asterfall.accountbook.domain.rule.LedgerCalendar
import java.time.Clock
import java.time.Instant
import java.time.ZoneOffset
import kotlinx.coroutines.async
import kotlinx.coroutines.awaitAll
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.yield
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

private class MemoryProgress : CaptureProgress {
    var current: CaptureCatchUpCursor? = null
    val hashes = mutableMapOf<Pair<String, String>, Long>()

    override fun cursor(epoch: String) = current?.takeIf { it.epoch == epoch }

    override fun write(cursor: CaptureCatchUpCursor) {
        current = cursor
    }

    override fun seen(epoch: String, hash: String, window: LongRange) =
        hashes[epoch to hash]?.let { it in window } == true

    val claims = mutableListOf<Pair<String, SmsClaim>>()
    var replacement = 0L
    override fun replacedAt(epoch: String) = replacement

    override fun pair(epoch: String, consumption: Consumption): Boolean {
        val claim = requireNotNull(consumption.claim)
        val match = claims.filter { (key, item) ->
            key == epoch && item.hash == claim.hash && item.source != claim.source &&
                item.time in claim.window
        }.minByOrNull { it.second.time } ?: return false
        claims.remove(match)
        mark(epoch, consumption)
        return true
    }

    override fun mark(epoch: String, consumed: Consumption) {
        val event = consumed.hash ?: return
        hashes[epoch to event] = consumed.at
        if (consumed.preciseInbox) settle(epoch, setOf(event))
    }

    override fun settle(epoch: String, hashes: Set<String>) {
        claims.removeIf { (key, item) ->
            key == epoch && item.source == SmsSource.BROADCAST && item.signalHash in hashes
        }
    }

    override fun touch(epoch: String, hashes: Set<String>, now: Long) {
        for (hash in hashes) this.hashes.replace(epoch to hash, now)
    }
}

private class MemoryHistory : CaptureHistory {
    override val progress = MemoryProgress()
    val records = linkedMapOf<String, CaptureRecord>()
    val fingerprints = mutableListOf<Triple<String, String, Long>>()

    override fun prune(epoch: String, now: Long) {
        records.entries.removeIf { it.value.epoch != epoch }
        fingerprints.removeIf { it.second !in records }
    }

    override fun pending(epoch: String) = records.values.filter {
        it.epoch == epoch && it.state != CaptureState.COMMITTED && it.state != CaptureState.UNDONE
    }

    override fun exact(epoch: String, entry: ParsedCapture, now: Long) = fingerprints.any {
        val record = records[it.second] ?: return@any false
        val active = record.state == CaptureState.COMMITTED || record.state == CaptureState.UNDONE
        record.epoch == epoch && it.first == entry.exactFingerprint && active &&
            fingerprintActive(
                it.third,
                record.state == CaptureState.UNDONE,
                entry.timestampMillis,
                now
            )
    }

    override fun candidates(epoch: String, entry: ParsedCapture, state: CaptureState) =
        records.values.filter {
            it.epoch == epoch && it.state == state &&
                it.candidate.type == entry.type && it.candidate.amountFen == entry.amountFen &&
                it.candidate.capturedAt in captureWindow(entry.timestampMillis)
        }.sortedByDescending { it.candidate.capturedAt }

    override fun find(epoch: String, event: String, state: CaptureState) = records[event]?.takeIf {
        it.epoch == epoch && it.state == state
    }

    override fun save(
        record: CaptureRecord,
        fingerprint: CaptureFingerprint?,
        consumed: Consumption?
    ) {
        consumed?.let { progress.mark(record.epoch, it) }
        consumed?.claim?.let { progress.claims += record.epoch to it }
        records[record.eventId] = record
        if (fingerprint == null) return
        val missing = fingerprints.none {
            it.first == fingerprint.value && it.second == record.eventId
        }
        if (missing) fingerprints += Triple(fingerprint.value, record.eventId, fingerprint.at)
    }

    override fun discard(record: CaptureRecord) {
        if (records[record.eventId]?.state == CaptureState.PENDING_INSERT) {
            records.remove(record.eventId)
            fingerprints.removeIf { it.second == record.eventId }
        }
    }

    override fun undo(record: CaptureRecord, now: Long) {
        records[record.eventId] = record.copy(state = CaptureState.UNDONE)
        for (index in fingerprints.indices) {
            val item = fingerprints[index]
            if (item.second == record.eventId) fingerprints[index] = item.copy(third = now)
        }
    }
}

private class MemoryLedger : CaptureLedger {
    var currentEpoch = "ledger|r1"
    val history = MemoryHistory()
    val rows = linkedMapOf<Long, TransactionEntity>()
    var writes = 0L
    var syncCalls = 0
    var failAfterInsert = false
    var failBeforeUpgrade = false
    var failAfterUpgrade = false
    var mapping: CaptureMapping? = null
    var category = Category(2, TransactionType.EXPENSE, "测试类别", "food", false, true)

    private fun resolve(entry: ParsedCapture) =
        CaptureMappingRules.resolve(entry, mapping, category, 1)

    var migrationsAfterRead = 0
    var migrateAfterInsert = false

    private fun migrate() {
        currentEpoch += "x"
        history.records.replaceAll { _, record -> record.copy(epoch = currentEpoch) }
    }

    override suspend fun epoch() = currentEpoch.also {
        if (migrationsAfterRead > 0) {
            migrationsAfterRead--
            migrate()
        }
    }

    override suspend fun <T> local(expectedEpoch: String, action: CaptureHistory.() -> T): T {
        checkEpoch(currentEpoch, expectedEpoch)
        return history.action()
    }

    override suspend fun findExisting(record: CaptureRecord) = rows.values.firstOrNull {
        record.copy(transactionId = it.id).matches(it)
    }

    override suspend fun findTransaction(transactionId: Long) = rows[transactionId]

    override suspend fun insert(
        epoch: String,
        entry: ParsedCapture,
        consumed: Consumption
    ): CaptureRecord {
        checkEpoch(currentEpoch, epoch)
        val target = resolve(entry)
        val record = entry.pendingRecord(epoch, consumed.at, target.name, target.categoryId)
            .copy(pendingClaim = consumed.claim)
        history.save(record, entry.fingerprint())
        yield()
        val id = ++writes
        rows[id] = record.transaction().copy(id = id)
        if (migrateAfterInsert) migrate()
        if (failAfterInsert) {
            failAfterInsert = false
            error("crash after primary commit")
        }
        return record.committed().copy(transactionId = id)
    }

    override suspend fun upgrade(
        record: CaptureRecord,
        entry: ParsedCapture,
        consumed: Consumption
    ): CaptureRecord? {
        checkEpoch(currentEpoch, record.epoch)
        val original = rows[record.transactionId]?.takeIf(record::matches) ?: return null
        val target = resolve(entry)
        val pending = record.prepareUpgrade(entry, consumed.at, target.name, target.categoryId)
            .copy(pendingClaim = consumed.claim)
        history.save(pending)
        check(!failBeforeUpgrade)
        val upgraded = pending.upgraded()
        rows[original.id] = upgraded.transaction()
        check(!failAfterUpgrade)
        return upgraded
    }

    override suspend fun remove(record: CaptureRecord): UndoCaptureResult {
        checkEpoch(currentEpoch, record.epoch)
        val original = rows[record.transactionId] ?: return UndoCaptureResult.AlreadyRemoved
        return if (record.matches(original)) {
            rows.remove(original.id)
            UndoCaptureResult.Undone
        } else {
            UndoCaptureResult.AlreadyEdited
        }
    }

    override suspend fun syncCopy() {
        syncCalls++
    }
}

class RoomAutoCaptureRepositoryTest {
    private val clock = Clock.fixed(Instant.parse("2026-12-19T00:00:00Z"), ZoneOffset.UTC)
    private val calendar = LedgerCalendar(clock)
    private val ledger = MemoryLedger()
    private var config = AutoCaptureConfig(
        masterEnabled = true,
        bankSmsEnabled = true,
        selectedBankCodes = setOf("CMB"),
        notificationListenerEnabled = true,
        wechatNotificationEnabled = true,
        bankAppNotificationEnabled = true
    )
    private val repository = RoomAutoCaptureRepository({ config }, calendar) { ledger }
    private val mapping = CaptureMapping(1, TransactionType.EXPENSE, "测试店", "测试店", "Shop", 2)
    private val sms = RawCaptureSignal(
        CaptureChannel.BANK_SMS,
        "95555",
        "",
        "支出CNY 7.50，交易对方：财付通",
        clock.millis(),
        "sms"
    )
    private val payment = RawCaptureSignal(
        CaptureChannel.WECHAT_NOTIFICATION,
        "com.tencent.mm",
        "微信支付",
        "你已向测试店付款￥7.50",
        clock.millis() + 60000,
        "notif-key-1"
    )
    private val bankApp = RawCaptureSignal(
        CaptureChannel.BANK_APP_NOTIFICATION,
        "cmb.pb",
        "招商银行",
        "尾号0000卡快捷支付支出CNY 7.50，交易对方：财付通",
        clock.millis() + 30000,
        "cmb-notif-1"
    )

    private val delayed = RoomAutoCaptureRepository(
        { config },
        LedgerCalendar(Clock.offset(clock, java.time.Duration.ofMinutes(5)))
    ) { ledger }

    private fun event(delta: Long, inbox: CaptureCatchUpCursor? = null): RawCaptureSignal {
        val time = clock.millis() + delta
        val key = CaptureCatchUpPolicy.smsEventKey("95555", time, sms.body)
        return sms.copy(
            timestampMillis = time,
            stableEventKey = if (inbox == null) key else CaptureCatchUpPolicy.inboxKey(delta, key),
            catchUp = inbox,
            fallbackSmsDate = inbox != null
        )
    }

    private suspend fun reverseOrder(crossBatch: Boolean) {
        val initial = requireNotNull(repository.catchUpCursor())
        assertTrue(repository.advanceSms(initial, 0))
        val cursor = requireNotNull(repository.catchUpCursor())
        val broadcast = event(105000)
        assertTrue(repository.ingest(broadcast) is AutoCaptureOutcome.Saved)
        val hash = requireNotNull(broadcast.stableEventKey)
        assertTrue(delayed.preSettleExactClaims(cursor, setOf(hash)))
        assertEquals(cursor, delayed.catchUpCursor())
        val first = delayed.ingestCatchUp(event(100000, cursor), cursor.epoch)
        assertTrue(first is AutoCaptureOutcome.Saved)
        if (crossBatch) assertTrue(delayed.advanceSms(cursor, 200))
        val next = requireNotNull(delayed.catchUpCursor())
        val precise = broadcast.copy(catchUp = next)
        assertEquals(
            AutoCaptureOutcome.DuplicateSkipped,
            delayed.ingestCatchUp(precise, next.epoch)
        )
        assertEquals(2, ledger.rows.size)
    }

    @Test
    fun exactBroadcastReservedBeforeEarlierFallbackInSameBatch() = runBlocking {
        reverseOrder(false)
    }

    @Test
    fun exactBroadcastReservedAcrossInboxWatermark() = runBlocking {
        reverseOrder(true)
    }

    @Test
    fun preciseInboxSettlesBroadcastBeforeFallbackSecondPurchase() = runBlocking {
        val cursor = requireNotNull(repository.catchUpCursor())
        val live = event(0)
        repository.ingest(live)
        val precise = live.copy(catchUp = cursor)
        val skipped = delayed.ingestCatchUp(precise, cursor.epoch)
        assertEquals(AutoCaptureOutcome.DuplicateSkipped, skipped)
        assertTrue(ledger.history.progress.claims.isEmpty())
        val second = delayed.ingestCatchUp(event(30000, cursor), cursor.epoch)
        assertTrue(second is AutoCaptureOutcome.Saved)
        assertEquals(2, ledger.rows.size)
    }

    @Test
    fun fingerprintAloneAlsoSettlesPreciseInbox() = runBlocking {
        val cursor = requireNotNull(repository.catchUpCursor())
        val live = event(0)
        repository.ingest(live)
        ledger.history.progress.hashes.clear()
        val result = delayed.ingestCatchUp(live.copy(catchUp = cursor), cursor.epoch)
        assertEquals(AutoCaptureOutcome.DuplicateSkipped, result)
        assertTrue(ledger.history.progress.claims.isEmpty())
    }

    @Test
    fun delayedCarrierTimeSurvivesUndoAndInterruptedCommit() = runBlocking {
        val cursor = requireNotNull(repository.catchUpCursor())
        val live = event(-120000).copy(receivedAtMillis = clock.millis())
        val saved = repository.ingest(live) as AutoCaptureOutcome.Saved
        assertEquals(
            live.timestampMillis,
            ledger.history.records.values.single().candidate.capturedAt
        )
        repository.undoCaptured(saved.captureEventId)
        assertEquals(AutoCaptureOutcome.DuplicateSkipped, delayed.ingest(event(500, cursor)))
        assertTrue(ledger.rows.isEmpty())
        ledger.failAfterInsert = true
        val second = event(-30000).copy(receivedAtMillis = clock.millis() + 90000)
        assertTrue(repository.ingest(second) is AutoCaptureOutcome.Failed)
        assertEquals(AutoCaptureOutcome.DuplicateSkipped, delayed.ingest(event(91000, cursor)))
        assertEquals(1, ledger.rows.size)
    }

    @Test
    fun undoneNoticeConsumesOneSmsAndLeavesNextSameBankPurchase() = runBlocking {
        config = config.copy(bankSmsNotificationEnabled = true)
        val cursor = requireNotNull(repository.catchUpCursor())
        val notice = sms.copy(channel = CaptureChannel.BANK_SMS_NOTIFICATION, title = "95555")
        val saved = repository.ingest(notice) as AutoCaptureOutcome.Saved
        repository.undoCaptured(saved.captureEventId)
        val first = event(500, cursor)
        repeat(2) {
            assertEquals(AutoCaptureOutcome.DuplicateSkipped, delayed.ingest(first))
        }
        val snapshot = ledger.history.records.values.single()
        assertEquals(CaptureState.UNDONE, snapshot.state)
        assertTrue(CaptureChannel.BANK_SMS in snapshot.candidate.mergedChannels)
        assertTrue(first.stableEventKey in snapshot.candidate.eventKeys)
        assertTrue(ledger.rows.isEmpty())
        assertTrue(delayed.ingest(event(30500, cursor)) is AutoCaptureOutcome.Saved)
        assertEquals(1, ledger.rows.size)
    }

    @Test
    fun delayedInboxConsumesOnlyOneOfTwoIdenticalPurchases() = runBlocking {
        val cursor = requireNotNull(repository.catchUpCursor())
        repository.ingest(event(0))
        repeat(2) {
            val result = delayed.ingestCatchUp(event(1000, cursor), cursor.epoch)
            assertEquals(AutoCaptureOutcome.DuplicateSkipped, result)
        }
        assertTrue(delayed.ingest(event(31000, cursor)) is AutoCaptureOutcome.Saved)
        assertEquals(2, ledger.rows.size)
    }

    @Test
    fun twoBroadcastClaimsAndReverseDeliveryAreIndependent() = runBlocking {
        val cursor = requireNotNull(repository.catchUpCursor())
        for (delta in listOf(0L, 30000L)) repository.ingest(event(delta))
        for (delta in listOf(1000L, 31000L)) {
            assertEquals(AutoCaptureOutcome.DuplicateSkipped, delayed.ingest(event(delta, cursor)))
        }
        assertTrue(delayed.ingest(event(90000, cursor)) is AutoCaptureOutcome.Saved)
        assertEquals(AutoCaptureOutcome.DuplicateSkipped, delayed.ingest(event(91000)))
        assertEquals(3, ledger.rows.size)
        assertTrue(ledger.history.progress.claims.isEmpty())
    }

    @Test
    fun interruptedPrimaryCommitRecoversTheBroadcastClaim() = runBlocking {
        val cursor = requireNotNull(repository.catchUpCursor())
        ledger.failAfterInsert = true
        assertTrue(repository.ingest(event(0)) is AutoCaptureOutcome.Failed)
        assertEquals(AutoCaptureOutcome.DuplicateSkipped, delayed.ingest(event(1000, cursor)))
        assertEquals(1, ledger.rows.size)
    }

    @Test
    fun fallbackClaimsSurviveUndoAndManualRemoval() = runBlocking {
        val cursor = requireNotNull(repository.catchUpCursor())
        val saved = repository.ingest(event(0)) as AutoCaptureOutcome.Saved
        repository.undoCaptured(saved.captureEventId)
        repository.ingest(event(30000))
        ledger.rows.clear()
        for (delta in listOf(1000L, 31000L)) {
            assertEquals(AutoCaptureOutcome.DuplicateSkipped, delayed.ingest(event(delta, cursor)))
        }
        assertTrue(ledger.rows.isEmpty())
    }

    @Test
    fun undoneSmsNoticeRejectsLateInboxButNotUnrelatedBank() = runBlocking {
        config =
            config.copy(bankSmsNotificationEnabled = true, selectedBankCodes = setOf("CMB", "ICBC"))
        val cursor = requireNotNull(repository.catchUpCursor())
        val notice = sms.copy(channel = CaptureChannel.BANK_SMS_NOTIFICATION, title = "95555")
        val saved = repository.ingest(notice) as AutoCaptureOutcome.Saved
        repository.undoCaptured(saved.captureEventId)
        val late = event(500, cursor)
        assertEquals(AutoCaptureOutcome.DuplicateSkipped, delayed.ingestCatchUp(late, cursor.epoch))
        assertTrue(ledger.rows.isEmpty())
        val other = event(1500, cursor).copy(sourceKey = "95588")
        assertTrue(delayed.ingest(other) is AutoCaptureOutcome.Saved)
    }

    @Test
    fun unavailableAndChangedLedgerFailOnlyForCatchUp() = runBlocking {
        val cursor = requireNotNull(repository.catchUpCursor())
        val unavailable = RoomAutoCaptureRepository({ config }, calendar) { null }
        val failure = AutoCaptureOutcome.Failed(AppError.LEDGER_UNAVAILABLE)
        assertEquals(AutoCaptureOutcome.Ignored, unavailable.ingest(sms))
        assertEquals(failure, unavailable.ingestCatchUp(event(0, cursor), cursor.epoch))
        assertEquals(failure, repository.ingestCatchUp(event(0, cursor), "other"))
        assertEquals(-1L, repository.catchUpCursor()?.lastSmsId)
    }

    @Test
    fun replacementUsesCompletionRatherThanDelayedFirstRead() = runBlocking {
        val channel = payment.channel
        config = config.copy(sourceSince = mapOf(channel to clock.millis()))
        ledger.history.progress.replacement = payment.timestampMillis
        val cursor = requireNotNull(delayed.catchUpCursor())
        assertEquals(payment.timestampMillis, cursor.since[channel])
        val old = payment.copy(timestampMillis = payment.timestampMillis - 1, catchUp = cursor)
        assertEquals(AutoCaptureOutcome.Ignored, delayed.ingest(old))
        assertTrue(delayed.ingest(payment.copy(catchUp = cursor)) is AutoCaptureOutcome.Saved)
    }

    @Test
    fun individualContactCannotBorrowBankSignature() = runBlocking {
        config = config.copy(bankSmsNotificationEnabled = true)
        val notice = sms.copy(
            channel = CaptureChannel.BANK_SMS_NOTIFICATION,
            title = "普通联系人",
            body = "【招商银行】${sms.body}",
            independentSender = true
        )
        assertEquals(AutoCaptureOutcome.Ignored, repository.ingest(notice))
        assertEquals(AutoCaptureOutcome.Ignored, repository.ingest(notice.copy(title = "")))
        assertTrue(repository.ingest(notice.copy(title = "95555")) is AutoCaptureOutcome.Saved)
    }

    @Test
    fun firstReadAnchorsUpgradeAndRejectsStaleScans() = runBlocking {
        val snapshot = requireNotNull(repository.catchUpCursor())
        assertEquals(clock.millis(), snapshot.since[CaptureChannel.BANK_SMS])
        assertEquals(-1L, snapshot.lastSmsId)
        assertTrue(repository.advanceSms(snapshot, 20))
        val anchored = requireNotNull(repository.catchUpCursor())
        assertEquals(20L, anchored.lastSmsId)
        config = config.copy(bankSmsEnabled = false, sourceRevision = 1)
        assertFalse(repository.advanceSms(anchored, 21))
        assertEquals(-1L, repository.catchUpCursor()?.lastSmsId)
        ledger.currentEpoch = "replacement"
        assertFalse(repository.advanceSms(anchored, 22))
        assertTrue(repository.ingest(sms.copy(catchUp = anchored)) is AutoCaptureOutcome.Failed)
        assertTrue(ledger.rows.isEmpty())
    }

    @Test
    fun consumedHashSurvivesUndoBeyondFingerprintWindow() = runBlocking {
        val live = sms.copy(
            stableEventKey = CaptureCatchUpPolicy.smsEventKey("95555", clock.millis(), sms.body)
        )
        val cursor = requireNotNull(repository.catchUpCursor())
        val saved = repository.ingest(live) as AutoCaptureOutcome.Saved
        assertEquals(UndoCaptureResult.Undone, repository.undoCaptured(saved.captureEventId))
        val later = LedgerCalendar(Clock.offset(clock, java.time.Duration.ofMinutes(5)))
        val next = RoomAutoCaptureRepository({ config }, later) { ledger }
        assertEquals(AutoCaptureOutcome.DuplicateSkipped, next.ingest(live.copy(catchUp = cursor)))
        assertTrue(ledger.rows.isEmpty())
    }

    @Test
    fun missingCarrierTimeUsesBroadcastDigestButDistinctCarrierTimesAreKept() = runBlocking {
        val cursor = requireNotNull(repository.catchUpCursor())
        fun event(delta: Long): RawCaptureSignal {
            val time = clock.millis() + delta
            val key = CaptureCatchUpPolicy.smsEventKey("95555", time, sms.body)
            return sms.copy(stableEventKey = key, timestampMillis = time)
        }
        assertTrue(repository.ingest(event(0)) is AutoCaptureOutcome.Saved)
        val fallback = event(
            1000
        ).copy(catchUp = cursor, fallbackSmsDate = true, sourceKey = "+8695555")
        assertEquals(AutoCaptureOutcome.DuplicateSkipped, repository.ingest(fallback))
        assertTrue(
            repository.ingest(event(2000).copy(catchUp = cursor)) is AutoCaptureOutcome.Saved
        )
        assertEquals(2, ledger.rows.size)
    }

    @Test
    fun activeDigestSurvivesManualDeleteAndTouchDoesNotConsumeNewMessages() = runBlocking {
        val cursor = requireNotNull(repository.catchUpCursor())
        val key = CaptureCatchUpPolicy.notificationSeenHash(payment, "key", false)
        val notice = payment.copy(stableEventKey = key)
        assertTrue(repository.ingest(notice) is AutoCaptureOutcome.Saved)
        ledger.rows.clear()
        val later = LedgerCalendar(Clock.offset(clock, java.time.Duration.ofHours(30)))
        val next = RoomAutoCaptureRepository({ config }, later) { ledger }
        val other = CaptureCatchUpPolicy.notificationSeenHash(payment, "other", false)
        assertTrue(next.touchActiveNotifications(cursor, setOf(key, other)))
        val hashes = ledger.history.progress.hashes
        assertEquals(later.nowMillis(), hashes[cursor.epoch to key])
        assertNull(hashes[cursor.epoch to other])
        val repost = notice.copy(timestampMillis = later.nowMillis(), catchUp = cursor)
        assertEquals(AutoCaptureOutcome.DuplicateSkipped, next.ingest(repost))
        assertTrue(ledger.rows.isEmpty())
    }

    @Test
    fun failedConfigReadDoesNotResetWatermark() = runBlocking {
        val cursor = requireNotNull(repository.catchUpCursor())
        assertTrue(repository.advanceSms(cursor, 20))
        val failed = RoomAutoCaptureRepository({ throw java.io.IOException() }, calendar) { ledger }
        assertNull(failed.catchUpCursor())
        assertEquals(20L, repository.catchUpCursor()?.lastSmsId)
    }

    @Test
    fun epochAdvanceBeforePrunePreservesMigratedRecordForUpgradeAndUndo() = runBlocking {
        val first = repository.ingest(sms) as AutoCaptureOutcome.Saved
        ledger.migrationsAfterRead = 1
        val upgraded = repository.ingest(payment) as AutoCaptureOutcome.Saved
        assertTrue(upgraded.upgradedExisting)
        assertEquals(first.captureEventId, upgraded.captureEventId)
        assertEquals(1L, ledger.writes)
        assertEquals(ledger.currentEpoch, ledger.history.records.values.single().epoch)
        assertEquals(AutoCaptureOutcome.DuplicateSkipped, repository.ingest(payment))
        assertEquals(UndoCaptureResult.Undone, repository.undoCaptured(first.captureEventId))
        assertEquals(AutoCaptureOutcome.DuplicateSkipped, repository.ingest(sms))
    }

    @Test
    fun epochAdvanceAfterCommitReconcilesPendingInsertWithoutSecondWrite() = runBlocking {
        ledger.migrateAfterInsert = true
        assertEquals(AutoCaptureOutcome.DuplicateSkipped, repository.ingest(payment))
        val record = ledger.history.records.values.single()
        assertEquals(ledger.currentEpoch, record.epoch)
        assertEquals(CaptureState.COMMITTED, record.state)
        assertEquals(1L, ledger.writes)
        assertEquals(UndoCaptureResult.Undone, repository.undoCaptured(record.eventId))
    }

    @Test
    fun repeatedEpochChangesFailWithoutPruningOrWriting() = runBlocking {
        val first = repository.ingest(payment) as AutoCaptureOutcome.Saved
        ledger.migrationsAfterRead = 4
        assertTrue(repository.ingest(payment) is AutoCaptureOutcome.Failed)
        assertEquals(1, ledger.migrationsAfterRead)
        assertEquals(1L, ledger.writes)
        assertEquals(UndoCaptureResult.Undone, repository.undoCaptured(first.captureEventId))
    }

    @Test
    fun upgradeAtMinuteBoundaryKeepsFingerprintsAndUndoBlocksRefreshedNotification() = runBlocking {
        val saved = repository.ingest(sms) as AutoCaptureOutcome.Saved
        val upgraded = repository.ingest(payment) as AutoCaptureOutcome.Saved
        assertEquals(saved.captureEventId, upgraded.captureEventId)
        assertEquals(saved.editToken, upgraded.editToken)
        assertEquals("测试店", upgraded.name)
        assertTrue(upgraded.upgradedExisting)
        assertEquals(2, ledger.syncCalls)
        assertEquals(2, ledger.history.fingerprints.size)
        // 同一通知刷新 postTime 不应重复入账。
        val refreshed = payment.copy(timestampMillis = payment.timestampMillis + 5000)
        assertEquals(AutoCaptureOutcome.DuplicateSkipped, repository.ingest(refreshed))
        assertEquals(AutoCaptureOutcome.DuplicateSkipped, repository.ingest(sms))
        assertEquals(
            saved.transactionId,
            repository.resolveEditableTransaction(saved.captureEventId, saved.editToken)
        )
        assertEquals(UndoCaptureResult.Undone, repository.undoCaptured(saved.captureEventId))
        assertEquals(3, ledger.syncCalls)
        assertNull(repository.resolveEditableTransaction(saved.captureEventId, saved.editToken))
        assertEquals(
            UndoCaptureResult.AlreadyRemoved,
            repository.undoCaptured(saved.captureEventId)
        )
        assertEquals(AutoCaptureOutcome.DuplicateSkipped, repository.ingest(refreshed))
        assertEquals(AutoCaptureOutcome.DuplicateSkipped, repository.ingest(sms))
    }

    @Test
    fun threeChannelsWithinOneMinuteMergeIntoSingleTransaction() = runBlocking {
        val first = repository.ingest(payment) as AutoCaptureOutcome.Saved
        assertEquals(AutoCaptureOutcome.DuplicateSkipped, repository.ingest(sms))
        assertEquals(AutoCaptureOutcome.DuplicateSkipped, repository.ingest(bankApp))
        assertEquals(1L, ledger.writes)
        assertEquals(3, ledger.history.fingerprints.size)
        assertEquals(
            setOf(
                CaptureChannel.WECHAT_NOTIFICATION,
                CaptureChannel.BANK_SMS,
                CaptureChannel.BANK_APP_NOTIFICATION
            ),
            ledger.history.records[first.captureEventId]?.candidate?.mergedChannels
        )
        // 同通道另一笔真实消费仍独立入账。
        val secondWechat = payment.copy(stableEventKey = "notif-key-2")
        assertTrue(repository.ingest(secondWechat) is AutoCaptureOutcome.Saved)
        assertEquals(2L, ledger.writes)
    }

    @Test
    fun manualChangeBlocksMerchantAndUndoButStillConsumesFingerprint() = runBlocking {
        val saved = repository.ingest(sms) as AutoCaptureOutcome.Saved
        val current = requireNotNull(ledger.rows[saved.transactionId])
        ledger.rows[saved.transactionId] = current.copy(name = "手动")
        assertEquals(AutoCaptureOutcome.DuplicateSkipped, repository.ingest(payment))
        assertEquals(2, ledger.history.fingerprints.size)
        assertEquals(UndoCaptureResult.AlreadyEdited, repository.undoCaptured(saved.captureEventId))
        assertEquals("手动", ledger.rows[saved.transactionId]?.name)
    }

    @Test
    fun editTokenSurvivesRestartAndInvalidatesAfterLedgerReplacement() = runBlocking {
        val saved = repository.ingest(payment) as AutoCaptureOutcome.Saved
        assertNull(repository.resolveEditableTransaction(saved.captureEventId, "wrong-token"))
        assertEquals(
            saved.transactionId,
            repository.resolveEditableTransaction(saved.captureEventId, saved.editToken)
        )
        // 普通整本替换改变 recovery_key，即便未显式清库也会立即失效。
        ledger.currentEpoch = "ledger|r2"
        assertNull(repository.resolveEditableTransaction(saved.captureEventId, saved.editToken))
        assertEquals(
            UndoCaptureResult.AlreadyRemoved,
            repository.undoCaptured(saved.captureEventId)
        )
    }

    @Test
    fun twoPhaseReconcileRecoversCrashedPrimaryCommitWithoutDuplicate() = runBlocking {
        ledger.mapping = mapping
        ledger.failAfterInsert = true
        assertTrue(repository.ingest(payment) is AutoCaptureOutcome.Failed)
        val pending = ledger.history.records.values.single()
        assertEquals(CaptureState.PENDING_INSERT, pending.state)
        assertEquals("Shop", pending.savedName)
        assertEquals(2L, pending.savedCategoryId)
        assertEquals("shop", ledger.rows.values.single().normalizedName)
        ledger.mapping = null
        assertEquals(AutoCaptureOutcome.DuplicateSkipped, repository.ingest(payment))
        assertEquals(1L, ledger.writes)
        val recovered = ledger.history.records.values.single()
        assertEquals(CaptureState.COMMITTED, recovered.state)
        assertEquals("测试店", recovered.candidate.normalizedName)
        assertEquals(UndoCaptureResult.Undone, repository.undoCaptured(pending.eventId))
    }

    @Test
    fun editedPendingInsertIsNotClaimed() = runBlocking {
        ledger.failAfterInsert = true
        assertTrue(repository.ingest(payment) is AutoCaptureOutcome.Failed)
        val pending = ledger.history.records.values.single()
        val row = ledger.rows.values.single()
        ledger.rows[row.id] = row.copy(updatedAt = row.updatedAt + 1)
        assertEquals(UndoCaptureResult.AlreadyRemoved, repository.undoCaptured(pending.eventId))
        assertTrue(ledger.history.fingerprints.isEmpty())
        assertEquals(1, ledger.rows.size)
    }

    @Test
    fun mappedUpgradeRecoversTargetAndFingerprintAfterCommit() = runBlocking {
        ledger.mapping = mapping
        val first = repository.ingest(sms) as AutoCaptureOutcome.Saved
        ledger.failAfterUpgrade = true
        assertTrue(repository.ingest(payment) is AutoCaptureOutcome.Failed)
        val pending = ledger.history.records.values.single()
        assertEquals(CaptureState.PENDING_UPGRADE, pending.state)
        assertEquals(1L, pending.savedCategoryId)
        assertEquals(2L, pending.pendingUpgrade?.categoryId)
        ledger.mapping = null
        assertEquals(AutoCaptureOutcome.DuplicateSkipped, repository.ingest(payment))
        val recovered = ledger.history.records.values.single()
        assertEquals(CaptureState.COMMITTED, recovered.state)
        assertNull(recovered.pendingUpgrade)
        assertEquals("Shop", recovered.savedName)
        assertEquals("测试店", recovered.candidate.normalizedName)
        assertEquals("95555", recovered.candidate.senderKey)
        assertTrue(CaptureChannel.WECHAT_NOTIFICATION in recovered.candidate.mergedChannels)
        assertTrue(payment.stableEventKey in recovered.candidate.eventKeys)
        assertEquals(2, ledger.history.fingerprints.size)
        assertEquals(UndoCaptureResult.Undone, repository.undoCaptured(first.captureEventId))
    }

    @Test
    fun uncommittedUpgradeRestoresOriginalAndAllowsRetry() = runBlocking {
        ledger.mapping = mapping
        val first = repository.ingest(sms) as AutoCaptureOutcome.Saved
        val original = ledger.history.records.values.single()
        ledger.failBeforeUpgrade = true
        assertTrue(repository.ingest(payment) is AutoCaptureOutcome.Failed)
        repository.resolveEditableTransaction(first.captureEventId, first.editToken)
        assertEquals(original, ledger.history.records.values.single())
        assertEquals(1, ledger.history.fingerprints.size)
        ledger.failBeforeUpgrade = false
        val upgraded = repository.ingest(payment) as AutoCaptureOutcome.Saved
        assertEquals("Shop", upgraded.name)
        assertEquals(2L, ledger.rows.values.single().categoryId)
        assertEquals(UndoCaptureResult.Undone, repository.undoCaptured(first.captureEventId))
    }

    @Test
    fun disabledMappingRetainsNameAndCategoryEditBlocksUndo() = runBlocking {
        ledger.mapping = mapping
        ledger.category = ledger.category.copy(isEnabled = false)
        val saved = repository.ingest(payment) as AutoCaptureOutcome.Saved
        assertEquals("Shop", saved.name)
        val row = ledger.rows.values.single()
        assertEquals(1L, row.categoryId)
        ledger.rows[row.id] = row.copy(categoryId = 2)
        assertEquals(UndoCaptureResult.AlreadyEdited, repository.undoCaptured(saved.captureEventId))
    }

    @Test
    fun reversedConcurrentSignalsAndRedeliveryInsertOnce() = runBlocking {
        val outcomes = List(20) {
            val signal = if (it % 2 == 0) payment else sms
            async { repository.ingest(signal) }
        }.awaitAll()
        assertEquals(1L, ledger.writes)
        assertEquals(2, ledger.history.fingerprints.size)
        assertTrue(
            outcomes.all {
                it is AutoCaptureOutcome.Saved ||
                    it == AutoCaptureOutcome.DuplicateSkipped
            }
        )
    }

    @Test
    fun outsideMinuteWindowDoesNotMerge() = runBlocking {
        repository.ingest(sms)
        val second = repository.ingest(payment.copy(timestampMillis = payment.timestampMillis + 1))
        assertFalse((second as AutoCaptureOutcome.Saved).upgradedExisting)
        assertEquals(2L, ledger.writes)
    }

    @Test
    fun emptySourcesSpoofedCodeAndClosedChannelsAreIgnored() = runBlocking {
        val ignored = AutoCaptureOutcome.Ignored
        assertEquals(ignored, repository.ingest(sms.copy(sourceKey = "95588", bankCode = "CMB")))
        config = config.copy(selectedBankCodes = emptySet(), notificationListenerEnabled = false)
        assertEquals(ignored, repository.ingest(sms))
        assertEquals(ignored, repository.ingest(payment))
        config = config.copy(customSmsSenders = setOf("12345"))
        assertTrue(repository.ingest(sms.copy(sourceKey = "12345")) is AutoCaptureOutcome.Saved)
        config = config.copy(masterEnabled = false)
        assertEquals(ignored, repository.ingest(sms.copy(sourceKey = "12345")))
    }

    @Test
    fun smsNotificationChecksTitleAndSwitchesIndependentlyOfDirectSms() = runBlocking {
        val notice = sms.copy(
            channel = CaptureChannel.BANK_SMS_NOTIFICATION,
            sourceKey = "sms.app",
            title = "招商银行",
            stableEventKey = "message-1"
        )
        assertEquals(AutoCaptureOutcome.Ignored, repository.ingest(notice))
        config = config.copy(
            bankSmsEnabled = false,
            selectedBankCodes = emptySet(),
            bankSmsNotificationEnabled = true
        )
        val conflict = notice.copy(body = "【工商银行】${notice.body}")
        assertEquals(AutoCaptureOutcome.Ignored, repository.ingest(conflict))
        assertTrue(repository.ingest(notice) is AutoCaptureOutcome.Saved)
        val candidate = ledger.history.records.values.single().candidate
        assertEquals("CMB", candidate.bankCode)
        assertEquals("95555", candidate.senderKey)
        assertEquals(AutoCaptureOutcome.Ignored, repository.ingest(sms))
        config = config.copy(notificationListenerEnabled = false)
        assertEquals(AutoCaptureOutcome.Ignored, repository.ingest(notice))
    }

    @Test
    fun normalizedCustomSenderMergesBothSmsChannelsWithoutEnablingOtherBanks() = runBlocking {
        config = config.copy(
            bankSmsNotificationEnabled = true,
            customSmsSenders = setOf("+86 123-45")
        )
        val other = sms.copy(sourceKey = "+86 955-88", bankCode = "CMB")
        assertEquals(AutoCaptureOutcome.Ignored, repository.ingest(other))
        assertTrue(repository.ingest(sms.copy(sourceKey = "12 345")) is AutoCaptureOutcome.Saved)
        val notice = sms.copy(
            channel = CaptureChannel.BANK_SMS_NOTIFICATION,
            title = "12345",
            stableEventKey = "message-2"
        )
        assertEquals(AutoCaptureOutcome.DuplicateSkipped, repository.ingest(notice))
        val candidate = ledger.history.records.values.single().candidate
        assertNull(candidate.bankCode)
        assertEquals("12345", candidate.senderKey)
        assertEquals(2, candidate.mergedChannels.size)
    }

    @Test
    fun disabledWhileOpeningIsRecheckedBeforeWrite() = runBlocking {
        val changing = RoomAutoCaptureRepository({ config }, calendar) {
            config = config.copy(bankSmsEnabled = false)
            ledger
        }
        assertEquals(AutoCaptureOutcome.Ignored, changing.ingest(sms))
        assertEquals(0L, ledger.writes)
    }
}
