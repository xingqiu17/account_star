package com.asterfall.accountbook.data

import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith

@RunWith(AndroidJUnit4::class)
class StorageEnvironmentTest {
    @Test
    fun privateFilesDirectoryIsAvailable() {
        val directory = InstrumentationRegistry.getInstrumentation().targetContext.filesDir
        assertTrue(directory.isDirectory && directory.canWrite())
    }
}
