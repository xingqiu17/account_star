package com.asterfall.accountbook.data.database

import com.asterfall.accountbook.data.database.entity.TransactionEntity
import com.asterfall.accountbook.domain.model.AutoCaptureConfig
import com.asterfall.accountbook.domain.model.AutoCaptureOutcome
import com.asterfall.accountbook.domain.model.CaptureChannel
import com.asterfall.accountbook.domain.model.ParsedCapture
import com.asterfall.accountbook.domain.model.RawCaptureSignal
import com.asterfall.accountbook.domain.model.UndoCaptureResult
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

private class MemoryHistory : CaptureHistory {
    val records = linkedMapOf<String, CaptureRecord>()
    val fingerprints = mutableListOf<Triple<String, String, Long>>()

    override fun prune(epoch: String, now: Long) {
        records.entries.removeIf { it.value.epoch != epoch }
        fingerprints.removeIf { it.second !in records }
    }

    override fun pending(epoch: String) = records.values.filter {
        it.epoch == epoch &&
            (it.state == CaptureState.PENDING_INSERT || it.state == CaptureState.PENDING_UNDO)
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

    override fun candidates(epoch: String, entry: ParsedCapture) = records.values.filter {
        it.epoch == epoch && it.state == CaptureState.COMMITTED &&
            it.candidate.type == entry.type && it.candidate.amountFen == entry.amountFen &&
            it.candidate.capturedAt in captureWindow(entry.timestampMillis)
    }.sortedByDescending { it.candidate.capturedAt }

    override fun find(epoch: String, event: String) = records[event]?.takeIf {
        it.epoch == epoch && it.state == CaptureState.COMMITTED
    }

    override fun save(record: CaptureRecord, entry: ParsedCapture?) {
        records[record.eventId] = record
        if (entry != null) {
            val missing = fingerprints.none {
                it.first == entry.exactFingerprint && it.second == record.eventId
            }
            if (missing) {
                fingerprints += Triple(
                    entry.exactFingerprint,
                    record.eventId,
                    entry.timestampMillis
                )
            }
        }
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

    override suspend fun epoch() = currentEpoch
    override suspend fun <T> local(action: CaptureHistory.() -> T) = history.action()

    override suspend fun findExisting(record: CaptureRecord) = rows.values.firstOrNull {
        it.createdAt == record.createdAt &&
            it.amountFen == record.candidate.amountFen &&
            it.transactionDate == record.date &&
            it.normalizedName == record.candidate.normalizedName
    }

    override suspend fun exists(transactionId: Long) = transactionId in rows

    override suspend fun insert(record: CaptureRecord, entry: ParsedCapture): CaptureRecord {
        yield()
        val id = ++writes
        val saved = TransactionEntity(
            id,
            1,
            entry.name,
            entry.normalizedName,
            entry.amountFen,
            entry.transactionDate.toString(),
            record.createdAt,
            record.createdAt
        )
        rows[id] = saved
        if (failAfterInsert) {
            failAfterInsert = false
            error("crash after primary commit")
        }
        return record.copy(
            transactionId = id,
            savedCategoryId = 1,
            savedUpdatedAt = record.createdAt,
            state = CaptureState.COMMITTED
        )
    }

    override suspend fun upgrade(
        record: CaptureRecord,
        entry: ParsedCapture,
        now: Long
    ): CaptureRecord? {
        val original = rows[record.transactionId]?.takeIf(record::matches) ?: return null
        rows[original.id] = original.copy(
            name = entry.name,
            normalizedName = entry.normalizedName,
            updatedAt = now + 1
        )
        return record.copy(
            candidate = record.candidate.copy(
                normalizedName = entry.normalizedName,
                hasMerchantName = true,
                isThirdPartyProxy = false
            ),
            savedName = entry.name,
            savedUpdatedAt = now + 1,
            state = CaptureState.COMMITTED
        )
    }

    override suspend fun remove(record: CaptureRecord): UndoCaptureResult {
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
    fun accessibilityRequiresBothSwitchesAndMergesWithSmsAndNotification() = runBlocking {
        val page = payment.copy(channel = CaptureChannel.WECHAT_ACCESSIBILITY)
        config = config.copy(wechatAccessibilityEnabled = true)
        assertEquals(AutoCaptureOutcome.Ignored, repository.ingest(page))
        config = config.copy(accessibilityEnabled = true)
        val ali = page.copy(channel = CaptureChannel.ALIPAY_ACCESSIBILITY)
        assertEquals(AutoCaptureOutcome.Ignored, repository.ingest(ali))
        val original = repository.ingest(sms) as AutoCaptureOutcome.Saved
        val upgraded = repository.ingest(page) as AutoCaptureOutcome.Saved
        assertEquals(original.transactionId, upgraded.transactionId)
        assertTrue(upgraded.upgradedExisting)
        assertEquals(AutoCaptureOutcome.DuplicateSkipped, repository.ingest(payment))
        assertEquals(1, ledger.rows.size)
    }

    @Test
    fun alipayPageFirstUpgradesFromNotificationWithoutEnablingWechat() = runBlocking {
        val page = payment.copy(
            channel = CaptureChannel.ALIPAY_ACCESSIBILITY,
            sourceKey = "com.eg.android.AlipayGphone",
            title = "支付宝",
            body = "支付成功7.50元"
        )
        config = AutoCaptureConfig(accessibilityEnabled = true, alipayAccessibilityEnabled = true)
        assertEquals(AutoCaptureOutcome.Ignored, repository.ingest(page))
        config = config.copy(masterEnabled = true)
        val saved = repository.ingest(page) as AutoCaptureOutcome.Saved
        val receipt = page.copy(
            channel = CaptureChannel.ALIPAY_NOTIFICATION,
            body = "支付成功7.50元，商户：测试店"
        )
        config = config.copy(notificationListenerEnabled = true, alipayNotificationEnabled = true)
        val upgraded = repository.ingest(receipt) as AutoCaptureOutcome.Saved
        assertEquals(saved.transactionId, upgraded.transactionId)
        assertEquals("测试店", upgraded.name)
        assertEquals(1, ledger.rows.size)
    }

    @Test
    fun progressiveAccessibilityLoadMergesWithAndWithoutInterleavedNotification() = runBlocking {
        config = AutoCaptureConfig(
            masterEnabled = true,
            accessibilityEnabled = true,
            alipayAccessibilityEnabled = true,
            notificationListenerEnabled = true,
            alipayNotificationEnabled = true
        )
        val stage1 = RawCaptureSignal(
            CaptureChannel.ALIPAY_ACCESSIBILITY,
            "com.eg.android.AlipayGphone",
            "",
            "支付成功\n￥28.50",
            clock.millis(),
            "a11y:ali:1:1"
        )
        val notif = RawCaptureSignal(
            CaptureChannel.ALIPAY_NOTIFICATION,
            "com.eg.android.AlipayGphone",
            "支付宝",
            "支付成功 28.50元，商户：测试店",
            clock.millis() + 1_000,
            "notif-2850"
        )
        val stage2 = stage1.copy(
            body = "支付成功\n￥28.50\n商户：测试店",
            timestampMillis = clock.millis() + 2_500
        )
        val first = repository.ingest(stage1) as AutoCaptureOutcome.Saved
        val viaNotif = repository.ingest(notif) as AutoCaptureOutcome.Saved
        assertEquals(first.transactionId, viaNotif.transactionId)
        assertEquals(AutoCaptureOutcome.DuplicateSkipped, repository.ingest(stage2))
        assertEquals(1, ledger.rows.size)

        // 仅无障碍分两阶段加载（无通知）同样升级原记录不重复记账；离开后再付同额则记新笔。
        val secondStage1 = stage1.copy(
            body = "支付成功\n￥19.00",
            timestampMillis = clock.millis() + 5_000,
            stableEventKey = "a11y:ali:1:2"
        )
        val secondStage2 = secondStage1.copy(
            body = "支付成功\n￥19.00\n商户：二号店",
            timestampMillis = clock.millis() + 7_000
        )
        val second = repository.ingest(secondStage1) as AutoCaptureOutcome.Saved
        val upgraded = repository.ingest(secondStage2) as AutoCaptureOutcome.Saved
        assertEquals(second.transactionId, upgraded.transactionId)
        assertEquals("二号店", upgraded.name)
        assertEquals(2, ledger.rows.size)

        val separateSameAmount = secondStage2.copy(
            timestampMillis = clock.millis() + 10_000,
            stableEventKey = "a11y:ali:1:3"
        )
        assertTrue(repository.ingest(separateSameAmount) is AutoCaptureOutcome.Saved)
        assertEquals(3, ledger.rows.size)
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
        ledger.failAfterInsert = true
        val crashed = repository.ingest(payment)
        assertTrue(crashed is AutoCaptureOutcome.Failed)
        assertEquals(1, ledger.rows.size)
        // 模拟进程中断时残留 PENDING_INSERT，重新投递同一信号应自动恢复并防重。
        val pending = payment.copy(timestampMillis = payment.timestampMillis + 1000)
        val pendingRecord = requireNotNull(
            com.asterfall.accountbook.domain.rule.CaptureMessageParser(calendar).parse(payment)
        ).pendingRecord(ledger.currentEpoch, clock.millis())
        ledger.history.records.clear()
        ledger.history.fingerprints.clear()
        ledger.history.save(
            pendingRecord,
            requireNotNull(
                com.asterfall.accountbook.domain.rule.CaptureMessageParser(calendar).parse(payment)
            )
        )
        assertEquals(AutoCaptureOutcome.DuplicateSkipped, repository.ingest(pending))
        assertEquals(1L, ledger.writes)
        assertEquals(CaptureState.COMMITTED, ledger.history.records[pendingRecord.eventId]?.state)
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
    fun disabledWhileOpeningIsRecheckedBeforeWrite() = runBlocking {
        val changing = RoomAutoCaptureRepository({ config }, calendar) {
            config = config.copy(bankSmsEnabled = false)
            ledger
        }
        assertEquals(AutoCaptureOutcome.Ignored, changing.ingest(sms))
        assertEquals(0L, ledger.writes)
    }
}
