package com.asterfall.accountbook.data.backup

import android.content.Context
import androidx.work.CoroutineWorker
import androidx.work.ExistingWorkPolicy
import androidx.work.OneTimeWorkRequestBuilder
import androidx.work.WorkManager
import androidx.work.WorkerParameters
import androidx.work.workDataOf
import com.asterfall.accountbook.domain.repository.CopyState
import java.util.concurrent.TimeUnit
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext

interface CopyWorkHost {
    val backgroundCopies: Boolean
    val ledgerProtection: LedgerProtection
}

internal data class CopyTicket(val ledger: String, val target: String, val attempt: Int) {
    fun accepts(record: CopyRecord, id: String): Boolean = ledger == id &&
        target == record.target && record.status.ledgerId == id &&
        record.status.directoryUri != null && record.status.retryCount == attempt &&
        (record.status.state == CopyState.PENDING || record.status.state == CopyState.RETRY)
}

private const val UNIQUE_WORK = "UniqueWork"
private const val LEDGER = "ledger"
private const val TARGET = "target"
private const val ATTEMPT = "attempt"

internal fun Context.enqueueCopy(ticket: CopyTicket, wait: Long) {
    if ((applicationContext as? CopyWorkHost)?.backgroundCopies != true) return
    val data = workDataOf(
        LEDGER to ticket.ledger,
        TARGET to ticket.target,
        ATTEMPT to ticket.attempt
    )
    val work = OneTimeWorkRequestBuilder<CopySyncWorker>()
        .setInputData(data)
        .setInitialDelay(wait.coerceAtLeast(0), TimeUnit.MILLISECONDS)
        .build()
    WorkManager.getInstance(this).enqueueUniqueWork(UNIQUE_WORK, ExistingWorkPolicy.REPLACE, work)
}

class CopySyncWorker(context: Context, parameters: WorkerParameters) :
    CoroutineWorker(context, parameters) {
    override suspend fun doWork(): Result = withContext(Dispatchers.IO) {
        val host = applicationContext as? CopyWorkHost
        val ledger = inputData.getString(LEDGER)
        val target = inputData.getString(TARGET)
        if (host?.backgroundCopies == true && ledger != null && target != null) {
            val ticket = CopyTicket(ledger, target, inputData.getInt(ATTEMPT, -1))
            host.ledgerProtection.compensate(ticket)
        }
        // 前后台共用一个计数器和延时唯一任务，不叠加 WorkManager 自身的重试。
        Result.success()
    }
}
