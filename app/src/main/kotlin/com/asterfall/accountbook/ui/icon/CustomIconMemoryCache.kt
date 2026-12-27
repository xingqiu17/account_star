package com.asterfall.accountbook.ui.icon

import android.graphics.BitmapFactory
import androidx.collection.LruCache
import androidx.compose.runtime.staticCompositionLocalOf
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.graphics.asImageBitmap
import androidx.lifecycle.ViewModel
import com.asterfall.accountbook.domain.model.Category
import com.asterfall.accountbook.domain.model.CategoryIconKeys
import com.asterfall.accountbook.domain.repository.CustomIconRepository
import com.asterfall.accountbook.domain.repository.LedgerHandle
import dagger.hilt.android.lifecycle.HiltViewModel
import javax.inject.Inject
import javax.inject.Singleton
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.CoroutineStart
import kotlinx.coroutines.Deferred
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.async
import kotlinx.coroutines.cancel
import kotlinx.coroutines.sync.Semaphore
import kotlinx.coroutines.sync.withPermit

internal val LocalCustomIconLoader = staticCompositionLocalOf<IconSession?> { null }

@HiltViewModel
internal class IconHost @Inject constructor(val cache: CustomIconMemoryCache) : ViewModel()

@Singleton
internal class CustomIconMemoryCache @Inject constructor(
    private val repository: CustomIconRepository
) {
    private var active: IconSession? = null

    @Synchronized
    fun bind(handle: LedgerHandle, epoch: Long): IconSession {
        val current = active
        if (current != null && current.handle === handle && current.epoch == epoch) return current
        current?.close()
        return IconSession(handle, epoch) { key ->
            repository.loadBytes(handle, key)?.let {
                BitmapFactory.decodeByteArray(it, 0, it.size)?.asImageBitmap()
            }
        }.also { active = it }
    }

    @Synchronized
    fun release(session: IconSession) {
        if (active === session) {
            active = null
            session.close()
        }
    }
}

private const val CACHE_SIZE = 64
private const val WARM_LIMIT = 24

// 会话独占缓存和在途表；切库后即使旧 DAO 返回，也拿不到新代次的写入入口。
internal class IconSession(
    val handle: LedgerHandle,
    val epoch: Long,
    private val scope: CoroutineScope = CoroutineScope(
        SupervisorJob() + Dispatchers.IO.limitedParallelism(2)
    ),
    private val decode: suspend (String) -> ImageBitmap?
) {
    private val cache = LruCache<String, ImageBitmap>(CACHE_SIZE)
    private val pending = mutableMapOf<String, Deferred<ImageBitmap?>>()
    private val permits = Semaphore(2)
    private var closed = false

    @Synchronized
    fun peek(key: String) = if (closed || handle.isReplaced) null else cache[key]

    suspend fun load(key: String): ImageBitmap? {
        val request = synchronized(this) {
            val hit = peek(key)
            if (closed || handle.isReplaced || hit != null) return hit
            pending.getOrPut(key) {
                scope.async(start = CoroutineStart.LAZY) { fetch(key) }
            }
        }
        return request.await()
    }

    private suspend fun fetch(key: String): ImageBitmap? {
        val image = try {
            permits.withPermit { decode(key) }
        } catch (cancel: CancellationException) {
            throw cancel
        } catch (_: Exception) {
            null
        }
        return synchronized(this) {
            pending.remove(key)
            if (closed || handle.isReplaced || image == null) return null
            cache.put(key, image)
            image
        }
    }

    suspend fun warm(categories: List<Category>) {
        categories.asSequence().filter { it.isEnabled }.map { it.iconKey }
            .filter(CategoryIconKeys::isCustomKey).distinct().take(WARM_LIMIT)
            .forEach { load(it) }
    }

    @Synchronized
    fun close() {
        closed = true
        cache.evictAll()
        pending.clear()
        scope.cancel()
    }
}
