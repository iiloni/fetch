package org.iloni.fetch.core.engine.gecko

import android.content.Context
import android.net.Uri
import androidx.test.core.app.ApplicationProvider
import androidx.test.ext.junit.runners.AndroidJUnit4
import org.iloni.fetch.core.engine.ChoiceMode
import org.iloni.fetch.core.engine.EnginePromptRequest
import org.iloni.fetch.core.engine.EngineRequestQueue
import org.iloni.fetch.core.engine.PromptChoice
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.mozilla.geckoview.AllowOrDeny
import org.mozilla.geckoview.GeckoSession.PromptDelegate.AuthPrompt
import org.mozilla.geckoview.GeckoSession.PromptDelegate.ButtonPrompt
import org.mozilla.geckoview.GeckoSession.PromptDelegate.ChoicePrompt
import org.mozilla.geckoview.GeckoSession.PromptDelegate.FilePrompt
import org.mozilla.geckoview.GeckoSession.PromptDelegate.PromptResponse
import org.mozilla.geckoview.RecordingAlert
import org.mozilla.geckoview.RecordingAuth
import org.mozilla.geckoview.RecordingBeforeUnload
import org.mozilla.geckoview.RecordingButton
import org.mozilla.geckoview.RecordingChoice
import org.mozilla.geckoview.RecordingFile
import org.mozilla.geckoview.RecordingText
import org.mozilla.geckoview.testAuthOptions
import org.mozilla.geckoview.testChoice

/**
 * Each GeckoView prompt maps to a request whose answers reach the prompt as GeckoView expects.
 * The prompts are built in GeckoView's package (no runtime) and record how they were answered.
 */
@RunWith(AndroidJUnit4::class)
class GeckoPromptDelegateTest {
    private val context: Context = ApplicationProvider.getApplicationContext()
    private val responses = mutableListOf<PromptResponse>()
    private val respond: (PromptResponse) -> Unit = { responses += it }

    @Test
    fun alertAnswersWithADismissal() {
        val prompt = RecordingAlert("Hello from the page")
        val request = alertRequest(prompt, respond)

        assertEquals("Hello from the page", request.message)
        request.dismiss()
        request.dismiss()

        assertTrue(prompt.dismissed)
        assertEquals(1, responses.size)
    }

    @Test
    fun confirmMapsOkAndCancelToGeckoButtons() {
        val ok = RecordingButton()
        confirmRequest(ok, respond).answer(true)
        assertEquals(ButtonPrompt.Type.POSITIVE, ok.button)

        val cancel = RecordingButton()
        confirmRequest(cancel, respond).answer(false)
        assertEquals(ButtonPrompt.Type.NEGATIVE, cancel.button)

        val dismissed = RecordingButton()
        confirmRequest(dismissed, respond).dismiss()
        assertTrue(dismissed.dismissed)
        assertNull(dismissed.button)
        assertEquals(3, responses.size)
    }

    @Test
    fun textPromptStartsFromTheDefaultAndSubmitsTheText() {
        val prompt = RecordingText(defaultValue = "Ada")
        val request = textRequest(prompt, respond)

        assertEquals("Ada", request.defaultValue)
        request.submit("Grace")
        request.dismiss()

        assertEquals("Grace", prompt.text)
        assertFalse(prompt.dismissed)
        assertEquals(1, responses.size)
    }

    @Test
    fun authSubmitsUserNameAndPasswordAndNamesTheHost() {
        val prompt =
            RecordingAuth(
                testAuthOptions(
                    "https://intranet.example:8443/login",
                    flags = AuthPrompt.AuthOptions.Flags.HOST,
                    username = "ada",
                ),
            )
        val request = authRequest(prompt, respond)

        assertEquals("intranet.example", request.host)
        assertEquals("ada", request.username)
        assertFalse(request.passwordOnly)
        request.submit("ada", "s3cret")

        assertEquals("ada" to "s3cret", prompt.credentials)
    }

    @Test
    fun authAsksOnlyForThePasswordWhenGeckoSaysSo() {
        val flags =
            AuthPrompt.AuthOptions.Flags.ONLY_PASSWORD or
                AuthPrompt.AuthOptions.Flags.PREVIOUS_FAILED or
                AuthPrompt.AuthOptions.Flags.PROXY
        val prompt = RecordingAuth(testAuthOptions("https://proxy.example/", flags))
        val request = authRequest(prompt, respond)

        assertTrue(request.passwordOnly)
        assertTrue(request.previousFailed)
        assertTrue(request.isProxy)
        request.submit("ignored", "s3cret")

        assertEquals(null to "s3cret", prompt.credentials)
    }

    @Test
    fun geckoWithdrawingAPromptClosesItsDialog() {
        val queue = EngineRequestQueue<EnginePromptRequest>()
        val prompt = RecordingAlert("Bye")
        askPrompt(queue, prompt, ::alertRequest)
        assertTrue(queue.current.value is EnginePromptRequest.Alert)

        prompt.delegate!!.onPromptDismiss(prompt)

        assertNull(queue.current.value)
        assertTrue(prompt.dismissed)
    }

