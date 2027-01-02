package org.iloni.fetch.ui.ai

import androidx.activity.ComponentActivity
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.ui.Modifier
import androidx.compose.ui.test.assertIsEnabled
import androidx.compose.ui.test.assertIsNotEnabled
import androidx.compose.ui.test.assertIsSelected
import androidx.compose.ui.test.assertTextContains
import androidx.compose.ui.test.junit4.StateRestorationTester
import androidx.compose.ui.test.junit4.v2.createAndroidComposeRule
import androidx.compose.ui.test.onAllNodesWithText
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performScrollTo
import androidx.compose.ui.test.performTextInput
import androidx.compose.ui.test.performTextReplacement
import androidx.test.ext.junit.runners.AndroidJUnit4
import kotlinx.coroutines.runBlocking
import org.iloni.fetch.ai.AiProblem
import org.iloni.fetch.ai.FakeAiClient
import org.iloni.fetch.ai.FakeAiRepository
import org.iloni.fetch.core.data.ai.AiProvider
import org.iloni.fetch.core.design.FetchTheme
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.annotation.Config

@RunWith(AndroidJUnit4::class)
@Config(qualifiers = "w411dp-h914dp")
class AiSettingsPageTest {
    @get:Rule
    val compose = createAndroidComposeRule<ComponentActivity>()

    private val repository = FakeAiRepository()
    private val client = FakeAiClient()

    private fun show() {
        compose.setContent {
            FetchTheme {
                Column(Modifier.verticalScroll(rememberScrollState())) { AiSettingsPage(repository, client) }
            }
        }
    }

    private fun tap(tag: String) = compose.onNodeWithTag(tag).performScrollTo().performClick()

    private fun enter(
        row: String,
        text: String,
    ) {
        tap(row)
        compose.onNodeWithTag(AI_FIELD_TAG).performTextReplacement(text)
        compose.onNodeWithTag(AI_SAVE_TAG).performClick()
        compose.waitForIdle()
    }

    private fun connection(provider: AiProvider) =
        repository.settings.value.connections
            .getValue(provider)

    private fun assertDialogClosed() = compose.onNodeWithTag(AI_DIALOG_TAG).assertDoesNotExist()

    @Test
    fun itIsOffUntilTheUserPicksAProvider() {
        show()

        compose.onNodeWithTag(aiProviderTag(null)).assertIsSelected()
        compose.onNodeWithTag(AI_KEY_TAG).assertDoesNotExist()
    }

    @Test
    fun aProviderIsSetUpWithAKeyAndOneOfItsModels() {
        show()
        tap(aiProviderTag(AiProvider.Gemini))
        compose.onNodeWithTag(AI_ADDRESS_TAG).assertDoesNotExist()
        compose.onNodeWithTag(AI_TEST_TAG).assertIsNotEnabled()

        enter(AI_KEY_TAG, " $KEY\n")
        assertDialogClosed()
        assertEquals(KEY, repository.keys[AiProvider.Gemini])
        compose.onNodeWithTag(AI_KEY_TAG).assertTextContains("Saved on this phone")

        tap(AI_MODEL_TAG)
        compose.onNodeWithTag(AI_FIELD_TAG).performTextInput("two")
        compose.onNodeWithTag(aiModelTag("m-1")).assertDoesNotExist()
        compose.onNodeWithTag(aiModelTag("m-2")).performClick()
        assertDialogClosed()
        assertTrue(connection(AiProvider.Gemini).isReady)
        assertTrue("nothing was asked", client.asked.isEmpty())

        tap(AI_TEST_TAG)
        compose.onNodeWithTag(AI_TEST_TAG).assertTextContains("It works")
        assertEquals(
            KEY,
            client.asked
                .single()
                .first.key,
        )
    }

    @Test
    fun theKeyIsNeverShownAgain() {
        show()
        tap(aiProviderTag(AiProvider.Anthropic))
        enter(AI_KEY_TAG, KEY)
        tap(AI_KEY_TAG)

        compose.onAllNodesWithText(KEY, substring = true).fetchSemanticsNodes().let { assertTrue(it.isEmpty()) }
        compose.onNodeWithTag(AI_SAVE_TAG).assertIsNotEnabled()
    }

    /** What Android saves of a screen is a file of its own. */
    @Test
    fun aKeyBeingTypedIsNotSavedWithTheScreen() {
        val restoration = StateRestorationTester(compose)
        restoration.setContent {
            FetchTheme { AiKeyDialog("Anthropic", onSave = { true }, onDismiss = {}) }
        }
        compose.onNodeWithTag(AI_FIELD_TAG).performTextInput(KEY)
        compose.onNodeWithTag(AI_SAVE_TAG).assertIsEnabled()

        restoration.emulateSavedInstanceStateRestore()

        compose.onNodeWithTag(AI_SAVE_TAG).assertIsNotEnabled()
    }

