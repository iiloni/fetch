package org.iloni.fetch.ui.browser

import android.graphics.Bitmap
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.graphics.toArgb
import androidx.compose.ui.platform.LocalLayoutDirection
import androidx.compose.ui.test.junit4.v2.createComposeRule
import androidx.compose.ui.unit.LayoutDirection
import androidx.test.ext.junit.runners.AndroidJUnit4
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import org.iloni.fetch.core.design.FetchTheme
import org.iloni.fetch.ui.bar.PillSwipe
import org.iloni.fetch.ui.tabs.TabCard
import org.iloni.fetch.ui.tabs.TabPictures
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith

/**
 * The pages under a swipe on the pill, frame by frame: tabs `a` to `e` side by side, on a page area
 * whose slots are [STEP] pixels apart.
 */
@RunWith(AndroidJUnit4::class)
class PageSwipesTest {
    @get:Rule
    val compose = createComposeRule()

    private lateinit var stack: PageStack
    private lateinit var swipes: PageSwipes
    private val pictures = FakePictures()
    private var tabs by mutableStateOf(listOf("a", "b", "c", "d", "e"))
    private var active by mutableStateOf("b")
    private var blank by mutableStateOf(emptySet<String>())
    private var isPrivate by mutableStateOf(false)
    private var cut by mutableStateOf(false)
    private var inSplit by mutableStateOf(false)
    private var paired by mutableStateOf(emptySet<String>())

    private fun show(
        reducedMotion: Boolean = false,
        direction: LayoutDirection = LayoutDirection.Ltr,
    ) {
        compose.mainClock.autoAdvance = false
        compose.setContent {
            FetchTheme(reducedMotion = reducedMotion) {
                CompositionLocalProvider(LocalLayoutDirection provides direction) {
                    stack = rememberPageStack(PageContent(active, null, isPrivate, active in blank, false), cut)
                    val index = tabs.indexOf(active)
                    swipes =
                        rememberPageSwipes(
                            stack,
                            pictures,
                            previous = tabs.getOrNull(index - 1)?.let(::neighbor),
                            next = tabs.getOrNull(index + 1)?.let(::neighbor),
                            enabled = !cut,
                            inSplit = inSplit,
                        )
                }
            }
        }
        compose.runOnUiThread { stack.slide.measure(width = STEP - GAP, gap = GAP) }
        frames(2)
    }

    // Following the finger

    @Test
    fun bothPagesMoveWithTheFinger() {
        show()
        for (dx in listOf(-20f, -200f, -640f, -310f)) {
            drag(dx)
            assertEquals("the page in place follows", dx, offset("b"), SUBPIXEL)
            assertEquals("the next one beside it", STEP + dx, faceOffset("c"), SUBPIXEL)
        }
        drag(150f)
        assertEquals("the other way, the previous one", -STEP + 150f, faceOffset("a"), SUBPIXEL)
    }

    @Test
    fun towardASplitViewOnlyTheAddressesTurn() {
        paired = setOf("c")
        show()
        drag(-60f)
        assertEquals(0f, offset("b"))
        assertEquals(emptyList<String>(), faces())
        assertTrue("the address follows", swipes.addresses.offset < 0f)
        // Over to the other side, whose tab is on its own, without letting go.
        drag(150f)
        assertEquals(0f, swipes.addresses.offset)
        assertEquals("that page slides in", -STEP + 150f, faceOffset("a"), SUBPIXEL)
    }

    @Test
    fun inASplitViewThePagesStayAndTheAddressGoesOnFromWhereItIs() {
        inSplit = true
        show()
        drag(-60f)
        assertEquals(0f, offset("b"))
        val before = swipes.addresses.offset
        assertTrue(before < 0f)
        compose.runOnUiThread { swipes.onRelease(PillSwipe.Next, velocityX = 0f) }
        assertEquals("the next tab's, as far out as it had come", before + 1f, swipes.addresses.offset, 0.001f)
        frames(120)
        assertEquals(0f, swipes.addresses.offset)
        assertEquals(0f, offset("b"))
    }

    @Test
    fun theTabComingInWearsItsPictureAndItsColor() {
        pictures.of["c"] = picture(Color.Red)
        show()
        drag(-100f)
        waitForFace("c")
        assertEquals(pictures.of["c"], face("c").picture)
        assertEquals(Color.Red, face("c").topColor)
        assertEquals("nothing else was read", setOf("c"), pictures.asked)
    }

    @Test
    fun aTabWithoutAPictureStillComesIn() {
        show()
        drag(-100f)
        waitForFace("c")
        assertNull(face("c").picture)
    }

