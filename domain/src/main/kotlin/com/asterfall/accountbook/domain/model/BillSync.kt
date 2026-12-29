package com.asterfall.accountbook.domain.model

enum class BillSyncProvider(val channel: CaptureChannel) {
    WECHAT(CaptureChannel.WECHAT_BILL_SYNC),
    ALIPAY(CaptureChannel.ALIPAY_BILL_SYNC)
}

data class BillSyncState(
    val provider: BillSyncProvider,
    val ledgerEpoch: String,
    val historyStartAt: Long,
    val lastCompleteAt: Long,
    val headMarkers: List<String>
)

data class BillSyncSessionContext(
    val sessionId: String,
    val provider: BillSyncProvider,
    val expectedEpoch: String,
    val expectedConfigRevision: Long,
    val historyStartAt: Long,
    val deepSync: Boolean
)
