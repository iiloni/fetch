package org.iloni.fetch.ui.prompts

import android.Manifest
import android.content.Intent
import androidx.activity.ComponentActivity
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.test.assertHeightIsAtLeast
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.junit4.v2.createAndroidComposeRule
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performTextInput
import androidx.compose.ui.test.performTextReplacement
import androidx.compose.ui.unit.dp
import androidx.test.ext.junit.runners.AndroidJUnit4
import org.iloni.fetch.core.design.FetchTheme
import org.iloni.fetch.core.engine.ChoiceMode
import org.iloni.fetch.core.engine.EnginePermissionRequest
import org.iloni.fetch.core.engine.EnginePromptRequest
import org.iloni.fetch.core.engine.EngineSession
import org.iloni.fetch.core.engine.PromptChoice
import org.iloni.fetch.core.engine.SitePermissionKind
import org.iloni.fetch.core.engine.testing.FakeEngineSession
import org.iloni.fetch.testing.keyboardMayLearn
import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.Shadows.shadowOf

@RunWith(AndroidJUnit4::class)
class EnginePromptHostTest {
    @get:Rule
    val compose = createAndroidComposeRule<ComponentActivity>()

    private val answers = mutableListOf<String>()
    private var session: EngineSession? by mutableStateOf(null)

    private fun showHost(page: FakeEngineSession = FakeEngineSession()): FakeEngineSession {
        page.loadUrl("https://shop.example/cart")
        session = page
        compose.setContent { FetchTheme { EnginePromptHost(session) } }
        return page
    }

    @Test
    fun alertNamesTheSiteAndIsDismissedWithOk() {
        val page = showHost()
        compose.runOnIdle { page.showPrompt(EnginePromptRequest.Alert("", "Saved!", onDismiss = { answers += "ok" })) }

        compose.onNodeWithText("shop.example says").assertIsDisplayed()
        compose.onNodeWithText("Saved!").assertIsDisplayed()
        compose.onNodeWithTag(PROMPT_CONFIRM_TAG).assertHeightIsAtLeast(48.dp).performClick()

        compose.onNodeWithTag(PROMPT_ALERT_TAG).assertDoesNotExist()
        assertEquals(listOf("ok"), answers)
    }

    @Test
    fun alertNamesThePageThatAsksRatherThanOneOnItsWay() {
        val page = showHost()
        compose.runOnIdle {
            page.finishLoading()
            page.startLoad("https://other.example/")
            page.showPrompt(EnginePromptRequest.Alert("", "Saved!", onDismiss = {}))
        }
        compose.onNodeWithText("shop.example says").assertIsDisplayed()

        compose.runOnIdle { page.awaitPage("https://other.example/") }
        compose.onNodeWithText("This page says").assertIsDisplayed()
    }

    @Test
    fun confirmAnswersOkAndCancel() {
        val page = showHost()
        compose.runOnIdle {
            repeat(2) { index ->
                page.showPrompt(
                    EnginePromptRequest.Confirm("", "Empty the cart?", onResult = { answers += "$index:$it" }),
                )
            }
        }

        compose.onNodeWithTag(PROMPT_CONFIRM_TAG).performClick()
        // The second waited behind the first.
        compose.onNodeWithTag(PROMPT_CONFIRM_DIALOG_TAG).assertIsDisplayed()
        compose.onNodeWithTag(PROMPT_CANCEL_TAG).assertHeightIsAtLeast(48.dp).performClick()

        compose.onNodeWithTag(PROMPT_CONFIRM_DIALOG_TAG).assertDoesNotExist()
        assertEquals(listOf("0:true", "1:false"), answers)
    }

    @Test
    fun textPromptSubmitsWhatWasTyped() {
        val page = showHost()
        compose.runOnIdle {
            page.showPrompt(
                EnginePromptRequest.TextPrompt("", "Coupon code?", "SPRING", onSubmit = { answers += it }, onDismiss = {
                    answers += "dismissed"
                }),
            )
        }

        compose.onNodeWithText("SPRING").assertIsDisplayed()
        compose.onNodeWithTag(PROMPT_TEXT_FIELD_TAG).performTextReplacement("FALL25")
        compose.onNodeWithTag(PROMPT_CONFIRM_TAG).performClick()

        assertEquals(listOf("FALL25"), answers)
    }

    /** By the page that asks, whichever tab is active: a preview's or the other pane's. */
    private fun keyboardFollowsThePage(
        prompt: () -> EnginePromptRequest,
        vararg fields: String,
    ) {
        val pages =
            listOf(FakeEngineSession(isPrivate = true), FakeEngineSession(), FakeEngineSession(isPrivate = true))
        showHost(pages.first())
        for (page in pages) {
            compose.runOnIdle {
                session = page
                page.showPrompt(prompt())
            }
            for (field in fields) {
                compose.onNodeWithTag(field).performClick()
                assertEquals(field, !page.isPrivate, compose.keyboardMayLearn())
            }
        }
    }

