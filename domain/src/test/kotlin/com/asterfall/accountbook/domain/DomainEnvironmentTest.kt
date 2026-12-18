package com.asterfall.accountbook.domain

import kotlinx.coroutines.flow.asFlow
import kotlinx.coroutines.flow.toList
import kotlinx.coroutines.test.runTest
import org.junit.Assert.assertEquals
import org.junit.Assert.assertThrows
import org.junit.Test

class DomainEnvironmentTest {
    @Test
    fun flowRunsWithoutAndroidRuntime() = runTest {
        assertThrows(ClassNotFoundException::class.java) {
            Class.forName("android.app.Application")
        }
        val values = listOf("first", "second")
        assertEquals(values, values.asFlow().toList())
    }
}
