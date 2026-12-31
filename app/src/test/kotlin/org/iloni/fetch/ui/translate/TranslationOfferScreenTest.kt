package org.iloni.fetch.ui.translate

import androidx.activity.ComponentActivity
import androidx.compose.foundation.layout.Column
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.test.assertContentDescriptionEquals
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.assertIsOff
import androidx.compose.ui.test.assertTextContains
import androidx.compose.ui.test.assertTextEquals
import androidx.compose.ui.test.junit4.v2.createAndroidComposeRule
import androidx.compose.ui.test.longClick
import androidx.compose.ui.test.onAllNodesWithTag
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performTouchInput
import androidx.compose.ui.test.swipe
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.toSize
import androidx.core.net.toUri
import androidx.test.ext.junit.runners.AndroidJUnit4
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import org.iloni.fetch.browser.BrowserController
import org.iloni.fetch.browser.GoogleTranslate
import org.iloni.fetch.browser.ScreenSide
import org.iloni.fetch.core.data.settings.BrowserSettings
import org.iloni.fetch.core.data.settings.TranslationOfferSettings
import org.iloni.fetch.core.data.settings.TranslationService
import org.iloni.fetch.core.design.FetchTheme
import org.iloni.fetch.core.engine.LanguagePair
import org.iloni.fetch.core.engine.PageTranslation
import org.iloni.fetch.core.engine.PageTranslation.Stage
import org.iloni.fetch.core.engine.testing.FakeBrowserEngine
import org.iloni.fetch.core.engine.testing.FakeEngineSession
import org.iloni.fetch.testing.FakeSettingsRepository
import org.iloni.fetch.testing.testBrowserController
import org.iloni.fetch.tier.WindowGeometry
import org.iloni.fetch.ui.bar.BAR_TAG
import org.iloni.fetch.ui.bar.MENU_BUTTON_TAG
import org.iloni.fetch.ui.bar.NAV_PILL_TAG
import org.iloni.fetch.ui.bar.OFFER_NAME_TAG
import org.iloni.fetch.ui.bar.OFFER_PILL_TAG
import org.iloni.fetch.ui.bar.PARKED_PILL_TAG
import org.iloni.fetch.ui.bar.REOPEN_PILL_TAG
import org.iloni.fetch.ui.bar.TO_TOP_TAG
import org.iloni.fetch.ui.bar.WINDOW_PILL_TAG
import org.iloni.fetch.ui.browser.BrowserScreen
import org.iloni.fetch.ui.browser.MENU_TRANSLATE_TAG
import org.iloni.fetch.ui.browser.TRANSLATE_SHEET_TAG
import org.iloni.fetch.ui.library.FakeShortcutRepository
import org.iloni.fetch.ui.library.fakeLibrary
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode
import kotlin.math.abs

/** The offer to translate a page: when it is made, what it does, and what it leaves alone over the bar. */
@RunWith(AndroidJUnit4::class)
@Config(qualifiers = "w411dp-h914dp")
class TranslationOfferScreenTest {
    @get:Rule
    val compose = createAndroidComposeRule<ComponentActivity>()

