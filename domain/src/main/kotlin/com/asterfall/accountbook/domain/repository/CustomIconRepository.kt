package com.asterfall.accountbook.domain.repository

import com.asterfall.accountbook.domain.model.CustomIconEntry
import com.asterfall.accountbook.domain.model.CustomIconMeta
import com.asterfall.accountbook.domain.model.IconDisplayMode
import com.asterfall.accountbook.domain.result.AppResult
import kotlinx.coroutines.flow.Flow

interface CustomIconRepository {
    fun observeLibrary(handle: LedgerHandle): Flow<List<CustomIconEntry>>
    suspend fun loadBytes(handle: LedgerHandle, iconKey: String): ByteArray?
    suspend fun importIcon(
        handle: LedgerHandle,
        webpBytes: ByteArray,
        defaultDisplayMode: IconDisplayMode
    ): AppResult<CustomIconMeta>
    suspend fun deleteIcon(handle: LedgerHandle, iconKey: String): AppResult<Unit>
}
