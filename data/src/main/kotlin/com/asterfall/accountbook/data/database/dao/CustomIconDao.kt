package com.asterfall.accountbook.data.database.dao

import androidx.room.Dao
import androidx.room.Embedded
import androidx.room.Insert
import androidx.room.Query
import com.asterfall.accountbook.data.database.entity.CustomIconEntity
import com.asterfall.accountbook.domain.model.CustomIconMeta
import kotlinx.coroutines.flow.Flow

internal data class LibraryRow(@Embedded val meta: CustomIconMeta, val inUse: Boolean)

// SQLite 对 BLOB 的 length() 只读取记录头；列表游标不投影图片内容。
private const val META = """SELECT i.icon_key AS iconKey, i.content_sha256 AS contentSha256,
    i.default_display_mode AS defaultDisplayMode, i.created_at AS createdAt,
    length(i.image_bytes) AS byteSize"""
internal const val LIBRARY = META + """, i.icon_key IN (
    SELECT icon_key FROM categories UNION SELECT original_icon_key FROM categories) AS inUse
    FROM custom_icons i ORDER BY i.created_at DESC, i.icon_key"""
internal const val REFERENCED = """SELECT EXISTS(SELECT 1 FROM categories
    WHERE icon_key=:key OR original_icon_key=:key)"""

@Dao
internal interface CustomIconDao {
    @Query(LIBRARY)
    fun observeLibrary(): Flow<List<LibraryRow>>

    @Query("SELECT image_bytes FROM custom_icons WHERE icon_key=:iconKey")
    suspend fun findBytes(iconKey: String): ByteArray?

    @Query("SELECT COUNT(*) FROM custom_icons")
    fun count(): Int

    @Query(META + " FROM custom_icons i WHERE i.content_sha256=:sha256")
    fun findBySha256(sha256: String): CustomIconMeta?

    @Query("SELECT EXISTS(SELECT 1 FROM custom_icons WHERE icon_key=:key)")
    fun exists(key: String): Boolean

    @Query(REFERENCED)
    fun isReferenced(key: String): Boolean

    @Insert
    fun insert(icon: CustomIconEntity)

    @Query("DELETE FROM custom_icons WHERE icon_key=:key")
    fun delete(key: String): Int
}
