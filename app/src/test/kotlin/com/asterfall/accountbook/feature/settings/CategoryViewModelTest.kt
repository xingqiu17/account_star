package com.asterfall.accountbook.feature.settings

import com.asterfall.accountbook.domain.model.Category
import com.asterfall.accountbook.domain.model.CustomIconEntry
import com.asterfall.accountbook.domain.model.CustomIconMeta
import com.asterfall.accountbook.domain.model.IconDisplayMode
import com.asterfall.accountbook.domain.model.TransactionType
import com.asterfall.accountbook.domain.repository.CategoryItem
import com.asterfall.accountbook.domain.repository.CategoryRepository
import com.asterfall.accountbook.domain.repository.CategorySaveResult
import com.asterfall.accountbook.domain.repository.CategoryUsage
import com.asterfall.accountbook.domain.repository.CustomIconRepository
import com.asterfall.accountbook.domain.repository.LedgerHandle
import com.asterfall.accountbook.domain.repository.NameGroup
import com.asterfall.accountbook.domain.repository.NameTransfer
import com.asterfall.accountbook.domain.result.AppError
import com.asterfall.accountbook.domain.result.AppResult
import com.asterfall.accountbook.domain.usecase.ledger.ReorderCategoriesUseCase
import com.asterfall.accountbook.domain.usecase.ledger.SaveCategoryUseCase
import com.asterfall.accountbook.domain.usecase.ledger.SetCategoryEnabledUseCase
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.emptyFlow
import kotlinx.coroutines.flow.flowOf
import kotlinx.coroutines.test.StandardTestDispatcher
import kotlinx.coroutines.test.resetMain
import kotlinx.coroutines.test.setMain
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

internal class FakeCategories : CategoryRepository {
    override suspend fun reorder(
        handle: LedgerHandle,
        type: TransactionType,
        orderedIds: List<Long>
    ): AppResult<Unit> {
        orders.add(orderedIds)
        return orderResult
    }

    val orders = mutableListOf<List<Long>>()
    var orderResult: AppResult<Unit> = AppResult.Success(Unit)
    var activated: Long? = null
    override fun enabled(handle: LedgerHandle) = emptyFlow<List<Category>>()
    var rows = emptyList<CategoryItem>()
    val queries = mutableListOf<Long>()
    override fun observeAll(handle: LedgerHandle) = flowOf(rows.map { it.category })
    var groups = emptyList<NameGroup>()
    val moves = mutableListOf<NameTransfer>()
    var changeResult: AppResult<Unit> = AppResult.Success(Unit)
    val removals = mutableListOf<Triple<Long, Int, Long?>>()

    override fun nameGroups(handle: LedgerHandle, type: TransactionType) = flowOf(groups)
    override suspend fun transfer(handle: LedgerHandle, request: NameTransfer): AppResult<Unit> {
        moves += request
        return changeResult
    }

    override suspend fun removeCategory(
        handle: LedgerHandle,
        source: Category,
        expectedCount: Int,
        targetId: Long?
    ): AppResult<Unit> {
        removals += Triple(source.id, expectedCount, targetId)
        return changeResult
    }

    override suspend fun usage(handle: LedgerHandle, categoryId: Long): CategoryUsage {
        queries += categoryId
        delay(if (categoryId == 1L) 100L else 10L)
        val count = rows.single { it.category.id == categoryId }.transactionCount.toInt()
        return CategoryUsage(count, false)
    }

    override fun observeAllWithCount(handle: LedgerHandle) = flowOf(rows)
    override suspend fun create(
        handle: LedgerHandle,
        type: TransactionType,
        name: String,
        iconKey: String,
        iconDisplayMode: IconDisplayMode
    ) = CategorySaveResult.DuplicateDisabled(4)

    var submitted: Pair<String, IconDisplayMode>? = null
    override suspend fun update(
        handle: LedgerHandle,
        id: Long,
        name: String,
        iconKey: String,
        iconDisplayMode: IconDisplayMode
    ): CategorySaveResult {
        submitted = iconKey to iconDisplayMode
        return rename(handle, id, name)
    }

    override suspend fun rename(handle: LedgerHandle, id: Long, name: String) =
        CategorySaveResult.Failed(AppError.CATEGORY_DUPLICATE)

