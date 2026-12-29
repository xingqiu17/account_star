package com.asterfall.accountbook.data.database

import com.asterfall.accountbook.data.database.entity.TransactionEntity
import com.asterfall.accountbook.data.storage.LedgerFault
import com.asterfall.accountbook.data.storage.LedgerProblem
import com.asterfall.accountbook.domain.model.AutoCaptureConfig
import com.asterfall.accountbook.domain.model.AutoCaptureOutcome
import com.asterfall.accountbook.domain.model.BillSyncProvider
import com.asterfall.accountbook.domain.model.BillSyncState
import com.asterfall.accountbook.domain.model.CaptureCatchUpCursor
import com.asterfall.accountbook.domain.model.CaptureChannel
import com.asterfall.accountbook.domain.model.CaptureMapping
import com.asterfall.accountbook.domain.model.CaptureSourceTransport
import com.asterfall.accountbook.domain.model.Category
import com.asterfall.accountbook.domain.model.ParsedCapture
import com.asterfall.accountbook.domain.model.RawCaptureSignal
import com.asterfall.accountbook.domain.model.TradeRefKind
import com.asterfall.accountbook.domain.model.TransactionType
import com.asterfall.accountbook.domain.model.UndoCaptureResult
import com.asterfall.accountbook.domain.result.AppError
import com.asterfall.accountbook.domain.rule.BillSyncPatrol
import com.asterfall.accountbook.domain.rule.CaptureCatchUpPolicy
import com.asterfall.accountbook.domain.rule.CaptureMappingRules
import com.asterfall.accountbook.domain.rule.CaptureMessageParser
import com.asterfall.accountbook.domain.rule.LedgerCalendar
import com.asterfall.accountbook.domain.rule.WeChatBillParser
import com.asterfall.accountbook.domain.rule.WeChatPageParser
import java.sql.DriverManager
import java.sql.ResultSet
import java.time.Clock
import java.time.Instant
import java.time.ZoneOffset
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.async
import kotlinx.coroutines.awaitAll
import kotlinx.coroutines.cancel
import kotlinx.coroutines.cancelAndJoin
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.launch
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.yield
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

internal class MemoryProgress : CaptureProgress {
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

internal class MemoryBills : BillSyncStorage {
    val states = mutableMapOf<BillSyncProvider, BillSyncState>()
    val keys = mutableMapOf<Pair<String, String>, CaptureState>()

    override fun load(epoch: String, provider: BillSyncProvider) =
        states[provider]?.takeIf { it.ledgerEpoch == epoch }

    override fun write(state: BillSyncState) {
        states[state.provider] = state
    }

    override fun contains(epoch: String, key: String) = epoch to key in keys
}

internal class MemoryHistory : CaptureHistory {
    override val bills = MemoryBills()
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

    override fun fingerprintEvent(epoch: String, entry: ParsedCapture) = fingerprints.find {
        val record = records[it.second] ?: return@find false
        val active = record.state == CaptureState.COMMITTED || record.state == CaptureState.UNDONE
        if (record.state == CaptureState.COMMITTED && entry.stableEventKey == null &&
            it.third != entry.timestampMillis
        ) {
            return@find false
        }
        record.epoch == epoch && it.first == entry.exactFingerprint && active &&
            entry.channel in record.candidate.mergedChannels &&
            fingerprintActive(
                it.third,
                entry.timestampMillis,
                record.candidate.capturedAt.takeIf { record.state == CaptureState.UNDONE },
                entry.stableEventKey in record.candidate.eventKeys,
                entry.channel
            )
    }?.second

    override fun candidates(epoch: String, entry: ParsedCapture, state: CaptureState) =
        records.values.filter {
            val page = entry.channel.transport == CaptureSourceTransport.ACCESSIBILITY &&
                entry.stableEventKey in it.candidate.eventKeys
            it.epoch == epoch && it.state == state &&
                it.candidate.type == entry.type && it.candidate.amountFen == entry.amountFen &&
                (page || it.candidate.capturedAt in captureWindow(entry.timestampMillis))
        }.sortedByDescending { it.candidate.capturedAt }

    override fun find(epoch: String, event: String, state: CaptureState) = records[event]?.takeIf {
        it.epoch == epoch && it.state == state
    }

    override fun save(
        record: CaptureRecord,
        fingerprint: CaptureFingerprint?,
        consumed: Consumption?,
        absorbed: CaptureRecord?
    ) {
        if (absorbed != null) {
            records.remove(absorbed.eventId)
            fingerprints.replaceAll {
                if (it.second == absorbed.eventId) it.copy(second = record.eventId) else it
            }
        }
        consumed?.let { progress.mark(record.epoch, it) }
        consumed?.claim?.let { progress.claims += record.epoch to it }
        records[record.eventId] = record
        if (consumed?.billProvider != null) {
            bills.keys[record.epoch to requireNotNull(consumed.hash)] = record.state
        }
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
        for (key in record.candidate.eventKeys.filter(::isSignalHash)) {
            bills.keys.replace(record.epoch to key, CaptureState.UNDONE)
            progress.mark(record.epoch, Consumption(key, null, now))
        }
    }
}

internal class MemoryLedger : CaptureLedger {
    var currentEpoch = "ledger|r1"
    val history = MemoryHistory()
    private val creationClock = CaptureCreationClock {
        history.records.values.maxOfOrNull { it.createdAt } ?: 0L
    }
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

    var onBillLock: suspend () -> Unit = {}

    override suspend fun <T> withBillLock(epoch: String, action: suspend CaptureLedger.() -> T): T {
        onBillLock()
        checkEpoch(currentEpoch, epoch)
        return action()
    }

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

