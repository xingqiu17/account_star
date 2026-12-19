package com.asterfall.accountbook

import android.app.Application
import androidx.work.Configuration
import com.asterfall.accountbook.data.backup.CopyWorkHost
import com.asterfall.accountbook.data.backup.LedgerProtection
import dagger.hilt.android.HiltAndroidApp
import javax.inject.Inject

@HiltAndroidApp
open class AccountBookApplication :
    Application(),
    Configuration.Provider,
    CopyWorkHost {
    @Inject override lateinit var ledgerProtection: LedgerProtection
    override val backgroundCopies: Boolean get() = true
    override val workManagerConfiguration get() = Configuration.Builder().build()
}
