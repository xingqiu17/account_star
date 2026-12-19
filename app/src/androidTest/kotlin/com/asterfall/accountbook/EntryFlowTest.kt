package com.asterfall.accountbook

import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.hasSetTextAction
import androidx.compose.ui.test.junit4.createAndroidComposeRule
import androidx.compose.ui.test.onAllNodesWithContentDescription
import androidx.compose.ui.test.onAllNodesWithText
import androidx.compose.ui.test.onNodeWithContentDescription
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performImeAction
import androidx.compose.ui.test.performScrollTo
import androidx.compose.ui.test.performTextInput
import org.junit.Rule
import org.junit.Test

class EntryFlowTest {
    @get:Rule
    val compose = createAndroidComposeRule<MainActivity>()

    @Test
    fun openFormRejectThirdDecimalAndSaveExpense() {
        check(compose.activity.application is IsolatedApplication)
        val label = compose.activity.getString(R.string.add_entry)
        compose.waitUntil(10_000) {
            compose.onAllNodesWithContentDescription(label).fetchSemanticsNodes().isNotEmpty()
        }
        compose.onNodeWithContentDescription(label).performClick()
        compose.waitUntil(10_000) {
            compose.onAllNodesWithText("餐饮").fetchSemanticsNodes().isNotEmpty()
        }
        compose.onNodeWithText("餐饮").performClick()
        for (digit in "1000.203") {
            compose.onNodeWithText(digit.toString()).performScrollTo().performClick()
        }
        compose.onNodeWithText("1000.20").performScrollTo().assertIsDisplayed()
        compose.onNode(hasSetTextAction()).performScrollTo().performTextInput("测试餐饮")
        compose.onNode(hasSetTextAction()).performImeAction()
        compose.onNodeWithText("保存").performClick()
        compose.waitUntil(10_000) {
            compose.onAllNodesWithContentDescription(label).fetchSemanticsNodes().isNotEmpty()
        }
        compose.waitUntil(10_000) {
            compose.onAllNodesWithText(
                "−1,000.2",
                useUnmergedTree = true
            ).fetchSemanticsNodes().isNotEmpty()
        }
        compose.onNodeWithText("−1,000.2", useUnmergedTree = true).assertIsDisplayed()
    }
}