    @Test
    fun theKeyboardLearnsFromTextPromptsOnlyOnRegularPages() =
        keyboardFollowsThePage(
            { EnginePromptRequest.TextPrompt("", "Name?", "", onSubmit = {}, onDismiss = {}) },
            PROMPT_TEXT_FIELD_TAG,
        )

    @Test
    fun theKeyboardLearnsFromSignInOnlyOnRegularPages() =
        keyboardFollowsThePage(
            {
                EnginePromptRequest.HttpAuth(
                    title = "",
                    message = "",
                    host = "intranet.example",
                    username = "",
                    passwordOnly = false,
                    previousFailed = false,
                    isProxy = false,
                    onSubmit = { _, _ -> },
                    onDismiss = {},
                )
            },
            PROMPT_USERNAME_TAG,
            PROMPT_PASSWORD_TAG,
        )

    @Test
    fun httpAuthSubmitsUserNameAndPassword() {
        val page = showHost()
        compose.runOnIdle {
            page.showPrompt(
                EnginePromptRequest.HttpAuth(
                    title = "",
                    message = "Realm text a site controls",
                    host = "intranet.example",
                    username = "",
                    passwordOnly = false,
                    previousFailed = true,
                    isProxy = false,
                    onSubmit = { user, password -> answers += "$user/$password" },
                    onDismiss = { answers += "dismissed" },
                ),
            )
        }

        compose.onNodeWithText("Sign in to intranet.example").assertIsDisplayed()
        compose.onNodeWithText("The user name or password was not accepted.").assertIsDisplayed()
        // The server's own wording is never shown: it could imitate another site's sign-in.
        compose.onNodeWithText("Realm text a site controls").assertDoesNotExist()
        compose.onNodeWithTag(PROMPT_USERNAME_TAG).performTextInput("ada")
        compose.onNodeWithTag(PROMPT_PASSWORD_TAG).performTextInput("s3cret")
        compose.onNodeWithTag(PROMPT_CONFIRM_TAG).performClick()

        assertEquals(listOf("ada/s3cret"), answers)
    }

    @Test
    fun passwordOnlyAuthHasNoUserNameField() {
        val page = showHost()
        compose.runOnIdle {
            page.showPrompt(
                EnginePromptRequest.HttpAuth(
                    "",
                    "",
                    "proxy.example",
                    "ada",
                    true,
                    false,
                    true,
                    { _, p -> answers += p },
                    {},
                ),
            )
        }

        compose.onNodeWithText("Sign in to the proxy proxy.example").assertIsDisplayed()
        compose.onNodeWithTag(PROMPT_USERNAME_TAG).assertDoesNotExist()
        compose.onNodeWithTag(PROMPT_PASSWORD_TAG).performTextInput("pw")
        compose.onNodeWithTag(PROMPT_CONFIRM_TAG).performClick()
        assertEquals(listOf("pw"), answers)
    }

    @Test
    fun singleChoiceAnswersWithATap() {
        val page = showHost()
        compose.runOnIdle {
            page.showPrompt(
                EnginePromptRequest.Choice(
                    title = "",
                    message = "",
                    mode = ChoiceMode.Single,
                    choices =
                        listOf(
                            PromptChoice("s", "Small", selected = true),
                            PromptChoice("m", "Medium"),
                            PromptChoice("l", "Large", enabled = false),
                        ),
                    onSelect = { answers += it.joinToString() },
                    onDismiss = { answers += "dismissed" },
                ),
            )
        }

        compose.onNodeWithText("Choose an option").assertIsDisplayed()
        compose.onNodeWithTag(choiceTag("l")).performClick()
        assertTrue(answers.isEmpty())
        compose.onNodeWithTag(choiceTag("m")).assertHeightIsAtLeast(48.dp).performClick()

        compose.onNodeWithTag(PROMPT_CHOICE_DIALOG_TAG).assertDoesNotExist()
        assertEquals(listOf("m"), answers)
    }

    @Test
    fun multipleChoiceTogglesAndConfirms() {
        val page = showHost()
        compose.runOnIdle {
            page.showPrompt(
                EnginePromptRequest.Choice(
                    title = "Toppings",
                    message = "",
                    mode = ChoiceMode.Multiple,
                    choices = listOf(PromptChoice("a", "Basil", selected = true), PromptChoice("b", "Olives")),
                    onSelect = { answers += it.sorted().joinToString() },
                    onDismiss = {},
                ),
            )
        }

        compose.onNodeWithTag(choiceTag("a")).performClick()
        compose.onNodeWithTag(choiceTag("b")).performClick()
        compose.onNodeWithTag(PROMPT_CONFIRM_TAG).performClick()

        assertEquals(listOf("b"), answers)
    }

    @Test
    fun beforeUnloadLeavesOrStays() {
        val page = showHost()
        compose.runOnIdle {
            page.showPrompt(
                EnginePromptRequest.BeforeUnload("", onResult = { answers += "leave:$it" }),
            )
        }

        compose.onNodeWithText("Leave this page?").assertIsDisplayed()
        compose.onNodeWithTag(PROMPT_CANCEL_TAG).performClick()

        assertEquals(listOf("leave:false"), answers)
    }

