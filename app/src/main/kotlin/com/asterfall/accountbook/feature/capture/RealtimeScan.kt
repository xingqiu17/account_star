package com.asterfall.accountbook.feature.capture

import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch

// 普通刷新最多顺延一次。成功提示只提前读取完整窗口，事件文案本身不能证明交易。
internal class RealtimeScan(private val scope: CoroutineScope, private val debounce: Long) {
    private var timer: Job? = null
    private var deferred = false
    private var early = false
    val pending get() = timer != null

    fun request(text: List<CharSequence>, scan: suspend (Boolean) -> Unit) {
        val urgent = text.any(successHint::containsMatchIn)
        if (early || (deferred && !urgent)) return
        deferred = timer != null
        early = urgent
        timer?.cancel()
        timer = scope.launch {
            delay(if (urgent) EARLY_MILLIS else debounce)
            timer = null
            deferred = false
            early = false
            scan(urgent)
        }
    }

    private companion object {
        const val EARLY_MILLIS = 32L
        val successHint = Regex("(?:支付|付款|收款|扣款|转账|轉賬|轉帳|退款|消费)成功|已收款|收款到账|退款到账")
    }
}
