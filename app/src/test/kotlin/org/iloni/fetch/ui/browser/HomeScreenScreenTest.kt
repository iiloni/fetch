package org.iloni.fetch.ui.browser

import android.content.pm.ShortcutManager
import android.graphics.Bitmap
import android.graphics.Color
import androidx.activity.ComponentActivity
import androidx.compose.ui.semantics.SemanticsActions
import androidx.compose.ui.test.assertContentDescriptionEquals
import androidx.compose.ui.test.assertHeightIsAtLeast
import androidx.compose.ui.test.assertIsEnabled
import androidx.compose.ui.test.assertIsNotEnabled
import androidx.compose.ui.test.assertWidthIsAtLeast
import androidx.compose.ui.test.hasAnyAncestor
import androidx.compose.ui.test.hasTestTag
import androidx.compose.ui.test.hasText
import androidx.compose.ui.test.junit4.v2.createAndroidComposeRule
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performSemanticsAction
import androidx.compose.ui.text.TextLayoutResult
import androidx.compose.ui.unit.dp
import androidx.test.ext.junit.runners.AndroidJUnit4
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import org.iloni.fetch.browser.BrowserController
import org.iloni.fetch.core.data.settings.BarAction
import org.iloni.fetch.core.data.settings.BarButtons
import org.iloni.fetch.core.data.settings.BarForm
import org.iloni.fetch.core.data.settings.BrowserSettings
import org.iloni.fetch.core.design.FetchTheme
import org.iloni.fetch.core.engine.testing.FakeBrowserEngine
import org.iloni.fetch.homescreen.homeScreenIcon
import org.iloni.fetch.testing.FakeSettingsRepository
import org.iloni.fetch.testing.testBrowserController
import org.iloni.fetch.tier.WindowGeometry
import org.iloni.fetch.ui.bar.MENU_BUTTON_TAG
import org.iloni.fetch.ui.bar.barButtonTag
import org.iloni.fetch.ui.library.FakeShortcutRepository
import org.iloni.fetch.ui.library.fakeLibrary
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.Shadows.shadowOf
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode

