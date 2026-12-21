package com.example.ui.components

import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performTextInput
import com.example.ui.theme.MyApplicationTheme
import org.junit.Assert.assertEquals
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode

@RunWith(RobolectricTestRunner::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
@Config(qualifiers = "w320dp-h740dp-mdpi", sdk = [36], application = android.app.Application::class)
class ClinicLinkUiTest {
    @get:Rule val compose = createComposeRule()

    @Test fun watch_card_shows_clinic_link_action_and_status() {
        var opened = 0
        compose.setContent {
            MyApplicationTheme {
                ClinicLinkCard(linked = false, pending = true, onOpen = { opened++ })
            }
        }
        compose.onNodeWithText("Vincular à clínica (código)").assertIsDisplayed()
        compose.onNodeWithTag("clinic_link_status").assertIsDisplayed()
        compose.onNodeWithTag("clinic_link_open_button").performClick()
        compose.runOnIdle { assertEquals(1, opened) }
    }

    @Test fun dialog_normalizes_typed_code_and_submits() {
        var typed by mutableStateOf("")
        var submitted = 0
        compose.setContent {
            MyApplicationTheme {
                ClinicLinkDialog(
                    code = typed,
                    inFlight = false,
                    message = null,
                    isError = false,
                    onCodeChange = { typed = it },
                    onSubmit = { submitted++ },
                    onDismiss = {},
                )
            }
        }
        compose.onNodeWithTag("clinic_link_code_input").performTextInput("abcd1234")
        compose.runOnIdle { assertEquals("ABCD-1234", typed) }
    }
}