    @Test
    fun anUpdatedSelectReplacesItsDialogAndAnswersThroughTheUpdate() {
        val queue = EngineRequestQueue<EnginePromptRequest>()
        val original = RecordingChoice(ChoicePrompt.Type.SINGLE, arrayOf(testChoice("loading", "Loading…")))
        askPrompt(queue, original, ::choiceRequest)
        val updated =
            RecordingChoice(ChoicePrompt.Type.SINGLE, arrayOf(testChoice("paris", "Paris"), testChoice("rome", "Rome")))

        original.delegate!!.onPromptUpdate(updated)

        val request = queue.current.value as EnginePromptRequest.Choice
        assertEquals(listOf("paris", "rome"), request.choices.map { it.id })
        request.select(listOf("rome"))
        assertEquals(listOf("rome"), updated.ids)
        assertNull(original.ids)
        assertNull(queue.current.value)
    }

    @Test
    fun singleChoiceConfirmsOneIdAndMapsGroups() {
        val prompt =
            RecordingChoice(
                ChoicePrompt.Type.SINGLE,
                arrayOf(
                    testChoice("a", "Apple", selected = true),
                    testChoice(
                        "g",
                        "Citrus",
                        items = listOf(testChoice("l", "Lemon"), testChoice("o", "Orange", disabled = true)),
                    ),
                    testChoice("s", "", separator = true),
                ),
            )
        val request = choiceRequest(prompt, respond)

        assertEquals(ChoiceMode.Single, request.mode)
        assertEquals(
            listOf(
                PromptChoice("a", "Apple", selected = true),
                PromptChoice(
                    "g",
                    "Citrus",
                    children = listOf(PromptChoice("l", "Lemon"), PromptChoice("o", "Orange", enabled = false)),
                ),
                PromptChoice("s", "", isSeparator = true),
            ),
            request.choices,
        )
        // A group, a disabled choice and a separator cannot be picked.
        request.select(listOf("g", "o", "s"))
        assertFalse(request.isComplete)

        request.select(listOf("l", "a"))
        assertEquals(listOf("l"), prompt.ids)
    }

    @Test
    fun multipleChoiceConfirmsEveryValidId() {
        val prompt =
            RecordingChoice(
                ChoicePrompt.Type.MULTIPLE,
                arrayOf(
                    testChoice("a", "Apple"),
                    testChoice("b", "Banana"),
                    testChoice("c", "Cherry", disabled = true),
                ),
            )
        val request = choiceRequest(prompt, respond)

        assertEquals(ChoiceMode.Multiple, request.mode)
        request.select(listOf("b", "c", "a", "b"))

        assertEquals(listOf("b", "a"), prompt.ids)
    }

    @Test
    fun menuChoiceIsAMenu() {
        val request = choiceRequest(RecordingChoice(ChoicePrompt.Type.MENU, arrayOf(testChoice("x", "Copy"))), respond)
        assertEquals(ChoiceMode.Menu, request.mode)
    }

    @Test
    fun fileChooserHonorsMultipleAndMimeTypes() {
        val single = RecordingFile(FilePrompt.Type.SINGLE, arrayOf("image/*", ".pdf", "bogus"))
        val request = fileRequest(single, context, respond) { ext -> if (ext == "pdf") "application/pdf" else null }

        assertEquals(listOf("image/*", "application/pdf"), request.mimeTypes)
        assertFalse(request.multiple)
        request.select(listOf(Uri.parse("content://docs/1"), Uri.parse("content://docs/2")))
        assertEquals(listOf(Uri.parse("content://docs/1")), single.uris)

        val multiple = RecordingFile(FilePrompt.Type.MULTIPLE, null)
        val many = fileRequest(multiple, context, respond) { null }
        assertTrue(many.multiple)
        assertEquals(listOf(EnginePromptRequest.FileChooser.ANY_MIME_TYPE), many.mimeTypes)
        many.select(listOf(Uri.parse("content://docs/1"), Uri.parse("content://docs/2")))
        assertEquals(2, multiple.uris?.size)
    }

    @Test
    fun choosingNoFileDismisses() {
        val prompt = RecordingFile(FilePrompt.Type.SINGLE, arrayOf("image/png"))
        fileRequest(prompt, context, respond) { null }.select(emptyList())

        assertTrue(prompt.dismissed)
        assertNull(prompt.uris)
    }

    @Test
    fun captureIsAPreference() {
        val prompt = RecordingFile(FilePrompt.Type.SINGLE, arrayOf("image/*"), capture = FilePrompt.Capture.ENVIRONMENT)
        assertTrue(fileRequest(prompt, context, respond) { null }.prefersCapture)
    }

    @Test
    fun beforeUnloadLeavesOrStays() {
        val leave = RecordingBeforeUnload()
        var stays = 0
        beforeUnloadRequest(leave, respond) { stays++ }.answer(true)
        assertEquals(AllowOrDeny.ALLOW, leave.answer)

        val stay = RecordingBeforeUnload()
        assertEquals(0, stays)
        beforeUnloadRequest(stay, respond) { stays++ }.dismiss()
        assertEquals(AllowOrDeny.DENY, stay.answer)
        assertEquals(1, stays)
    }

    @Test
    fun mimeTypesAreNormalized() {
        assertEquals(
            listOf("image/png", "video/*", "text/plain"),
            fileChooserMimeTypes(arrayOf(" Image/PNG ", "video/*", ".TXT", ".txt", ".unknown")) { ext ->
                if (ext == "txt") "text/plain" else null
            },
        )
    }

    @Test
    fun displayHostFallsBackToTheWholeAddress() {
        assertEquals("maps.example", displayHost("https://maps.example/route?x=1"))
        assertEquals("about:blank", displayHost("about:blank"))
        assertEquals("", displayHost(""))
    }
}
