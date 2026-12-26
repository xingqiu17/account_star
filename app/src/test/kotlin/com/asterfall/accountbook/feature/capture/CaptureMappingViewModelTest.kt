package com.asterfall.accountbook.feature.capture

import com.asterfall.accountbook.domain.model.CaptureMapping
import com.asterfall.accountbook.domain.model.Category
import com.asterfall.accountbook.domain.model.TransactionType
import com.asterfall.accountbook.domain.model.ValidatedCaptureMapping
import com.asterfall.accountbook.domain.repository.CaptureMappingRepository
import com.asterfall.accountbook.domain.repository.CategoryItem
import com.asterfall.accountbook.domain.repository.LedgerHandle
import com.asterfall.accountbook.domain.result.AppError
import com.asterfall.accountbook.domain.result.AppResult
import com.asterfall.accountbook.domain.rule.CaptureMappingRules
import com.asterfall.accountbook.domain.usecase.ledger.DeleteCaptureMappingUseCase
import com.asterfall.accountbook.domain.usecase.ledger.SaveCaptureMappingUseCase
import com.asterfall.accountbook.feature.settings.FakeCategories
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.emptyFlow
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.test.UnconfinedTestDispatcher
import kotlinx.coroutines.test.resetMain
import kotlinx.coroutines.test.setMain
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test

@OptIn(ExperimentalCoroutinesApi::class)
class CaptureMappingViewModelTest {
    private val disabled = Category(1, TransactionType.EXPENSE, "测试", "meal", true, false)
    private val repo = MappingStore(disabled)
    private val model = CaptureMappingViewModel(
        repo,
        FakeCategories().apply { rows = listOf(CategoryItem(disabled, 0)) },
        SaveCaptureMappingUseCase(repo),
        DeleteCaptureMappingUseCase(repo)
    )

    @Before
    fun setup() {
        Dispatchers.setMain(UnconfinedTestDispatcher())
        model.attach(object : LedgerHandle {
            override val invalidation = emptyFlow<AppError>()
        })
    }

    @After
    fun teardown() = Dispatchers.resetMain()

    @Test
    fun observesOnlyCurrentTypeAndDeletesEditedRule() {
        model.edit()
        model.submit("测试", "名称", null)
        assertNull(model.editor.value)
        val row = model.rows.value.single()
        model.type.value = TransactionType.INCOME
        assertTrue(model.rows.value.isEmpty())
        model.edit()
        model.submit("测试", "收入名称", null)
        assertEquals(TransactionType.INCOME, model.rows.value.single().type)
        model.type.value = TransactionType.EXPENSE
        assertEquals(row, model.rows.value.single())
        model.edit(row)
        model.submit("新户名", "新名称", null)
        val edited = model.rows.value.single()
        assertEquals(row.id, edited.id)
        assertEquals("新名称", edited.targetName)
        model.edit(edited)
        model.remove()
        assertNull(model.editor.value)
        assertTrue(model.rows.value.isEmpty())
    }

    @Test
    fun staleEditorCannotOverwriteOrDeleteConcurrentChange() {
        model.edit()
        model.submit("测试", "原名称", null)
        val original = model.rows.value.single()
        model.edit(original)
        val newer = original.copy(targetName = "已更新")
        repo.entries.value = listOf(newer)
        model.submit("测试", "旧窗口", null)
        assertEquals(AppError.TRANSACTION_CONFLICT, model.editor.value?.error)
        assertEquals(newer, model.rows.value.single())
        model.remove()
        assertEquals(AppError.TRANSACTION_CONFLICT, model.editor.value?.error)
        assertEquals(newer, model.rows.value.single())
    }

    @Test
    fun invalidFieldsAndDuplicateKeepEditorOpen() {
        model.edit()
        model.submit("", "名称", null)
        assertEquals(AppError.EMPTY_NAME, model.editor.value?.error)
        model.submit("测试", " ", null)
        assertEquals(AppError.MAPPING_EMPTY_TARGET, model.editor.value?.error)
        model.submit("测试", "名称", null)
        model.edit()
        model.submit(" 测试 ", "其他", null)
        assertEquals(AppError.MAPPING_DUPLICATE, model.editor.value?.error)
    }

    @Test
    fun disabledCategoryIsVisibleButCanOnlyBeRetained() {
        assertEquals(disabled, model.all.value[disabled.id])
        model.edit()
        model.submit("测试", "", disabled.id)
        assertEquals(AppError.INVALID_CATEGORY, model.editor.value?.error)
        val old = CaptureMapping(5, disabled.type, "测试", "测试", null, disabled.id)
        repo.entries.value = listOf(old)
        model.edit(old)
        model.submit("测试", "新名称", disabled.id)
        assertNull(model.editor.value)
        assertEquals(old.copy(targetName = "新名称"), model.rows.value.single())
    }
}

private class MappingStore(private val disabled: Category) : CaptureMappingRepository {
    val entries = MutableStateFlow(emptyList<CaptureMapping>())
    override fun observe(handle: LedgerHandle, type: TransactionType) =
        entries.map { rows -> rows.filter { it.type == type } }

    override suspend fun save(
        handle: LedgerHandle,
        mapping: ValidatedCaptureMapping,
        expected: CaptureMapping?
    ): AppResult<Long> {
        val old = entries.value.find { it.id == mapping.id }
        val others = entries.value.filterNot { it == old }
        val duplicate = others.any {
            it.type == mapping.type && it.normalizedSourceName == mapping.normalizedSourceName
        }
        val invalid = mapping.targetCategoryId != null &&
            !CaptureMappingRules.acceptsCategory(mapping.type, disabled, old?.targetCategoryId)
        val error = when {
            old != expected -> AppError.TRANSACTION_CONFLICT
            duplicate -> AppError.MAPPING_DUPLICATE
            invalid -> AppError.INVALID_CATEGORY
            else -> null
        }
        if (error != null) return AppResult.Failure(error)
        val id = mapping.id ?: others.size + 1L
        entries.value = others + CaptureMapping(
            id,
            mapping.type,
            mapping.sourceName,
            mapping.normalizedSourceName,
            mapping.targetName,
            mapping.targetCategoryId
        )
        return AppResult.Success(id)
    }

    override suspend fun delete(handle: LedgerHandle, expected: CaptureMapping): AppResult<Unit> {
        if (expected !in entries.value) return AppResult.Failure(AppError.TRANSACTION_CONFLICT)
        entries.value = entries.value - expected
        return AppResult.Success(Unit)
    }
}
