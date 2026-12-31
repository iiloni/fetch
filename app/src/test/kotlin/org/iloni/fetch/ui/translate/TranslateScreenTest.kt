package org.iloni.fetch.ui.translate

import android.net.ConnectivityManager
import androidx.activity.ComponentActivity
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.assertIsEnabled
import androidx.compose.ui.test.assertIsNotEnabled
import androidx.compose.ui.test.assertIsSelected
import androidx.compose.ui.test.assertTextContains
import androidx.compose.ui.test.assertTextEquals
import androidx.compose.ui.test.hasTestTag
import androidx.compose.ui.test.junit4.v2.createAndroidComposeRule
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performScrollTo
import androidx.compose.ui.test.performScrollToNode
import androidx.test.ext.junit.runners.AndroidJUnit4
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import org.iloni.fetch.browser.BrowserController
import org.iloni.fetch.browser.GoogleTranslate
import org.iloni.fetch.core.data.settings.BrowserSettings
import org.iloni.fetch.core.data.settings.TranslationService
import org.iloni.fetch.core.design.FetchTheme
import org.iloni.fetch.core.engine.LanguagePair
import org.iloni.fetch.core.engine.PageTranslation.Stage
import org.iloni.fetch.core.engine.TranslationProblem
import org.iloni.fetch.core.engine.testing.FakeBrowserEngine
import org.iloni.fetch.core.engine.testing.FakeEngineSession
import org.iloni.fetch.testing.FakeSettingsRepository
import org.iloni.fetch.testing.testBrowserController
import org.iloni.fetch.tier.WindowGeometry
import org.iloni.fetch.ui.bar.MENU_BUTTON_TAG
import org.iloni.fetch.ui.browser.BrowserScreen
import org.iloni.fetch.ui.browser.MENU_TRANSLATE_TAG
import org.iloni.fetch.ui.browser.TRANSLATE_SHEET_TAG
import org.iloni.fetch.ui.library.FakeShortcutRepository
import org.iloni.fetch.ui.library.fakeLibrary
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.Shadows.shadowOf
import org.robolectric.annotation.Config
import org.robolectric.shadows.ShadowToast

/** Translating the open page from the menu, and Settings' Translation page. */
@RunWith(AndroidJUnit4::class)
@Config(qualifiers = "w411dp-h914dp")
class TranslateScreenTest {
    @get:Rule
    val compose = createAndroidComposeRule<ComponentActivity>()

