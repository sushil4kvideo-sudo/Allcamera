package com.example

import android.content.Context
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.junit4.createAndroidComposeRule
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performScrollTo
import androidx.test.core.app.ApplicationProvider
import org.junit.Assert.assertEquals
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [36])
class ExampleRobolectricTest {

    @get:Rule
    val composeRule = createAndroidComposeRule<MainActivity>()

    @Test
    fun `app name matches Droid Space`() {
        val context = ApplicationProvider.getApplicationContext<Context>()
        assertEquals("Droid Space", context.getString(R.string.app_name))
    }

    @Test
    fun `dashboard renders and navigates to devices, camera, and crash diagnosis`() {
        composeRule.waitForIdle()
        composeRule.onNodeWithText("Droid Space").assertIsDisplayed()

        composeRule.onNodeWithTag("nav_tab_device_manager").performClick()
        composeRule.waitForIdle()
        composeRule.onNodeWithText("Virtual Device Manager").assertIsDisplayed()

        composeRule.onNodeWithTag("nav_tab_hardware_config").performClick()
        composeRule.waitForIdle()
        composeRule.onNodeWithTag("camera_preview_button").performScrollTo().assertIsDisplayed()

        composeRule.onNodeWithTag("nav_tab_dashboard").performClick()
        composeRule.waitForIdle()
        composeRule.onNodeWithTag("dashboard_diagnosis_button").performClick()
        composeRule.waitForIdle()
        composeRule.onNodeWithTag("copy_all_diagnosis_button").assertIsDisplayed()
    }
}
