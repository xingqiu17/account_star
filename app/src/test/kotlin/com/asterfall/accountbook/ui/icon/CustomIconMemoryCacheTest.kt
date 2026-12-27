@file:Suppress("MagicNumber")

package com.asterfall.accountbook.ui.icon

import androidx.compose.ui.graphics.ImageBitmap
import com.asterfall.accountbook.domain.model.Category
import com.asterfall.accountbook.domain.model.TransactionType
import com.asterfall.accountbook.domain.repository.LedgerHandle
import com.asterfall.accountbook.domain.result.AppError
import com.asterfall.accountbook.feature.settings.FakeIcons
import java.lang.reflect.Proxy
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.async
import kotlinx.coroutines.flow.emptyFlow
import kotlinx.coroutines.test.StandardTestDispatcher
import kotlinx.coroutines.test.runCurrent
import kotlinx.coroutines.test.runTest
import kotlinx.coroutines.withContext
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotSame
import org.junit.Assert.assertNull
import org.junit.Assert.assertSame
import org.junit.Assert.assertTrue
import org.junit.Test

@OptIn(ExperimentalCoroutinesApi::class)
class CustomIconMemoryCacheTest {
    private class Handle : LedgerHandle {
        override val invalidation = emptyFlow<AppError>()
        override var isReplaced = false
    }

    private val image = Proxy.newProxyInstance(
        ImageBitmap::class.java.classLoader,
        arrayOf(ImageBitmap::class.java)
    ) { _, _, _ -> error("Unexpected bitmap access") } as ImageBitmap

    @Test
    fun bothEpochAndHandleIdentityInvalidateSession() {
        val cache = CustomIconMemoryCache(FakeIcons())
        val handle = Handle()
        val first = cache.bind(handle, 1)
        assertSame(first, cache.bind(handle, 1))
        val second = cache.bind(handle, 2)
        assertNotSame(first, second)
        cache.release(first)
        assertSame(second, cache.bind(handle, 2))
        val third = cache.bind(Handle(), 2)
        assertNotSame(second, third)
        cache.release(third)
    }

    @Test
    fun mergesMissesAndNeverRepopulatesAfterClose() = runTest {
        val scope = CoroutineScope(SupervisorJob() + StandardTestDispatcher(testScheduler))
        val gate = CompletableDeferred<Unit>()
        var reads = 0
        val session = IconSession(Handle(), 1, scope) {
            reads++
            if (it == "late") withContext(NonCancellable) { gate.await() }
            image
        }
        val one = async { session.load("key") }
        val two = async { session.load("key") }
        assertSame(image, one.await())
        assertSame(image, two.await())
        assertSame(image, session.peek("key"))
        assertEquals(1, reads)
        val pending = async { session.load("late") }
        runCurrent()
        assertEquals(2, reads)
        session.close()
        gate.complete(Unit)
        pending.join()
        assertTrue(pending.isCancelled)
        assertNull(session.peek("late"))
        assertNull(session.peek("key"))
        assertNull(session.load("late"))
    }

    @Test
    fun warmsOnlyTwentyFourDistinctEnabledKeysAndEvictsOldest() = runTest {
        val handle = Handle()
        val keys = (0..65).map { "custom:" + it.toString().padStart(32, '0') }
        val categories = keys.mapIndexed { i, key ->
            Category(i.toLong(), TransactionType.INCOME, "测试", key, false, i > 0)
        }
        val session = IconSession(handle, 2, backgroundScope) { image }
        session.warm(categories.take(3) + categories)
        assertNull(session.peek(keys.first()))
        assertSame(image, session.peek(keys[24]))
        assertNull(session.peek(keys[25]))
        keys.drop(25).forEach { session.load(it) }
        assertNull(session.peek(keys[1]))
        assertSame(image, session.peek(keys.last()))
        handle.isReplaced = true
        assertNull(session.peek(keys.last()))
    }
}