    override suspend fun <T> local(
        expectedEpoch: String,
        action: suspend CaptureHistory.() -> T
    ): T {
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
        val created = creationClock.next(consumed.at)
        val record = entry.pendingRecord(epoch, created, target.name, target.categoryId)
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

    override suspend fun syncCopy(billEpoch: String?) {
        if (billEpoch != null) checkEpoch(currentEpoch, billEpoch)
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
    fun reusedNotificationIdDoesNotHideSecondPaymentAfterTwoMinutes() = runBlocking {
        val cursor = requireNotNull(repository.catchUpCursor())
        fun notice(delta: Long): RawCaptureSignal {
            val signal = payment.copy(timestampMillis = payment.timestampMillis + delta)
            return CaptureCatchUpPolicy.identifyNotification(signal, "same-id", false)
                .copy(catchUp = cursor)
        }
        for (delta in listOf(0L, 120_000L)) {
            assertTrue(repository.ingest(notice(delta)) is AutoCaptureOutcome.Saved)
            val resend = repository.ingest(notice(delta + 5000))
            assertEquals(AutoCaptureOutcome.DuplicateSkipped, resend)
            repeat(3) {
                val replay = delayed.ingestCatchUp(notice(delta), cursor.epoch)
                assertEquals(AutoCaptureOutcome.DuplicateSkipped, replay)
            }
        }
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
        val repost = notice.copy(catchUp = cursor)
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

class NotificationDeliveryTest {
    private val clock = Clock.fixed(Instant.parse("2026-12-19T00:00:00Z"), ZoneOffset.UTC)
    private val ledger = MemoryLedger()
    private val config = AutoCaptureConfig(
        masterEnabled = true,
        notificationListenerEnabled = true,
        bankAppNotificationEnabled = true,
        wechatNotificationEnabled = true
    )
    private val payment = RawCaptureSignal(
        CaptureChannel.WECHAT_NOTIFICATION,
        "com.tencent.mm",
        "微信支付",
        "你已向测试店付款￥7.50",
        clock.millis()
    )

    private fun atSecond(seconds: Long) = RoomAutoCaptureRepository(
        { config },
        LedgerCalendar(Clock.offset(clock, java.time.Duration.ofSeconds(seconds)))
    ) { ledger }

    @Test
    fun undoAt110DoesNotMoveOriginalDeliveryWindowToSwallowPaymentAt120() = runBlocking {
        val repository = atSecond(0)
        val cursor = requireNotNull(repository.catchUpCursor())
        fun notice(seconds: Long) = CaptureCatchUpPolicy.identifyNotification(
            payment.copy(timestampMillis = clock.millis() + seconds * 1000),
            "same-id",
            false
        )
        val saved = repository.ingest(notice(0)) as AutoCaptureOutcome.Saved
        assertEquals(UndoCaptureResult.Undone, atSecond(110).undoCaptured(saved.captureEventId))
        val latest = atSecond(120)
        val replay = latest.ingestCatchUp(notice(0).copy(catchUp = cursor), cursor.epoch)
        assertEquals(AutoCaptureOutcome.DuplicateSkipped, replay)
        assertTrue(ledger.rows.isEmpty())
        assertTrue(latest.ingest(notice(120)) is AutoCaptureOutcome.Saved)
        assertEquals(1, ledger.rows.size)
    }

    @Test
    fun v6CommittedOrderNoticeUpgradesItsDeliveryIdentity() = runBlocking {
        replayV6Order(false)
    }

    @Test
    fun v6UndoneOrderNoticeCannotReviveAfterUpgrade() = runBlocking {
        replayV6Order(true)
    }

    @Test
    fun v6FingerprintAloneCanIdentifyOrderWithinOriginalWindow() = runBlocking {
        replayV6Order(false, fingerprintOnly = true)
    }

    @Test
    fun migratedCommittedRefundMatchesTheBankByRefundNumber() = runBlocking {
        replayV6Refund(false)
    }

    @Test
    fun migratedUndoneRefundStaysUndoneWhenTheBankArrives() = runBlocking {
        replayV6Refund(true)
    }

    private suspend fun replayV6Refund(undone: Boolean) {
        val cursor = requireNotNull(atSecond(0).catchUpCursor())
        val raw = payment.copy(body = "退款到账7.50元，退款单号REFUND-A")
        loadV6Notice(
            raw,
            undone,
            "c5c5c8a629c68856c30eccad2aa82fa84fd63813dd33fa5e9b5e387881014a7a",
            "7fe740491ab01af94fcfa15bde489904f6d646f433dd933b0a5a3c8bc9ff6097"
        )
        assertFalse(ledger.history.records.values.single().candidate.isRefund)
        val notice = CaptureCatchUpPolicy.identifyNotification(raw, "same-id", false)
        val replay = atSecond(120).ingestCatchUp(notice.copy(catchUp = cursor), cursor.epoch)
        assertEquals(AutoCaptureOutcome.DuplicateSkipped, replay)
        val repaired = ledger.history.records.values.single().candidate
        assertEquals(TradeRefKind.REFUND_NO, repaired.tradeRefs.single().kind)
        assertTrue(notice.stableEventKey in repaired.eventKeys)
        val bank = raw.copy(
            channel = CaptureChannel.BANK_APP_NOTIFICATION,
            sourceKey = "cmb.pb",
            title = "招商银行",
            timestampMillis = clock.millis() + 1000
        )
        val result = atSecond(121).ingest(bank)
        assertEquals(if (undone) 0 else 1, ledger.rows.size)
        assertEquals(AutoCaptureOutcome.DuplicateSkipped, result)
        assertTrue(repaired.isRefund)
    }

    @Test
    fun migratedUndoAt110AllowsNewPaymentAt120ButRejectsOriginalDelivery() = runBlocking {
        val cursor = requireNotNull(atSecond(0).catchUpCursor())
        loadV6Notice(
            payment,
            true,
            "8779e5e645d2d949ff24ccc78ab5fb55bca95ccbd0b4a9b66a96f61054bdbb9f",
            "cd61f43574937434a71de9f208bac27026b54da9292bafab86ba6cd7b59dd688"
        )
        val latest = atSecond(120)
        val next = payment.copy(timestampMillis = clock.millis() + 120_000)
        val saved = latest.ingest(CaptureCatchUpPolicy.identifyNotification(next, "same-id", false))
        assertTrue(saved is AutoCaptureOutcome.Saved)
        val original = CaptureCatchUpPolicy.identifyNotification(payment, "same-id", false)
        val replay = latest.ingestCatchUp(original.copy(catchUp = cursor), cursor.epoch)
        assertEquals(AutoCaptureOutcome.DuplicateSkipped, replay)
        assertEquals(AutoCaptureOutcome.DuplicateSkipped, latest.ingest(original))
        assertEquals(1, ledger.rows.size)
        val originalStamp = ledger.history.fingerprints.single { it.second == "old" }.third
        assertEquals(clock.millis(), originalStamp)
    }

    // 固定 v6 无时间通知键和无交易号后缀的指纹，不调用新版摘要生成器。
    private fun loadV6Notice(
        raw: RawCaptureSignal,
        undone: Boolean,
        key: String,
        fingerprint: String,
        fingerprintOnly: Boolean = false
    ) {
        val state = if (undone) CaptureState.UNDONE else CaptureState.COMMITTED
        val at = clock.millis()
        val seen = if (undone) at + 110_000 else at
        val storedKey = if (fingerprintOnly) "" else key
        DriverManager.getConnection("jdbc:sqlite::memory:").use { db ->
            db.createStatement().use { sql ->
                sql.execute(
                    "CREATE TABLE capture_records(event_id,state,stable_event_keys,captured_at)"
                )
                sql.execute("CREATE TABLE capture_watermark(id)")
                sql.execute("CREATE TABLE capture_fingerprints(event_id,fingerprint,captured_at)")
                sql.execute("CREATE TABLE capture_seen(signal_hash,seen_at)")
                sql.execute("INSERT INTO capture_records VALUES('old','$state','$storedKey',$at)")
                sql.execute("INSERT INTO capture_fingerprints VALUES('old','$fingerprint',$seen)")
                if (!fingerprintOnly) sql.execute("INSERT INTO capture_seen VALUES('$key',$seen)")
                CaptureStoreV7.migrateFromV6 { sql.execute(it) }
                CaptureStoreV8.migrateFromV7 { sql.execute(it) }
                val query = "SELECT r.*,f.fingerprint,f.captured_at AS stamp,s.seen_at " +
                    "FROM capture_records r JOIN capture_fingerprints f USING(event_id) " +
                    "LEFT JOIN capture_seen s ON s.signal_hash=r.stable_event_keys"
                sql.executeQuery(query).use { restoreOrder(it, raw) }
            }
        }
    }

    private fun restoreOrder(row: ResultSet, raw: RawCaptureSignal) {
        assertTrue(row.next())
        val epoch = ledger.currentEpoch
        val parser = CaptureMessageParser(LedgerCalendar(clock))
        val entry = requireNotNull(parser.parse(raw)).copy(
            stableEventKey = row.getString("stable_event_keys").ifBlank { null },
            exactFingerprint = row.getString("fingerprint"),
            timestampMillis = row.getLong("captured_at"),
            tradeRefs = StoredTradeRefs.decode(row.getString("trade_ref_hash"), null),
            isRefund = row.getInt("is_refund") != 0
        )
        val snapshot = entry.pendingRecord(epoch, clock.millis(), entry.name, 1)
        val record = snapshot.copy(
            candidate = snapshot.candidate.copy(captureEventId = row.getString("event_id")),
            transactionId = ++ledger.writes,
            state = CaptureState.valueOf(row.getString("state"))
        )
        if (record.state == CaptureState.COMMITTED) ledger.rows[1] = record.transaction()
        val consumed = Consumption(entry.stableEventKey, null, row.getLong("seen_at"))
        val stamp = CaptureFingerprint(entry.exactFingerprint, row.getLong("stamp"))
        ledger.history.save(record, stamp, consumed)
    }

    private suspend fun replayV6Order(undone: Boolean, fingerprintOnly: Boolean = false) {
        val cursor = requireNotNull(atSecond(0).catchUpCursor())
        val raw = payment.copy(body = "你已向测试店付款￥7.50，订单号ORDER-A")
        loadV6Notice(
            raw,
            undone,
            "05bb49b0d7b08375228f74b46f5d7d56aa543c0bbf54cf8a9e19005ac07c8e42",
            "6891a19cd736060388a3ae6d56153b707efcbc83e035a6c4b0eb00e0b3615b6c",
            fingerprintOnly
        )
        val signal = CaptureCatchUpPolicy.identifyNotification(raw, "same-id", false)
        val upgraded = atSecond(120)
        val replay = upgraded.ingestCatchUp(signal.copy(catchUp = cursor), cursor.epoch)
        assertEquals(AutoCaptureOutcome.DuplicateSkipped, replay)
        assertEquals(if (undone) 0 else 1, ledger.rows.size)
        val newKey = requireNotNull(signal.stableEventKey)
        assertTrue(cursor.epoch to newKey in ledger.history.progress.hashes)
        assertTrue(newKey in ledger.history.records.values.single().candidate.eventKeys)
        val reused = raw.copy(timestampMillis = clock.millis() + 120_000)
        val next = CaptureCatchUpPolicy.identifyNotification(reused, "same-id", false)
        assertTrue(upgraded.ingest(next) is AutoCaptureOutcome.Saved)
        assertEquals(if (undone) 1 else 2, ledger.rows.size)
    }
}

private const val ALIPAY_PACKAGE = "com.eg.android.AlipayGphone"

internal abstract class PaymentFixture {
    protected val clock = Clock.fixed(Instant.parse("2026-12-19T00:00:00Z"), ZoneOffset.UTC)
    protected val calendar = LedgerCalendar(clock)
    protected val ledger = MemoryLedger()
    protected var config = AutoCaptureConfig(
        masterEnabled = true,
        bankSmsEnabled = true,
        selectedBankCodes = setOf("CMB"),
        notificationListenerEnabled = true,
        bankAppNotificationEnabled = true,
        wechatNotificationEnabled = true,
        accessibilityEnabled = true,
        wechatAccessibilityEnabled = true
    )
    protected val repository = RoomAutoCaptureRepository({ config }, calendar) { ledger }

    protected fun page(id: String): RawCaptureSignal =
        result("a", "支付成功", "7.50元", "商户：测试店", "交易号：$id").copy(stableEventKey = "page-$id")

    protected fun fiveSources(): List<RawCaptureSignal> {
        val proxy = RawCaptureSignal(
            CaptureChannel.BANK_SMS,
            "95555",
            "",
            "支出7.50元，交易对方：财付通",
            clock.millis(),
            "sms"
        )
        val bankApp = proxy.copy(
            channel = CaptureChannel.BANK_APP_NOTIFICATION,
            sourceKey = "cmb.pb",
            stableEventKey = "bank"
        )
        val wechat = proxy.copy(
            stableEventKey = "notification",
            timestampMillis = clock.millis() + 60000,
            channel = CaptureChannel.WECHAT_NOTIFICATION,
            sourceKey = "com.tencent.mm",
            title = "微信支付",
            body = "支付成功7.50元，交易号：TEST01"
        )
        return listOf(
            page("TEST01"),
            wechat,
            proxy,
            bankApp,
            proxy.copy(
                channel = CaptureChannel.BANK_SMS_NOTIFICATION,
                title = "招商银行",
                stableEventKey = "msg"
            )
        )
    }

    protected fun result(key: String, vararg lines: String, delta: Long = 0): RawCaptureSignal {
        val (refs, nodes) = lines.partition { "号" in it }
        val page = requireNotNull(WeChatPageParser().onPage(nodes + "完成", clock.millis() + delta))
        val capture = requireNotNull(page.structured)
        // 补全帧的强标识复用通知解析器生成，与银行侧摘要保持一致。
        val notice = page.copy(
            channel = CaptureChannel.WECHAT_NOTIFICATION,
            title = "微信支付",
            body = "支付成功7.50元，" + refs.joinToString("，"),
            structured = null
        )
        val evidence = requireNotNull(CaptureMessageParser(calendar).parse(notice)).tradeRefs
        return page.copy(
            stableEventKey = key.repeat(64),
            receivedAtMillis = null,
            structured = capture.copy(tradeRefs = evidence)
        )
    }

    protected fun unnamed() = result("a", "支付成功", "7.50元")
    protected fun named() = result("a", "支付成功", "7.50元", "商户：测试店", delta = 1000)

    protected fun namedSources() = fiveSources().map {
        when (it.channel) {
            CaptureChannel.WECHAT_ACCESSIBILITY_PAGE -> it
            CaptureChannel.WECHAT_NOTIFICATION -> it.copy(body = "支付成功7.50元，商户：测试店")
            else -> it.copy(body = "支出7.50元，交易对方：测试店")
        }
    }
}

internal class AlipayPageRepositoryTest : PaymentFixture() {
    private val notice = RawCaptureSignal(
        CaptureChannel.ALIPAY_NOTIFICATION,
        ALIPAY_PACKAGE,
        "交易提醒",
        "你有一笔1.00元的支出，点此查看详情。",
        clock.millis(),
        "notice"
    )
    private val transfer = notice.copy(
        channel = CaptureChannel.ALIPAY_ACCESSIBILITY_V2,
        title = "",
        body = "",
        stableEventKey = "a".repeat(64),
        structured = requireNotNull(named().structured).copy(
            amountFen = 100,
            merchantName = "测试收款方"
        )
    )

    init {
        config = config.copy(alipayNotificationEnabled = true, alipayAccessibilityEnabled = true)
    }

    @Test
    fun cancellationDuringLastConfigReadPreventsCommit() = runBlocking {
        var reads = 0
        val repo = RoomAutoCaptureRepository({
            if (++reads == 2) currentCoroutineContext().cancel()
            config
        }, calendar) { ledger }
        launch { repo.ingest(transfer) }.join()
        assertEquals(2, reads)
        assertTrue(ledger.rows.isEmpty())
        assertTrue(ledger.history.records.isEmpty())
    }

    @Test
    fun notificationAndResultMergeInEitherOrder() = runBlocking {
        for (pair in listOf(notice to transfer, transfer to notice)) {
            val memory = MemoryLedger()
            val repo = RoomAutoCaptureRepository({ config }, calendar) { memory }
            assertTrue(repo.ingest(pair.first) is AutoCaptureOutcome.Saved)
            repo.ingest(pair.second.copy(timestampMillis = clock.millis() + 60_000))
            assertEquals("测试收款方", memory.rows.values.single().name)
        }
    }

    @Test
    fun latePageEnrichmentProtectsEditsAndUndo() = runBlocking {
        val plain = transfer.copy(
            structured = requireNotNull(transfer.structured).copy(merchantName = null)
        )
        for (action in listOf("upgrade", "edit", "undo")) {
            val memory = MemoryLedger()
            val repo = RoomAutoCaptureRepository({ config }, calendar) { memory }
            val saved = repo.ingest(plain) as AutoCaptureOutcome.Saved
            val row = memory.rows.values.single()
            if (action == "edit") memory.rows[row.id] = row.copy(name = "手动编辑")
            if (action == "undo") {
                assertEquals(UndoCaptureResult.Undone, repo.undoCaptured(saved.captureEventId))
            }
            repo.ingest(transfer.copy(timestampMillis = clock.millis() + 180_000))
            when (action) {
                "upgrade" -> assertEquals("测试收款方", memory.rows.values.single().name)
                "edit" -> assertEquals("手动编辑", memory.rows.values.single().name)
                "undo" -> assertTrue(memory.rows.isEmpty())
            }
        }
    }
}

internal class PaymentPageRepositoryTest : PaymentFixture() {
    @Test
    fun samePageUpgradesTheSavedRowAndRerunsMapping() = runBlocking {
        ledger.mapping = CaptureMapping(1, TransactionType.EXPENSE, "测试店", "测试店", "Shop", 2)
        val first = repository.ingest(unnamed()) as AutoCaptureOutcome.Saved
        val updated = repository.ingest(named()) as AutoCaptureOutcome.Saved
        assertTrue(updated.upgradedExisting)
        assertEquals(first.transactionId, updated.transactionId)
        assertEquals("Shop", ledger.rows.values.single().name)
        assertEquals(2L, ledger.rows.values.single().categoryId)
        assertEquals(AutoCaptureOutcome.DuplicateSkipped, repository.ingest(named()))
        assertEquals(1L, ledger.writes)
    }

    @Test
    fun samePageCannotResurrectUndoneOrOverwriteEditedPayment() = runBlocking {
        val first = repository.ingest(unnamed()) as AutoCaptureOutcome.Saved
        assertEquals(UndoCaptureResult.Undone, repository.undoCaptured(first.captureEventId))
        assertEquals(AutoCaptureOutcome.DuplicateSkipped, repository.ingest(named()))
        assertEquals(CaptureState.UNDONE, ledger.history.records.values.single().state)
        assertEquals(2, ledger.history.fingerprints.size)
        assertTrue(ledger.rows.isEmpty())
        val newKey = "b".repeat(64)
        val second = unnamed().copy(stableEventKey = newKey)
        repository.ingest(second) as AutoCaptureOutcome.Saved
        val row = ledger.rows.values.single()
        ledger.rows[row.id] = row.copy(name = "手动编辑")
        val edited = repository.ingest(named().copy(stableEventKey = newKey))
        assertEquals(AutoCaptureOutcome.DuplicateSkipped, edited)
        assertEquals("手动编辑", ledger.rows.values.single().name)
    }

    @Test
    fun lateReferenceKeepsMappedPageInsteadOfUnnamedBank() = runBlocking {
        verifyUnnamedBankBridge(named())
    }

    @Test
    fun lateReferenceAndMerchantMapTwoUnnamedRecordsOnce() = runBlocking {
        verifyUnnamedBankBridge(unnamed())
    }

    @Test
    fun editedUnnamedBankTakesPriorityOverMappedPage() = runBlocking {
        ledger.mapping = CaptureMapping(1, TransactionType.EXPENSE, "测试店", "测试店", "Shop", 2)
        repository.ingest(named()) as AutoCaptureOutcome.Saved
        val bank = fiveSources()[3].copy(body = "支出7.50元，交易号TRADE-A")
        val saved = repository.ingest(bank) as AutoCaptureOutcome.Saved
        val edited = ledger.rows.getValue(saved.transactionId).copy(name = "手动名称")
        ledger.rows[edited.id] = edited
        val complete = result("a", "支付成功", "7.50元", "商户：测试店", "交易号TRADE-A", delta = 3000)
        assertEquals(AutoCaptureOutcome.DuplicateSkipped, repository.ingest(complete))
        assertEquals(edited, ledger.rows.values.single())
        assertEquals(saved.captureEventId, ledger.history.records.keys.single())
    }

    private suspend fun verifyUnnamedBankBridge(page: RawCaptureSignal) {
        ledger.mapping = CaptureMapping(1, TransactionType.EXPENSE, "测试店", "测试店", "Shop", 2)
        val first = repository.ingest(page) as AutoCaptureOutcome.Saved
        val named = page.structured?.merchantName != null
        if (named) assertEquals("Shop", ledger.rows.values.single().name)
        val bank = fiveSources()[3].copy(
            body = "支出7.50元，交易号TRADE-A",
            timestampMillis = clock.millis() + 2000
        )
        repository.ingest(bank) as AutoCaptureOutcome.Saved
        assertEquals(2, ledger.rows.size)
        val complete = result("a", "支付成功", "7.50元", "商户：测试店", "交易号TRADE-A", delta = 3000)
        repository.ingest(complete)
        val row = ledger.rows.values.single()
        assertEquals("Shop", row.name)
        assertEquals(2L, row.categoryId)
        if (named) assertEquals(first.transactionId, row.id)
        val survivor = ledger.history.records.values.single()
        assertEquals(row.id, survivor.transactionId)
        assertTrue(survivor.candidate.hasMerchantName)
        assertEquals(setOf(page.channel, bank.channel), survivor.candidate.mergedChannels)
        assertEquals(setOf(page.stableEventKey, bank.stableEventKey), survivor.candidate.eventKeys)
        assertEquals(complete.structured?.tradeRefs, survivor.candidate.tradeRefs)
        assertEquals(3, ledger.history.fingerprints.count { it.second == survivor.eventId })
        assertEquals(AutoCaptureOutcome.DuplicateSkipped, repository.ingest(complete))
        assertEquals(1, ledger.rows.size)
    }

    @Test
    fun lateReferenceConsolidatesPageAndBankAndProtectsManualEdits() = runBlocking {
        for (edited in listOf(emptySet(), setOf(1L), setOf(2L), setOf(1L, 2L))) {
            verifyBridge(edited, false)
        }
    }

    @Test
    fun lateReferenceAfterRefreshStillChecksOriginalTransactionWindow() = runBlocking {
        verifyBridge(emptySet(), false, 70_000)
        verifyBridge(emptySet(), true, 70_000)
    }

    @Test
    fun lateReferenceToUndoneBankRemovesOnlyUntouchedPage() = runBlocking {
        verifyBridge(emptySet(), true)
        verifyBridge(setOf(1L), true)
    }

    private suspend fun verifyBridge(edited: Set<Long>, undoBank: Boolean, delay: Long = 1000) {
        val memory = MemoryLedger()
        val repo = RoomAutoCaptureRepository({ config }, calendar) { memory }
        val bank = fiveSources()[3].copy(body = "支出7.50元，交易对方：测试店，交易号TRADE-A")
        val complete = result("a", "支付成功", "7.50元", "商户：测试店", "交易号TRADE-A", delta = delay)
        repo.ingest(unnamed()) as AutoCaptureOutcome.Saved
        val saved = repo.ingest(bank) as AutoCaptureOutcome.Saved
        assertEquals(2, memory.rows.size)
        for (id in edited) memory.rows[id] = memory.rows.getValue(id).copy(name = "手动$id")
        if (undoBank) {
            assertEquals(UndoCaptureResult.Undone, repo.undoCaptured(saved.captureEventId))
        }
        repeat(2) { assertEquals(AutoCaptureOutcome.DuplicateSkipped, repo.ingest(complete)) }
        val expected = if (edited.isEmpty() && !undoBank) setOf(2L) else edited
        assertEquals(expected, memory.rows.keys)
        for (id in edited) assertEquals("手动$id", memory.rows.getValue(id).name)
        if (edited.isEmpty() || (!undoBank && edited.size == 1)) {
            val survivor = memory.history.records.values.single()
            assertEquals(undoBank, survivor.state == CaptureState.UNDONE)
            assertTrue(unnamed().stableEventKey in survivor.candidate.eventKeys)
            assertTrue(bank.stableEventKey in survivor.candidate.eventKeys)
            assertEquals(2, survivor.candidate.mergedChannels.size)
            assertEquals(3, memory.history.fingerprints.count { it.second == survivor.eventId })
        }
    }

    @Test
    fun lateSamePageEvidenceUpgradesOnlyItsOriginalEvenOutsideTheMinute() = runBlocking {
        val first = repository.ingest(unnamed()) as AutoCaptureOutcome.Saved
        val second = result("b", "支付成功", "7.50元", delta = 65_000)
        assertTrue(repository.ingest(second) is AutoCaptureOutcome.Saved)
        val late = result("a", "支付成功", "7.50元", "商户：测试店", "订单号ORDER-A", delta = 70_000)
        val updated = repository.ingest(late) as AutoCaptureOutcome.Saved
        assertEquals(first.transactionId, updated.transactionId)
        assertEquals(2L, ledger.writes)
        val original = ledger.history.records.getValue(first.captureEventId)
        assertEquals(late.structured?.tradeRefs, original.candidate.tradeRefs)
    }

    @Test
    fun consecutiveReceiptPagesWithoutReferencesAreIndependent() = runBlocking {
        for (delta in listOf(1000L, 61_000L)) {
            val memory = MemoryLedger()
            val repo = RoomAutoCaptureRepository({ config }, calendar) { memory }
            val first = result("a", "收款成功", "7.50元")
            assertTrue(repo.ingest(first) is AutoCaptureOutcome.Saved)
            val redraw = first.copy(timestampMillis = clock.millis() + delta)
            assertEquals(AutoCaptureOutcome.DuplicateSkipped, repo.ingest(redraw))
            val second = redraw.copy(stableEventKey = "b".repeat(64))
            assertTrue(repo.ingest(second) is AutoCaptureOutcome.Saved)
            assertEquals(2, memory.rows.size)
        }
    }

    @Test
    fun proxyTradeNumberNeverOverwritesPageOrder() = runBlocking {
        val first = result("a", "支付成功", "7.50元", "商户：测试店", "订单号ORDER-A")
        val bank = fiveSources()[3].copy(body = "支出7.50元，交易对方：财付通，交易号TRADE-B")
        val other = fiveSources()[1].copy(body = "支付成功7.50元，商户：测试店，订单号ORDER-C")
        assertTrue(repository.ingest(first) is AutoCaptureOutcome.Saved)
        assertEquals(AutoCaptureOutcome.DuplicateSkipped, repository.ingest(bank))
        val restarted = RoomAutoCaptureRepository({ config }, calendar) { ledger }
        assertTrue(restarted.ingest(other) is AutoCaptureOutcome.Saved)
        assertEquals(2, ledger.rows.size)
    }

    @Test
    fun upgradeRecoveryAndUndoKeepBothOrderAndBankTrade() = runBlocking {
        val bank = fiveSources()[3].copy(body = "支出7.50元，交易对方：财付通，交易号TRADE-B")
        val saved = repository.ingest(bank) as AutoCaptureOutcome.Saved
        val first = result("a", "支付成功", "7.50元", "商户：测试店", "订单号ORDER-A")
        ledger.failAfterUpgrade = true
        assertTrue(repository.ingest(first) is AutoCaptureOutcome.Failed)
        ledger.failAfterUpgrade = false
        val restarted = RoomAutoCaptureRepository({ config }, calendar) { ledger }
        assertEquals(AutoCaptureOutcome.DuplicateSkipped, restarted.ingest(first))
        val refs = ledger.history.records.values.single().candidate.tradeRefs
        val kinds = refs.map { it.kind }.toSet()
        assertEquals(setOf(TradeRefKind.ORDER_NO, TradeRefKind.TRADE_NO), kinds)
        assertEquals(UndoCaptureResult.Undone, restarted.undoCaptured(saved.captureEventId))
        val same = fiveSources()[1].copy(body = "支付成功7.50元，商户：测试店，订单号ORDER-A")
        assertEquals(AutoCaptureOutcome.DuplicateSkipped, restarted.ingest(same))
        val undone = ledger.history.records.values.single()
        assertEquals(CaptureState.UNDONE, undone.state)
        assertEquals(refs, undone.candidate.tradeRefs)
        val other = same.copy(stableEventKey = "second", body = "支付成功7.50元，商户：测试店，订单号ORDER-C")
        assertTrue(restarted.ingest(other) is AutoCaptureOutcome.Saved)
        assertEquals(1, ledger.rows.size)
    }

    @Test
    fun receiptWithMatchingPayerAndOrderMergesAcrossPageAndNotification() = runBlocking {
        val first = result("a", "收款成功", "7.50元", "付款方：测试甲", "订单号ORDER-A")
        val notice = fiveSources()[1].copy(body = "收款到账7.50元，付款方：测试甲，订单号ORDER-A")
        assertTrue(repository.ingest(first) is AutoCaptureOutcome.Saved)
        assertEquals(AutoCaptureOutcome.DuplicateSkipped, repository.ingest(notice))
        assertEquals("测试甲", ledger.rows.values.single().name)
    }

    @Test
    fun partialRefundsNeedTheirOwnRefundNumber() = runBlocking {
        fun refund(key: String, ref: String) = result(
            key,
            "退款成功",
            "7.50元",
            "原交易号TRADE-A",
            ref
        )
        for (id in listOf("a", "b")) {
            assertTrue(repository.ingest(refund(id, "")) is AutoCaptureOutcome.Saved)
        }
        assertEquals(2, ledger.rows.size)
        val first = refund("c", "退款单号REFUND-C")
        assertTrue(repository.ingest(first) is AutoCaptureOutcome.Saved)
        val again = refund("d", "退款单号REFUND-C")
        assertEquals(AutoCaptureOutcome.DuplicateSkipped, repository.ingest(again))
        val notice = fiveSources()[1].copy(body = "退款成功7.50元，退款单号REFUND-C")
        assertEquals(AutoCaptureOutcome.DuplicateSkipped, repository.ingest(notice))
        assertEquals(3, ledger.rows.size)
    }

    @Test
    fun identicalRefundNoticesCannotRelyOnOriginalReferenceOrRepostFingerprint() = runBlocking {
        config = config.copy(alipayNotificationEnabled = true)
        val notice = fiveSources()[1].copy(
            channel = CaptureChannel.ALIPAY_NOTIFICATION,
            sourceKey = ALIPAY_PACKAGE,
            title = "支付宝",
            body = "退款到账7.50元，原交易号TRADE-A"
        )
        for (delta in listOf(0L, 1000L)) {
            val next = notice.copy(timestampMillis = clock.millis() + delta)
            val signal = CaptureCatchUpPolicy.identifyNotification(next, "same-id", false)
            assertTrue(repository.ingest(signal) is AutoCaptureOutcome.Saved)
            assertEquals(AutoCaptureOutcome.DuplicateSkipped, repository.ingest(signal))
        }
        assertEquals(2, ledger.rows.size)
    }

    @Test
    fun currentRefundTradeAndOrderNumbersMergeAcrossPageAndNotice() = runBlocking {
        for (label in listOf("退款交易号", "退款订单号")) {
            val memory = MemoryLedger()
            val repo = RoomAutoCaptureRepository({ config }, calendar) { memory }
            val page = result("a", "退款到账", "7.50元", "${label}ABC123")
            val notice = fiveSources()[1].copy(body = "退款到账7.50元，${label}ABC123")
            assertTrue(repo.ingest(page) is AutoCaptureOutcome.Saved)
            assertEquals(AutoCaptureOutcome.DuplicateSkipped, repo.ingest(notice))
            assertEquals(1, memory.rows.size)
        }
    }

    @Test
    fun consecutiveRefundSmsEachPairExactlyOnceAcrossBothTransports() = runBlocking {
        config = config.copy(bankSmsNotificationEnabled = true)
        val body = "退款到账7.50元，交易对方：测试店"
        for (index in 1..2) {
            val time = clock.millis() + index * 1000L
            val sms = fiveSources()[2].copy(
                body = body,
                timestampMillis = time,
                stableEventKey = CaptureCatchUpPolicy.smsEventKey("95555", time, body)
            )
            val notice = CaptureCatchUpPolicy.identifyNotification(
                sms.copy(channel = CaptureChannel.BANK_SMS_NOTIFICATION, title = "95555"),
                "same-id",
                false
            )
            assertTrue(repository.ingest(sms) is AutoCaptureOutcome.Saved)
            assertEquals(AutoCaptureOutcome.DuplicateSkipped, repository.ingest(notice))
            assertEquals(index, ledger.rows.size)
        }
    }

    @Test
    fun twoNamedSmsPairsKeepTwoPurchases() = runBlocking {
        config = config.copy(bankSmsNotificationEnabled = true)
        val sources = namedSources()
        for (index in 1..2) {
            for (source in listOf(sources[2], sources[4])) {
                repository.ingest(
                    source.copy(
                        timestampMillis = clock.millis() + index * 1000,
                        stableEventKey = "${source.channel}-$index"
                    )
                )
            }
            assertEquals(index, ledger.rows.size)
        }
    }
}

internal class BillSyncRepositoryTest : PaymentFixture() {
    @Test
    fun wechatSixSourcesInEveryOrderCompleteMerchantAndMappingOnce() = runBlocking {
        for (sources in listOf(fiveSources(), namedSources())) {
            verifyPermutations(listOf(bill()) + sources)
        }
    }

    @Test
    fun alipayFiveSourcesInEveryOrderCompleteMerchantAndMappingOnce() = runBlocking {
        for (sources in listOf(fiveSources(), namedSources())) {
            verifyPermutations(
                sources.map {
                    when (it.channel) {
                        CaptureChannel.WECHAT_ACCESSIBILITY_PAGE -> bill(BillSyncProvider.ALIPAY)

                        CaptureChannel.WECHAT_NOTIFICATION -> it.copy(
                            channel = CaptureChannel.ALIPAY_NOTIFICATION,
                            sourceKey = ALIPAY_PACKAGE,
                            title = "支付宝"
                        )

                        else -> it.copy(body = it.body.replace("财付通", "支付宝"))
                    }
                }
            )
        }
    }

    private fun bill(provider: BillSyncProvider = BillSyncProvider.WECHAT) = page("TEST01").copy(
        channel = provider.channel,
        sourceKey = provider.name,
        stableEventKey = "f".repeat(64),
        structured = named().structured
    )

    @Test
    fun disabledAlipayRejectsNewSignalsAndRecoversAllThreePendingStates() = runBlocking {
        val retired = CaptureChannel.ALIPAY_ACCESSIBILITY_V2
        val raw = named().copy(channel = retired, sourceKey = ALIPAY_PACKAGE)
        assertEquals(AutoCaptureOutcome.Ignored, repository.ingest(raw))
        val parser = CaptureMessageParser(calendar)
        val entry = requireNotNull(parser.parse(unnamed())).copy(channel = retired)
        val now = clock.millis()
        val pending = entry.pendingRecord(ledger.currentEpoch, now, entry.name, 1)
        ledger.history.save(pending, entry.fingerprint())
        ledger.rows[1] = pending.transaction().copy(id = 1)
        suspend fun resolve() =
            repository.resolveEditableTransaction(pending.eventId, pending.editToken)
        assertEquals(1L, resolve())
        val original = ledger.history.records.getValue(pending.eventId)
        val named = requireNotNull(parser.parse(named())).copy(channel = retired)
        val upgrading = original.prepareUpgrade(named, now + 1, named.name, 1)
        ledger.history.save(upgrading)
        ledger.rows[1] = upgrading.upgraded().transaction()
        assertEquals(1L, resolve())
        val upgraded = ledger.history.records.getValue(pending.eventId)
        assertEquals(named.name, upgraded.savedName)
        assertEquals(2, ledger.history.fingerprints.size)
        ledger.history.save(upgraded.copy(state = CaptureState.PENDING_UNDO))
        assertEquals(1L, resolve())
        assertEquals(UndoCaptureResult.Undone, repository.undoCaptured(pending.eventId))
        assertNull(resolve())
        assertTrue(ledger.rows.isEmpty())
    }

    @Test
    fun wechatPageChecksBothBoundariesAndRequiresLiveStructuredSignal() = runBlocking {
        val page = named()
        config = config.copy(sourceSince = mapOf(page.channel to page.timestampMillis))
        val stale = page.copy(receivedAtMillis = page.timestampMillis - 1)
        assertEquals(AutoCaptureOutcome.Ignored, repository.ingest(stale))
        val cursor = requireNotNull(repository.catchUpCursor())
        assertEquals(AutoCaptureOutcome.Ignored, repository.ingest(page.copy(catchUp = cursor)))
        assertEquals(AutoCaptureOutcome.Ignored, repository.ingest(page.copy(structured = null)))
        ledger.history.progress.replacement = page.timestampMillis + 1
        assertEquals(AutoCaptureOutcome.Ignored, repository.ingest(page))
        val fresh = page.copy(receivedAtMillis = page.timestampMillis + 1)
        assertTrue(repository.ingest(fresh) is AutoCaptureOutcome.Saved)
    }

    @Test
    fun onlyFirstDefaultStartUsesBeijingMidnightAndReplacement() = runBlocking {
        val provider = BillSyncProvider.WECHAT
        val midnight = Instant.parse("2026-12-18T16:00:00Z").toEpochMilli()
        assertEquals(midnight, repository.beginBillSync(provider)?.historyStartAt)
        ledger.history.progress.replacement = midnight + 1
        assertEquals(midnight + 1, repository.beginBillSync(provider)?.historyStartAt)
        val month = Instant.parse("2026-11-30T16:00:00Z").toEpochMilli()
        val session = requireNotNull(repository.beginBillSync(provider, month))
        assertEquals(month, session.historyStartAt)
        val state = BillSyncState(provider, ledger.currentEpoch, month, clock.millis(), emptyList())
        assertTrue(repository.commitBillSyncState(state, session))
        assertEquals(month, repository.beginBillSync(provider)?.historyStartAt)
    }

    @Test
    fun billSyncBindsProviderAndRechecksTheMoving35DayBoundary() = runBlocking {
        val provider = BillSyncProvider.WECHAT
        val session = requireNotNull(repository.beginBillSync(provider, 0, deepSync = true))
        val start = clock.millis() - 35 * 86_400_000L
        assertEquals(0L, session.historyStartAt)
        assertTrue(session.deepSync)
        val oldest = bill().copy(timestampMillis = start)
        val ignored = AutoCaptureOutcome.Ignored
        assertEquals(ignored, repository.ingest(oldest))
        assertEquals(ignored, repository.ingest(bill(BillSyncProvider.ALIPAY)))
        assertEquals(ignored, repository.ingestBillSync(bill(BillSyncProvider.ALIPAY), session))
        val shorter = session.copy(historyStartAt = start + 1)
        assertEquals(ignored, repository.ingestBillSync(oldest, shorter))
        val later = LedgerCalendar(Clock.offset(clock, java.time.Duration.ofMillis(1)))
        val delayed = RoomAutoCaptureRepository({ config }, later) { ledger }
        assertEquals(ignored, delayed.ingestBillSync(oldest, session))
        ledger.history.progress.replacement = clock.millis()
        assertTrue(repository.ingestBillSync(oldest, session) is AutoCaptureOutcome.Saved)
    }

    @Test
    fun stateRoundTripsByProviderAndCannotCommitAfterRevisionOrEpochChanges() = runBlocking {
        val provider = BillSyncProvider.WECHAT
        val start = clock.millis() - 1000
        val session = requireNotNull(repository.beginBillSync(provider, start))
        val state = BillSyncState(provider, ledger.currentEpoch, start, clock.millis(), listOf("a"))
        assertTrue(repository.commitBillSyncState(state, session))
        assertEquals(state, repository.loadBillSyncState(provider))
        assertNull(repository.loadBillSyncState(BillSyncProvider.ALIPAY))
        assertEquals(start, repository.beginBillSync(provider)?.historyStartAt)
        assertFalse(repository.commitBillSyncState(state.copy(ledgerEpoch = "wrong"), session))
        config = config.copy(sourceRevision = 1)
        assertFalse(repository.commitBillSyncState(state, session))
        assertEquals(AutoCaptureOutcome.Ignored, repository.ingestBillSync(bill(), session))
        val fresh = requireNotNull(repository.beginBillSync(provider))
        ledger.currentEpoch = "other"
        assertNull(repository.loadBillSyncState(provider))
        assertFalse(repository.commitBillSyncState(state, fresh))
        val unavailable = AutoCaptureOutcome.Failed(AppError.LEDGER_UNAVAILABLE)
        assertEquals(unavailable, repository.ingestBillSync(bill(), fresh))
        assertTrue(ledger.rows.isEmpty())
    }

    @Test
    fun staleSessionOrEpochChangeAfterPrimaryCommitNeverRetriesTheBatch() = runBlocking {
        val session = requireNotNull(repository.beginBillSync(BillSyncProvider.WECHAT))
        val unavailable = AutoCaptureOutcome.Failed(AppError.LEDGER_UNAVAILABLE)
        val stale = RoomAutoCaptureRepository({ config }, calendar) {
            throw LedgerFault(LedgerProblem.STALE_SESSION)
        }
        assertEquals(unavailable, stale.ingestBillSync(bill(), session))
        ledger.migrateAfterInsert = true
        assertEquals(unavailable, repository.ingestBillSync(bill(), session))
        assertEquals(1L, ledger.writes)
        assertEquals(CaptureState.PENDING_INSERT, ledger.history.records.values.single().state)
        assertEquals(unavailable, repository.ingestBillSync(bill(), session))
        assertEquals(1L, ledger.writes)
    }

    @Test
    fun persistedDayFortyBaselineStillShortcutsButRejectsOldWrites() = runBlocking {
        val provider = BillSyncProvider.WECHAT
        val now = clock.millis()
        val start = now - 40 * 86_400_000L
        val page = WeChatBillParser.parse((1..4).map { "合成$it,今天 07:0${5 - it},支出1元" }, now)
        val old = BillSyncState(provider, ledger.currentEpoch, start, now - 1, page.pageMarkers)
        ledger.history.bills.write(old)
        val session = requireNotNull(repository.beginBillSync(provider))
        assertEquals(start, session.historyStartAt)
        val patrol = BillSyncPatrol(session, repository.loadBillSyncState(provider), now)
        val action = patrol.observe(page, atTop = true, atBottom = true)
        assertEquals(BillSyncPatrol.Action.COMPLETE, action)
        assertEquals(old, patrol.stateToCommit(0, false))
        val stale = bill().copy(timestampMillis = now - 36 * 86_400_000L)
        assertEquals(AutoCaptureOutcome.Ignored, repository.ingestBillSync(stale, session))
    }

    @Test
    fun cancellationOrConfigChangeAtWriteLockLeavesNoPendingOrCommittedRow() = runBlocking {
        val session = requireNotNull(repository.beginBillSync(BillSyncProvider.WECHAT))
        val entered = CompletableDeferred<Unit>()
        val release = CompletableDeferred<Unit>()
        ledger.onBillLock = {
            entered.complete(Unit)
            release.await()
        }
        val job = launch { repository.ingestBillSync(bill(), session) }
        entered.await()
        job.cancel()
        release.complete(Unit)
        job.cancelAndJoin()
        ledger.onBillLock = { config = config.copy(sourceRevision = config.sourceRevision + 1) }
        assertEquals(AutoCaptureOutcome.Ignored, repository.ingestBillSync(bill(), session))
        assertTrue(ledger.history.records.isEmpty())
        assertTrue(ledger.rows.isEmpty())
    }

    @Test
    fun onlySavedBatchFinishesOnceOnWritingLedgerWithoutReopening() = runBlocking {
        var active = ledger
        val repo = RoomAutoCaptureRepository({ config }, calendar) { active }
        val session = requireNotNull(repo.beginBillSync(BillSyncProvider.WECHAT))
        repo.finishBillSync(session.expectedEpoch)
        assertEquals(0, ledger.syncCalls)
        for (key in listOf("a", "b", "c")) {
            val signal = bill().copy(stableEventKey = key.repeat(64))
            assertTrue(repo.ingestBillSync(signal, session) is AutoCaptureOutcome.Saved)
            assertEquals(0, ledger.syncCalls)
        }
        active = MemoryLedger()
        repeat(2) { repo.finishBillSync(session.expectedEpoch) }
        assertEquals(1, ledger.syncCalls)
        assertEquals(0, active.syncCalls)
    }

    @Test
    fun individualBillCommitsDoNotSnapshotAndBatchCopyIsEpochBound() = runBlocking {
        val session = requireNotNull(repository.beginBillSync(BillSyncProvider.WECHAT))
        for (key in listOf("a", "b", "c")) {
            val signal = bill().copy(stableEventKey = key.repeat(64))
            assertTrue(repository.ingestBillSync(signal, session) is AutoCaptureOutcome.Saved)
        }
        assertEquals(0, ledger.syncCalls)
        repository.finishBillSync(session.expectedEpoch)
        assertEquals(1, ledger.syncCalls)
        repository.finishBillSync("stale")
        assertEquals(1, ledger.syncCalls)
    }

    @Test
    fun disabledWhileOpeningStopsBillWriteAndStateCommit() = runBlocking {
        val provider = BillSyncProvider.ALIPAY
        val session = requireNotNull(repository.beginBillSync(provider, clock.millis()))
        val closing = RoomAutoCaptureRepository({ config }, calendar) {
            config = config.copy(accessibilityEnabled = false)
            ledger
        }
        assertEquals(AutoCaptureOutcome.Ignored, closing.ingestBillSync(bill(provider), session))
        assertNull(repository.beginBillSync(provider))
        val state = BillSyncState(provider, ledger.currentEpoch, clock.millis(), 1, emptyList())
        assertFalse(repository.commitBillSyncState(state, session))
        assertTrue(ledger.rows.isEmpty())
        assertNull(repository.loadBillSyncState(provider))
    }

    @Test
    fun sameMinuteBillCrashRecoversOnlyItsOwnRowAndTombstonesOutliveSnapshots() = runBlocking {
        val session = requireNotNull(repository.beginBillSync(BillSyncProvider.WECHAT))
        val first = bill()
        val next = first.copy(stableEventKey = "d".repeat(64))
        val saved = repository.ingestBillSync(first, session) as AutoCaptureOutcome.Saved
        ledger.failAfterInsert = true
        assertTrue(repository.ingestBillSync(next, session) is AutoCaptureOutcome.Failed)
        val restarted = RoomAutoCaptureRepository({ config }, calendar) { ledger }
        val skipped = AutoCaptureOutcome.DuplicateSkipped
        assertEquals(skipped, restarted.ingestBillSync(next, session))
        val now = clock.millis()
        assertEquals(listOf(now, now + 1), ledger.rows.values.map { it.createdAt })
        assertEquals(listOf(1L, 2L), ledger.history.records.values.map { it.transactionId })
        assertEquals(UndoCaptureResult.Undone, restarted.undoCaptured(saved.captureEventId))
        val keys = ledger.history.bills.keys
        val epoch = ledger.currentEpoch
        assertEquals(CaptureState.UNDONE, keys[epoch to requireNotNull(first.stableEventKey)])
        assertEquals(CaptureState.COMMITTED, keys[epoch to requireNotNull(next.stableEventKey)])
        ledger.history.records.clear()
        ledger.history.progress.hashes.clear()
        assertEquals(skipped, restarted.ingestBillSync(first, session))
        assertEquals(skipped, restarted.ingestBillSync(next, session))
        assertEquals(2L, ledger.rows.keys.single())
        ledger.currentEpoch = "new"
        val fresh = requireNotNull(restarted.beginBillSync(BillSyncProvider.WECHAT))
        assertTrue(restarted.ingestBillSync(first, fresh) is AutoCaptureOutcome.Saved)
    }

    @Test
    fun defaultMidnightSyncDoesNotConsumeEarlierUndoButHonorsLaterNotice() = runBlocking {
        val midnight = Instant.parse("2026-12-18T16:00:00Z").toEpochMilli()
        val rows = listOf("测试店,今天 00:00,支出7.50元", "测试店,昨天 23:59,支出7.50元")
        val page = WeChatBillParser.parse(rows, clock.millis())
        for (offset in listOf(-30_000L, -5_001L, -5_000L, 10_000L)) {
            val memory = MemoryLedger()
            val repo = RoomAutoCaptureRepository({ config }, calendar) { memory }
            val notice = namedSources()[1].copy(timestampMillis = midnight + offset)
            val saved = repo.ingest(notice) as AutoCaptureOutcome.Saved
            assertEquals(UndoCaptureResult.Undone, repo.undoCaptured(saved.captureEventId))
            val session = requireNotNull(repo.beginBillSync(BillSyncProvider.WECHAT))
            assertEquals(midnight, session.historyStartAt)
            val patrol = BillSyncPatrol(session, null, clock.millis())
            assertEquals(BillSyncPatrol.Action.COMPLETE, patrol.observe(page, atTop = true))
            val signal = patrol.result().signals.single()
            assertEquals(midnight, signal.timestampMillis)
            val outcome = repo.ingestBillSync(signal, session)
            val undone = memory.history.records.getValue(saved.captureEventId)
            val consumed = CaptureChannel.WECHAT_BILL_SYNC in undone.candidate.mergedChannels
            val state = memory.history.bills.keys.values.single()
            if (offset < -5_000L) {
                assertTrue(outcome is AutoCaptureOutcome.Saved)
                assertFalse(consumed)
                assertEquals(CaptureState.COMMITTED, state)
                assertEquals("2026-12-19", memory.rows.values.single().transactionDate)
            } else {
                assertEquals(AutoCaptureOutcome.DuplicateSkipped, outcome)
                assertTrue(consumed)
                assertEquals(CaptureState.UNDONE, state)
                assertTrue(memory.rows.isEmpty())
            }
        }
    }

    @Test
    fun sameMinuteUndoWinsOverNextMinuteCommittedNotice() = runBlocking {
        val ten = Instant.parse("2026-12-18T02:00:00Z").toEpochMilli()
        val first = namedSources()[1].copy(timestampMillis = ten + 10_000)
        val second = first.copy(timestampMillis = ten + 80_000, stableEventKey = "second")
        val revoked = repository.ingest(first) as AutoCaptureOutcome.Saved
        assertEquals(UndoCaptureResult.Undone, repository.undoCaptured(revoked.captureEventId))
        val kept = repository.ingest(second) as AutoCaptureOutcome.Saved

        val session = requireNotNull(repository.beginBillSync(BillSyncProvider.WECHAT, 0))
        val patrol = BillSyncPatrol(session, null, clock.millis())
        val rows = listOf("测试店,昨天 10:01,支出7.50元", "测试店,昨天 10:00,支出7.50元")
        val page = WeChatBillParser.parse(rows, clock.millis())
        patrol.observe(page, atTop = true, atBottom = true)
        val signals = patrol.result().signals
        assertEquals(listOf(ten, ten + 60_000), signals.map { it.timestampMillis })
        val outcomes = signals.map { repository.ingestBillSync(it, session) }
        assertEquals(setOf(kept.transactionId), ledger.rows.keys)
        assertEquals(List(2) { AutoCaptureOutcome.DuplicateSkipped }, outcomes)
        val states = signals.map {
            ledger.history.bills.keys[ledger.currentEpoch to it.stableEventKey]
        }
        assertEquals(listOf(CaptureState.UNDONE, CaptureState.COMMITTED), states)
    }

    @Test
    fun midnightPaymentCannotClaimYesterdayUndoneNotice() = runBlocking {
        val midnight = Instant.parse("2026-12-18T16:00:00Z").toEpochMilli()
        val notice = namedSources()[1].copy(timestampMillis = midnight - 60_000)
        val saved = repository.ingest(notice) as AutoCaptureOutcome.Saved
        assertEquals(UndoCaptureResult.Undone, repository.undoCaptured(saved.captureEventId))
        val session = requireNotNull(repository.beginBillSync(BillSyncProvider.WECHAT, 0))
        val patrol = BillSyncPatrol(session, null, clock.millis())
        val rows = listOf("测试店,今天 00:00,支出7.50元", "测试店,昨天 23:59,支出7.50元")
        val page = WeChatBillParser.parse(rows, clock.millis())
        val action = patrol.observe(page, atTop = true, atBottom = true)
        assertEquals(BillSyncPatrol.Action.COMPLETE, action)
        val signals = patrol.result().signals
        val outcomes = signals.map { repository.ingestBillSync(it, session) }
        assertEquals("2026-12-19", ledger.rows.values.single().transactionDate)
        assertEquals(AutoCaptureOutcome.DuplicateSkipped, outcomes.first())
        assertTrue(outcomes.last() is AutoCaptureOutcome.Saved)
        val undone = ledger.history.records.getValue(saved.captureEventId)
        assertTrue(CaptureChannel.WECHAT_BILL_SYNC in undone.candidate.mergedChannels)
        assertEquals(listOf(midnight - 60_000, midnight), signals.map { it.timestampMillis })
        val states = signals.map {
            ledger.history.bills.keys[ledger.currentEpoch to it.stableEventKey]
        }
        assertEquals(listOf(CaptureState.UNDONE, CaptureState.COMMITTED), states)
        for (signal in signals) {
            val replay = repository.ingestBillSync(signal, session)
            assertEquals(AutoCaptureOutcome.DuplicateSkipped, replay)
        }
        assertEquals(1, ledger.rows.size)
    }

    @Test
    fun homogeneousHeadReplaysFourTombstonesAndInsertsOnlyFifthPayment() = runBlocking {
        val session = requireNotNull(repository.beginBillSync(BillSyncProvider.WECHAT))
        val now = clock.millis()
        val row = "测试店,今天 07:59,支出7.50元"
        for (count in 4..5) {
            val previous = repository.loadBillSyncState(session.provider)
            val patrol = BillSyncPatrol(session, previous, now)
            val page = WeChatBillParser.parse(List(count) { row }, now)
            patrol.observe(page, atTop = true, atBottom = true)
            val outcomes = patrol.result().signals.map { repository.ingestBillSync(it, session) }
            assertEquals(count, ledger.rows.size)
            assertEquals(count, ledger.history.bills.keys.size)
            val saved = outcomes.count { it is AutoCaptureOutcome.Saved }
            assertEquals(if (count == 4) 4 else 1, saved)
            val state = requireNotNull(patrol.stateToCommit(0, false))
            assertTrue(repository.commitBillSyncState(state, session))
        }
    }

    @Test
    fun undoneNoticeClaimsOneDelayedBillButNotTheNextSequence() = runBlocking {
        val session = requireNotNull(repository.beginBillSync(BillSyncProvider.WECHAT))
        val saved = repository.ingest(namedSources()[1]) as AutoCaptureOutcome.Saved
        assertEquals(UndoCaptureResult.Undone, repository.undoCaptured(saved.captureEventId))
        val first = bill()
        val next = first.copy(stableEventKey = "b".repeat(64))
        assertEquals(AutoCaptureOutcome.DuplicateSkipped, repository.ingestBillSync(first, session))
        assertEquals(CaptureState.UNDONE, ledger.history.bills.keys.values.single())
        assertTrue(ledger.rows.isEmpty())
        assertTrue(repository.ingestBillSync(next, session) is AutoCaptureOutcome.Saved)
        assertEquals(1, ledger.rows.size)
    }

    @Test
    fun billWindowIsSymmetricAndDoesNotWidenRealtimePairing() = runBlocking {
        val page = named().copy(timestampMillis = clock.millis())
        val notice = namedSources()[1]
        for ((other, window) in listOf(bill() to 120_000L, notice to 60_000L)) {
            for (offset in listOf(window, window + 1)) {
                val delayed = other.copy(timestampMillis = page.timestampMillis + offset)
                for (order in listOf(listOf(page, delayed), listOf(delayed, page))) {
                    val memory = MemoryLedger()
                    val repo = RoomAutoCaptureRepository({ config }, calendar) { memory }
                    val session = requireNotNull(repo.beginBillSync(BillSyncProvider.WECHAT))
                    for (signal in order) {
                        if (signal.channel == session.provider.channel) {
                            repo.ingestBillSync(signal, session)
                        } else {
                            repo.ingest(signal)
                        }
                    }
                    assertEquals(if (offset == window) 1 else 2, memory.rows.size)
                }
            }
        }
    }

    private suspend fun verifyPermutations(sources: List<RawCaptureSignal>) {
        config = config.copy(
            bankSmsNotificationEnabled = true,
            alipayNotificationEnabled = true
        )
        suspend fun verify(order: List<RawCaptureSignal>) {
            if (order.size < sources.size) {
                for (next in sources - order.toSet()) verify(order + next)
                return
            }
            val memory = MemoryLedger()
            memory.mapping = CaptureMapping(1, TransactionType.EXPENSE, "测试店", "测试店", "Shop", 2)
            val repo = RoomAutoCaptureRepository({ config }, calendar) { memory }
            val provider = requireNotNull(sources.first().channel.billProvider)
            val session = requireNotNull(repo.beginBillSync(provider, clock.millis()))
            for (signal in order) {
                if (signal.channel == provider.channel) {
                    repo.ingestBillSync(signal, session)
                } else {
                    repo.ingest(signal)
                }
            }
            val channels = order.map { it.channel }
            assertEquals(channels.toString(), 1, memory.rows.size)
            assertEquals("Shop", memory.rows.values.single().name)
            val candidate = memory.history.records.values.single().candidate
            assertEquals(channels.toSet(), candidate.mergedChannels)
            val refs = sources.flatMap { it.structured?.tradeRefs.orEmpty() }.toSet()
            assertTrue(candidate.tradeRefs.containsAll(refs))
            val replay = repo.ingestBillSync(sources.first(), session)
            assertEquals(AutoCaptureOutcome.DuplicateSkipped, replay)
        }
        verify(emptyList())
    }

    @Test
    fun independentPageRejectsDisabledWrongPackageAndReplayedUndoButKeepsSecondPurchase() =
        runBlocking {
            val first = page("TEST01")
            config = AutoCaptureConfig(masterEnabled = true)
            assertEquals(AutoCaptureOutcome.Ignored, repository.ingest(first))
            config = config.copy(accessibilityEnabled = true)
            assertEquals(AutoCaptureOutcome.Ignored, repository.ingest(first))
            config = config.copy(wechatAccessibilityEnabled = true)
            assertEquals(
                AutoCaptureOutcome.Ignored,
                repository.ingest(first.copy(sourceKey = "other"))
            )
            val saved = repository.ingest(first) as AutoCaptureOutcome.Saved
            assertEquals(UndoCaptureResult.Undone, repository.undoCaptured(saved.captureEventId))
            val refreshed = first.copy(stableEventKey = "other-page")
            assertEquals(AutoCaptureOutcome.DuplicateSkipped, repository.ingest(refreshed))
            config =
                config.copy(notificationListenerEnabled = true, wechatNotificationEnabled = true)
            assertEquals(AutoCaptureOutcome.DuplicateSkipped, repository.ingest(fiveSources()[1]))
            assertTrue(ledger.rows.isEmpty())
            assertTrue(repository.ingest(page("TEST02")) is AutoCaptureOutcome.Saved)
            assertTrue(repository.ingest(page("TEST03")) is AutoCaptureOutcome.Saved)
            assertEquals(2, ledger.rows.size)
        }

    @Test
    fun unnamedEventKeyDoesNotCollapseConsecutiveEqualMerchantPayments() = runBlocking {
        val page = page("TEST01")
        val first = page.copy(
            stableEventKey = null,
            structured = page.structured?.copy(tradeRefs = emptySet())
        )
        assertTrue(repository.ingest(first) is AutoCaptureOutcome.Saved)
        assertEquals(AutoCaptureOutcome.DuplicateSkipped, repository.ingest(first))
        val second = first.copy(timestampMillis = first.timestampMillis + 1000)
        assertTrue(repository.ingest(second) is AutoCaptureOutcome.Saved)
        assertEquals(2, ledger.rows.size)
    }

    @Test
    fun recoveredUpgradeRetainsDigestAndRefusesConflictingNamedNotification() = runBlocking {
        val sources = fiveSources()
        repository.ingest(sources[2])
        ledger.failAfterUpgrade = true
        assertTrue(repository.ingest(sources.first()) is AutoCaptureOutcome.Failed)
        val pending = ledger.history.records.values.single().pendingUpgrade
        assertEquals(sources.first().structured?.tradeRefs, pending?.tradeRefs)
        ledger.failAfterUpgrade = false
        val other = sources[1].copy(body = "支付成功7.50元，商户：测试店，交易号TEST02")
        assertTrue(repository.ingest(other) is AutoCaptureOutcome.Saved)
        assertEquals(2, ledger.rows.size)
        assertEquals(pending?.tradeRefs, ledger.history.records.values.first().candidate.tradeRefs)
    }
}