/** An icon for the open page on Android's home screen (spec: Pages on the home screen). */
@RunWith(AndroidJUnit4::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
@Config(qualifiers = "w411dp-h914dp")
class HomeScreenScreenTest {
    @get:Rule
    val compose = createAndroidComposeRule<ComponentActivity>()

    private val engine = FakeBrowserEngine()
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Main.immediate)
    private val controller: BrowserController = testBrowserController(engine, scope)
    private val settings = FakeSettingsRepository()
    private val launcher get() = compose.activity.getSystemService(ShortcutManager::class.java)

    @After
    fun stopController() {
        scope.cancel()
    }

    private fun show(
        widthDp: Float = 411f,
        heightDp: Float = 914f,
    ) = compose.setContent {
        FetchTheme {
            BrowserScreen(
                controller = controller,
                settings = settings,
                window = WindowGeometry(widthDp, heightDp),
                shortcuts = FakeShortcutRepository(),
                library = fakeLibrary(),
            )
        }
    }

    private fun load(
        url: String = PAGE,
        title: String = "An article",
        isPrivate: Boolean = false,
    ) {
        compose.runOnIdle {
            controller.openTab(url, isPrivate = isPrivate)
            engine.session.finishLoading(title = title)
        }
        compose.waitForIdle()
    }

    private fun openMenu() = compose.onNodeWithTag(MENU_BUTTON_TAG).performClick()

    private fun row() = compose.onNodeWithTag(MENU_HOME_SCREEN_TAG)

    private fun asked() = compose.runOnIdle { launcher.pinnedShortcuts }

    @Test
    fun theMenuAsksForAnIconThatOpensThePageInFetchAlone() {
        show()
        load()
        openMenu()
        row().assertContentDescriptionEquals("Add to Home screen").performClick()
        compose.onNodeWithTag(MENU_TAG).assertDoesNotExist()

        val icon = asked().single()
        assertEquals("An article", icon.shortLabel)
        val intent = icon.intent!!
        assertEquals(PAGE, intent.dataString)
        assertEquals("org.iloni.fetch.PageShortcut", intent.component?.className)
        assertEquals(compose.activity.packageName, intent.component?.packageName)
        val entry = compose.activity.packageManager.getActivityInfo(intent.component!!, 0)
        assertFalse("closed to other apps", entry.exported)
    }

    @Test
    fun aPageWithoutATitleIsNamedByItsSite() {
        show()
        load(title = "")
        openMenu()
        row().performClick()
        assertTrue(asked().single().shortLabel!!.contains("example.com"))
    }

    @Test
    fun aPrivateTabHasItDimmed() {
        show()
        load(isPrivate = true)
        openMenu()
        row().assertIsNotEnabled()
    }

    @Test
    fun onlyAWebPageHasIt() {
        show()
        load("about:license", title = "Licenses")
        openMenu()
        row().assertIsNotEnabled()
    }

    @Test
    fun aLauncherThatTakesNoIconsHasTheActionLeftOut() {
        shadowOf(launcher).setIsRequestPinShortcutSupported(false)
        settings.current.value = onBar()
        show()
        load()
        compose.onNodeWithTag(barButtonTag(BarAction.HomeScreen)).assertDoesNotExist()
        openMenu()
        compose.onNodeWithTag(MENU_PIN_PAGE_TAG).assertIsEnabled()
        row().assertDoesNotExist()
    }

    @Test
    fun itCanBeAButtonOnTheBar() {
        settings.current.value = onBar()
        show()
        load()
        compose.onNodeWithTag(barButtonTag(BarAction.HomeScreen)).performClick()
        assertEquals(1, asked().size)
    }

    @Test
    fun noNameIsCutOff() {
        show()
        assertNamesWhole()
    }

    @Test
    @Config(qualifiers = "w360dp-h780dp")
    fun noNameIsCutOffOnASmallPhone() {
        show(360f, 780f)
        assertNamesWhole()
    }

    @Test
    @Config(qualifiers = "w320dp-h640dp")
    fun noNameIsCutOffOnTheNarrowestPhone() {
        show(320f, 640f)
        assertNamesWhole()
    }

    @Test
    @Config(qualifiers = "w914dp-h363dp")
    fun noNameIsCutOffOnAPhoneOnItsSide() {
        show(914f, 363f)
        assertNamesWhole()
    }

    /** Pinned, whose word is longer than Pin. */
    private fun assertNamesWhole() {
        load()
        openMenu()
        compose.onNodeWithTag(MENU_PIN_PAGE_TAG).performClick()
        val names =
            listOf(
                MENU_RELOAD_TAG to "Reload",
                MENU_SHARE_TAG to "Share",
                MENU_BOOKMARK_TAG to "Bookmark",
                MENU_PIN_PAGE_TAG to "Pinned",
                MENU_HOME_SCREEN_TAG to "Shortcut",
                MENU_FIND_TAG to "Find",
            )
        val words =
            names.map { (tag, name) ->
                compose.onNodeWithTag(tag).assertWidthIsAtLeast(48.dp).assertHeightIsAtLeast(48.dp)
                val word =
                    compose.onNode(hasText(name) and hasAnyAncestor(hasTestTag(tag)), useUnmergedTree = true)
                val results = mutableListOf<TextLayoutResult>()
                word.performSemanticsAction(SemanticsActions.GetTextLayoutResult) { it(results) }
                assertFalse("$name is cut off", results.single().isLineEllipsized(0))
                // Not cut to what shows of it.
                word.fetchSemanticsNode().let { it.positionInRoot.x to it.positionInRoot.x + it.size.width }
            }
        val menu = compose.onNodeWithTag(MENU_TAG).fetchSemanticsNode().boundsInRoot
        assertTrue("within the menu: $words in $menu", words.first().first >= menu.left)
        assertTrue("within the menu: $words in $menu", words.last().second <= menu.right)
        for ((one, next) in words.zipWithNext()) {
            assertTrue("no word runs into the next: $words", one.second <= next.first)
        }
    }

    @Test
    fun theIconFillsTheLayerAndKeepsTheSitesWithinEveryShape() {
        val red = Bitmap.createBitmap(32, 16, Bitmap.Config.ARGB_8888).apply { eraseColor(Color.RED) }
        val layer = homeScreenIcon(compose.activity, red, "Red")
        val middle = layer.width / 2
        assertEquals(Color.RED, layer.getPixel(middle, middle))
        assertEquals("opaque to its corner", 255, Color.alpha(layer.getPixel(0, 0)))
        assertNotEquals(Color.RED, layer.getPixel(middle, (layer.width * 0.35f).toInt()))
        assertNotEquals(Color.RED, layer.getPixel((layer.width * 0.2f).toInt(), middle))
    }

    @Test
    fun withoutOneItIsTheFirstLetter() {
        val layer = homeScreenIcon(compose.activity, null, "“Article”")
        val plate = layer.getPixel(0, 0)
        val drawn = (0 until layer.width).any { layer.getPixel(it, layer.height / 2) != plate }
        assertTrue(drawn)
    }

    private fun onBar() =
        BrowserSettings(
            customBarButtons =
                mapOf(
                    BarForm.Pill to
                        BarButtons(after = listOf(BarAction.HomeScreen, BarAction.Tabs, BarAction.Menu)),
                ),
        )

    private companion object {
        const val PAGE = "https://example.com/article?id=1#part"
    }
}
