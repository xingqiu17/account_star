package com.asterfall.accountbook

import android.app.Application
import androidx.work.Configuration
import com.asterfall.accountbook.data.backup.CopyWorkHost
import com.asterfall.accountbook.data.backup.LedgerProtection
import com.asterfall.accountbook.feature.capture.CaptureKeepAlive
import com.asterfall.accountbook.feature.capture.captureScope
import dagger.hilt.android.HiltAndroidApp
import javax.inject.Inject
import kotlinx.coroutines.launch

@HiltAndroidApp
open class AccountBookApplication :
    Application(),
    Configuration.Provider,
    CopyWorkHost {
    @Inject override lateinit var ledgerProtection: LedgerProtection
    override val backgroundCopies: Boolean get() = true
    override val workManagerConfiguration get() = Configuration.Builder().build()

    override fun onCreate() {
        super.onCreate()
        if (backgroundCopies) {
            captureScope.launch {
                CaptureKeepAlive.reconnect(this@AccountBookApplication)
            }
        }
    }
}
