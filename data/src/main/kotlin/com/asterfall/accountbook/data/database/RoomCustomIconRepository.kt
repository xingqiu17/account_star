package com.asterfall.accountbook.data.database

import com.asterfall.accountbook.data.backup.hex
import com.asterfall.accountbook.data.database.dao.CustomIconDao
import com.asterfall.accountbook.data.database.entity.CustomIconEntity
import com.asterfall.accountbook.data.icon.WebpIconValidator
import com.asterfall.accountbook.domain.model.CategoryIconKeys
import com.asterfall.accountbook.domain.model.CustomIconEntry
import com.asterfall.accountbook.domain.model.CustomIconMeta
import com.asterfall.accountbook.domain.model.IconDisplayMode
import com.asterfall.accountbook.domain.repository.CustomIconRepository
import com.asterfall.accountbook.domain.repository.LedgerHandle
import com.asterfall.accountbook.domain.result.AppError
import java.security.MessageDigest
import kotlinx.coroutines.flow.map

class RoomCustomIconRepository(private val manager: LedgerSessionManager) : CustomIconRepository {
    override fun observeLibrary(handle: LedgerHandle) =
        handle.session.database.customIcons().observeLibrary().map { rows ->
            rows.map { CustomIconEntry(it.meta, it.inUse) }
        }

    override suspend fun loadBytes(handle: LedgerHandle, iconKey: String) =
        handle.session.database.customIcons().findBytes(iconKey)

    override suspend fun importIcon(
        handle: LedgerHandle,
        webpBytes: ByteArray,
        defaultDisplayMode: IconDisplayMode
    ) = manager.change(handle) {
        val dao = database.customIcons()
        dao.importIcon(webpBytes, defaultDisplayMode, WebpIconValidator.android) {
            advance()
        }
    }

    override suspend fun deleteIcon(handle: LedgerHandle, iconKey: String) =
        manager.change(handle) {
            database.customIcons().deleteIcon(iconKey) { advance() }
        }
}

// 仅在会话写事务内调用；先查重，满库仍可复用已有图标及其默认显示模式。
internal fun CustomIconDao.importIcon(
    bytes: ByteArray,
    mode: IconDisplayMode,
    validator: WebpIconValidator,
    advance: () -> Unit
): CustomIconMeta {
    val image = validator.checkedCopy(bytes)
    val hash = MessageDigest.getInstance("SHA-256").apply { update(image) }.hex()
    findBySha256(hash)?.let { return it }
    if (count() >= CategoryIconKeys.MAX_CUSTOM_ICONS) throw Rejected(AppError.ICON_LIMIT_REACHED)
    val key = CategoryIconKeys.customKeyFromSha256(hash)
    if (exists(key)) throw Rejected(AppError.INVALID_ICON_FILE)
    val row = CustomIconEntity(key, hash, mode, image, System.currentTimeMillis())
    insert(row)
    advance()
    return row.meta()
}

private fun WebpIconValidator.checkedCopy(bytes: ByteArray): ByteArray {
    if (bytes.size > CategoryIconKeys.MAX_CUSTOM_ICON_BYTES) {
        throw Rejected(AppError.INVALID_ICON_FILE)
    }
    return bytes.copyOf().also {
        if (!isValid(it)) throw Rejected(AppError.INVALID_ICON_FILE)
    }
}

internal fun CustomIconDao.deleteIcon(key: String, advance: () -> Unit) {
    if (!CategoryIconKeys.isCustomKey(key) || !exists(key)) throw Rejected(AppError.INVALID_ICON)
    replaceIcon(key, CategoryIconKeys.FALLBACK_ICON_KEY)
    if (delete(key) != 1) throw Rejected(AppError.INVALID_ICON)
    advance()
}
