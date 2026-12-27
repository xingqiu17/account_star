package com.asterfall.accountbook.domain.repository

import com.asterfall.accountbook.domain.model.CaptureDiagnosticEvent
import com.asterfall.accountbook.domain.model.CaptureDiagnostics
import kotlinx.coroutines.flow.Flow

interface CaptureDiagnosticsRepository {
    // 在事件发生、启动异步处理之前取值，清空后旧任务不得写回。
    val clearEpoch: Long
    fun observe(): Flow<CaptureDiagnostics>
    suspend fun record(event: CaptureDiagnosticEvent, atMillis: Long, epoch: Long)
    suspend fun clear()
}
