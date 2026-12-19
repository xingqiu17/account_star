package com.asterfall.accountbook

import android.Manifest
import android.content.pm.PackageManager
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.junit4.createAndroidComposeRule
import androidx.compose.ui.test.onAllNodesWithContentDescription
import androidx.compose.ui.test.onNodeWithContentDescription
import androidx.test.ext.junit.runners.AndroidJUnit4
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith

@RunWith(AndroidJUnit4::class)
class StartupTest {
    @get:Rule
    val compose = createAndroidComposeRule<MainActivity>()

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
