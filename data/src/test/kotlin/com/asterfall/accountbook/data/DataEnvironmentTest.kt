package com.asterfall.accountbook.data

import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.launch
import kotlinx.coroutines.test.runTest
import org.junit.Assert.assertEquals
import org.junit.Test

class DataEnvironmentTest {
    @Test
    fun coroutineTestDispatcherDeliversUpdates() = runTest {
        val state = MutableStateFlow("initial")
        val observed = CompletableDeferred<String>()
        launch { observed.complete(state.first { it != "initial" }) }
        state.value = "ready"
        assertEquals("ready", observed.await())
    }
}