    private val engine = FakeBrowserEngine()
    private val translator get() = engine.translator
    private val settings = FakeSettingsRepository()
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Main.immediate)
    private val controller: BrowserController = testBrowserController(engine, scope)

    @After
    fun stopController() = scope.cancel()

    /** A page in [language], with Fetch in English. */
    private fun showPage(
        language: String? = "es",
        url: String = "https://example.com/",
        isPrivate: Boolean = false,
    ): FakeEngineSession {
        compose.setContent {
            FetchTheme {
                BrowserScreen(
                    controller = controller,
                    settings = settings,
                    window = WindowGeometry(411f, 914f),
                    shortcuts = FakeShortcutRepository(),
                    library = fakeLibrary(),
                )
            }
        }
        compose.runOnIdle {
            controller.openTab(url, isPrivate = isPrivate)
            engine.session.finishLoading(title = "Una página")
            engine.session.updateTranslation {
                it.copy(
                    pageLanguage = language,
                    isPageLanguageKnown = language != null,
                )
            }
        }
        return engine.session
    }

    private fun openSheet() {
        compose.onNodeWithTag(MENU_BUTTON_TAG).performClick()
        compose.onNodeWithTag(MENU_TRANSLATE_TAG).performScrollTo().performClick()
        compose.onNodeWithTag(TRANSLATE_SHEET_TAG).assertIsDisplayed()
    }

    private fun node(tag: String) = compose.onNodeWithTag(tag)

    private fun pick(
        side: String,
        language: String,
    ) {
        node(side).performClick()
        node(TRANSLATE_LIST_TAG).performScrollToNode(hasTestTag(translateLanguageTag(language)))
        node(translateLanguageTag(language)).performClick()
    }

    private fun FakeEngineSession.reach(stage: Stage) =
        compose.runOnIdle { updateTranslation { it.copy(stage = stage) } }

    @Test
    fun thePageIsTranslatedToTheUsersLanguageOnceItsSizeIsSaid() {
        val session = showPage()
        openSheet()
        node(TRANSLATE_FROM_TAG).assertTextContains("Spanish")
        node(TRANSLATE_TO_TAG).assertTextContains("English")
        node(TRANSLATE_SIZE_TAG).assertTextContains("31 MB", substring = true)
        node(TRANSLATE_START_TAG).assertTextEquals("Download and translate").performClick()
        assertEquals(listOf(LanguagePair("es", "en")), session.translations)

        node(TRANSLATE_PROGRESS_TAG).assertIsDisplayed()
        compose.onNodeWithText("Downloading 31 MB…").assertIsDisplayed()
        node(TRANSLATE_FROM_TAG).assertIsNotEnabled()
        session.reach(Stage.Translating)
        compose.onNodeWithText("Translating…").assertIsDisplayed()
        session.reach(Stage.Translated)
        node(TRANSLATE_SHEET_TAG).assertDoesNotExist()

        openSheet()
        node(TRANSLATE_START_TAG).assertDoesNotExist()
        node(TRANSLATE_ORIGINAL_TAG).performClick()
        assertEquals(1, session.originalsShown)
        node(TRANSLATE_SHEET_TAG).assertDoesNotExist()
    }

    @Test
    fun nothingIsSaidOfADownloadThatIsThereAlready() {
        translator.files["es"] = 31_000_000
        showPage()
        openSheet()
        node(TRANSLATE_SIZE_TAG).assertDoesNotExist()
        node(TRANSLATE_START_TAG).assertTextEquals("Translate").assertIsEnabled()
    }

    @Test
    fun bothLanguagesCanBeChanged() {
        val session = showPage()
        openSheet()
        pick(TRANSLATE_FROM_TAG, "fr")
        pick(TRANSLATE_TO_TAG, "de")
        node(TRANSLATE_FROM_TAG).assertTextContains("French")
        node(TRANSLATE_SIZE_TAG).assertTextContains("62 MB", substring = true)
        node(TRANSLATE_START_TAG).performClick()
        assertEquals(listOf(LanguagePair("fr", "de")), session.translations)
    }

    @Test
    fun backLeavesTheListAndThenTheSheet() {
        showPage()
        openSheet()
        node(TRANSLATE_FROM_TAG).performClick()
        node(translateLanguageTag("es")).assertIsSelected()
        back()
        node(TRANSLATE_LIST_TAG).assertDoesNotExist()
        node(TRANSLATE_SHEET_TAG).assertIsDisplayed()
        back()
        node(TRANSLATE_SHEET_TAG).assertDoesNotExist()
    }

    private fun back() = compose.runOnUiThread { compose.activity.onBackPressedDispatcher.onBackPressed() }

    @Test
    fun aTranslatedPageCanGoToAnotherLanguage() {
        val session = showPage()
        compose.runOnIdle {
            session.updateTranslation { it.copy(stage = Stage.Translated, pair = LanguagePair("es", "en")) }
        }
        openSheet()
        pick(TRANSLATE_TO_TAG, "fr")
        node(TRANSLATE_ORIGINAL_TAG).assertIsDisplayed()
        node(TRANSLATE_START_TAG).performClick()
        assertEquals(listOf(LanguagePair("es", "fr")), session.translations)
    }

    @Test
    fun offlineATranslatedPageIsLeftAlone() {
        val manager = compose.activity.getSystemService(ConnectivityManager::class.java)
        shadowOf(manager).setDefaultNetworkActive(false)
        shadowOf(manager).setActiveNetworkInfo(null)
        val session = showPage()
        compose.runOnIdle {
            session.updateTranslation { it.copy(stage = Stage.Translated, pair = LanguagePair("es", "en")) }
        }
        openSheet()
        node(TRANSLATE_ORIGINAL_TAG).assertIsNotEnabled()
        compose.onNodeWithText("You’re offline", substring = true).assertIsDisplayed()
        pick(TRANSLATE_TO_TAG, "fr")
        node(TRANSLATE_START_TAG).assertIsNotEnabled()
        node(TRANSLATE_SIZE_TAG).assertTextEquals("Needs a one-time download of 62 MB, and works offline after that.")
    }

    @Test
    fun aPageInAnUnknownLanguageSaysSoAndLetsTheUserChoose() {
        showPage(language = "tlh")
        openSheet()
        compose.onNodeWithText("Fetch can’t translate from Klingon", substring = true).assertIsDisplayed()
        node(TRANSLATE_START_TAG).assertIsNotEnabled()
        pick(TRANSLATE_FROM_TAG, "es")
        node(TRANSLATE_START_TAG).assertIsEnabled()
    }

    @Test
    fun withoutAConnectionItSaysSoAndTriesAgain() {
        translator.problem = TranslationProblem.NoLanguages
        val session = showPage()
        openSheet()
        node(TRANSLATE_PROBLEM_TAG).assertTextContains("Check your connection", substring = true)
        translator.problem = null
        node(TRANSLATE_RETRY_TAG).performClick()
        node(TRANSLATE_START_TAG).assertIsEnabled().performClick()

        compose.runOnIdle {
            session.updateTranslation {
                it.copy(stage = Stage.Original, pair = null, problem = TranslationProblem.Download)
            }
        }
        node(TRANSLATE_PROBLEM_TAG).assertTextContains("Couldn’t download", substring = true)
        node(TRANSLATE_START_TAG).assertIsEnabled()
        assertNull("the sheet has said it", ShadowToast.getLatestToast())
    }

    @Test
    fun aFailureIsToldWhereTheSheetWasClosed() {
        val session = showPage()
        openSheet()
        node(TRANSLATE_START_TAG).performClick()
        back()
        compose.runOnIdle {
            session.updateTranslation {
                it.copy(
                    stage = Stage.Original,
                    pair = null,
                    problem = TranslationProblem.Page,
                )
            }
        }
        compose.runOnIdle { assertEquals("This page can’t be translated.", ShadowToast.getTextOfLatestToast()) }
    }

    @Test
    fun cancelingBringsTheChoiceBack() {
        val session = showPage()
        openSheet()
        node(TRANSLATE_START_TAG).performClick()
        node(TRANSLATE_CANCEL_TAG).performClick()
        assertEquals(1, session.originalsShown)
        node(TRANSLATE_START_TAG).assertIsDisplayed()
    }

    @Test
    fun whatWasDownloadedBeforeItWasCanceledIsNotAskedForAgain() {
        val session = showPage()
        openSheet()
        node(TRANSLATE_START_TAG).performClick()
        translator.files["es"] = 31_000_000
        session.reach(Stage.Translating)
        node(TRANSLATE_CANCEL_TAG).performClick()
        node(TRANSLATE_SIZE_TAG).assertDoesNotExist()
        node(TRANSLATE_START_TAG).assertTextEquals("Translate")
    }

    @Test
    fun aNewTabPageHasNothingToTranslate() {
        showPage()
        compose.runOnIdle { controller.openNewTabPage(isPrivate = false) }
        compose.onNodeWithTag(MENU_BUTTON_TAG).performClick()
        node(MENU_TRANSLATE_TAG).assertIsNotEnabled()
    }

    @Test
    fun norHasOneThatDidNotLoad() {
        val session = showPage()
        compose.runOnIdle { session.awaitPage("https://example.com/gone") }
        compose.onNodeWithTag(MENU_BUTTON_TAG).performClick()
        node(MENU_TRANSLATE_TAG).assertIsNotEnabled()
    }

    // With Google Translate

    private fun showPageForGoogle(
        url: String = "https://example.com/a?b=c",
        isPrivate: Boolean = false,
    ): FakeEngineSession {
        settings.current.value = BrowserSettings(translationService = TranslationService.Google)
        return showPage(url = url, isPrivate = isPrivate)
    }

    private fun entry(language: String) =
        "https://translate.google.com/translate?sl=auto&tl=$language&u=https%3A%2F%2Fexample.com%2Fa%3Fb%3Dc"

    private fun FakeEngineSession.arriveAtCopy(language: String = "en") =
        compose.runOnIdle {
            sendTo("https://example-com.translate.goog/a?b=c&_x_tr_sl=auto&_x_tr_tl=$language&_x_tr_hl=en")
            finishLoading(title = "A page")
        }

    @Test
    fun withGoogleThePageGoesThereOnceTheUserHasReadWhatThatMeans() {
        val session = showPageForGoogle()
        openSheet()
        node(TRANSLATE_GOOGLE_TAG).assertTextContains("Google gets this page’s address", substring = true)
        node(TRANSLATE_FROM_TAG).assertDoesNotExist()
        node(TRANSLATE_DEVICE_TAG).assertDoesNotExist()
        node(TRANSLATE_TO_TAG).assertTextContains("English")
        assertEquals(listOf("https://example.com/a?b=c"), session.loadedUrls)
        node(TRANSLATE_START_TAG).performClick()
        node(TRANSLATE_SHEET_TAG).assertDoesNotExist()
        assertEquals(entry("en"), session.loadedUrls.last())
        assertEquals(emptyList<LanguagePair>(), session.translations)
        assertEquals("the device's translator goes on from it", listOf("en"), translator.noted)
    }

    @Test
    fun itsCopyHasAnotherLanguageAndTheWayBackWhateverIsChosenByThen() {
        val session = showPageForGoogle()
        openSheet()
        pick(TRANSLATE_TO_TAG, "fr")
        node(TRANSLATE_START_TAG).performClick()
        assertEquals(entry("fr"), session.loadedUrls.last())
        session.arriveAtCopy("fr")

        compose.runOnIdle { settings.current.value = BrowserSettings() }
        openSheet()
        node(TRANSLATE_TO_TAG).assertTextContains("French")
        node(TRANSLATE_START_TAG).assertDoesNotExist()
        node(TRANSLATE_COPY_TAG).assertTextEquals("This is Google’s translated copy of the page.")
        node(TRANSLATE_ORIGINAL_TAG).assertIsEnabled()
        pick(TRANSLATE_TO_TAG, "de")
        node(TRANSLATE_START_TAG).performClick()
        assertEquals(entry("de"), session.loadedUrls.last())
        session.arriveAtCopy("de")

        openSheet()
        node(TRANSLATE_ORIGINAL_TAG).performClick()
        node(TRANSLATE_SHEET_TAG).assertDoesNotExist()
        assertEquals("https://example.com/a?b=c", session.loadedUrls.last())
    }

    @Test
    fun straightFromTheCopyThePageIsAStepBack() {
        val session = showPageForGoogle()
        openSheet()
        node(TRANSLATE_START_TAG).performClick()
        compose.runOnIdle { session.finishLoading(title = "A page") }
        openSheet()
        node(TRANSLATE_ORIGINAL_TAG).performClick()
        compose.runOnIdle { assertEquals("https://example.com/a?b=c", session.state.value.url) }
        assertEquals("nothing loaded anew", entry("en"), session.loadedUrls.last())
    }

    @Test
    fun aPrivateTabIsAskedAboutFirstAndCanStayOnTheDevice() {
        val session = showPageForGoogle(isPrivate = true)
        openSheet()
        node(translateCautionTag(GoogleTranslate.Caution.PrivateTab)).assertIsDisplayed()
        node(TRANSLATE_START_TAG).assertTextEquals("Send to Google anyway")
        node(TRANSLATE_DEVICE_TAG).performClick()
        node(TRANSLATE_FROM_TAG).assertTextContains("Spanish")
        node(TRANSLATE_START_TAG).performClick()
        assertEquals(listOf(LanguagePair("es", "en")), session.translations)
        assertEquals(listOf("https://example.com/a?b=c"), session.loadedUrls)
    }

    @Test
    fun aPrivateTabThatIsSentAnywayLeavesNoLanguageBehind() {
        val session = showPageForGoogle(isPrivate = true)
        openSheet()
        node(TRANSLATE_START_TAG).performClick()
        assertEquals(entry("en"), session.loadedUrls.last())
        assertEquals(emptyList<String>(), translator.noted)
    }

    @Test
    fun anAddressOfTheUsersNetworkIsAskedAboutToo() {
        showPageForGoogle(url = "http://192.168.1.1/")
        openSheet()
        node(translateCautionTag(GoogleTranslate.Caution.LocalAddress)).assertIsDisplayed()
        node(translateCautionTag(GoogleTranslate.Caution.PrivateTab)).assertDoesNotExist()
        node(TRANSLATE_DEVICE_TAG).assertIsDisplayed()
    }

    @Test
    fun aDeviceThatCannotTranslateHasGoogle() {
        translator.problem = TranslationProblem.Unsupported
        showPageForGoogle()
        openSheet()
        node(TRANSLATE_TO_TAG).assertTextContains("English")
        node(TRANSLATE_START_TAG).assertIsEnabled()
    }

    @Test
    fun aCopyThatDidNotLoadStillHasTheWayBack() {
        val session = showPageForGoogle()
        compose.runOnIdle { session.awaitPage(entry("en")) }
        openSheet()
        node(TRANSLATE_COPY_TAG).assertTextEquals("Google couldn’t translate this page.")
        node(TRANSLATE_ORIGINAL_TAG).assertIsEnabled()
    }

    @Test
    fun whereGoogleCannotBeReachedThePageComesBack() {
        val session = showPageForGoogle()
        openSheet()
        node(TRANSLATE_START_TAG).performClick()
        compose.runOnIdle { session.awaitPage(entry("en")) }
        compose.runOnIdle { assertEquals("not while it loads", 0, session.reloads) }
        compose.runOnIdle { session.update { it.copy(isLoading = false) } }
        compose.runOnIdle {
            assertEquals(1, session.reloads)
            assertEquals("Couldn’t reach Google Translate", ShadowToast.getTextOfLatestToast())
            session.update { it.copy(isLoading = true) }
            session.update { it.copy(isLoading = false) }
        }
        compose.runOnIdle { assertEquals("once is enough", 1, session.reloads) }
    }

    @Test
    fun settingsHasTheChoice() {
        compose.setContent { FetchTheme { TranslationServiceHost(settings) } }
        node(translationServiceTag(TranslationService.Device)).assertIsSelected()
        node(translationServiceTag(TranslationService.Google)).performClick().assertIsSelected()
        assertEquals(TranslationService.Google, settings.current.value.translationService)
    }

    // Settings

    private fun showSettings() = compose.setContent { FetchTheme { TranslationPageHost(translator) } }

    @Test
    fun settingsListsTheLanguagesWithTheirSizesAndDeletesThem() {
        translator.files += mapOf("es" to 31_000_000L, "de" to 17_000_000L)
        showSettings()
        node(downloadedLanguageTag("de")).assertTextContains("17 MB")
        node(downloadedLanguageTag("es")).assertTextContains("Spanish").performClick()
        compose.onNodeWithText("Delete Spanish?").assertIsDisplayed()
        assertTrue("not before it is confirmed", "es" in translator.files)
        node(TRANSLATION_CONFIRM_TAG).performClick()
        node(downloadedLanguageTag("es")).assertDoesNotExist()
        assertEquals(setOf("de"), translator.files.keys)
    }

    @Test
    @Config(qualifiers = "cs")
    fun settingsHasThemInTheOrderOfADictionary() {
        translator.files += mapOf("tr" to 1L, "es" to 1L)
        showSettings()
        val tops = listOf("es", "tr").map { node(downloadedLanguageTag(it)).fetchSemanticsNode().boundsInRoot.top }
        assertTrue("Španělština before Turečtina: $tops", tops[0] < tops[1])
    }

    @Test
    fun settingsSaysWhenThereIsNothingOrItCannotTell() {
        translator.problem = TranslationProblem.NoLanguages
        showSettings()
        node(TRANSLATION_RETRY_TAG).assertTextContains("Check your connection", substring = true)
        translator.problem = null
        translator.gate = CompletableDeferred()
        node(TRANSLATION_RETRY_TAG).performClick()
        node(TRANSLATION_NOTE_TAG).assertTextEquals("Loading languages…")
        translator.gate?.complete(Unit)
        node(TRANSLATION_NOTE_TAG).assertTextEquals("No languages downloaded")
    }
}
