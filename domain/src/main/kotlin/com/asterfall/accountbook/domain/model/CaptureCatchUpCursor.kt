package com.asterfall.accountbook.domain.model

data class CaptureCatchUpCursor(
    val epoch: String,
    val generation: Long = 0,
    val lastSmsId: Long = -1,
    val since: Map<CaptureChannel, Long> = emptyMap(),
    val smsToggleGen: Long = 0
) {
    fun configured(
        config: AutoCaptureConfig,
        now: Long,
        replacedAt: Long = 0
    ): CaptureCatchUpCursor {
        val enabled = config.enabledSources()
        return copy(
            generation = config.sourceRevision,
            smsToggleGen = config.smsToggleGen,
            lastSmsId = if (smsToggleGen == config.smsToggleGen &&
                CaptureChannel.BANK_SMS in enabled && CaptureChannel.BANK_SMS in since
            ) {
                lastSmsId
            } else {
                -1
            },
            since = enabled.associateWith {
                maxOf(replacedAt, config.sourceSince[it] ?: since[it] ?: now)
            }
        )
    }

    private fun AutoCaptureConfig.enabledSources() = buildSet {
        if (masterEnabled && bankSmsEnabled) add(CaptureChannel.BANK_SMS)
        if (wechatPageEnabled) add(CaptureChannel.WECHAT_ACCESSIBILITY_PAGE)
        if (alipayPageEnabled) add(CaptureChannel.ALIPAY_ACCESSIBILITY_V2)
        if (masterEnabled && notificationListenerEnabled) {
            if (wechatNotificationEnabled) add(CaptureChannel.WECHAT_NOTIFICATION)
            if (alipayNotificationEnabled) add(CaptureChannel.ALIPAY_NOTIFICATION)
            if (bankAppNotificationEnabled) add(CaptureChannel.BANK_APP_NOTIFICATION)
            if (bankSmsNotificationEnabled) add(CaptureChannel.BANK_SMS_NOTIFICATION)
        }
    }
}
