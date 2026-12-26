package com.asterfall.accountbook.data.backup

import com.asterfall.accountbook.data.database.finishCaptureSync

// 恢复文件的归属只取决于主库事务，不取决于后续本机防重库同步。
internal class RecoveryCommit {
    var committed = false
        private set

    fun confirm(sync: () -> Unit) {
        committed = true
        finishCaptureSync(sync)
    }

    fun obsolete(previous: String, created: String) = if (committed) previous else created
}
