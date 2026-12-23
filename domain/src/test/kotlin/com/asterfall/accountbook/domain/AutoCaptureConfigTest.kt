package com.asterfall.accountbook.domain

import com.asterfall.accountbook.domain.model.AutoCaptureConfig
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Test

class AutoCaptureConfigTest {
    @Test
    fun accessibilityDefaultsOff() {
        val config = AutoCaptureConfig(masterEnabled = true)
        assertFalse(config.accessibilityEnabled)
        assertFalse(config.wechatAccessibilityEnabled)
        assertFalse(config.alipayAccessibilityEnabled)
    }

    @Test
    fun keepAliveRequiresAllThreeSwitches() {
        assertFalse(AutoCaptureConfig().keepAliveEnabled)
        val values = listOf(false, true)
        for (master in values) {
            for (listener in values) {
                for (keepAlive in values) {
                    val config = AutoCaptureConfig(master, listener, keepAliveEnabled = keepAlive)
                    assertEquals(master && listener && keepAlive, config.shouldKeepAlive)
                }
            }
        }
    }
}