    @Test
    fun permissionAllowAndDeny() {
        val page = showHost()
        compose.runOnIdle {
            page.requestPermission(location(onResult = { answers += "location:$it" }))
            page.requestPermission(
                EnginePermissionRequest.ContentPermission(
                    host = "meet.example",
                    kinds = setOf(SitePermissionKind.Camera, SitePermissionKind.Microphone),
                    isPrivate = false,
                    onResult = { answers += "call:$it" },
                ),
            )
        }

        compose.onNodeWithText("Allow maps.example to use your location?").assertIsDisplayed()
        compose.onNodeWithText("Fetch remembers it if you allow this.").assertIsDisplayed()
        compose.onNodeWithTag(PERMISSION_ALLOW_TAG).assertHeightIsAtLeast(48.dp).performClick()

        compose.onNodeWithText("Allow meet.example to use your camera and microphone?").assertIsDisplayed()
        // Camera and microphone are asked for each call, so there is nothing to remember.
        compose.onNodeWithText("Fetch remembers it if you allow this.").assertDoesNotExist()
        compose.onNodeWithTag(PERMISSION_DENY_TAG).assertHeightIsAtLeast(48.dp).performClick()

        compose.onNodeWithTag(PERMISSION_DIALOG_TAG).assertDoesNotExist()
        assertEquals(listOf("location:true", "call:false"), answers)
    }

    @Test
    fun privateTabsSayTheAnswerDoesNotLast() {
        val page = showHost(FakeEngineSession(isPrivate = true))
        compose.runOnIdle { page.requestPermission(location(isPrivate = true)) }

        compose.onNodeWithText("Allowed only until you close your private tabs.").assertIsDisplayed()
    }

    @Test
    fun promptsComeBeforePermissions() {
        val page = showHost()
        compose.runOnIdle {
            page.requestPermission(location())
            page.showPrompt(EnginePromptRequest.Alert("", "First", onDismiss = {}))
        }

        compose.onNodeWithTag(PERMISSION_DIALOG_TAG).assertDoesNotExist()
        compose.onNodeWithTag(PROMPT_CONFIRM_TAG).performClick()
        compose.onNodeWithTag(PERMISSION_DIALOG_TAG).assertIsDisplayed()
    }

    @Test
    fun onlyTheShownSessionsRequestsAreShown() {
        val page = showHost()
        val background = FakeEngineSession()
        compose.runOnIdle {
            background.showPrompt(
                EnginePromptRequest.Alert("", "From the background", onDismiss = {}),
            )
        }

        compose.onNodeWithText("From the background").assertDoesNotExist()
        compose.runOnIdle { session = background }
        compose.onNodeWithText("From the background").assertIsDisplayed()
        compose.runOnIdle { session = page }
        compose.onNodeWithText("From the background").assertDoesNotExist()
    }

    @Test
    fun aFileInputOpensTheDocumentPickerWithItsTypes() {
        val page = showHost()
        compose.runOnIdle {
            page.showPrompt(
                EnginePromptRequest.FileChooser("", listOf("image/*", "application/pdf"), false, false, {
                    answers += it.joinToString()
                }, { answers += "dismissed" }),
            )
        }
        compose.waitForIdle()

        val started = shadowOf(compose.activity).nextStartedActivityForResult.intent
        assertEquals(Intent.ACTION_OPEN_DOCUMENT, started.action)
        assertArrayEquals(arrayOf("image/*", "application/pdf"), started.getStringArrayExtra(Intent.EXTRA_MIME_TYPES))
        assertEquals(false, started.getBooleanExtra(Intent.EXTRA_ALLOW_MULTIPLE, false))
    }

    @Test
    fun androidPermissionsGoToTheSystemDialog() {
        val page = showHost()
        compose.runOnIdle {
            page.requestPermission(
                EnginePermissionRequest.AndroidPermissions(
                    listOf(Manifest.permission.ACCESS_FINE_LOCATION),
                    onAnswer = {},
                ),
            )
        }
        compose.waitForIdle()

        // ActivityCompat asks Android directly; Robolectric records the request.
        val asked = shadowOf(compose.activity).lastRequestedPermission?.requestedPermissions?.toList()
        assertEquals(
            listOf(Manifest.permission.ACCESS_FINE_LOCATION, Manifest.permission.ACCESS_COARSE_LOCATION),
            asked,
        )
    }

    @Test
    fun noSessionShowsNothing() {
        compose.setContent { FetchTheme { EnginePromptHost(null) } }
        compose.onNodeWithTag(PROMPT_ALERT_TAG).assertDoesNotExist()
        assertNull(session)
    }

    private fun location(
        isPrivate: Boolean = false,
        onResult: (Boolean) -> Unit = {},
    ) = EnginePermissionRequest.ContentPermission(
        host = "maps.example",
        kinds = setOf(SitePermissionKind.Location),
        isPrivate = isPrivate,
        onResult = onResult,
    )
}