    override suspend fun setEnabled(handle: LedgerHandle, id: Long, enabled: Boolean) =
        if (enabled) {
            activated = id
            AppResult.Success(Unit)
        } else {
            AppResult.Failure(AppError.LAST_ENABLED_CATEGORY)
        }
}

internal class FakeIcons : CustomIconRepository {
    val meta =
        CustomIconMeta(
            "custom:" + "a".repeat(32),
            "a".repeat(64),
            IconDisplayMode.FOLLOW_THEME,
            1,
            1
        )
    val other = meta.copy(iconKey = "custom:" + "b".repeat(32), contentSha256 = "b".repeat(64))
    val library = MutableStateFlow(emptyList<CustomIconEntry>())
    var delayDeleteEmission = false
    var deletes = 0
    var importError: AppError? = null
    override fun observeLibrary(handle: LedgerHandle) = library
    override suspend fun loadBytes(handle: LedgerHandle, iconKey: String): ByteArray? = null
    override suspend fun importIcon(
        handle: LedgerHandle,
        webpBytes: ByteArray,
        defaultDisplayMode: IconDisplayMode
    ): AppResult<CustomIconMeta> {
        importError?.let { return AppResult.Failure(it) }
        if (library.value.none { it.meta == meta }) library.value += CustomIconEntry(meta, false)
        return AppResult.Success(meta)
    }

    override suspend fun deleteIcon(handle: LedgerHandle, iconKey: String): AppResult<Unit> {
        deletes++
        if (!delayDeleteEmission) {
            library.value = library.value.filterNot { it.meta.iconKey == iconKey }
        }
        return AppResult.Success(Unit)
    }
}

@OptIn(ExperimentalCoroutinesApi::class)
class CategoryViewModelTest {
    private fun iconModel(repo: FakeCategories, icons: FakeIcons) = CategoryViewModel(
        repo,
        SaveCategoryUseCase(repo),
        SetCategoryEnabledUseCase(repo),
        ReorderCategoriesUseCase(repo),
        icons
    )

    @Test
    fun deletedIconCannotBeReselectedBeforeLibraryEmission() {
        val dispatcher = StandardTestDispatcher()
        Dispatchers.setMain(dispatcher)
        try {
            val repo = FakeCategories()
            val icons = FakeIcons()
            val deleted = CustomIconEntry(icons.meta, true)
            val original = CustomIconEntry(icons.other, false)
            icons.library.value = listOf(deleted, original)
            icons.delayDeleteEmission = true
            val model = iconModel(repo, icons)
            val type = TransactionType.EXPENSE
            val key = deleted.meta.iconKey
            val item = Category(1, type, "甲", original.meta.iconKey, false, true)
                .copy(iconKey = key)
            repo.rows = listOf(CategoryItem(item, 0))
            model.attach(object : LedgerHandle {
                override val invalidation = emptyFlow<AppError>()
            })
            dispatcher.scheduler.advanceUntilIdle()
            model.edit(type, item)
            model.deleteIcon(deleted)
            dispatcher.scheduler.advanceUntilIdle()
            assertEquals(listOf(deleted, original), icons.library.value)
            assertEquals(listOf(original.copy(inUse = true)), model.library.value)
            assertEquals(original.meta.iconKey, model.editor.value?.iconKey)
            model.selectIcon(key, IconDisplayMode.ORIGINAL_COLOR)
            assertEquals(original.meta.iconKey, model.editor.value?.iconKey)
            assertEquals(IconDisplayMode.FOLLOW_THEME, model.editor.value?.mode)
        } finally {
            Dispatchers.resetMain()
        }
    }

