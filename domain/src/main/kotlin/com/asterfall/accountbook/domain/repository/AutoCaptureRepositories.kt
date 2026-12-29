package com.asterfall.accountbook.domain.repository

import com.asterfall.accountbook.domain.model.AutoCaptureConfig
import com.asterfall.accountbook.domain.model.AutoCaptureOutcome
import com.asterfall.accountbook.domain.model.BillSyncProvider
import com.asterfall.accountbook.domain.model.BillSyncSessionContext
import com.asterfall.accountbook.domain.model.BillSyncState
import com.asterfall.accountbook.domain.model.CaptureCatchUpCursor
import com.asterfall.accountbook.domain.model.RawCaptureSignal
import com.asterfall.accountbook.domain.model.UndoCaptureResult
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.first

interface AutoCaptureSettingsRepository :
    BankSmsSources,
    PaymentAppSources {
    fun observeConfig(): Flow<AutoCaptureConfig>
    suspend fun currentConfig(): AutoCaptureConfig = observeConfig().first()
    suspend fun strictConfig(): AutoCaptureConfig = currentConfig()
    suspend fun setMasterEnabled(enabled: Boolean)
    suspend fun setNotificationListenerEnabled(enabled: Boolean)
    suspend fun setKeepAliveEnabled(enabled: Boolean)
    suspend fun setBankAppNotificationEnabled(enabled: Boolean)
    suspend fun setCaptureAlertEnabled(enabled: Boolean)
}

interface PaymentAppSources {
    suspend fun setWechatNotificationEnabled(enabled: Boolean)
    suspend fun setAlipayNotificationEnabled(enabled: Boolean)
    suspend fun setAccessibilityEnabled(enabled: Boolean) = Unit
    suspend fun setWechatAccessibilityEnabled(enabled: Boolean) = Unit
    suspend fun setAlipayAccessibilityEnabled(enabled: Boolean) = Unit
}

interface BankSmsSources {
    suspend fun setBankSmsEnabled(enabled: Boolean)
    suspend fun setBankSmsNotificationEnabled(enabled: Boolean)
    suspend fun setSelectedBankCodes(codes: Set<String>)
    suspend fun setCustomSmsSenders(senders: Set<String>)
}

interface BillSyncRepository {
    suspend fun beginBillSync(
        provider: BillSyncProvider,
        historyStartAt: Long? = null,
        deepSync: Boolean = false
    ): BillSyncSessionContext? = null
    suspend fun loadBillSyncState(provider: BillSyncProvider): BillSyncState? = null
    suspend fun ingestBillSync(
        signal: RawCaptureSignal,
        session: BillSyncSessionContext
    ): AutoCaptureOutcome = AutoCaptureOutcome.Ignored
    suspend fun finishBillSync(expectedEpoch: String) = Unit
    suspend fun commitBillSyncState(
        state: BillSyncState,
        session: BillSyncSessionContext
    ): Boolean = false
}

interface AutoCaptureRepository : BillSyncRepository {
    suspend fun ingestCatchUp(signal: RawCaptureSignal, expectedEpoch: String): AutoCaptureOutcome
    suspend fun catchUpCursor(): CaptureCatchUpCursor?
    suspend fun advanceSms(cursor: CaptureCatchUpCursor, id: Long): Boolean
    suspend fun preSettleExactClaims(cursor: CaptureCatchUpCursor, hashes: Set<String>): Boolean
    suspend fun touchActiveNotifications(cursor: CaptureCatchUpCursor, hashes: Set<String>): Boolean
    suspend fun ingest(signal: RawCaptureSignal): AutoCaptureOutcome
    suspend fun resolveEditableTransaction(captureEventId: String, editToken: String): Long?
    suspend fun undoCaptured(captureEventId: String): UndoCaptureResult
}
