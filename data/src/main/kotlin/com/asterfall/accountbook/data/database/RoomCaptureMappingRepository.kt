package com.asterfall.accountbook.data.database

import com.asterfall.accountbook.data.database.entity.CaptureMappingEntity
import com.asterfall.accountbook.domain.model.CaptureMapping
import com.asterfall.accountbook.domain.model.TransactionType
import com.asterfall.accountbook.domain.model.ValidatedCaptureMapping
import com.asterfall.accountbook.domain.repository.CaptureMappingRepository
import com.asterfall.accountbook.domain.repository.LedgerHandle
import com.asterfall.accountbook.domain.result.AppError
import com.asterfall.accountbook.domain.result.AppResult
import com.asterfall.accountbook.domain.rule.CaptureMappingRules
import kotlinx.coroutines.flow.map

class RoomCaptureMappingRepository(private val manager: LedgerSessionManager) :
    CaptureMappingRepository {
    override fun observe(handle: LedgerHandle, type: TransactionType) =
        handle.session.database.mappingDao().observe(type).map { rows ->
            rows.map(CaptureMappingEntity::toDomain)
        }

    override suspend fun save(
        handle: LedgerHandle,
        mapping: ValidatedCaptureMapping,
        expected: CaptureMapping?
    ): AppResult<Long> = manager.change(handle) {
        val dao = database.mappingDao()
        if (mapping.id != expected?.id) throw Rejected(AppError.TRANSACTION_CONFLICT)
        val previous = expected?.let { current(it) }
        if (previous != null && previous.type != mapping.type) {
            throw Rejected(AppError.MAPPING_NOT_FOUND)
        }

        val match = dao.find(mapping.type, mapping.normalizedSourceName)
        if (match != null && match.id != mapping.id) throw Rejected(AppError.MAPPING_DUPLICATE)
        mapping.targetCategoryId?.let { id ->
            val category = database.categories().find(id)?.model()
                ?: throw Rejected(AppError.INVALID_CATEGORY)
            val originalId = previous?.targetCategoryId
            if (!CaptureMappingRules.acceptsCategory(mapping.type, category, originalId)) {
                throw Rejected(AppError.INVALID_CATEGORY)
            }
        }
        val row = CaptureMappingEntity(
            mapping.id ?: 0L,
            mapping.type,
            mapping.sourceName,
            mapping.normalizedSourceName,
            mapping.targetName,
            mapping.targetCategoryId
        )
        if (previous == null) {
            mappingIds.insert(this) { dao.insert(row.copy(id = it)) }.also { advance() }
        } else {
            if (previous != row) advance(dao.update(row))
            previous.id
        }
    }

    override suspend fun delete(handle: LedgerHandle, expected: CaptureMapping) =
        manager.change(handle) {
            advance(database.mappingDao().delete(current(expected).id))
        }

    private fun LedgerSession.current(expected: CaptureMapping): CaptureMappingEntity =
        database.mappingDao().byId(expected.id)?.takeIf { it.toDomain() == expected }
            ?: throw Rejected(AppError.TRANSACTION_CONFLICT)
}
