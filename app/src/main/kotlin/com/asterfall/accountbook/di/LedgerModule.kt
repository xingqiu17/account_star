package com.asterfall.accountbook.di

import android.content.Context
import com.asterfall.accountbook.data.database.LedgerSessionManager
import com.asterfall.accountbook.data.database.RoomLedgerRepository
import com.asterfall.accountbook.domain.repository.CategoryRepository
import com.asterfall.accountbook.domain.repository.LedgerAccess
import com.asterfall.accountbook.domain.repository.StatisticsRepository
import com.asterfall.accountbook.domain.repository.TransactionRepository
import com.asterfall.accountbook.domain.rule.LedgerCalendar
import com.asterfall.accountbook.domain.usecase.ledger.ObserveMonthlyLedgerUseCase
import com.asterfall.accountbook.domain.usecase.ledger.SaveTransactionUseCase
import dagger.Module
import dagger.Provides
import dagger.hilt.InstallIn
import dagger.hilt.android.qualifiers.ApplicationContext
import dagger.hilt.components.SingletonComponent
import java.time.Clock
import javax.inject.Singleton

@Module
@InstallIn(SingletonComponent::class)
object LedgerModule {
    @Provides
    fun clock(): Clock = Clock.systemUTC()

    @Provides
    fun calendar(clock: Clock) = LedgerCalendar(clock)

    @Provides
    @Singleton
    fun manager(@ApplicationContext context: Context) = LedgerSessionManager(context)

    @Provides
    @Singleton
    fun repository(manager: LedgerSessionManager, calendar: LedgerCalendar) =
        RoomLedgerRepository(manager, calendar)

    @Provides
    fun access(repository: RoomLedgerRepository): LedgerAccess = repository

    @Provides
    fun categories(repository: RoomLedgerRepository): CategoryRepository = repository

    @Provides
    fun transactions(repository: RoomLedgerRepository): TransactionRepository = repository

    @Provides
    fun statistics(repository: RoomLedgerRepository): StatisticsRepository = repository

    @Provides
    fun observe(transactions: TransactionRepository, stats: StatisticsRepository) =
        ObserveMonthlyLedgerUseCase(transactions, stats)

    @Provides
    fun save(transactions: TransactionRepository, calendar: LedgerCalendar) =
        SaveTransactionUseCase(transactions, calendar)
}