    @Test
    fun aNewTabPageNeedsNoPicture() {
        blank = setOf("c")
        show()
        drag(-100f)
        waitForFace("c")
        assertTrue(face("c").tab.showsNewTabPage)
        assertEquals(emptySet<String>(), pictures.asked)
    }

    @Test
    fun oneNewTabPageSlidesInBesideAnother() {
        blank = setOf("b", "c")
        show()
        val before = stack.current
        drag(-300f)
        swipeOn(PillSwipe.Next, to = "c")
        assertEquals("both are there, not one page renamed", listOf("b", "c"), onScreen())
        assertTrue(stack.current !== before)
        ready("c")
        settle()
        assertAtRest("c")
    }

    @Test
    fun atTheEndsThePageOnlyStretches() {
        active = "e"
        show()
        // What the pill does there: it resists, and the page goes with it.
        drag(-28f)
        assertEquals(-28f, offset("e"), SUBPIXEL)
        assertEquals("nothing stands beyond the last tab", emptyList<String>(), faces())
        release(PillSwipe.None)
        settle()
        assertAtRest("e")
    }

    @Test
    fun rightToLeftTheNextTabComesFromTheLeft() {
        show(direction = LayoutDirection.Rtl)
        drag(200f)
        assertEquals(-STEP + 200f, faceOffset("c"), SUBPIXEL)
        swipeOn(PillSwipe.Next, to = "c")
        assertEquals("no jump", 200f, offset("b"), SUBPIXEL)
        ready("c")
        settle()
        assertAtRest("c")
    }

    @Test
    fun thePagesLiftGentlyAndLieFlatInPlace() {
        show()
        assertEquals(0f, stack.slide.lift)
        drag(-STEP * 0.02f)
        assertTrue("hardly at first: ${stack.slide.lift}", stack.slide.lift in 0.001f..0.05f)
        for (part in listOf(0.2f, 0.5f, 0.8f)) {
            drag(-STEP * part)
            assertEquals("at $part", 1f, stack.slide.lift, 0.001f)
        }
        drag(-STEP * 0.98f)
        assertTrue("and at the other end: ${stack.slide.lift}", stack.slide.lift in 0.001f..0.05f)
        swipeOn(PillSwipe.Next, to = "c")
        ready("c")
        settle()
        assertEquals(0f, stack.slide.lift)
    }

    // Letting go

    @Test
    fun aSwipeGoesOnFromTheFingerAndNeverPastTheNextPage() {
        show()
        drag(-300f)
        swipeOn(PillSwipe.Next, to = "c", velocity = -20_000f)
        assertEquals("the tabs trade places without a jump", -300f, offset("b"), SUBPIXEL)
        assertEquals(STEP - 300f, offset("c"), SUBPIXEL)
        assertEquals("the page on its way out is the one in sight", "b", shown())

        val seen = mutableListOf(offset("c"))
        while (offset("c") != 0f && seen.size < MANY) {
            frames(1)
            seen += offset("c")
        }
        assertEquals("straight there, not past it: $seen", seen.sortedDescending(), seen)
        assertTrue("half a second at most: ${seen.size} frames", seen.size * FRAME_MS <= 600)
        assertEquals("c", shown())
    }

    @Test
    fun theFaceStaysUntilThePageIsInPlaceAndReady() {
        show()
        drag(-300f)
        swipeOn(PillSwipe.Next, to = "c")
        ready("c")
        frames(3)
        assertEquals("still on its way", 1f, face("c").alpha.value)
        assertEquals(listOf("b", "c"), onScreen())
        settle()
        assertAtRest("c")
    }

    @Test
    fun aPageThatIsNotReadyKeepsItsFaceAMomentLonger() {
        show()
        drag(-300f)
        swipeOn(PillSwipe.Next, to = "c")
        while (shown() != "c") frames(1)
        compose.mainClock.advanceTimeBy(PageStack.HOLD_MS - 100)
        assertEquals("nothing empty is seen", 1f, face("c").alpha.value)
        ready("c")
        settle()
        assertAtRest("c")
    }

    @Test
    fun aDragThatIsNotASwipeSpringsBack() {
        show()
        drag(-60f)
        release(PillSwipe.None)
        val seen = mutableListOf(offset("b"))
        while (offset("b") != 0f && seen.size < MANY) {
            frames(1)
            seen += offset("b")
        }
        assertEquals("smoothly: $seen", seen.sorted(), seen)
        settle()
        assertAtRest("b")
    }

    @Test
    fun aTabThatIsGoneByTheTimeItIsChosenLeavesThePageWhereItWas() {
        show()
        drag(-300f)
        release(PillSwipe.Next)
        compose.mainClock.advanceTimeBy(1_500)
        assertAtRest("b")
    }

