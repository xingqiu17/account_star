package com.asterfall.accountbook.domain.repository

import com.asterfall.accountbook.domain.model.AutoCaptureConfig
import com.asterfall.accountbook.domain.model.AutoCaptureOutcome
import com.asterfall.accountbook.domain.model.RawCaptureSignal
import com.asterfall.accountbook.domain.model.UndoCaptureResult
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.first

interface AccessibilitySources {
    suspend fun setAccessibilityEnabled(enabled: Boolean)
    suspend fun setWechatAccessibilityEnabled(enabled: Boolean)
    suspend fun setAlipayAccessibilityEnabled(enabled: Boolean)
}

interface AutoCaptureSettingsRepository :
    BankSmsSources,
    AccessibilitySources {
    fun observeConfig(): Flow<AutoCaptureConfig>
    suspend fun currentConfig(): AutoCaptureConfig = observeConfig().first()
    suspend fun setMasterEnabled(enabled: Boolean)
    suspend fun setNotificationListenerEnabled(enabled: Boolean)
    suspend fun setKeepAliveEnabled(enabled: Boolean)
    suspend fun setWechatNotificationEnabled(enabled: Boolean)
    suspend fun setAlipayNotificationEnabled(enabled: Boolean)
    suspend fun setBankAppNotificationEnabled(enabled: Boolean)
    suspend fun setBankSmsEnabled(enabled: Boolean)
    suspend fun setCaptureAlertEnabled(enabled: Boolean)
}

interface BankSmsSources {
    suspend fun setSelectedBankCodes(codes: Set<String>)
    suspend fun setCustomSmsSenders(senders: Set<String>)
}

interface AutoCaptureRepository {
    suspend fun ingest(signal: RawCaptureSignal): AutoCaptureOutcome
    suspend fun resolveEditableTransaction(captureEventId: String, editToken: String): Long?
    suspend fun undoCaptured(captureEventId: String): UndoCaptureResult
}
