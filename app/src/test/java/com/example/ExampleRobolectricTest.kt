package com.example

import android.content.Context
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onNodeWithTag
import androidx.test.core.app.ApplicationProvider
import com.example.ui.JVirtuAppShell
import com.example.ui.theme.JVirtuTheme
import com.example.ui.viewmodel.JVirtuViewModel
import org.junit.Assert.assertEquals
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [33])
class ExampleRobolectricTest {

  @get:Rule
  val composeTestRule = createComposeRule()

  @Test
  fun `app_name matches JVirtu`() {
    val context = ApplicationProvider.getApplicationContext<Context>()
    assertEquals("JVirtu", context.getString(R.string.app_name))
  }

  @Test
  fun `home console renders primary import and fixture export actions`() {
    val app = ApplicationProvider.getApplicationContext<android.app.Application>()
    val vm = JVirtuViewModel(app)
    composeTestRule.setContent {
      JVirtuTheme {
        JVirtuAppShell(viewModel = vm)
      }
    }
    composeTestRule.waitForIdle()
    composeTestRule.onNodeWithTag("home_import_apk_button").assertIsDisplayed()
    composeTestRule.onNodeWithTag("home_export_fixture_button").assertIsDisplayed()
  }
}