    @Test
    fun anotherTabComingInsteadFadesInWithoutBeingTakenForTheSwipes() {
        show()
        drag(-300f)
        release(PillSwipe.Next)
        change { active = "e" }
        ready("e")
        compose.mainClock.advanceTimeBy(1_500)
        assertAtRest("e")
    }

    // In quick succession

    @Test
    fun aSecondSwipeCatchesThePagesWhereTheyAre() {
        show()
        drag(-300f)
        swipeOn(PillSwipe.Next, to = "c")
        frames(5)
        val caught = offset("c")
        assertTrue("on its way: $caught", caught > 0f)

        drag(-10f)
        assertEquals(caught - 10f, offset("c"), SUBPIXEL)
        frames(10)
        assertEquals("it waits for the finger", caught - 10f, offset("c"), SUBPIXEL)
        drag(-200f)
        swipeOn(PillSwipe.Next, to = "d")
        assertEquals("no jump", caught - 200f, faceOffset("c"), SUBPIXEL)
        assertEquals(STEP + caught - 200f, offset("d"), SUBPIXEL)
        ready("d")
        settle()
        assertAtRest("d")
    }

    @Test
    fun aSwipeThatComesAsTheFaceFadesLeavesNoPageHalfFaded() {
        show()
        drag(-300f)
        swipeOn(PillSwipe.Next, to = "c")
        ready("c")
        val page = stack.current
        var waited = 0
        while (stack.faces
                .firstOrNull()
                ?.alpha
                ?.value == 1f && waited++ < MANY
        ) {
            frames(1)
        }
        frames(2)
        assertTrue("its face is fading: ${face("c").alpha.value}", face("c").alpha.value in 0.01f..0.99f)

        // Straight back, before the face has gone.
        drag(100f)
        swipeOn(PillSwipe.Previous, to = "b")
        assertTrue("c leaves live, not as what is left of its face", page in stack.layers)
        assertEquals(1f, page!!.alpha.value)
        compose.mainClock.advanceTimeBy(300)
        assertTrue("and the face is gone", "c" !in faces())

        // And on to c again: whatever stands for it is solid.
        ready("b")
        settle()
        assertAtRest("b")
        drag(-300f)
        assertEquals(1f, face("c").alpha.value)
    }

    @Test
    fun turningBackOnTheWayBringsTheSameLivePageBack() {
        show()
        val before = stack.current
        drag(-300f)
        swipeOn(PillSwipe.Next, to = "c")
        frames(3)
        val caught = offset("b")
        drag(100f)
        assertEquals(caught + 100f, offset("b"), SUBPIXEL)
        assertEquals("live, not a picture of itself", listOf("c"), faces())
        swipeOn(PillSwipe.Previous, to = "b")
        assertTrue("the page never left", stack.current === before)
        settle()
        assertAtRest("b")
    }

    @Test
    fun howeverFastTheSwipesTheyNeverJumpNorPileUp() {
        active = "a"
        show()
        val steps = listOf("b", "c", "d", "c", "d", "e", "d", "c", "b", "a")
        steps.forEachIndexed { turn, tab ->
            val forward = tabs.indexOf(tab) > tabs.indexOf(active)
            val from = stack.slide.position
            drag(if (forward) -90f else 90f)
            assertEquals("turn $turn", from + (if (forward) 90f else -90f) / STEP, stack.slide.position, 0.01f)
            val held = stack.slide.position
            swipeOn(if (forward) PillSwipe.Next else PillSwipe.Previous, to = tab)
            assertEquals("turn $turn jumped", held, stack.slide.position, 0.001f)
            if (turn % 3 == 0) ready(tab)
            frames(2 + turn * 5 % 11)
            assertTrue("too many pages: ${onScreen()}", onScreen().size <= PageStack.MAX_REVEALED + 1)
            assertEquals("one face to a slot", faces().size, stack.faces.distinctBy { it.slot }.size)
        }
        ready("a")
        compose.mainClock.advanceTimeBy(1_500)
        assertAtRest("a")
    }

    @Test
    fun aTabOpenedDuringASlideFadesInWhereItLands() {
        show()
        drag(-300f)
        swipeOn(PillSwipe.Next, to = "c")
        frames(3)
        change {
            tabs = listOf("a", "b", "c", "x", "d", "e")
            active = "x"
        }
        ready("x")
        compose.mainClock.advanceTimeBy(1_500)
        assertAtRest("x")
    }

    // What changes how, or whether, they move

    @Test
    fun withReducedMotionThePagesStayPutAndAreReplaced() {
        show(reducedMotion = true)
        drag(-300f)
        assertEquals(0f, offset("b"))
        assertEquals(emptyList<String>(), faces())
        swipeOn(PillSwipe.Next, to = "c")
        frames(3)
        assertEquals("b holds the screen until c is ready", "b", shown())
        assertEquals(0f, offset("b"))
        ready("c")
        frames(3)
        assertAtRest("c")
    }

