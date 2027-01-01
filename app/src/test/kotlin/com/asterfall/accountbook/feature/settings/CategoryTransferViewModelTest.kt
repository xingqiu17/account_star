package com.asterfall.accountbook.feature.settings

import androidx.lifecycle.viewModelScope
import com.asterfall.accountbook.domain.model.Category
import com.asterfall.accountbook.domain.model.TransactionType
import com.asterfall.accountbook.domain.repository.CategoryItem
import com.asterfall.accountbook.domain.repository.LedgerHandle
import com.asterfall.accountbook.domain.repository.NameGroup
import com.asterfall.accountbook.domain.result.AppError
import com.asterfall.accountbook.domain.result.AppResult
import com.asterfall.accountbook.domain.usecase.ledger.ReorderCategoriesUseCase
import com.asterfall.accountbook.domain.usecase.ledger.SaveCategoryUseCase
import com.asterfall.accountbook.domain.usecase.ledger.SetCategoryEnabledUseCase
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.cancelAndJoin
import kotlinx.coroutines.flow.emptyFlow
import kotlinx.coroutines.flow.filterNotNull
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.job
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.test.UnconfinedTestDispatcher
import kotlinx.coroutines.test.resetMain
import kotlinx.coroutines.test.setMain
import kotlinx.coroutines.withTimeout
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test

@OptIn(ExperimentalCoroutinesApi::class)
class CategoryTransferViewModelTest {
    private val handle = object : LedgerHandle {
        override val invalidation = emptyFlow<AppError>()
    }
    private val dispatcher = UnconfinedTestDispatcher()
    private val repo = FakeCategories()
    private val source = Category(1, TransactionType.EXPENSE, "甲", "meal", false, false)
    private val target = source.copy(id = 2, name = "乙", isEnabled = true)
    private val row = NameGroup(1, "Abc", "abc", 3, 600)
    private val other = NameGroup(2, "ABC", "abc", 2, 300)

    @Before
    fun setup() {
        Dispatchers.setMain(dispatcher)
        repo.rows = listOf(CategoryItem(source, 4), CategoryItem(target, 2))
        repo.groups = listOf(row, other, NameGroup(1, "abcd", "abcd", 1, 100))
    }

    @After
    fun cleanup() {
        Dispatchers.resetMain()
    }

    @Test
    fun partialSearchStillMovesOnlyExactNameAndKeepsFilters() = runBlocking {
        val model = CategoryTransferViewModel(repo)
        try {
            val filter = TransferFilter(keyword = " ABC ", categoryId = 1)
            model.filter.value = filter
            model.attach(handle)
            val list = withTimeout(5000) { model.results.filterNotNull().first() }
            assertEquals(listOf(row, repo.groups.last()), list.visible)
            model.select(row)
            val draft = requireNotNull(model.draft.value)
            assertEquals(listOf(target), draft.targets)
            assertEquals(listOf(row), draft.scope(false))
            assertEquals(listOf(row, other), draft.scope(true))
            model.submit(true, source.id)
            assertTrue(repo.moves.isEmpty())
            model.submit(true, target.id)
            assertEquals(listOf(row, other), repo.moves.single().expected)
            assertEquals(3, model.moved.value)
            assertEquals(filter, model.filter.value)
            assertNull(model.draft.value)
        } finally {
            model.viewModelScope.coroutineContext.job.cancelAndJoin()
        }
    }

    @Test
    fun staleTransferDoesNotReportSuccessOrCloseTheLedger() = runBlocking {
        val model = CategoryTransferViewModel(repo)
        try {
            model.attach(handle)
            withTimeout(5000) { model.results.filterNotNull().first() }
            model.select(row)
            repo.changeResult = AppResult.Failure(AppError.TRANSACTION_CONFLICT)
            model.submit(false, target.id)
            assertEquals(listOf(row), repo.moves.single().expected)
            assertEquals(AppError.TRANSACTION_CONFLICT, model.draft.value?.error)
            assertNull(model.fault.value)
            assertNull(model.moved.value)
        } finally {
            model.viewModelScope.coroutineContext.job.cancelAndJoin()
        }
    }

    @Test
    fun removalKeepsMappedCategoryAndDropsDeletedOneBeforeRoomRefresh() {
        val model = CategoryViewModel(
            repo,
            SaveCategoryUseCase(repo),
            SetCategoryEnabledUseCase(repo),
            ReorderCategoriesUseCase(repo),
            FakeIcons()
        )
        model.attach(handle)
        model.edit(source.type, source)
        dispatcher.scheduler.advanceUntilIdle()
        repo.changeResult = AppResult.Failure(AppError.CATEGORY_MAPPED)
        model.remove(target.id)
        assertEquals(AppError.CATEGORY_MAPPED, model.editor.value?.error)
        assertEquals(2, model.items.value?.size)
        assertEquals(Triple(1L, 4, 2L), repo.removals.single())
        repo.changeResult = AppResult.Success(Unit)
        model.remove(target.id)
        assertNull(model.editor.value)
        assertEquals(listOf(target), model.items.value)
    }
}