    @Test
    fun whatCannotBeAKeyIsNotSaved() {
        show()
        tap(aiProviderTag(AiProvider.Anthropic))
        enter(AI_KEY_TAG, "two words")

        compose.onNodeWithText("A key is one word, without spaces.").assertExists()
        assertNull(repository.keys[AiProvider.Anthropic])
    }

    @Test
    fun aKeyThatAndroidCannotEncryptIsNotSaved() {
        repository.canEncrypt = false
        show()
        tap(aiProviderTag(AiProvider.Anthropic))
        enter(AI_KEY_TAG, KEY)

        compose.onNodeWithText(NOT_SAVED).assertExists()
        assertFalse(connection(AiProvider.Anthropic).hasKey)
    }

    @Test
    fun aKeyThatAFullPhoneCannotStoreIsNotSaved() {
        repository.canStore = false
        show()
        tap(aiProviderTag(AiProvider.Anthropic))
        enter(AI_KEY_TAG, KEY)

        compose.onNodeWithText(NOT_SAVED).assertExists()
        assertFalse(connection(AiProvider.Anthropic).hasKey)
    }

    @Test
    fun aKeyCanBeRemoved() {
        show()
        tap(aiProviderTag(AiProvider.Anthropic))
        enter(AI_KEY_TAG, KEY)
        tap(AI_KEY_REMOVE_TAG)

        assertTrue(repository.keys.isEmpty())
        compose.onNodeWithTag(AI_KEY_REMOVE_TAG).assertDoesNotExist()
    }

    @Test
    fun anotherAddressAsksForTheKeyAgain() {
        show()
        tap(aiProviderTag(AiProvider.Compatible))
        compose.onNodeWithTag(AI_KEY_TAG).assertDoesNotExist()
        enter(AI_ADDRESS_TAG, "a.example")
        assertEquals("https://a.example/v1", connection(AiProvider.Compatible).address)
        enter(AI_KEY_TAG, KEY)
        enter(AI_MODEL_TAG, "my-model")
        assertTrue(connection(AiProvider.Compatible).isReady)

        enter(AI_ADDRESS_TAG, "b.example")

        assertTrue(repository.keys.isEmpty())
        assertEquals("", connection(AiProvider.Compatible).model)
    }

    @Test
    fun anAddressWithoutEncryptionIsForTheOwnNetworkAndWarns() {
        show()
        tap(aiProviderTag(AiProvider.Compatible))
        enter(AI_ADDRESS_TAG, "http://a.example")
        compose.onNodeWithText("Outside your own network", substring = true).assertExists()
        assertEquals("", connection(AiProvider.Compatible).address)

        compose.onNodeWithTag(AI_FIELD_TAG).performTextReplacement("http://192.168.1.5:11434")
        compose.onNodeWithTag(AI_SAVE_TAG).performClick()

        assertDialogClosed()
        assertEquals("http://192.168.1.5:11434/v1", connection(AiProvider.Compatible).address)
        compose.onNodeWithTag(AI_PLAIN_TAG).assertExists()
    }

    @Test
    fun aModelCanBeTypedWhereThereIsNoList() {
        client.problem = AiProblem.BadAddress
        show()
        tap(aiProviderTag(AiProvider.Compatible))
        enter(AI_ADDRESS_TAG, "https://a.example/v1")
        tap(AI_MODEL_TAG)
        compose.onNodeWithTag(AI_MODELS_NOTE_TAG).assertTextContains("a.example", substring = true)

        compose.onNodeWithTag(AI_FIELD_TAG).performTextInput("llama:8b")
        compose.onNodeWithTag(AI_SAVE_TAG).performClick()

        assertEquals("llama:8b", connection(AiProvider.Compatible).model)
    }

    @Test
    fun aFailedTestSaysWhatToDo() {
        client.problem = AiProblem.NoCredit
        show()
        tap(aiProviderTag(AiProvider.Anthropic))
        enter(AI_KEY_TAG, KEY)
        compose.runOnIdle { runBlocking { repository.setModel(AiProvider.Anthropic, "m-1") } }
        tap(AI_TEST_TAG)

        compose.onNodeWithTag(AI_TEST_TAG).assertTextContains("no credit left", substring = true)
    }

    private companion object {
        const val KEY = "test-key-0123456789"
        const val NOT_SAVED = "Android couldn\u2019t encrypt or store the key, so it isn\u2019t saved."
    }
}
