package com.asterfall.accountbook.data.database

import androidx.test.platform.app.InstrumentationRegistry
import com.asterfall.accountbook.data.backup.counts
import com.asterfall.accountbook.data.backup.versionInfo
import com.asterfall.accountbook.data.storage.ActiveLedgerStore
import com.asterfall.accountbook.data.storage.DataStoreAutoCaptureSettingsRepository
import com.asterfall.accountbook.domain.model.AutoCaptureOutcome
import com.asterfall.accountbook.domain.model.BillSyncProvider
import com.asterfall.accountbook.domain.model.CaptureChannel
import com.asterfall.accountbook.domain.model.RawCaptureSignal
import com.asterfall.accountbook.domain.model.UndoCaptureResult
import com.asterfall.accountbook.domain.rule.BillSyncPatrol
import com.asterfall.accountbook.domain.rule.CaptureMessageParser
import com.asterfall.accountbook.domain.rule.LedgerCalendar
import com.asterfall.accountbook.domain.rule.SystemCategories
import com.asterfall.accountbook.domain.rule.WeChatBillParser
import java.io.File
import java.time.Clock
import java.time.Instant
import java.time.ZoneOffset
import java.util.concurrent.TimeUnit
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.cancelAndJoin
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder

class AutoCaptureTest {
    private val context = InstrumentationRegistry.getInstrumentation().targetContext