    @Test
    fun editModeRestoreAndLibraryChangesStayInDraft() {
        val dispatcher = StandardTestDispatcher()
        Dispatchers.setMain(dispatcher)
        try {
            val repo = FakeCategories()
            val icons = FakeIcons()
            val model = iconModel(repo, icons)
            val type = TransactionType.INCOME
            val key = icons.other.iconKey
            val original = IconDisplayMode.ORIGINAL_COLOR
            val theme = IconDisplayMode.FOLLOW_THEME
            val item = Category(1, type, "测试", key, false, false, iconDisplayMode = original)
            repo.rows = listOf(CategoryItem(item, 1))
            model.attach(object : LedgerHandle {
                override val invalidation = emptyFlow<AppError>()
            })
            icons.library.value = listOf(CustomIconEntry(icons.other, true))
            dispatcher.scheduler.advanceUntilIdle()
            model.edit(type, item)
            model.selectIcon(key, theme)
            assertEquals(true, model.editor.value?.canRestore)
            model.restoreIcon()
            assertEquals(original, model.editor.value?.mode)
            assertEquals(false, model.editor.value?.canRestore)
            model.selectIcon("meal")
            model.submit(item.name)
            dispatcher.scheduler.advanceUntilIdle()
            assertEquals("meal" to theme, repo.submitted)
            repeat(2) {
                model.importIcon(byteArrayOf(1), theme, original)
                dispatcher.scheduler.advanceUntilIdle()
            }
            val entry = icons.library.value.single { it.meta == icons.meta }
            assertEquals(entry.meta.iconKey, model.editor.value?.iconKey)
            assertEquals(original, model.editor.value?.mode)
            model.submit(item.name)
            dispatcher.scheduler.advanceUntilIdle()
            assertEquals(entry.meta.iconKey to original, repo.submitted)
            model.deleteIcon(entry.copy(inUse = true))
            dispatcher.scheduler.advanceUntilIdle()
            assertNull(model.editor.value?.error)
            assertEquals(key, model.editor.value?.iconKey)
            assertEquals(original, model.editor.value?.mode)
            val changed = item.copy(originalIconKey = "meal", originalIconDisplayMode = theme)
            model.items.value = listOf(changed)
            model.edit(type, changed)
            model.importIcon(byteArrayOf(1), theme, theme)
            dispatcher.scheduler.advanceUntilIdle()
            model.deleteIcon(entry)
            dispatcher.scheduler.advanceUntilIdle()
            assertEquals(key, model.editor.value?.iconKey)
            assertEquals(original, model.editor.value?.mode)
        } finally {
            Dispatchers.resetMain()
        }
    }

    @Test
    fun standaloneLibraryChangesAndNewDraftDeletion() {
        val dispatcher = StandardTestDispatcher()
        Dispatchers.setMain(dispatcher)
        try {
            val repo = FakeCategories()
            val icons = FakeIcons()
            val model = CategoryViewModel(
                repo,
                SaveCategoryUseCase(repo),
                SetCategoryEnabledUseCase(repo),
                ReorderCategoriesUseCase(repo),
                icons
            )
            model.attach(object : LedgerHandle {
                override val invalidation = emptyFlow<AppError>()
            })
            val theme = IconDisplayMode.FOLLOW_THEME
            val original = IconDisplayMode.ORIGINAL_COLOR
            model.importIcon(byteArrayOf(1), theme, original)
            dispatcher.scheduler.advanceUntilIdle()
            val entry = icons.library.value.single()
            model.deleteIcon(entry)
            dispatcher.scheduler.advanceUntilIdle()
            assertEquals(1, icons.deletes)
            assertNull(model.editor.value)
            model.edit(TransactionType.INCOME)
            model.importIcon(byteArrayOf(1), theme, original)
            dispatcher.scheduler.advanceUntilIdle()
            model.deleteIcon(entry)
            dispatcher.scheduler.advanceUntilIdle()
            assertEquals("", model.editor.value?.iconKey)
            assertEquals(theme, model.editor.value?.mode)
        } finally {
            Dispatchers.resetMain()
        }
    }

    @Test
    fun originalOnlyImpactIncludesAllDisabledRowsWithoutDuplicatingCurrentUsers() {
        val key = FakeIcons().meta.iconKey
        val current = Category(1, TransactionType.INCOME, "甲", key, false, true)
        val originals = List(8) { current.copy(id = it + 2L, iconKey = "meal", isEnabled = false) }
        val rows = originals + current + current.copy(id = 10, iconKey = "undefined")
        assertEquals(originals, rows.originalOnlyUsers(key))
    }

