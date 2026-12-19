package com.asterfall.accountbook

import android.app.Application
import android.content.Context
import androidx.test.runner.AndroidJUnitRunner
import java.io.File
import java.nio.file.Files

class LedgerTestRunner : AndroidJUnitRunner() {
    override fun newApplication(cl: ClassLoader, className: String, context: Context): Application =
        super.newApplication(cl, IsolatedApplication::class.java.name, context)
}

// 每次运行创建独立的私有目录，不读取也不清理普通调试版的账本。
class IsolatedApplication : AccountBookApplication() {
    override val backgroundCopies = false
    private val sandbox by lazy {
        Files.createTempDirectory(cacheDir.toPath(), "ledger-test").toFile()
    }

    override fun getDatabasePath(name: String): File = File(sandbox, "databases/$name")
    override fun getFilesDir(): File = File(sandbox, "files").apply { mkdirs() }
    override fun getNoBackupFilesDir(): File = File(sandbox, "local").apply { mkdirs() }
}
