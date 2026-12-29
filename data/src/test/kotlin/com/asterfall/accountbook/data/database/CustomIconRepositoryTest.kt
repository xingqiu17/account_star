package com.asterfall.accountbook.data.database

import com.asterfall.accountbook.data.database.dao.CustomIconDao
import com.asterfall.accountbook.data.database.dao.LibraryRow
import com.asterfall.accountbook.data.database.entity.CustomIconEntity
import com.asterfall.accountbook.data.icon.WebpIconValidator
import com.asterfall.accountbook.data.icon.fullIcon
import com.asterfall.accountbook.data.icon.solid
import com.asterfall.accountbook.domain.model.CategoryIconKeys
import com.asterfall.accountbook.domain.model.IconDisplayMode
import com.asterfall.accountbook.domain.result.AppError
import kotlinx.coroutines.flow.emptyFlow
import org.junit.Assert.assertEquals
import org.junit.Assert.assertThrows
import org.junit.Test

class CustomIconRepositoryTest {
    private val references = mutableSetOf<String>()
    private val rows = mutableMapOf<String, CustomIconEntity>()
    private val dao = object : CustomIconDao {
        override fun observeLibrary() = emptyFlow<List<LibraryRow>>()
        override suspend fun findBytes(iconKey: String) = rows[iconKey]?.imageBytes
        override fun count() = rows.size
        override fun findBySha256(sha256: String) =
            rows.values.firstOrNull { it.contentSha256 == sha256 }?.meta()
        override fun exists(key: String) = key in rows
        override fun replaceIcon(key: String, fallback: String) {
            assertEquals("fallback", fallback)
            references.remove(key)
        }
        override fun insert(icon: CustomIconEntity) {
            check(rows.put(icon.iconKey, icon) == null)
        }
        override fun delete(key: String) = if (rows.remove(key) != null) 1 else 0
    }
    private var revision = 0
    private val validator = WebpIconValidator()
    private fun add(bytes: ByteArray, mode: IconDisplayMode = IconDisplayMode.ORIGINAL_COLOR) =
        dao.importIcon(bytes, mode, validator) { revision++ }

    private fun rejected(error: AppError, block: () -> Unit) {
        val before = revision
        val failure = assertThrows(Rejected::class.java) { block() }
        assertEquals(error, failure.error)
        assertEquals(before, revision)
    }

    @Test
    fun onlySuccessfulLibraryChangesAdvanceEvenAtCapacity() {
        val image = fullIcon(0)
        val first = add(image)
        rejected(AppError.INVALID_ICON_FILE) { add(image + 0) }
        rejected(AppError.INVALID_ICON_FILE) { add(ByteArray(40)) }
        repeat(CategoryIconKeys.MAX_CUSTOM_ICONS - 1) { add(solid(it)) }
        assertEquals(300, revision)
        assertEquals(first, add(image, IconDisplayMode.FOLLOW_THEME))
        assertEquals(300, revision)
        rejected(AppError.ICON_LIMIT_REACHED) { add(solid(301)) }
        references.add(first.iconKey)
        rejected(AppError.INVALID_ICON) { dao.deleteIcon("meal") { revision++ } }
        dao.deleteIcon(first.iconKey) { revision++ }
        assertEquals(emptySet<String>(), references)
        assertEquals(301, revision)
        assertEquals(299, dao.count())
        rejected(AppError.INVALID_ICON) { dao.deleteIcon(first.iconKey) { revision++ } }
    }
}