    @Test
    fun standaloneDeletionBlocksEditingUntilLocalRowsAreRepaired() {
        val dispatcher = StandardTestDispatcher()
        Dispatchers.setMain(dispatcher)
        try {
            val repo = FakeCategories()
            val icons = FakeIcons()
            val model = CategoryViewModel(
                repo,
                SaveCategoryUseCase(repo),
                SetCategoryEnabledUseCase(repo),
                ReorderCategoriesUseCase(repo),
                icons
            )
            val type = TransactionType.EXPENSE
            val key = icons.meta.iconKey
            val item = Category(1, type, "甲", key, false, true)
            repo.rows = listOf(CategoryItem(item, 0))
            model.attach(object : LedgerHandle {
                override val invalidation = emptyFlow<AppError>()
            })
            dispatcher.scheduler.advanceUntilIdle()
            model.deleteIcon(CustomIconEntry(icons.meta, true))
            model.edit(type, item)
            assertNull(model.editor.value)
            dispatcher.scheduler.advanceUntilIdle()
            assertEquals(false, model.libraryBusy.value)
            assertEquals("fallback", model.items.value?.single()?.iconKey)
            assertNull(model.iconUsers.value[key])
            model.edit(type, item)
            assertEquals("fallback", model.editor.value?.iconKey)
            assertEquals("fallback", model.editor.value?.item?.originalIconKey)
        } finally {
            Dispatchers.resetMain()
        }
    }

    @Test
    fun deletionUpdatesBothSavedKeysAndOnlyCountsCurrentUsers() {
        val dispatcher = StandardTestDispatcher()
        Dispatchers.setMain(dispatcher)
        try {
            val repo = FakeCategories()
            val icons = FakeIcons()
            val model = CategoryViewModel(
                repo,
                SaveCategoryUseCase(repo),
                SetCategoryEnabledUseCase(repo),
                ReorderCategoriesUseCase(repo),
                icons
            )
            val entry = CustomIconEntry(icons.meta, true)
            val key = entry.meta.iconKey
            val type = TransactionType.EXPENSE
            val color = IconDisplayMode.ORIGINAL_COLOR
            val both = Category(1, type, "甲", key, false, false, iconDisplayMode = color)
            val current = Category(2, type, "乙", "meal", false, true).copy(iconKey = key)
            val original = both.copy(
                id = 3,
                iconKey = "game",
                iconDisplayMode = IconDisplayMode.FOLLOW_THEME
            )
            repo.rows = listOf(both, current, original).map { CategoryItem(it, 0) }
            model.attach(object : LedgerHandle {
                override val invalidation = emptyFlow<AppError>()
            })
            dispatcher.scheduler.advanceUntilIdle()
            assertEquals(listOf(both, current), model.iconUsers.value[key])
            val cases = listOf(both to "fallback", current to "meal", original to "game")
            for ((item, expected) in cases) {
                model.items.value = repo.rows.map { it.category }
                model.edit(type, item)
                model.deleteIcon(entry)
                dispatcher.scheduler.advanceUntilIdle()
                val draft = requireNotNull(model.editor.value)
                assertEquals(expected, draft.item?.iconKey)
                assertEquals(expected, draft.item?.originalIconKey)
                assertEquals(expected, draft.iconKey)
                assertEquals(IconDisplayMode.FOLLOW_THEME, draft.mode)
                assertEquals(false, draft.canRestore)
            }
        } finally {
            Dispatchers.resetMain()
        }
    }

    @Test
    fun importCallbackFiresOnlyOnSuccess() {
        val dispatcher = StandardTestDispatcher()
        Dispatchers.setMain(dispatcher)
        try {
            val repo = FakeCategories()
            val icons = FakeIcons()
            val model = CategoryViewModel(
                repo,
                SaveCategoryUseCase(repo),
                SetCategoryEnabledUseCase(repo),
                ReorderCategoriesUseCase(repo),
                icons
            )
            model.attach(object : LedgerHandle {
                override val invalidation = emptyFlow<AppError>()
            })
            model.edit(TransactionType.EXPENSE)
            var callbacks = 0
            icons.importError = AppError.INVALID_ICON_FILE
            model.importIcon(
                byteArrayOf(1),
                IconDisplayMode.FOLLOW_THEME,
                IconDisplayMode.ORIGINAL_COLOR
            ) { callbacks++ }
            dispatcher.scheduler.advanceUntilIdle()
            assertEquals(AppError.INVALID_ICON_FILE, model.editor.value?.error)
            assertEquals(0, callbacks)
            icons.importError = null
            model.importIcon(
                byteArrayOf(1),
                IconDisplayMode.FOLLOW_THEME,
                IconDisplayMode.ORIGINAL_COLOR
            ) { callbacks++ }
            dispatcher.scheduler.advanceUntilIdle()
            assertEquals(1, callbacks)
            assertNull(model.editor.value?.error)
        } finally {
            Dispatchers.resetMain()
        }
    }

