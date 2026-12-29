package com.asterfall.accountbook

import android.Manifest
import android.content.Context
import android.content.ContextWrapper
import android.content.pm.PackageManager
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.junit4.createAndroidComposeRule
import androidx.compose.ui.test.onAllNodesWithContentDescription
import androidx.compose.ui.test.onNodeWithContentDescription
import androidx.test.ext.junit.runners.AndroidJUnit4
import com.asterfall.accountbook.feature.capture.BankSmsReceiver
import com.asterfall.accountbook.feature.capture.BillAccessibilityService
import com.asterfall.accountbook.feature.capture.BillNotificationListenerService
import com.asterfall.accountbook.feature.capture.BillSyncStopReceiver
import com.asterfall.accountbook.feature.capture.CaptureBootReceiver
import com.asterfall.accountbook.feature.capture.CaptureStatusChecker
import com.asterfall.accountbook.feature.capture.CaptureUndoReceiver
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith

@RunWith(AndroidJUnit4::class)
class StartupTest {
    @get:Rule
    val compose = createAndroidComposeRule<MainActivity>()

    @Test
    fun mergedManifestProtectsCaptureComponents() {
        val app = compose.activity.application
        val flags = PackageManager.GET_PERMISSIONS or PackageManager.GET_RECEIVERS or
            PackageManager.GET_SERVICES
        val info = app.packageManager.getPackageInfo(app.packageName, flags)
        val permissions = info.requestedPermissions.orEmpty().toSet()
        val forbidden = setOf(
            Manifest.permission.INTERNET,
            Manifest.permission.ACCESS_NETWORK_STATE,
            Manifest.permission.FOREGROUND_SERVICE,
            Manifest.permission.BIND_ACCESSIBILITY_SERVICE
        )
        assertTrue(permissions.intersect(forbidden).isEmpty())
        assertTrue(Manifest.permission.RECEIVE_SMS in permissions)
        assertTrue(Manifest.permission.READ_SMS in permissions)
        assertTrue(Manifest.permission.POST_NOTIFICATIONS in permissions)
        assertTrue(Manifest.permission.REQUEST_IGNORE_BATTERY_OPTIMIZATIONS in permissions)
        assertTrue(Manifest.permission.RECEIVE_BOOT_COMPLETED in permissions)
        val receivers = info.receivers.orEmpty()
        assertTrue(receivers.single { it.name == CaptureBootReceiver::class.java.name }.exported)
        val sms = receivers.single { it.name == BankSmsReceiver::class.java.name }
        assertTrue(sms.exported)
        assertEquals(Manifest.permission.BROADCAST_SMS, sms.permission)
        assertFalse(receivers.single { it.name == CaptureUndoReceiver::class.java.name }.exported)
        val services = info.services.orEmpty()
        assertFalse(receivers.single { it.name == BillSyncStopReceiver::class.java.name }.exported)
        val bill = services.single {
            it.permission ==
                Manifest.permission.BIND_ACCESSIBILITY_SERVICE
        }
        assertEquals(BillAccessibilityService::class.java.name, bill.name)
        assertFalse(bill.exported)
        val listener = services.single {
            it.name == BillNotificationListenerService::class.java.name
        }
        assertEquals(Manifest.permission.BIND_NOTIFICATION_LISTENER_SERVICE, listener.permission)
    }

    @Test
    fun missingOrDeniedPowerServiceOnlyDisablesBatteryExemption() {
        val app = compose.activity.application
        val expected = CaptureStatusChecker.read(app).copy(ignoringBattery = false)
        for (denied in listOf(false, true)) {
            val context = object : ContextWrapper(app) {
                override fun getSystemService(name: String): Any? {
                    if (name != Context.POWER_SERVICE) return super.getSystemService(name)
                    if (denied) throw SecurityException()
                    return null
                }
            }
            assertEquals(expected, CaptureStatusChecker.read(context))
        }
    }

    @Test
    fun debugAppHasNoInternetPermissionAndSurvivesRecreation() {
        val app = compose.activity.application
        assertTrue(app is AccountBookApplication)
        assertEquals("com.asterfall.accountbook.debug", app.packageName)
        assertEquals(
            PackageManager.PERMISSION_DENIED,
            app.checkSelfPermission(Manifest.permission.INTERNET)
        )
        val label = app.getString(R.string.add_entry)
        fun awaitLedger() {
            compose.waitUntil(10_000) {
                compose.onAllNodesWithContentDescription(label).fetchSemanticsNodes().isNotEmpty()
            }
            compose.onNodeWithContentDescription(label).assertIsDisplayed()
        }
        awaitLedger()
        compose.activityRule.scenario.recreate()
        awaitLedger()
    }
}