    private val engine = FakeBrowserEngine()
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Main.immediate)
    private val controller: BrowserController = testBrowserController(engine, scope)
    private lateinit var repository: FakeSettingsRepository

    @After
    fun stopController() = scope.cancel()

    private fun show(
        geometry: WindowGeometry = PHONE,
        settings: BrowserSettings = BrowserSettings(),
    ) {
        repository = FakeSettingsRepository(settings)
        val shortcuts = FakeShortcutRepository()
        val library = fakeLibrary()
        compose.mainClock.autoAdvance = false
        compose.setContent {
            FetchTheme {
                BrowserScreen(
                    controller = controller,
                    settings = repository,
                    window = geometry,
                    shortcuts = shortcuts,
                    library = library,
                )
            }
        }
    }

    private fun pass(millis: Long = LANDING_MS) {
        compose.waitForIdle()
        compose.mainClock.advanceTimeByFrame()
        compose.waitForIdle()
        compose.mainClock.advanceTimeBy(millis)
        compose.waitForIdle()
    }

    private fun act(block: () -> Unit) {
        compose.runOnUiThread(block)
        pass()
    }

    private fun open(
        name: String,
        language: String? = "es",
        isPrivate: Boolean = false,
    ): FakeEngineSession {
        act {
            controller.openTab("https://$name.example/", isPrivate = isPrivate)
            engine.session.finishLoading(title = name)
            engine.session.speak(language)
        }
        return engine.sessions.first { it.state.value.title == name }
    }

    private fun FakeEngineSession.speak(language: String?) =
        updateTranslation {
            PageTranslation(language, isPageLanguageKnown = language != null, certainLanguage = language)
        }

    /** The next page in the tab. */
    private fun FakeEngineSession.goOn(url: String) {
        act {
            speak(null)
            navigate(url)
        }
        act { speak("es") }
    }

    private fun FakeEngineSession.beTranslated() {
        val pair = LanguagePair("es", "en")
        for (stage in listOf(Stage.Preparing, Stage.Translated)) {
            act { updateTranslation { it.copy(stage = stage, pair = pair) } }
        }
    }

    private fun FakeEngineSession.navigate(url: String) = update { it.copy(url = url) }

    private fun rect(tag: String): Rect? =
        compose
            .onAllNodesWithTag(tag, useUnmergedTree = true)
            .fetchSemanticsNodes()
            .singleOrNull()
            ?.let { Rect(it.positionInRoot, it.size.toSize()) }

    private fun isOffered() = rect(OFFER_PILL_TAG) != null

    private fun id(title: String) =
        controller.tabs.value.tabs
            .first { it.title == title }
            .id

    private fun px(dp: Int) = with(compose.density) { dp.dp.toPx() }

    private fun tap(tag: String) {
        compose.onNodeWithTag(tag).performClick()
        pass()
    }

    private fun hold() {
        compose.onNodeWithTag(OFFER_PILL_TAG).performTouchInput { longClick() }
        pass()
    }

    private fun swipe(by: Float) {
        compose.onNodeWithTag(OFFER_PILL_TAG).performTouchInput {
            swipe(center, center + Offset(by, 0f), durationMillis = 300)
        }
        pass()
    }

    private fun isNamed() = rect(OFFER_NAME_TAG) != null

    private fun assertInRow(tag: String) =
        assertEquals("in the row of $tag", rect(tag)!!.center.y, rect(OFFER_PILL_TAG)!!.center.y, 2f)

    private fun parkPreview() {
        controller.peekAt("https://preview.example/")
        engine.session.finishLoading(title = "Preview")
        controller.parkPeek()
    }

    private fun assertClear(vararg tags: String) {
        val offer = rect(OFFER_PILL_TAG)!!
        val screen = compose.activity.window.decorView.width
        assertTrue("on screen: $offer", offer.left >= 0 && offer.right <= screen)
        for (tag in tags) {
            val other = rect(tag)
            assertNotNull("$tag is there", other)
            assertFalse("clear of $tag: $offer $other", offer.overlaps(other!!))
        }
    }

    // When

    @Test
    fun aPageInAnotherLanguageIsOfferedAndTheIconStays() {
        show()
        open("uno")
        compose
            .onNodeWithTag(
                OFFER_PILL_TAG,
            ).assertTextEquals("Translate")
            .assertContentDescriptionEquals("Translate from Spanish")
        pass(OFFER_MS)
        assertFalse("without its name", isNamed())
        pass(60_000)
        compose.onNodeWithTag(OFFER_PILL_TAG).assertContentDescriptionEquals("Translate from Spanish")
        assertFalse(isNamed())
        assertClear(NAV_PILL_TAG, BAR_TAG)
        assertEquals("at the bar's end", rect(BAR_TAG)!!.right, rect(OFFER_PILL_TAG)!!.right, 2f)
        tap(OFFER_PILL_TAG)
        compose.onNodeWithTag(TRANSLATE_SIZE_TAG).assertIsDisplayed()
    }

    @Test
    fun noPageInALanguageOfTheUsersIsNorOneNobodyIsSureOf() {
        show()
        open("english", "en-GB")
        assertFalse(isOffered())
        val page = open("unsure", null)
        act { page.updateTranslation { it.copy(pageLanguage = "es", isPageLanguageKnown = true) } }
        assertFalse(isOffered())
    }

    @Test
    @Config(qualifiers = "b+es+ES")
    fun theDevicesLanguagesCount() {
        show()
        open("uno")
        assertFalse(isOffered())
    }

    @Test
    fun aSiteIsAskedAboutInWordsOnce() {
        show()
        val page = open("uno")
        assertTrue(isNamed())
        pass(OFFER_SEEN_MS)
        page.goOn("https://uno.example/next")
        assertTrue("on its next page", isOffered())
        assertFalse("the icon alone", isNamed())
        page.goOn("https://dos.example/")
        assertTrue("on another site", isNamed())
    }

    @Test
    fun aPageThatIsGoneAtOnceHasNotAsked() {
        show()
        val page = open("uno")
        page.goOn("https://uno.example/next")
        assertTrue(isNamed())
    }

    @Test
    fun aSiteThatWasTranslatedKeepsTheIconAndSoDoesOneWhoseOriginalIsWanted() {
        show()
        val page = open("uno")
        tap(OFFER_PILL_TAG)
        page.beTranslated()
        assertFalse("translated", isNamed())
        page.goOn("https://uno.example/next")
        assertTrue("the next page", isOffered())
        assertFalse(isNamed())

        page.beTranslated()
        tap(MENU_BUTTON_TAG)
        tap(MENU_TRANSLATE_TAG)
        tap(TRANSLATE_ORIGINAL_TAG)
        page.goOn("https://uno.example/next")
        assertTrue("shown as it was", isOffered())
        assertFalse(isNamed())
    }

    // The way back

    @Test
    fun aTranslatedPageKeepsTheIconAndATapLeadsBackToTheOriginal() {
        show(settings = BrowserSettings(translationOffers = TranslationOfferSettings(enabled = false)))
        val page = open("uno")
        page.beTranslated()
        pass(OFFER_EXPLORING_MS * 2)
        assertFalse("the icon alone", isNamed())
        assertClear(NAV_PILL_TAG, BAR_TAG)
        assertInRow(NAV_PILL_TAG)
        assertEquals("at the bar's end", rect(BAR_TAG)!!.right, rect(OFFER_PILL_TAG)!!.right, 2f)
        compose.onNodeWithTag(OFFER_PILL_TAG).assertContentDescriptionEquals("Translated from Spanish")

        tap(OFFER_PILL_TAG)
        assertEquals("nothing is translated by it", emptyList<LanguagePair>(), page.translations)
        tap(TRANSLATE_ORIGINAL_TAG)
        pass(2_000)
        assertFalse("with offers off", isOffered())
    }

    @Test
    fun theIconOfATranslatedPageIsForThatPageAlone() {
        show()
        val page = open("uno")
        page.beTranslated()
        assertTrue(isOffered())
        open("english", "en")
        assertFalse("in another tab", isOffered())
        act { controller.selectTab(id("uno")) }
        assertTrue("back in its own", isOffered())
        swipe(-250f)
        assertFalse("sent away", isOffered())
        page.goOn("https://uno.example/next")
        page.beTranslated()
        assertTrue("translated again", isOffered())
    }

    @Test
    fun theIconOfATranslatedPageGoesDownBesideTheSmallBar() {
        show(settings = BrowserSettings(expandOnlyOnTap = true))
        val page = open("uno")
        page.beTranslated()
        act { parkPreview() }
        assertClear(NAV_PILL_TAG, PARKED_PILL_TAG, BAR_TAG)
        for (y in listOf(1_500, 3_000, 4_000)) act { page.scrollTo(y) }
        pass(OFFER_EXPLORING_MS)
        assertEquals("at its foot", rect(PARKED_PILL_TAG)!!.bottom, rect(OFFER_PILL_TAG)!!.bottom, 1f)
        assertTrue(abs(rect(PARKED_PILL_TAG)!!.center.x - rect(OFFER_PILL_TAG)!!.center.x) >= px(44) - 1)
    }

    // What it does

    @Test
    fun aTapSaysWhatHasToBeDownloadedFirst() {
        show()
        val page = open("uno")
        tap(OFFER_PILL_TAG)
        compose.onNodeWithTag(TRANSLATE_SHEET_TAG).assertIsDisplayed()
        compose.onNodeWithTag(TRANSLATE_SIZE_TAG).assertTextContains("31 MB", substring = true)
        assertEquals(emptyList<LanguagePair>(), page.translations)
        assertFalse(isOffered())
    }

    @Test
    fun withNothingToDownloadATapTranslates() {
        engine.translator.files["es"] = 31_000_000
        show()
        val page = open("uno")
        tap(OFFER_PILL_TAG)
        assertEquals(listOf(LanguagePair("es", "en")), page.translations)
        compose.onNodeWithTag(TRANSLATE_PROGRESS_TAG).assertIsDisplayed()
        tap(TRANSLATE_CANCEL_TAG)
        assertEquals("not once more", 1, page.translations.size)
    }

    @Test
    fun anOfferIsTakenForItsOwnPageAlone() {
        show()
        val page = open("uno")
        tap(OFFER_PILL_TAG)
        compose.onNodeWithTag(TRANSLATE_SIZE_TAG).assertIsDisplayed()
        // Nothing is in the way of a translation any more, but this is another page, under the open sheet.
        engine.translator.files["es"] = 31_000_000
        page.goOn("https://uno.example/next")
        compose.onNodeWithTag(TRANSLATE_START_TAG).assertIsDisplayed()
        assertEquals(emptyList<LanguagePair>(), page.translations)
        page.goOn("https://uno.example/")
        assertEquals("nor back on the first", emptyList<LanguagePair>(), page.translations)
    }

    @Test
    fun noOfferIsLeftOfASheetThatWasClosed() {
        show()
        val page = open("uno")
        tap(OFFER_PILL_TAG)
        act { compose.activity.onBackPressedDispatcher.onBackPressed() }
        pass(2_000)
        compose.onNodeWithTag(TRANSLATE_SHEET_TAG).assertDoesNotExist()
        engine.translator.files["es"] = 31_000_000
        tap(MENU_BUTTON_TAG)
        tap(MENU_TRANSLATE_TAG)
        compose.onNodeWithTag(TRANSLATE_START_TAG).assertIsDisplayed()
        assertEquals(emptyList<LanguagePair>(), page.translations)
    }

    @Test
    fun theMenusOwnEntryStillAsks() {
        engine.translator.files["es"] = 31_000_000
        show()
        val page = open("uno")
        tap(MENU_BUTTON_TAG)
        tap(MENU_TRANSLATE_TAG)
        compose.onNodeWithTag(TRANSLATE_START_TAG).assertIsDisplayed()
        assertEquals(emptyList<LanguagePair>(), page.translations)
    }

    @Test
    fun itCanBeSentAway() {
        show()
        val page = open("uno")
        swipe(20f)
        assertTrue("too short", isOffered())
        swipe(-250f)
        assertFalse(isOffered())
        page.goOn("https://uno.example/next")
        assertFalse(isOffered())
        assertEquals(
            "nothing is stored of that",
            TranslationOfferSettings(),
            repository.current.value.translationOffers,
        )
    }

    @Test
    fun neverForALanguageOrASite() {
        show()
        open("uno")
        hold()
        pass(OFFER_EXPLORING_MS)
        assertTrue("it waits for its menu", isOffered())
        tap(OFFER_NEVER_SITE_TAG)
        assertFalse(isOffered())
        assertEquals(setOf("https://uno.example"), repository.current.value.translationOffers.neverSites)

        open("dos")
        hold()
        tap(OFFER_NEVER_LANGUAGE_TAG)
        assertEquals(setOf("es"), repository.current.value.translationOffers.neverLanguages)
        open("tres")
        assertFalse(isOffered())
        open("vier", "de")
        assertTrue(isOffered())
    }

    @Test
    fun nothingOfAPrivateTabIsStored() {
        show()
        open("uno", isPrivate = true)
        hold()
        tap(OFFER_NEVER_LANGUAGE_TAG)
        open("dos", isPrivate = true)
        assertFalse("it counts there", isOffered())
        assertEquals(TranslationOfferSettings(), repository.current.value.translationOffers)
        open("tres")
        assertTrue("and nowhere else", isOffered())

        act {
            controller.tabs.value.privateTabs
                .forEach { controller.closeTab(it.id) }
        }
        open("cuatro", isPrivate = true)
        assertTrue("until private browsing ends", isOffered())
    }

    @Test
    fun offersCanBeOff() {
        show(settings = BrowserSettings(translationOffers = TranslationOfferSettings(enabled = false)))
        open("uno")
        assertFalse(isOffered())
    }

    // With Google Translate

    private val google = BrowserSettings(translationService = TranslationService.Google)

    @Test
    fun withGoogleATapSendsNothingButSaysWhatItMeans() {
        engine.translator.files["es"] = 31_000_000
        show(settings = google)
        val page = open("uno")
        val before = page.loadedUrls.toList()
        tap(OFFER_PILL_TAG)
        pass(5_000)
        compose.onNodeWithTag(TRANSLATE_GOOGLE_TAG).assertIsDisplayed()
        assertEquals("nothing is sent", before, page.loadedUrls)
        assertEquals("nor translated here", emptyList<LanguagePair>(), page.translations)

        tap(TRANSLATE_START_TAG)
        assertEquals(
            "translate.google.com",
            page.loadedUrls
                .last()
                .toUri()
                .host,
        )
    }

    @Test
    fun withGoogleAPrivateTabIsWarnedOfFirst() {
        engine.translator.files["es"] = 31_000_000
        show(settings = google)
        val page = open("uno", isPrivate = true)
        val before = page.loadedUrls.toList()
        tap(OFFER_PILL_TAG)
        compose.onNodeWithTag(translateCautionTag(GoogleTranslate.Caution.PrivateTab)).assertIsDisplayed()
        tap(TRANSLATE_DEVICE_TAG)
        assertEquals("the device has it", listOf(LanguagePair("es", "en")), page.translations)
        assertEquals("nothing is sent", before, page.loadedUrls)
    }

    @Test
    fun googlesCopyIsNotOfferedNorThePageAfterIt() {
        show(settings = google)
        val page = open("uno")
        page.goOn("https://uno-example.translate.goog/?_x_tr_sl=auto&_x_tr_tl=en")
        pass(OFFER_EXPLORING_MS)
        assertFalse("the copy has the way back alone", isNamed())
        compose.onNodeWithTag(OFFER_PILL_TAG).assertContentDescriptionEquals("Translated by Google")
        page.goOn("https://uno-example.translate.goog/next?_x_tr_sl=auto&_x_tr_tl=en")
        assertFalse("and so has the next one", isNamed())
        tap(OFFER_PILL_TAG)
        tap(TRANSLATE_ORIGINAL_TAG)
        assertEquals("https://uno.example/next", page.loadedUrls.last())
        page.goOn("https://uno.example/")
        assertTrue("the page the user asked for", isOffered())
        assertFalse("the icon alone", isNamed())
        page.goOn("https://dos.example/")
        assertTrue("another site", isNamed())
    }

    // Where

    @Test
    fun itStandsAcrossFromBackAndForward() {
        show()
        open("uno")
        assertClear(NAV_PILL_TAG, BAR_TAG)
        assertInRow(NAV_PILL_TAG)
        assertEquals("at the bar's end", rect(BAR_TAG)!!.right, rect(OFFER_PILL_TAG)!!.right, 2f)
        assertTrue(isNamed())
    }

    // With real text where its width matters, which is next to nothing without it.

    @Test
    @GraphicsMode(GraphicsMode.Mode.NATIVE)
    @Config(qualifiers = "w320dp-h640dp")
    fun aNarrowPhoneHasRoomForItsNameToo() {
        show(WindowGeometry(widthDp = 320f, heightDp = 640f))
        open("uno")
        assertClear(NAV_PILL_TAG, BAR_TAG)
        assertInRow(NAV_PILL_TAG)
        assertTrue(isNamed())
    }

    @Test
    @GraphicsMode(GraphicsMode.Mode.NATIVE)
    fun itIsTheIconAloneNextToATabToReopenAndSaysItAgainAfterwards() {
        show()
        open("gone", "en")
        open("uno")
        act { controller.closeTab(id("gone")) }
        assertClear(NAV_PILL_TAG, REOPEN_PILL_TAG, BAR_TAG)
        assertInRow(REOPEN_PILL_TAG)
        assertFalse(isNamed())
        pass(5_000)
        assertNull(rect(REOPEN_PILL_TAG))
        assertTrue(isNamed())
    }

    @Test
    @GraphicsMode(GraphicsMode.Mode.NATIVE)
    fun aParkedPreviewMovesOverForItAndBack() {
        show()
        open("uno")
        act { parkPreview() }
        assertClear(NAV_PILL_TAG, PARKED_PILL_TAG, BAR_TAG)
        assertInRow(PARKED_PILL_TAG)
        assertTrue("further in", rect(PARKED_PILL_TAG)!!.right < rect(OFFER_PILL_TAG)!!.left)
        swipe(250f)
        assertFalse(isOffered())
        assertEquals("back at the end", rect(BAR_TAG)!!.right, rect(PARKED_PILL_TAG)!!.right, 2f)
    }

    @Test
    @GraphicsMode(GraphicsMode.Mode.NATIVE)
    fun itMovesOverForAWindowsPillAndTheButtonToTheTop() {
        show()
        open("one", "en")
        val page = open("uno")
        act {
            controller.floatTab(id("one"), ScreenSide.Left)
            controller.selectTab(id("uno"))
        }
        assertClear(NAV_PILL_TAG, WINDOW_PILL_TAG, BAR_TAG)
        assertInRow(WINDOW_PILL_TAG)
        for (y in listOf(1_500, 3_000, 4_000, 3_850)) act { page.scrollTo(y) }
        assertClear(NAV_PILL_TAG, WINDOW_PILL_TAG, TO_TOP_TAG, BAR_TAG)
        assertInRow(TO_TOP_TAG)
    }

    @Test
    @GraphicsMode(GraphicsMode.Mode.NATIVE)
    fun withNoRoomLeftItWaitsForIt() {
        show()
        open("one", "en")
        open("gone", "en")
        open("uno")
        act {
            controller.floatTab(id("one"), ScreenSide.Left)
            parkPreview()
            controller.closeTab(id("gone"))
            controller.selectTab(id("uno"))
        }
        assertNotNull(rect(REOPEN_PILL_TAG))
        assertFalse(isOffered())
        pass(5_000)
        assertNull(rect(REOPEN_PILL_TAG))
        assertClear(NAV_PILL_TAG, PARKED_PILL_TAG, WINDOW_PILL_TAG, BAR_TAG)
    }

    @Test
    fun itGoesDownBesideTheSmallBar() {
        show(settings = BrowserSettings(expandOnlyOnTap = true))
        val page = open("uno")
        act { parkPreview() }
        for (y in listOf(1_500, 3_000, 4_000)) act { page.scrollTo(y) }

        // Their glass is as high as the mini-pill, and what can be touched around it larger.
        fun apart(tag: String) = abs(rect(tag)!!.center.x - rect(OFFER_PILL_TAG)!!.center.x)
        assertTrue(apart(PARKED_PILL_TAG) >= px(44) - 1)
        assertFalse("the icon alone", isNamed())
        assertEquals("at its foot", rect(PARKED_PILL_TAG)!!.bottom, rect(OFFER_PILL_TAG)!!.bottom, 1f)
        act { page.scrollTo(3_850) }
        for (tag in listOf(PARKED_PILL_TAG, TO_TOP_TAG)) assertTrue(tag, apart(tag) >= px(44) - 1)
    }

    @Test
    @Config(qualifiers = "w914dp-h411dp-land")
    fun aPhoneOnItsSideHasItToo() {
        show(WindowGeometry(widthDp = 914f, heightDp = 411f))
        open("uno")
        assertClear(NAV_PILL_TAG, BAR_TAG)
        assertInRow(NAV_PILL_TAG)
    }

    @Test
    @Config(qualifiers = "w1280dp-h800dp")
    fun unfoldedItIsForThePageWithTheFocus() {
        show(UNFOLDED)
        open("uno")
        assertClear(NAV_PILL_TAG, BAR_TAG)
        open("two", "en")
        act {
            val (one, two) = listOf("uno", "two").map(::id)
            controller.openPair(one, two)
            controller.selectTab(two)
        }
        assertFalse("not for the page without the focus", isOffered())
        act { controller.selectTab(id("uno")) }
        assertClear(NAV_PILL_TAG, BAR_TAG)
    }

    // Settings

    @Test
    fun settingsTurnsOffersOffAndTakesBackWhatWasSaid() {
        repository =
            FakeSettingsRepository(
                BrowserSettings(
                    translationOffers =
                        TranslationOfferSettings(
                            neverLanguages = setOf("es"),
                            neverSites = setOf("https://uno.example"),
                        ),
                ),
            )
        compose.setContent { FetchTheme { Column { TranslationOfferPage(repository) } } }
        compose.onNodeWithTag(neverOfferedTag("es")).assertTextContains("Spanish").performClick()
        compose
            .onNodeWithTag(neverOfferedTag("https://uno.example"))
            .assertTextContains("uno.example")
            .performClick()
        compose.waitForIdle()
        assertNull(rect(neverOfferedTag("es")))
        assertEquals(TranslationOfferSettings(), repository.current.value.translationOffers)
        compose.onNodeWithTag(OFFERS_SWITCH_TAG).performClick().assertIsOff()
        assertFalse(repository.current.value.translationOffers.enabled)
    }

    private companion object {
        val PHONE = WindowGeometry(widthDp = 411f, heightDp = 914f)
        val UNFOLDED = WindowGeometry(widthDp = 1280f, heightDp = 800f)

        /** Longer than a spring takes. */
        const val LANDING_MS = 800L
    }
}