    @get:Rule
    val temp = TemporaryFolder(context.cacheDir)
    private val clock = Clock.fixed(Instant.parse("2026-12-19T00:00:00Z"), ZoneOffset.UTC)
    private val calendar = LedgerCalendar(clock)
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
        "payment-key"
    )
    private val bankApp = RawCaptureSignal(
        CaptureChannel.BANK_APP_NOTIFICATION,
        "cmb.pb",
        "招商银行",
        "尾号0000卡快捷支付支出CNY 7.50，交易对方：财付通",
        clock.millis() + 30000,
        "cmb-key"
    )
    private val store by lazy {
        ActiveLedgerStore(File(temp.root, "db/ledger.db"), temp.newFolder(), temp.newFolder())
    }
    private val manager by lazy { LedgerSessionManager(context, store) }
    private val history get() = manager.captureStore
    private val job = Job()
    private val settings by lazy {
        DataStoreAutoCaptureSettingsRepository(CoroutineScope(job + Dispatchers.IO)) {
            File(temp.root, "auto_capture.preferences_pb")
        }
    }
    private val repository by lazy { RoomAutoCaptureRepository(manager, settings, calendar) }

    private fun fixture(block: suspend () -> Unit) = runBlocking {
        try {
            settings.setMasterEnabled(true)
            settings.setBankSmsEnabled(true)
            settings.setSelectedBankCodes(setOf("CMB"))
            settings.setNotificationListenerEnabled(true)
            settings.setWechatNotificationEnabled(true)
            settings.setBankAppNotificationEnabled(true)
            block()
        } finally {
            job.cancelAndJoin()
            manager.close()
            history.close()
        }
    }

    @Test
    fun backgroundCannotCreateOrCompletePendingLedger() = fixture {
        assertEquals(AutoCaptureOutcome.Ignored, repository.ingest(sms))
        assertFalse(store.database.exists())
        store.begin(java.util.UUID.randomUUID().toString())
        assertNull(manager.openExistingOnly())
        assertFalse(store.database.exists())
    }

    @Test
    fun billWritesNotifyOnlyOnceAfterFinishingOnSameSession() = fixture {
        val session = manager.open()
        settings.setAccessibilityEnabled(true)
        val changed = mutableListOf<Long>()
        val copies = mutableListOf<Long>()
        manager.changed = { id, revision ->
            assertEquals(session.id, id)
            changed += revision
        }
        val repo = RoomAutoCaptureRepository(manager, settings, calendar) { handle, revision ->
            assertTrue(handle === session.handle)
            copies += revision
        }
        val batch = requireNotNull(repo.beginBillSync(BillSyncProvider.WECHAT, 0))
        val patrol = BillSyncPatrol(batch, null, clock.millis())
        val rows = List(3) { "合成店,今天 07:59,支出7.50元" }
        patrol.observe(WeChatBillParser.parse(rows, clock.millis()), atTop = true, atBottom = true)
        val signals = patrol.result().signals
        assertEquals(3, signals.size)
        for (signal in signals) {
            assertTrue(repo.ingestBillSync(signal, batch) is AutoCaptureOutcome.Saved)
            assertTrue(changed.isEmpty())
            assertTrue(copies.isEmpty())
        }
        repo.finishBillSync(batch.expectedEpoch)
        assertEquals(listOf(3L), changed)
        assertEquals(changed, copies)
        changed.clear()
        copies.clear()
        for (signal in signals) {
            assertEquals(AutoCaptureOutcome.DuplicateSkipped, repo.ingestBillSync(signal, batch))
        }
        repo.finishBillSync(batch.expectedEpoch)
        assertTrue(changed.isEmpty())
        assertTrue(copies.isEmpty())
    }

    @Test
    fun threeChannelMergeAndUndoPreserveFingerprintsAndAdvanceOncePerChange() = fixture {
        val session = manager.open()
        val db = session.connection
        val epoch = "${session.id}|${db.versionInfo().recovery}"
        db.execSQL("DELETE FROM categories WHERE icon_key='undefined'")
        val revisions = mutableListOf<Long>()
        manager.changed = { _, revision -> revisions.add(revision) }
        val saved = repository.ingest(sms) as AutoCaptureOutcome.Saved
        val row = requireNotNull(session.database.transactions().find(saved.transactionId))
        assertEquals(SystemCategories.UNDEFINED_NAME, row.category.name)
        assertFalse(row.category.isEnabled)
        assertTrue(row.category.isPreset)
        val upgraded = repository.ingest(payment) as AutoCaptureOutcome.Saved
        assertTrue(upgraded.upgradedExisting)
        assertEquals(saved.captureEventId, upgraded.captureEventId)
        assertEquals(AutoCaptureOutcome.DuplicateSkipped, repository.ingest(bankApp))
        val event = saved.captureEventId
        val snapshot = requireNotNull(history.find(epoch, event))
        assertEquals("测试店", snapshot.savedName)
        assertEquals(1L, db.counts().expense)
        assertEquals(
            saved.transactionId,
            repository.resolveEditableTransaction(event, saved.editToken)
        )
        assertEquals(UndoCaptureResult.Undone, repository.undoCaptured(event))
        assertEquals(0L, db.counts().expense)
        assertNull(repository.resolveEditableTransaction(event, saved.editToken))
        assertEquals(UndoCaptureResult.AlreadyRemoved, repository.undoCaptured(event))
        val parser = CaptureMessageParser(calendar)
        val signals = listOf(
            sms.copy(bankCode = "CMB"),
            payment,
            bankApp.copy(bankCode = "CMB")
        )
        for (signal in signals) {
            val entry = requireNotNull(parser.parse(signal))
            val boundary = entry.copy(timestampMillis = entry.timestampMillis + 60000)
            val late = entry.copy(timestampMillis = entry.timestampMillis + 60001)
            assertEquals(event, history.fingerprintEvent(epoch, boundary))
            assertNull(history.fingerprintEvent(epoch, late))
            assertEquals(AutoCaptureOutcome.DuplicateSkipped, repository.ingest(signal))
        }
        assertEquals(listOf(1L, 2L, 3L), revisions)
    }

    @Test
    fun manualChangeStopsUpgradeAndUndo() = fixture {
        val session = manager.open()
        val saved = repository.ingest(sms) as AutoCaptureOutcome.Saved
        manager.write(session) {
            it.execSQL("UPDATE transactions SET name='手动',normalized_name='手动'")
            session.advance()
        }
        assertEquals(AutoCaptureOutcome.DuplicateSkipped, repository.ingest(payment))
        assertEquals(AutoCaptureOutcome.DuplicateSkipped, repository.ingest(payment))
        assertEquals(UndoCaptureResult.AlreadyEdited, repository.undoCaptured(saved.captureEventId))
        assertEquals(2L, session.connection.versionInfo().revision)
        val row = session.database.transactions().find(saved.transactionId)
        assertEquals("手动", row?.entry?.name)
    }

    @Test
    fun expiryCandidateWindowAndEpochFilter() = fixture {
        val session = manager.open()
        val epoch = "${session.id}|${session.connection.versionInfo().recovery}"
        val saved = repository.ingest(sms) as AutoCaptureOutcome.Saved
        val entry = requireNotNull(CaptureMessageParser(calendar).parse(sms.copy(bankCode = "CMB")))
        val boundary = entry.copy(timestampMillis = clock.millis() + 60000)
        val late = entry.copy(timestampMillis = clock.millis() + 60001)
        assertNull(history.fingerprintEvent("other|r", entry))
        assertEquals(saved.captureEventId, history.fingerprintEvent(epoch, boundary))
        assertNull(history.fingerprintEvent(epoch, late))
        assertEquals(1, history.candidates(epoch, boundary).size)
        assertTrue(history.candidates(epoch, late).isEmpty())
        val end = clock.millis() + TimeUnit.DAYS.toMillis(7)
        history.prune(epoch, end)
        assertEquals(saved.captureEventId, history.find(epoch, saved.captureEventId)?.eventId)
        history.prune(epoch, end + 1)
        assertNull(history.find(epoch, saved.captureEventId))
        assertNull(history.fingerprintEvent(epoch, entry))
    }
}
