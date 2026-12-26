package com.asterfall.accountbook.data.database

import com.asterfall.accountbook.data.database.entity.TransactionEntity
import com.asterfall.accountbook.domain.model.AutoCaptureConfig
import com.asterfall.accountbook.domain.model.AutoCaptureOutcome
import com.asterfall.accountbook.domain.model.CaptureChannel
import com.asterfall.accountbook.domain.model.CaptureMapping
import com.asterfall.accountbook.domain.model.Category
import com.asterfall.accountbook.domain.model.ParsedCapture
import com.asterfall.accountbook.domain.model.RawCaptureSignal
import com.asterfall.accountbook.domain.model.TransactionType
import com.asterfall.accountbook.domain.model.UndoCaptureResult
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

private class MemoryHistory : CaptureHistory {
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

    override fun candidates(epoch: String, entry: ParsedCapture) = records.values.filter {
        it.epoch == epoch && it.state == CaptureState.COMMITTED &&
            it.candidate.type == entry.type && it.candidate.amountFen == entry.amountFen &&
            it.candidate.capturedAt in captureWindow(entry.timestampMillis)
    }.sortedByDescending { it.candidate.capturedAt }

    override fun find(epoch: String, event: String) = records[event]?.takeIf {
        it.epoch == epoch && it.state == CaptureState.COMMITTED
    }

    override fun save(record: CaptureRecord, fingerprint: CaptureFingerprint?) {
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

    override suspend fun insert(epoch: String, entry: ParsedCapture, now: Long): CaptureRecord {
        checkEpoch(currentEpoch, epoch)
        val target = resolve(entry)
        val record = entry.pendingRecord(epoch, now, target.name, target.categoryId)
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
        now: Long
    ): CaptureRecord? {
        checkEpoch(currentEpoch, record.epoch)
        val original = rows[record.transactionId]?.takeIf(record::matches) ?: return null
        val target = resolve(entry)
        val pending = record.prepareUpgrade(entry, now, target.name, target.categoryId)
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
