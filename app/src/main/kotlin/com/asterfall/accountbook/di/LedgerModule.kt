package com.asterfall.accountbook.di

import android.content.Context
import com.asterfall.accountbook.data.backup.LedgerProtection
import com.asterfall.accountbook.data.database.LedgerSessionManager
import com.asterfall.accountbook.data.database.RoomAutoCaptureRepository
import com.asterfall.accountbook.data.database.RoomCaptureMappingRepository
import com.asterfall.accountbook.data.database.RoomCategoryRepository
import com.asterfall.accountbook.data.database.RoomChangeRepository
import com.asterfall.accountbook.data.database.RoomCustomIconRepository
import com.asterfall.accountbook.data.database.RoomLedgerAccess
import com.asterfall.accountbook.data.database.RoomStatisticsRepository
import com.asterfall.accountbook.data.database.RoomTransactionRepository
import com.asterfall.accountbook.data.storage.DataStoreAutoCaptureSettingsRepository
import com.asterfall.accountbook.data.storage.DataStoreCaptureDiagnosticsRepository
import com.asterfall.accountbook.data.storage.DataStoreSettingsRepository
import com.asterfall.accountbook.domain.change.AnalyzeExpenses
import com.asterfall.accountbook.domain.repository.AutoCaptureRepository
import com.asterfall.accountbook.domain.repository.AutoCaptureSettingsRepository
import com.asterfall.accountbook.domain.repository.CaptureDiagnosticsRepository
import com.asterfall.accountbook.domain.repository.CaptureMappingRepository
import com.asterfall.accountbook.domain.repository.CategoryRepository
import com.asterfall.accountbook.domain.repository.CustomIconRepository
import com.asterfall.accountbook.domain.repository.LedgerAccess
import com.asterfall.accountbook.domain.repository.SettingsRepository
import com.asterfall.accountbook.domain.repository.StatisticsRepository
import com.asterfall.accountbook.domain.repository.TransactionRepository
import com.asterfall.accountbook.domain.rule.LedgerCalendar
import com.asterfall.accountbook.domain.usecase.ledger.DeleteCaptureMappingUseCase
import com.asterfall.accountbook.domain.usecase.ledger.DeleteTransactionUseCase
import com.asterfall.accountbook.domain.usecase.ledger.ObserveChartsUseCase
import com.asterfall.accountbook.domain.usecase.ledger.ObserveMonthlyLedgerUseCase
import com.asterfall.accountbook.domain.usecase.ledger.ReorderCategoriesUseCase
import com.asterfall.accountbook.domain.usecase.ledger.SaveCaptureMappingUseCase
import com.asterfall.accountbook.domain.usecase.ledger.SaveCategoryUseCase
import com.asterfall.accountbook.domain.usecase.ledger.SaveTransactionUseCase
import com.asterfall.accountbook.domain.usecase.ledger.SearchExpensesUseCase
import com.asterfall.accountbook.domain.usecase.ledger.SetCategoryEnabledUseCase
import dagger.Module
import dagger.Provides
import dagger.hilt.InstallIn
import dagger.hilt.android.qualifiers.ApplicationContext
import dagger.hilt.components.SingletonComponent
import java.time.Clock
import javax.inject.Singleton

@Module
@InstallIn(SingletonComponent::class)
object ProtectionModule {
    @Provides
    @Singleton
    fun protection(
        @ApplicationContext context: Context,
        manager: LedgerSessionManager,
        calendar: LedgerCalendar
    ) = LedgerProtection(context, manager, calendar)

    @Provides
    fun backups(protection: LedgerProtection) = protection.backups

    @Provides
    fun spreadsheets(protection: LedgerProtection) = protection.spreadsheets

    @Provides
    fun copies(protection: LedgerProtection) = protection.copies

    @Provides
    fun recovery(protection: LedgerProtection) = protection.recovery

    @Provides
    fun diagnostics(protection: LedgerProtection) = protection.diagnostics
}

@Module
@InstallIn(SingletonComponent::class)
object CaptureModule {
    @Provides
    @Singleton
    fun captureDiagnostics(@ApplicationContext context: Context): CaptureDiagnosticsRepository =
        DataStoreCaptureDiagnosticsRepository(context)

    @Provides
    @Singleton
    fun captureSettings(@ApplicationContext context: Context): AutoCaptureSettingsRepository =
        DataStoreAutoCaptureSettingsRepository(context)

    @Provides
    @Singleton
    fun capture(
        manager: LedgerSessionManager,
        settings: AutoCaptureSettingsRepository,
        calendar: LedgerCalendar,
        protection: LedgerProtection
    ): AutoCaptureRepository =
        RoomAutoCaptureRepository(manager, settings, calendar, protection::syncBackground)

    @Provides
    fun mappings(manager: LedgerSessionManager): CaptureMappingRepository =
        RoomCaptureMappingRepository(manager)

    @Provides
    fun saveMapping(repository: CaptureMappingRepository) = SaveCaptureMappingUseCase(repository)

    @Provides
    fun deleteMapping(repository: CaptureMappingRepository) =
        DeleteCaptureMappingUseCase(repository)
}

@Module
@InstallIn(SingletonComponent::class)
object LedgerModule {
    @Provides
    fun analyzeExpenses() = AnalyzeExpenses(RoomChangeRepository())

    @Provides
    fun clock(): Clock = Clock.systemUTC()

    @Provides
    fun calendar(clock: Clock) = LedgerCalendar(clock)

    @Provides
    @Singleton
    fun manager(@ApplicationContext context: Context) = LedgerSessionManager(context)

    @Provides
    @Singleton
    fun settings(@ApplicationContext context: Context): SettingsRepository =
        DataStoreSettingsRepository(context)

    @Provides
    fun access(manager: LedgerSessionManager): LedgerAccess = RoomLedgerAccess(manager)

    @Provides
    fun categories(manager: LedgerSessionManager, calendar: LedgerCalendar): CategoryRepository =
        RoomCategoryRepository(manager, calendar)

    @Provides
    fun customIcons(manager: LedgerSessionManager): CustomIconRepository =
        RoomCustomIconRepository(manager)

    @Provides
    fun transactions(
        manager: LedgerSessionManager,
        calendar: LedgerCalendar
    ): TransactionRepository = RoomTransactionRepository(manager, calendar)

    @Provides
    fun statistics(): StatisticsRepository = RoomStatisticsRepository()
}

@Module
@InstallIn(SingletonComponent::class)
object MaintenanceModule {
    @Provides
    fun charts(repository: StatisticsRepository) = ObserveChartsUseCase(repository)

    @Provides
    fun search(
        transactions: TransactionRepository,
        stats: StatisticsRepository,
        calendar: LedgerCalendar
    ) = SearchExpensesUseCase(transactions, stats, calendar)

    @Provides
    fun delete(repository: TransactionRepository) = DeleteTransactionUseCase(repository)

    @Provides
    fun reorderCategories(repository: CategoryRepository) = ReorderCategoriesUseCase(repository)

    @Provides
    fun saveCategory(repository: CategoryRepository) = SaveCategoryUseCase(repository)

    @Provides
    fun enable(repository: CategoryRepository) = SetCategoryEnabledUseCase(repository)

    @Provides
    fun observe(transactions: TransactionRepository, stats: StatisticsRepository) =
        ObserveMonthlyLedgerUseCase(transactions, stats)

    @Provides
    fun save(transactions: TransactionRepository, calendar: LedgerCalendar) =
        SaveTransactionUseCase(transactions, calendar)
}