    @Test
    fun warmRowsGiveWayToAllRowsAndOnlyCurrentEditorReceivesCount() {
        val dispatcher = StandardTestDispatcher()
        Dispatchers.setMain(dispatcher)
        try {
            val repo = FakeCategories()
            val type = TransactionType.EXPENSE
            val first = Category(1, type, "测试", "meal", true, true)
            val second = first.copy(id = 2, isEnabled = false)
            repo.rows = listOf(CategoryItem(first, 8), CategoryItem(second, 3))
            val model = CategoryViewModel(
                repo,
                SaveCategoryUseCase(repo),
                SetCategoryEnabledUseCase(repo),
                ReorderCategoriesUseCase(repo),
                FakeIcons()
            )
            val handle = object : LedgerHandle {
                override val invalidation = emptyFlow<AppError>()
            }
            model.attach(handle)
            assertNull(model.items.value)
            assertEquals(listOf(first), model.items.value ?: listOf(first))
            dispatcher.scheduler.runCurrent()
            assertEquals(listOf(first, second), model.items.value)
            model.edit(type)
            dispatcher.scheduler.runCurrent()
            assertEquals(emptyList<Long>(), repo.queries)
            model.edit(type, first)
            dispatcher.scheduler.runCurrent()
            assertNull(model.editor.value?.transactionCount)
            model.edit(type, second)
            dispatcher.scheduler.advanceUntilIdle()
            assertEquals(3, model.editor.value?.transactionCount)
            model.edit(type, first)
            dispatcher.scheduler.runCurrent()
            model.dismiss()
            dispatcher.scheduler.advanceUntilIdle()
            assertNull(model.editor.value)
            assertEquals(listOf(1L, 2L, 1L), repo.queries)
        } finally {
            Dispatchers.resetMain()
        }
    }

    @Test
    fun concurrentDisableInvalidatesDragAndKeepsGridKeysUnique() {
        val dispatcher = StandardTestDispatcher()
        Dispatchers.setMain(dispatcher)
        try {
            val type = TransactionType.EXPENSE
            val first = Category(1, type, "测试", "meal", true, true)
            val second = first.copy(id = 2)
            val updates = MutableStateFlow(listOf(first, second))
            val fake = FakeCategories()
            val repo = object : CategoryRepository by fake {
                override fun observeAll(handle: LedgerHandle) = updates
            }
            val model = CategoryViewModel(
                repo,
                SaveCategoryUseCase(repo),
                SetCategoryEnabledUseCase(repo),
                ReorderCategoriesUseCase(repo),
                FakeIcons()
            )
            model.attach(object : LedgerHandle {
                override val invalidation = emptyFlow<AppError>()
            })
            dispatcher.scheduler.runCurrent()
            assertEquals(true, model.begin(type, 1))
            model.moveTo(1, 1)
            val stale = requireNotNull(model.preview.value)
            updates.value = listOf(second, first.copy(isEnabled = false))
            dispatcher.scheduler.runCurrent()
            assertNull(model.preview.value)
            val (enabled, disabled) = categorySections(
                requireNotNull(model.items.value),
                stale,
                type
            )
            assertEquals(listOf(2L), enabled.map { it.id })
            assertEquals(listOf(1L), disabled.map { it.id })
            model.finish(true)
            dispatcher.scheduler.runCurrent()
            assertEquals(0, fake.orders.size)
            updates.value = emptyList()
            dispatcher.scheduler.runCurrent()
            assertEquals(emptyList<Category>(), model.items.value)
        } finally {
            Dispatchers.resetMain()
        }
    }