    @Test
    fun aCutPutsTheSlideInPlaceAtOnce() {
        show()
        drag(-300f)
        swipeOn(PillSwipe.Next, to = "c")
        frames(2)
        change { cut = true }
        assertEquals("the tab switcher opened over it", 0f, offset("c"))
        ready("c")
        settle()
        assertAtRest("c")
    }

    @Test
    fun aCutUnderTheFingerIsNotUndoneByIt() {
        show()
        drag(-300f)
        change { cut = true }
        change { cut = false }
        drag(-320f)
        assertEquals(0f, offset("b"))
        release(PillSwipe.None)
        drag(-50f)
        assertEquals("the next drag is its own", -50f, offset("b"), SUBPIXEL)
    }

    @Test
    fun privateFacesNeverOutliveThePrivateSet() {
        isPrivate = true
        pictures.of["c"] = picture(Color.Red)
        show()
        drag(-300f)
        waitForFace("c")
        assertTrue(face("c").tab.isPrivate)
        change {
            isPrivate = false
            active = "e"
        }
        assertEquals(emptyList<String>(), faces())
        assertEquals("e alone, at once", listOf("e"), onScreen())
        assertFalse(stack.current!!.content.isPrivate)
    }

    @Test
    fun theBarsLeanTowardTheNextPageFromHalfway() {
        show()
        drag(-STEP * 0.4f)
        assertNull(stack.leaning)
        drag(-STEP * 0.6f)
        assertEquals("c", stack.leaning?.tab?.tabId)
        assertEquals("the status bar still slides with b", "b", shown())
    }

    private fun drag(offset: Float) = change { swipes.onDrag(offset) }

    private fun release(
        swipe: PillSwipe,
        velocity: Float = 0f,
    ) = change { swipes.onRelease(swipe, velocity) }

    /** The pill lets go toward [to] and selects it, as the screen does, without a frame between. */
    private fun swipeOn(
        swipe: PillSwipe,
        to: String,
        velocity: Float = 0f,
    ) = change {
        swipes.onRelease(swipe, velocity)
        active = to
    }

    /** Makes a change and gives it the one frame it takes to reach the screen. */
    private fun change(action: () -> Unit) {
        compose.runOnUiThread(action)
        compose.waitForIdle()
        frames(1)
    }

    private fun ready(tab: String) = change { layer(tab).isReady = true }

    private fun settle() = compose.mainClock.advanceTimeBy(1_200)

    private fun frames(count: Int) = repeat(count) { compose.mainClock.advanceTimeByFrame() }

    private fun waitForFace(tab: String) =
        compose.waitUntil {
            frames(1)
            face(tab).isLoaded
        }

    private fun layer(tab: String) = stack.layers.single { it.content.tabId == tab }

    private fun face(tab: String) = stack.faces.single { it.tab.tabId == tab }

    private fun offset(tab: String) = stack.slide.offsetOf(layer(tab).slot)

    private fun faceOffset(tab: String) = stack.slide.offsetOf(face(tab).slot)

    private fun shown() = stack.shown?.content?.tabId

    private fun onScreen() = stack.layers.map { it.content.tabId }

    private fun faces() = stack.faces.map { it.tab.tabId }

    private fun assertAtRest(tab: String) {
        assertEquals(listOf(tab), onScreen())
        assertEquals(tab, shown())
        assertEquals(0f, offset(tab))
        assertEquals(1f, layer(tab).alpha.value)
        assertEquals(emptyList<String>(), faces())
    }

    private fun neighbor(tab: String) =
        PageNeighbor(
            tabId = tab,
            isPrivate = isPrivate,
            showsNewTabPage = tab in blank,
            opensSplit = tab in paired,
            card = TabCard(tab, title = tab, host = "$tab.example", isActive = false),
            topColor = null,
        )

    private class FakePictures : TabPictures {
        val of = mutableMapOf<String, ImageBitmap>()
        val asked = mutableSetOf<String>()
        override val changes: StateFlow<Long> = MutableStateFlow(0L)

        override suspend fun load(tabId: String): ImageBitmap? {
            asked += tabId
            return of[tabId]
        }
    }

    private companion object {
        const val STEP = 1_000f
        const val GAP = 40f
        const val SUBPIXEL = 0.1f
        const val MANY = 100
        const val FRAME_MS = 16

        fun picture(color: Color): ImageBitmap =
            Bitmap.createBitmap(48, 96, Bitmap.Config.ARGB_8888).apply { eraseColor(color.toArgb()) }.asImageBitmap()
    }
}
