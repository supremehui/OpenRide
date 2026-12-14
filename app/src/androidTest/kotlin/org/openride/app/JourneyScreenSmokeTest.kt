package org.openride.app

import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.junit4.createAndroidComposeRule
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performScrollTo
import org.junit.Rule
import org.junit.Test

/** Navigation only. Does not issue vehicle commands or request location samples. */
class JourneyScreenSmokeTest {
    @get:Rule val compose = createAndroidComposeRule<MainActivity>()
    @Test fun journeysAndAddonSettingsAreReachable() {
        compose.onNodeWithText("骑行", useUnmergedTree = true).performClick()
        compose.onNodeWithText("今日骑行").assertIsDisplayed()
        compose.onNodeWithText("记录充电").assertIsDisplayed()
        compose.onNodeWithText("设置", useUnmergedTree = true).performClick()
        compose.onNodeWithText("连接实时胶囊").performScrollTo().assertIsDisplayed()
        compose.onNodeWithText("上电后自动记录骑行").performScrollTo().assertIsDisplayed()
    }
}
