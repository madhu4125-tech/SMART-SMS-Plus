package com.smartsmsplus.ui.conversation

import android.app.Application
import androidx.compose.ui.test.assertIsEnabled
import androidx.compose.ui.test.assertIsNotEnabled
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performTextInput
import com.smartsmsplus.domain.model.ContactSuggestion
import com.smartsmsplus.domain.model.SimInfo
import com.smartsmsplus.domain.model.ThemeMode
import com.smartsmsplus.ui.theme.SmartSmsTheme
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34], application = Application::class)
class NewMessageSmokeTest {
    @get:Rule
    val composeRule = createComposeRule()

    @Test
    fun typingContactQueryShowsSuggestionAndEnablesSendAfterSelection() {
        val sampleSims = listOf(
            SimInfo(subId = 1, slotIndex = 0, displayLabel = "Jio", carrierName = "Jio"),
            SimInfo(subId = 2, slotIndex = 1, displayLabel = "BSNL", carrierName = "BSNL")
        )
        composeRule.setContent {
            SmartSmsTheme(themeMode = ThemeMode.DARK, useDynamicColor = false) {
                NewMessageScreen(
                    activeSims = sampleSims,
                    defaultSubId = 1,
                    onSearchContacts = { query ->
                        if (query.equals("home", ignoreCase = true)) {
                            listOf(ContactSuggestion(name = "Mom", number = "+91 98765 43210", label = "Home"))
                        } else {
                            emptyList()
                        }
                    },
                    onBack = {},
                    onSend = { _, _, _ -> }
                )
            }
        }

        composeRule.onNodeWithText("Send SMS", substring = true).assertIsNotEnabled()
        composeRule.onNodeWithText("Jio").assertExists()
        composeRule.onNodeWithText("BSNL").assertExists()

        composeRule.onNodeWithText("To (name, label, or number)").performTextInput("home")
        composeRule.waitUntil(timeoutMillis = 2_000L) {
            runCatching {
                composeRule.onNodeWithText("Mom").assertExists()
                true
            }.getOrDefault(false)
        }
        composeRule.onNodeWithText("Mom").performClick()
        composeRule.onNodeWithText("Message").performTextInput("On my way")
        composeRule.onNodeWithText("Send SMS", substring = true).assertIsEnabled()
    }
}
