package com.asterfall.accountbook.domain

import com.asterfall.accountbook.domain.model.Category
import com.asterfall.accountbook.domain.model.CategoryIconKeys
import com.asterfall.accountbook.domain.model.IconDisplayMode
import com.asterfall.accountbook.domain.model.TransactionType
import com.asterfall.accountbook.domain.repository.CategoryRepository
import com.asterfall.accountbook.domain.repository.CategorySaveResult
import com.asterfall.accountbook.domain.repository.LedgerHandle
import com.asterfall.accountbook.domain.repository.NameTransfer
import com.asterfall.accountbook.domain.result.AppError
import com.asterfall.accountbook.domain.usecase.ledger.SaveCategoryUseCase
import kotlinx.coroutines.flow.emptyFlow
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertThrows
import org.junit.Assert.assertTrue
import org.junit.Test

class CategoryIconsTest {
    private val hash = "ab12".repeat(16)
    private val key = CategoryIconKeys.customKeyFromSha256(hash)
    private val color = IconDisplayMode.ORIGINAL_COLOR
    private val type = TransactionType.EXPENSE

    @Test
    fun onlyLowercaseContentAddressesAreSelectableOutsideTheCatalog() {
        assertEquals("custom:" + hash.take(32), key)
        assertTrue(CategoryIconKeys.isSelectableOrCustom(key))
        assertFalse(CategoryIconKeys.isCustomKey("meal"))
        for (bad in listOf("undefined", key.uppercase(), key.dropLast(1), key + "0", "../$key")) {
            assertFalse(CategoryIconKeys.isSelectableOrCustom(bad))
        }
        for (bad in listOf(hash.uppercase(), hash.take(32), "z".repeat(64))) {
            assertThrows(IllegalArgumentException::class.java) {
                CategoryIconKeys.customKeyFromSha256(bad)
            }
        }
    }

    @Test
    fun builtInAndHiddenIconsCannotRetainColor() {
        for (icon in CategoryIconKeys.all) {
            assertThrows(IllegalArgumentException::class.java) {
                Category(1, type, "甲", icon, true, false, iconDisplayMode = color)
            }
        }
    }

    @Test
    fun saveNormalizesOnlyBuiltInsAndPreservesFirstColorWhenEditing() = runBlocking {
        val handle = object : LedgerHandle {
            override val invalidation = emptyFlow<AppError>()
        }
        val repository = RecordingCategories()
        val save = SaveCategoryUseCase(repository)
        val failed = CategorySaveResult.Failed(AppError.INVALID_ICON)
        assertEquals(failed, save(handle, type, "甲", "undefined"))
        assertEquals(failed, save(handle, type, "甲", "fallback"))
        save(handle, type, "甲", key, iconDisplayMode = color)
        val initial = repository.row
        assertEquals(key, initial.originalIconKey)
        assertEquals(color, initial.originalIconDisplayMode)
        save(handle, type, "乙", "meal", initial.id, color)
        assertEquals(IconDisplayMode.FOLLOW_THEME, repository.row.iconDisplayMode)
        assertEquals(key, repository.row.originalIconKey)
        assertEquals(color, repository.row.originalIconDisplayMode)
        save(handle, type, "甲", key, initial.id, color)
        assertEquals(initial, repository.row)
        assertEquals(failed, save(handle, type, "甲", "undefined", initial.id))
        save(handle, type, "乙", "fallback", initial.id, color)
        assertEquals("fallback", repository.row.iconKey)
        assertEquals(IconDisplayMode.FOLLOW_THEME, repository.row.iconDisplayMode)
    }
}

private class RecordingCategories : CategoryRepository {
    lateinit var row: Category

    override suspend fun create(
        handle: LedgerHandle,
        type: TransactionType,
        name: String,
        iconKey: String,
        iconDisplayMode: IconDisplayMode
    ): CategorySaveResult {
        row = Category(1, type, name, iconKey, false, true, iconDisplayMode = iconDisplayMode)
        return CategorySaveResult.Saved(row.id)
    }

    override suspend fun update(
        handle: LedgerHandle,
        id: Long,
        name: String,
        iconKey: String,
        iconDisplayMode: IconDisplayMode
    ): CategorySaveResult {
        row = row.copy(name = name, iconKey = iconKey, iconDisplayMode = iconDisplayMode)
        return CategorySaveResult.Saved(id)
    }

    override fun enabled(handle: LedgerHandle) = error("unexpected")
    override fun observeAll(handle: LedgerHandle) = error("unexpected")
    override fun observeAllWithCount(handle: LedgerHandle) = error("unexpected")
    override fun nameGroups(handle: LedgerHandle, type: TransactionType) = error("unused")
    override suspend fun transfer(handle: LedgerHandle, request: NameTransfer) = error("unused")
    override suspend fun removeCategory(
        handle: LedgerHandle,
        source: Category,
        expectedCount: Int,
        targetId: Long?
    ) = error("unused")
    override suspend fun usage(handle: LedgerHandle, categoryId: Long) = error("unexpected")
    override suspend fun rename(handle: LedgerHandle, id: Long, name: String) = error("unexpected")
    override suspend fun setEnabled(handle: LedgerHandle, id: Long, enabled: Boolean) =
        error("unexpected")
    override suspend fun reorder(
        handle: LedgerHandle,
        type: TransactionType,
        orderedIds: List<Long>
    ) = error("unexpected")
}