    @Test
    fun dragPreviewsEnabledTypeOnlyAndRollsBackOnFailure() {
        val dispatcher = StandardTestDispatcher()
        Dispatchers.setMain(dispatcher)
        try {
            val repo = FakeCategories()
            val type = TransactionType.EXPENSE
            val row = Category(1, type, "测试", "meal", true, true)
            repo.rows = listOf(
                row,
                row.copy(id = 2),
                row.copy(id = 3, isEnabled = false),
                row.copy(id = 4, type = TransactionType.INCOME)
            ).map { CategoryItem(it, 0) }
            val model =
                CategoryViewModel(
                    repo,
                    SaveCategoryUseCase(repo),
                    SetCategoryEnabledUseCase(repo),
                    ReorderCategoriesUseCase(repo),
                    FakeIcons()
                )
            model.attach(object : LedgerHandle {
                override val invalidation = emptyFlow<AppError>()
            })
            dispatcher.scheduler.runCurrent()
            assertEquals(false, model.begin(type, 3))
            assertEquals(true, model.begin(type, 1))
            model.moveTo(1, 1)
            model.moveTo(1, 1)
            model.moveTo(1, 5)
            assertEquals(listOf(2L, 1L), model.preview.value?.map { it.id })
            assertEquals(0, repo.orders.size)
            repo.orderResult = AppResult.Failure(AppError.WRITE_FAILED)
            model.finish(true)
            dispatcher.scheduler.runCurrent()
            assertEquals(repo.rows.map { it.category }, model.items.value)
            assertEquals(AppError.WRITE_FAILED, model.orderError.value)
            repo.orderResult = AppResult.Success(Unit)
            model.begin(type, 1)
            model.moveTo(1, 1)
            model.moveTo(1, 1)
            model.finish(true)
            dispatcher.scheduler.runCurrent()
            assertEquals(listOf(2L, 1L), repo.orders.last())
            assertEquals(listOf(2L, 1L, 3L, 4L), model.items.value?.map { it.id })
        } finally {
            Dispatchers.resetMain()
        }
    }

    @Test
    fun errorsStayLocalAndDuplicateOffersExactId() {
        val dispatcher = StandardTestDispatcher()
        Dispatchers.setMain(dispatcher)
        try {
            val repo = FakeCategories()
            val model = CategoryViewModel(
                repo,
                SaveCategoryUseCase(repo),
                SetCategoryEnabledUseCase(repo),
                ReorderCategoriesUseCase(repo),
                FakeIcons()
            )
            model.attach(object : LedgerHandle {
                override val invalidation = emptyFlow<AppError>()
            })
            val type = TransactionType.EXPENSE
            val category = Category(1, type, "测试", "meal", true, true)
            repo.rows = listOf(CategoryItem(category, 1))
            model.edit(type, category)
            model.setEnabled(false)
            dispatcher.scheduler.runCurrent()
            assertEquals(AppError.LAST_ENABLED_CATEGORY, model.editor.value?.error)
            model.submit("重复")
            dispatcher.scheduler.runCurrent()
            assertEquals(AppError.CATEGORY_DUPLICATE, model.editor.value?.error)
            model.edit(type)
            model.selectIcon("meal")
            model.submit(" 未定义 ")
            dispatcher.scheduler.runCurrent()
            assertEquals(AppError.CATEGORY_DUPLICATE, model.editor.value?.error)
            assertNull(model.editor.value?.duplicate)
            model.selectIcon("undefined")
            model.submit("测试")
            dispatcher.scheduler.runCurrent()
            assertEquals(AppError.INVALID_ICON, model.editor.value?.error)
            model.selectIcon("meal")
            model.submit("重复")
            dispatcher.scheduler.runCurrent()
            assertEquals(4L, model.editor.value?.duplicate)
            model.setEnabled(true)
            dispatcher.scheduler.runCurrent()
            assertEquals(4L, repo.activated)
            assertNull(model.editor.value)
            assertNull(model.fault.value)
        } finally {
            Dispatchers.resetMain()
        }
    }
}
