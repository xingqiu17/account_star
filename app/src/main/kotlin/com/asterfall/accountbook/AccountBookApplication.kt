package com.asterfall.accountbook

import android.app.Application
import android.content.Intent
import android.content.IntentFilter
import androidx.core.content.ContextCompat
import androidx.work.Configuration
import com.asterfall.accountbook.data.backup.CopyWorkHost
import com.asterfall.accountbook.data.backup.LedgerProtection
import com.asterfall.accountbook.feature.capture.CaptureKeepAlive
import com.asterfall.accountbook.feature.capture.CaptureUnlockReceiver
import com.asterfall.accountbook.feature.capture.backgroundAllowed
import com.asterfall.accountbook.feature.capture.captureDependencies
import com.asterfall.accountbook.feature.capture.captureScope
import com.asterfall.accountbook.feature.capture.catchUp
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
        if (backgroundAllowed) {
            ContextCompat.registerReceiver(
                this,
                CaptureUnlockReceiver(),
                IntentFilter(Intent.ACTION_USER_PRESENT),
                ContextCompat.RECEIVER_NOT_EXPORTED
            )
            captureScope.launch {
                if (captureDependencies().settings().currentConfig().masterEnabled) {
                    catchUp(anchorOnly = true)
                }
                CaptureKeepAlive.reconnect(this@AccountBookApplication)
            }
        }
    }
}
