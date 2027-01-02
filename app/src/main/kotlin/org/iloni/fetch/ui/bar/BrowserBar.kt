package org.iloni.fetch.ui.bar

import android.content.ClipboardManager
import androidx.compose.animation.AnimatedContent
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.EnterExitState
import androidx.compose.animation.SizeTransform
import androidx.compose.animation.animateContentSize
import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.AnimationSpec
import androidx.compose.animation.core.VectorConverter
import androidx.compose.animation.core.animateDpAsState
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.snap
import androidx.compose.animation.core.updateTransition
import androidx.compose.animation.expandHorizontally
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.shrinkHorizontally
import androidx.compose.animation.slideInVertically
import androidx.compose.animation.slideOutVertically
import androidx.compose.animation.togetherWith
import androidx.compose.foundation.LocalIndication
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.combinedClickable
import androidx.compose.foundation.indication
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.RowScope
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.WindowInsetsSides
import androidx.compose.foundation.layout.absoluteOffset
import androidx.compose.foundation.layout.asPaddingValues
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.navigationBars
import androidx.compose.foundation.layout.only
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.safeDrawing
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.layout.windowInsetsPadding
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.text.BasicTextField
import androidx.compose.foundation.text.KeyboardActions
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material3.Icon
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.Immutable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.SideEffect
import androidx.compose.runtime.Stable
import androidx.compose.runtime.State
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateMapOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.AbsoluteAlignment
import androidx.compose.ui.Alignment
import androidx.compose.ui.BiasAbsoluteAlignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.alpha
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.clipToBounds
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.draw.drawWithContent
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Shape
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.graphics.layer.GraphicsLayer
import androidx.compose.ui.graphics.layer.drawLayer
import androidx.compose.ui.graphics.rememberGraphicsLayer
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.input.pointer.PointerEventPass
import androidx.compose.ui.layout.Layout
import androidx.compose.ui.layout.LayoutCoordinates
import androidx.compose.ui.layout.boundsInRoot
import androidx.compose.ui.layout.layout
import androidx.compose.ui.layout.onGloballyPositioned
import androidx.compose.ui.layout.onSizeChanged
import androidx.compose.ui.layout.positionInRoot
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalLayoutDirection
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.pluralStringResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.CustomAccessibilityAction
import androidx.compose.ui.semantics.LiveRegionMode
import androidx.compose.ui.semantics.ProgressBarRangeInfo
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.customActions
import androidx.compose.ui.semantics.liveRegion
import androidx.compose.ui.semantics.progressBarRangeInfo
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.semantics.testTag
import androidx.compose.ui.semantics.text
import androidx.compose.ui.semantics.toggleableState
import androidx.compose.ui.state.ToggleableState
import androidx.compose.ui.text.AnnotatedString
import androidx.compose.ui.text.TextRange
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.input.TextFieldValue
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.IntOffset
import androidx.compose.ui.unit.LayoutDirection
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.lerp
import androidx.compose.ui.unit.toSize
import androidx.compose.ui.util.lerp
import org.iloni.fetch.R
import org.iloni.fetch.browser.ScreenSide
import org.iloni.fetch.core.data.settings.BarAction
import org.iloni.fetch.core.data.settings.BarButtons
import org.iloni.fetch.core.data.settings.BarForm
import org.iloni.fetch.core.data.settings.CollapseStrategy
import org.iloni.fetch.core.data.settings.UrlPillSide
import org.iloni.fetch.core.design.FetchMotion
import org.iloni.fetch.core.design.FetchRadii
import org.iloni.fetch.core.design.FetchShapes
import org.iloni.fetch.core.design.FetchSpacing
import org.iloni.fetch.core.design.FetchTheme
import org.iloni.fetch.core.design.animateFractionAsState
import org.iloni.fetch.core.design.fetchGlass
import org.iloni.fetch.core.design.fetchGlassThick
import org.iloni.fetch.tier.LayoutTier
import org.iloni.fetch.ui.FaviconPlate
import org.iloni.fetch.ui.FieldWithKeyboard
import org.iloni.fetch.ui.HoldTooltipState
import org.iloni.fetch.ui.KeyboardPrivacy
import org.iloni.fetch.ui.actions.BrowserAction
import org.iloni.fetch.ui.actions.isDirectional
import org.iloni.fetch.ui.holdToName
import org.iloni.fetch.ui.icons.FetchIcons
import org.iloni.fetch.ui.rememberFavicon
import kotlin.math.roundToInt
import kotlin.math.sqrt

/** What the bar shows about the page under it. */
@Immutable
data class PageChrome(
    val label: AddressLabel = AddressLabel.Empty,
    /** Whose icon it shows. */
    val url: String = "",
    /** Shown as the site's icon (secure) or an open lock; nothing for pages that are not on the web. */
    val security: PageSecurity = PageSecurity.None,
    val isLoading: Boolean = false,
    val progress: Int = 0,
    /** The title for the tab strip; the host or "New tab" when the page has none. */
    val tabTitle: String = "",
)

enum class PageSecurity { None, Secure, NotSecure }

/** What the Find in page pill shows: the query as typed and the page's answer to it. */
@Immutable
data class FindChrome(
    val query: TextFieldValue = TextFieldValue(),
    /** The selected match, from 1; 0 when there is none. */
    val currentMatch: Int = 0,
    val totalMatches: Int = 0,
    /** The page has not answered the query yet; the counts are the last answer's. */
    val searching: Boolean = false,
)

/**
 * Back and Forward on their own pill above the bar: [shown] when the screen has
 * nothing else over the bar, and each enabled while there is somewhere to go that way.
 * The tab switcher is not such a thing: [behindSwitcher], the bar lends it the pill ([BarAnchor.lent]).
 * A window at the side [clearOf], where the page goes on around it, has the pill at the other one meanwhile.
 */
@Immutable
data class NavigationChrome(
    val shown: Boolean = false,
    val canGoBack: Boolean = false,
    val canGoForward: Boolean = false,
    val behindSwitcher: Boolean = false,
    val clearOf: ScreenSide? = null,
    /** What holding each does, or null with nothing to show. */
    val holdBack: GestureAction? = null,
    val holdForward: GestureAction? = null,
)

/** Callbacks from the bar; the screen decides what each does. */
@Immutable
data class BarActions(
    val onStartEditing: () -> Unit = {},
    val onEditorChange: (TextFieldValue) -> Unit = {},
    val onSubmit: () -> Unit = {},
    val onExpand: () -> Unit = {},
    val onTabs: () -> Unit = {},
    val onNewTab: () -> Unit = {},
    val onSelectTab: (String) -> Unit = {},
    /** The strip's close control on a tab. */
    val onCloseTab: (String) -> Unit = {},
    /** The strip's control on either tab of a split view: both stay open, each on its own again. */
    val onExitSplit: () -> Unit = {},
    /** Has a tab's page stand in a window at that side; null where there is no room for one. */
    val onFloatTab: ((tabId: String, side: ScreenSide) -> Unit)? = null,
    /** A tap on a tab group's label in the strip, and holding it. */
    val onToggleGroup: (groupId: String) -> Unit = {},
    val onEditGroup: (groupId: String) -> Unit = {},
    /** Pins a tab from the strip, or unpins it. */
    val onPinTab: (tabId: String, pin: Boolean) -> Unit = { _, _ -> },
    val onMenu: () -> Unit = {},
    val onFindQueryChange: (TextFieldValue) -> Unit = {},
    val onFindNext: () -> Unit = {},
    val onFindPrevious: () -> Unit = {},
    val onFindClose: () -> Unit = {},
    val onBack: () -> Unit = {},
    val onForward: () -> Unit = {},
)

/**
 * Where the bar's pill is, in the root's pixels, for what opens from it (the overflow menu and
 * the tab switcher). It is state, so a reader in layout follows the pill as it moves; while
 * nothing reads it (no menu is open), its writes cost nothing.
 *
 * The tab switcher also borrows the pill: while [lent], the bar draws neither its glass nor
 * what is on it, and the switcher draws [face] (what the pill shows, without its glass) on a
 * glass of its own that morphs from the pill into the switcher's dock, so there is only ever
 * one pill on screen. The Expanded tier's tab strip is lent with it ([stripFace] at
 * [stripBounds]), which the switcher slides off the bottom edge and back, and the Back / Forward
 * pill ([navigationFace] at [navigationBounds]), which it flies past the screen edge and back
 * ([navigationHeld]).
 */
@Stable
class BarAnchor {
    var bounds: Rect by mutableStateOf(Rect.Zero)
        internal set

    /** What the pill shows, recorded every time the bar draws it; null until it first does. */
    var face: GraphicsLayer? = null
        internal set

    /** The outline of its glass at whatever size it is; null until there is a bar. */
    internal var shape: Shape? by mutableStateOf(null)

    /** Read while drawing, so the bar and its stand-in trade places on the same frame. */
    var lent: Boolean by mutableStateOf(false)

    /**
     * True while something else turns into the pill, such as the address of a link preview that is kept: that shows
     * [face] and [addressFace] on glass of its own meanwhile, as the switcher does while the pill is [lent] to it. The bar
     * is in its place at once then, rather than sliding in.
     */
    var carried: Boolean by mutableStateOf(false)

    /** True for as long as that is on its way across the tab strip's place, which waits for it to have passed. */
    internal var crossing: Boolean by mutableStateOf(false)

    /** The address, which [face] is without while the pill is [carried]. */
    internal var addressFace: GraphicsLayer? = null

    /** Where it is, in the root's pixels, or [Rect.Zero] while something else is in its place. */
    internal var addressBounds: Rect by mutableStateOf(Rect.Zero)

    internal val showsAddressApart: Boolean get() = carried && !lent

    /** Where the pill that offers a closed tab was last, in the root's pixels. */
    internal var reopenBounds: Rect by mutableStateOf(Rect.Zero)

    /** In which row over the bar the button to the page's top is, from 1; 0 without one there. */
    internal var toTopRow: Int by mutableIntStateOf(0)

    /** Whether the offer of a translation is there: it is not without one, or while there is no room for it. */
    internal var showsOffer: Boolean by mutableStateOf(false)

    /** Where it is, in the root's pixels. */
    internal var offerBounds: Rect by mutableStateOf(Rect.Zero)

    /** Where the tab strip rests, in the root's pixels, or [Rect.Zero] while there is none. */
    var stripBounds: Rect by mutableStateOf(Rect.Zero)
        internal set

    private var shown: Pair<BarForm, BarButtons>? by mutableStateOf(null)

    /**
     * The buttons the bar has room for as a [form]: they have left the menu and the Back / Forward pill.
     * Null until it has been laid out as one.
     */
    fun buttons(form: BarForm): BarButtons? = shown?.takeIf { it.first == form }?.second

    internal fun onButtons(
        form: BarForm,
        buttons: BarButtons,
    ) {
        shown = form to buttons
    }

    /**
     * Buttons of the bar that step aside for now, for something going on ([AddressStandIn], [BarActivities]):
     * the menu has them meanwhile, and Back and Forward float. They are still among the [buttons], as they are soon back.
     */
    var yielding: Set<BarAction> by mutableStateOf(emptySet())
        internal set

    /** Where the menu button is, in the root's pixels, for the menu to open from. */
    var menuButton: Rect by mutableStateOf(Rect.Zero)
        internal set

    /** Where the button for more of the selected text's actions is, likewise. */
    var moreButton: Rect by mutableStateOf(Rect.Zero)
        internal set

    /** What the tab strip shows, without its glass, recorded every time the bar draws it. */
    var stripFace: GraphicsLayer? = null
        internal set

    /** Where the Back / Forward pill rests, in the root's pixels, or [Rect.Zero] while there is none. */
    var navigationBounds: Rect by mutableStateOf(Rect.Zero)
        internal set

    /** Where Back and Forward are on that pill, for what opens over them: those on the bar are in [navigationOnBar]. */
    internal var floatingNavigation: Map<BarAction, Rect> by mutableStateOf(emptyMap())
    internal val navigationOnBar = mutableStateMapOf<BarAction, Rect>()

    /** What it shows, without its glass, recorded every time it is drawn. */
    var navigationFace: GraphicsLayer? = null
        internal set

    /** How far it flies to be off the screen, in pixels: to the left when negative. */
    internal var navigationReach: Float by mutableFloatStateOf(0f)

    /** How far out the bar itself has it, from 0 at rest to 1, for what the page has no pill for. */
    internal var navigationAway: State<Float>? by mutableStateOf(null)

    /** How far out the tab switcher has it, from 0 to 1, or null while the bar shows it itself. */
    internal var navigationHeld: () -> Float? by mutableStateOf({ null })
}

/**
 * Lent to the tab switcher ([BarAnchor.lent]), what this draws still draws, into [unseen], a
 * layer nothing shows, so its face stays current while the switcher shows it instead.
 */
private fun Modifier.lentTo(
    anchor: BarAnchor,
    unseen: GraphicsLayer,
): Modifier = lentWhile(unseen) { anchor.lent }

/** Has [anchor] follow the address this is on, and what stands in for the bar draw it on its own ([BarAnchor.addressFace]). */
@Composable
private fun Modifier.carriedApart(anchor: BarAnchor): Modifier {
    val face = rememberGraphicsLayer()
    SideEffect { anchor.addressFace = face }
    DisposableEffect(anchor) { onDispose { anchor.addressBounds = Rect.Zero } }
    return onGloballyPositioned { anchor.addressBounds = Rect(it.positionInRoot(), it.size.toSize()) }
        .lentWhile(face) { anchor.showsAddressApart }
}

/** What this draws goes into [unseen], a layer nothing shows, while it is [lent], which is read while drawing. */
internal fun Modifier.lentWhile(
    unseen: GraphicsLayer,
    lent: () -> Boolean,
): Modifier =
    drawWithContent {
        if (lent()) unseen.record { this@drawWithContent.drawContent() } else drawContent()
    }

/** Draws what is inside through [face], so the switcher can show the same. */
internal fun Modifier.recordingInto(face: GraphicsLayer): Modifier =
    drawWithContent {
        face.record { this@drawWithContent.drawContent() }
        drawLayer(face)
    }

/**
 * The bar in either tier (spec: The bar, Responsive tiers). One glass pill morphs between
 * Browsing, the collapsed mini-pill, Editing and Find in page on the bar spring; in the
 * Expanded tier it is the detached URL pill on the [side] of the row, and the tab strip fills
 * the rest while browsing. A tier change morphs the pill's width and place on the same spring
 * and keeps whatever it shows, an address being typed or a search in the page included.
 *
 * [tabCount] is the open tabs of the set showing; [isPrivate] marks the private set on the
 * count and the strip. [tabs] fill the Expanded tier's strip. The browsing and collapsed pill take
 * [gestures]: swipes sideways in the Compact tier and on the mini-pill of either, and up, let go or held, in either, where the Expanded tier's tab
 * strip takes them too; the full bar's tab count and menu button can be held, and its address held or tapped twice. [find] is what the Find in page pill shows.
 *
 * [hidden] takes the whole bar off screen regardless of state, e.g. while the page has the
 * keyboard or is in fullscreen. [anchor], when given, follows the pill's bounds. [navigation]
 * floats Back and Forward above the start of the Compact browsing pill, rising with it as a
 * swipe up lifts it, and in the Expanded tier at the screen edge away from the URL pill.
 * As a [form] of two rows the pill is a card while browsing, and otherwise the same pill in the middle of the row:
 * in the Expanded tier as wide as the row, with the tab strip over the address ([BarForm.TwoRows]), and in the
 * Compact tier with the address over a row of buttons ([BarForm.PhoneCard]).
 *
 * [pinned] are the buttons the user put on this form of the bar, on either side of the address,
 * each of them one of [pageActions]. The last ones go where the bar is too narrow for all of them
 * ([BarAnchor.buttons] has those shown), and [tooltips] names one that is held.
 * The pill stays put under a sideways swipe: its follower moves with it, and between tabs the
 * [addresses] slide through the pill.
 *
 * [activities] have a button each before the address, for as long as they go on, and [standIn] takes the
 * address's place for a while, for which a collapsed or hidden bar comes back as a pill of its own, the tab
 * strip and the Back / Forward pill staying away. The screen passes none while the bar edits or finds
 * ([addressStandIn]).
 *
 * [reopen] offers a closed tab beside the Back / Forward pill, or in its place where there is none, and [parked] is
 * a preview put aside, across from both. That one stays as the bar collapses, and so does the pill of a [window] at the
 * top of the screen, at the end of the row, which leaves the preview's only its icon. [toTop] stands across from Back and
 * Forward too, at the very end, and these move inwards for it, or in a row of its own above where that has no room. The
 * [offer] of a translation, or the way back from one, stands over all of them, and only while that leaves it room.
 */
@Composable
fun BrowserBar(
    tier: LayoutTier,
    mode: BarMode,
    strategy: CollapseStrategy,
    side: UrlPillSide,
    page: PageChrome,
    editor: TextFieldValue,
    actions: BarActions,
    modifier: Modifier = Modifier,
    tabCount: Int = 1,
    isPrivate: Boolean = false,
    tabs: List<TabStripItem> = emptyList(),
    hidden: Boolean = false,
    find: FindChrome = FindChrome(),
    anchor: BarAnchor? = null,
    navigation: NavigationChrome = NavigationChrome(),
    form: BarForm = defaultBarForm(tier),
    pinned: BarButtons = form.defaultButtons,
    pageActions: Map<BarAction, BrowserAction> = emptyMap(),
    tooltips: HoldTooltipState? = null,
    gestures: BarGestureActions = BarGestureActions(),
    addresses: AddressSlide = AddressSlide.Still,
    lift: TabLift? = null,
    activities: BarActivities = BarActivities.None,
    standIn: AddressStandIn? = null,
    reopen: ReopenChrome = ReopenChrome(),
    parked: ParkedChrome = ParkedChrome(),
    window: WindowChrome? = null,
    toTop: ToTopChrome = ToTopChrome(),
    offer: TranslationOfferChrome = TranslationOfferChrome(),
) {
    val spacing = FetchTheme.spacing
    val motion = FetchTheme.motion
    // What stands in for the address brings a bar that is out of the way back, for as long as it lasts.
    val alone = standIn != null && mode == BarMode.Collapsed
    val placement = pillPlacement(tier, if (alone) BarMode.Browsing else mode, strategy, side, form)
    val barHeight = spacing.barHeight(form)
    val offScreen = placement.hidden || hidden
    val bias by animateFractionAsState(placement.bias, motion.bar, label = "pillBias")
    val bottomInset = WindowInsets.navigationBars.asPaddingValues().calculateBottomPadding()
    val hideOffset by animateDpAsState(
        if (offScreen) barHeight + spacing.pillMargin * 2 + bottomInset else 0.dp,
        if (anchor?.carried == true) snap() else motion.pane(),
        label = "pillHide",
    )
    BoxWithConstraints(
        modifier
            .fillMaxWidth()
            .windowInsetsPadding(WindowInsets.safeDrawing.only(WindowInsetsSides.Horizontal + WindowInsetsSides.Bottom))
            .padding(horizontal = spacing.gutter, vertical = spacing.pillMargin),
    ) {
        val expanded = tier == LayoutTier.Expanded
        // An action this browser has no use for (Downloads, on a screen without them) takes no place.
        val offered = pinned.filter { it.isControl || it in pageActions }
        val offeredCount = offered.size.coerceAtMost(form.capacity)
        val restingWidth = spacing.fullBarWidth(form, maxWidth, offeredCount)
        val shownButtons =
            offered.fitting(form.buttonsThatFit(restingWidth), lower = form.lowerButtonsThatFit(restingWidth))
        // On its own the pill has one row, with only the controls of both.
        val rowButtons = if (alone) shownButtons.inOneRow() else shownButtons.copy(below = null)
        val restingUrlPill = spacing.fullBarWidth(BarForm.OneRow, maxWidth, offeredCount)
        // With the user's own Downloads button on the bar, that is the ring.
        val ownsDownloads = BarAction.Downloads in shownButtons
        val beside = if (ownsDownloads) activities.copy(downloads = null) else activities
        val urlPillTarget =
            spacing.urlPillWidth(
                resting = restingUrlPill,
                rowWidth = maxWidth,
                activities = beside.count,
                standIn = standIn != null,
                controls = offered.all.count { it.isControl },
            )
        val urlPillWidth =
            morphAcrossTiers(urlPillTarget, if (standIn != null) STAND_IN_SHAPE else beside.count, motion.bar())
        val compactWidth = spacing.fullBarWidth(BarForm.Pill, maxWidth, offeredCount)
        val fullWidth = if (form == BarForm.OneRow) urlPillWidth else restingWidth
        val aloneWidth = if (form == BarForm.OneRow) urlPillWidth else compactWidth
        val room =
            form.roomFor(
                // Where it is heading, not every step of the way there.
                width =
                    when {
                        form == BarForm.OneRow -> urlPillTarget
                        alone -> compactWidth
                        else -> restingWidth
                    },
                buttons = rowButtons,
                activities = beside.count,
                standIn = standIn != null,
                alone = alone,
                last = BarAction.Downloads.takeIf { activities.downloads != null },
            )
        // Where the ring goes: on that button, or beside the media.
        val shownActivities = beside.fitting(room.activities)
        val onButton = activities.downloads.takeIf { ownsDownloads }
        if (anchor != null) {
            SideEffect {
                anchor.onButtons(form, shownButtons)
                anchor.yielding = room.yielding
            }
        }
        val editorWidth = minOf(maxWidth, EDITOR_MAX)
        // A fold or a resize across tiers morphs the pill on the bar spring (spec: Responsive tiers).
        // To and from the card, a change of what the pill shows does that by itself.
        val browsingWidth = morphAcrossTiers(fullWidth, form, motion.bar(), cutsAt = BarForm.TwoRows)
        val inputWidth = morphAcrossTiers(if (expanded) editorWidth else compactWidth, tier, motion.bar())
        // The strip keeps its width while it leaves for the Compact tier, rather than squeezing.
        val strip = remember { StripPlacement() }
        if (expanded) strip.width = (maxWidth - urlPillWidth - spacing.md).coerceAtLeast(0.dp)
        val stripList = rememberLazyListState()
        val cardList = rememberLazyListState()
        val stripTabs =
            tabs.ifEmpty {
                listOf(TabStripItem(PLACEHOLDER_TAB_ID, page.tabTitle, isActive = true, closable = false))
            }
        val stripActions =
            TabStripActions(
                onSelect = actions.onSelectTab,
                onClose = actions.onCloseTab,
                onExitSplit = actions.onExitSplit,
                onFloat = actions.onFloatTab,
                onToggleGroup = actions.onToggleGroup,
                onEditGroup = actions.onEditGroup,
                onPin = actions.onPinTab,
                onNewTab = actions.onNewTab,
                onSwipeUp = gestures.up?.onPerform,
                onSwipeUpHold = gestures.upHold?.onPerform,
                onSwipeDown = gestures.down?.onPerform,
                upFollower = gestures.upFollower,
            )
        val stripSide = if (side == UrlPillSide.Right) AbsoluteAlignment.BottomLeft else AbsoluteAlignment.BottomRight
        val stripFace = rememberGraphicsLayer()
        val stripUnseen = rememberGraphicsLayer()
        AnimatedVisibility(
            visible = form == BarForm.OneRow && mode == BarMode.Browsing && !offScreen && anchor?.crossing != true,
            modifier = Modifier.align(stripSide).width(strip.width),
            enter = fadeIn(motion.quick()) + slideInVertically(motion.bar()) { it / 2 },
            exit = fadeOut(motion.quick()) + slideOutVertically(motion.bar()) { it / 2 },
        ) {
            TabStrip(
                tabs = stripTabs,
                isPrivate = isPrivate,
                actions = stripActions,
                list = stripList,
                modifier =
                    anchor?.let {
                        SideEffect { it.stripFace = stripFace }
                        DisposableEffect(it) { onDispose { it.stripBounds = Rect.Zero } }
                        Modifier
                            .onGloballyPositioned { coordinates ->
                                // Only where it rests: leaving, it has nothing for the switcher to lend.
                                val resting = transition.targetState == EnterExitState.Visible
                                it.stripBounds = if (resting) coordinates.boundsInRoot() else Rect.Zero
                            }.lentTo(it, stripUnseen)
                    } ?: Modifier,
                swipeable = transition.targetState == EnterExitState.Visible,
                face = stripFace,
                lift = lift,
            )
        }

        val content =
            when {
                mode == BarMode.Editing -> PillContent.Editing
                mode == BarMode.FindInPage -> PillContent.Find
                alone -> PillContent.Alone
                placement.mini -> PillContent.Mini
                form == BarForm.TwoRows -> PillContent.Card
                form == BarForm.PhoneCard -> PillContent.PhoneCard
                else -> PillContent.Full
            }
        val glass = FetchTheme.glass
        val contents = updateTransition(content, label = "pill")
        val isPhoneCard = PillContent.PhoneCard == contents.currentState || content == PillContent.PhoneCard
        // Rounder while it is, or was, a card of two rows.
        val isCard = isPhoneCard || PillContent.Card == contents.currentState || content == PillContent.Card
        val shape = if (isCard) barCardShape() else FetchTheme.shapes.pill
        val face = rememberGraphicsLayer()
        // Lent to the tab switcher, the pill still draws, into a layer nothing shows, so its
        // face stays current (a tab picked in the switcher shows its address as the pill returns).
        val unseen = rememberGraphicsLayer()
        val lending =
            anchor?.let {
                SideEffect {
                    it.face = face
                    it.shape = shape
                }
                Modifier.lentWhile(unseen) { it.lent || it.carried }
            } ?: Modifier
        val recordingFace = Modifier.recordingInto(face)
        // Off screen, the pill anchors nothing: a menu open over it keeps to the window's edge
        // instead of sliding away with the bar.
        val anchoring =
            anchor?.let {
                Modifier.onGloballyPositioned { coordinates ->
                    it.bounds = if (offScreen) Rect.Zero else coordinates.boundsInRoot()
                }
            } ?: Modifier
        val expandLabel = stringResource(R.string.bar_expand)
        // The card shares its drags with the tab strip on it; on the pill, one that does nothing is still no tap.
        val whenOff = if (content == PillContent.Card) PillDragUse.Left else PillDragUse.Ignored
        // The Expanded tier's full bar leaves them out: it has the tab strip, which its small one does not.
        val sideSwipes = gestures.side.takeUnless { expanded && content != PillContent.Mini }
        val swipes =
            rememberPillSwipeState(
                sideways =
                    when {
                        sideSwipes != null -> PillDragUse.Swipes
                        expanded && content != PillContent.Mini -> PillDragUse.Left
                        else -> whenOff
                    },
                upward = if (gestures.up != null || gestures.upHold != null) PillDragUse.Swipes else whenOff,
                downward = if (gestures.down != null) PillDragUse.Swipes else whenOff,
                hasUp = gestures.up != null,
                hasUpHold = gestures.upHold != null,
                hasPrevious = sideSwipes?.previous != null,
                hasNext = sideSwipes?.next != null,
                follower = sideSwipes?.follower,
                upFollower = gestures.upFollower,
                yields = { lift?.isHolding == true },
            ) { swipe ->
                when (swipe) {
                    PillSwipe.Next -> sideSwipes?.next?.onPerform?.invoke()
                    PillSwipe.Previous -> sideSwipes?.previous?.onPerform?.invoke()
                    PillSwipe.Up -> gestures.up?.onPerform?.invoke()
                    PillSwipe.UpHold -> gestures.upHold?.onPerform?.invoke()
                    PillSwipe.Down -> gestures.down?.onPerform?.invoke()
                    PillSwipe.None -> Unit
                }
            }
        val swipeable = !offScreen && content != PillContent.Editing && content != PillContent.Find
        // The mini-pill's tap area is a touch target, taller than the pill; its press shows on
        // the pill alone.
        val miniPress = remember { MutableInteractionSource() }
        // Not on its way off the screen, under a finger that was already there.
        val miniHold = gestures.holdMiniPill.takeIf { swipeable }
        val pressIndication = LocalIndication.current
        // The swipes reached without the gesture, on the element TalkBack focuses, and the tab switcher
        // where there is no tab count to open it: beside the strip, or on a pill the user took it off.
        val showTabs = GestureAction(stringResource(R.string.bar_show_tabs), actions.onTabs)
        val tabActions =
            listOfNotNull(
                sideSwipes?.next,
                sideSwipes?.previous,
                gestures.up,
                gestures.upHold,
                gestures.down,
                showTabs.takeIf { expanded || BarAction.Tabs !in shownButtons },
            ).takeIf { swipeable }
                .orEmpty()
                // A swipe up may do the same held.
                .distinctBy { it.label }
                .mapNotNull { it.accessibilityAction() }
        // Back and Forward: in Compact over the browsing pill's start, in Expanded at the screen
        // edge away from the URL pill, over the strip's far end. Each tier keeps its spot while
        // the pill collapses, and the pill flies out to that side instead of shrinking with it.
        val isLtr = LocalLayoutDirection.current == LayoutDirection.Ltr
        val navUsuallyOnLeft = if (expanded) side == UrlPillSide.Right else isLtr
        val navOnLeft =
            when (navigation.clearOf) {
                ScreenSide.Left -> false
                ScreenSide.Right -> true
                null -> navUsuallyOnLeft
            }
        // The window at a side has the place across from them, so what is there otherwise comes over to theirs.
        val joinsNav = navigation.clearOf != null && !placement.hidden
        val isParkedRight = if (joinsNav) !navOnLeft else navUsuallyOnLeft
        // A window at the top has its pill at the end of the row, and never one at a side as well.
        val windowRoom = windowPillWidth(isMini = false, iconOnly = false) + spacing.sm
        val floatingBeside =
            listOf(BarAction.Back, BarAction.Forward).count { it !in shownButtons || it in room.yielding }
        val isToTopShown = toTop.shown && (mode == BarMode.Browsing || mode == BarMode.Collapsed) && !hidden
        // Beside a window at a side there is only the place that Back and Forward have.
        val isToTopRight =
            if (navigation.clearOf != null) !navOnLeft else toTop.side?.let { it == ScreenSide.Right } ?: isParkedRight
        val toTopStep = spacing.touchTarget + spacing.sm
        val isToTopAcross = isToTopRight == navOnLeft
        // Whether what stands over the bar already leaves it a place at the end of the same row.
        val toTopFits =
            (if (expanded) maxWidth else compactWidth) >=
                spacing.touchTarget * floatingBeside + spacing.pillMargin + toTopStep +
                (if (parked.peek != null) spacing.touchTarget + spacing.sm else 0.dp) +
                (if (window != null) windowRoom else 0.dp) +
                if (reopen.tab != null) REOPEN_ICONS else 0.dp
        val toTopHasOwnRow =
            if (isToTopAcross) {
                !toTopFits
            } else {
                floatingBeside > 0 || reopen.tab != null || parked.peek != null ||
                    (joinsNav && offer.isThere)
            }
        val toTopRoom =
            if (isToTopShown && toTop.paneFoot == null && isToTopAcross && toTopFits) toTopStep else 0.dp
        val navSide by animateFractionAsState(if (navOnLeft) -1f else 1f, motion.bar, label = "navSide")
        val navLift by animateDpAsState(barHeight + spacing.pillMargin, motion.bar(), label = "navLift")
        val navSpan = morphAcrossTiers(if (expanded) maxWidth else compactWidth, tier, motion.bar())
        // The offer of a translation has what the others leave of the row, once each has its name: it says less for them, or goes.
        val besideBack = if (navigation.shown) spacing.touchTarget * floatingBeside + spacing.pillMargin else 0.dp
        val besideParked = besideBack + if (reopen.tab != null) REOPEN_ROOM else 0.dp
        val offerSpace =
            (if (joinsNav) navSpan / 2 else navSpan) - besideParked - toTopRoom -
                (if (isToTopShown && !isToTopAcross && !toTopHasOwnRow) toTopStep else 0.dp) -
                (if (window != null) windowRoom else 0.dp) -
                when {
                    parked.peek == null -> 0.dp
                    window != null -> PARKED_MIN + spacing.sm
                    else -> PARKED_NAME_FROM + spacing.sm
                }
        val offerNamed = translationOfferWidth()
        val isOfferIconOnly = offer.isIconOnly || offerSpace < offerNamed + spacing.sm
        val fitsOffer = offer.isThere && offerSpace >= spacing.touchTarget + spacing.sm
        val offerRoom =
            if (fitsOffer) (if (isOfferIconOnly) spacing.touchTarget else offerNamed) + spacing.sm else 0.dp
        Box(
            modifier =
                Modifier
                    .align(Alignment.BottomCenter)
                    .width(navSpan)
                    .padding(bottom = navLift.coerceAtLeast(0.dp))
                    // Lifted with the Compact pill by a swipe up, never pushed down into it.
                    .graphicsLayer { translationY = if (expanded) 0f else minOf(swipes.offsetY, 0f) },
        ) {
            // One that steps aside on the bar floats meanwhile, as it does off the bar.
            fun floats(action: BarAction) = action !in shownButtons || action in room.yielding
            val floating = listOf(BarAction.Back, BarAction.Forward).count(::floats)
            val inPlace = mode == BarMode.Browsing && !offScreen
            val navigates = floating > 0 && navigation.shown && inPlace
            val navWidth = if (navigates) spacing.touchTarget * floating + spacing.pillMargin else 0.dp
            val besideNav by animateDpAsState(navWidth, motion.bar(), label = "besideNav")
            val reopenRoom =
                navSpan - navWidth - (if (parked.peek != null) PARKED_MIN + spacing.sm else 0.dp) -
                    (if (window != null) windowRoom else 0.dp) - toTopRoom - offerRoom
            ReopenPill(
                if (inPlace) reopen else reopen.copy(tab = null),
                Modifier
                    .align(BiasAbsoluteAlignment(navSide, 1f))
                    .absoluteOffset { IntOffset((-navSide * besideNav.toPx()).roundToInt(), 0) }
                    .widthIn(max = reopenRoom)
                    .onGloballyPositioned { anchor?.reopenBounds = it.boundsInRoot() },
                iconOnly = (window != null || toTopRoom > 0.dp || offerRoom > 0.dp) && reopenRoom < REOPEN_NAME_FROM,
            )
            NavigationPill(
                visible = navigates,
                towardLeft = navOnLeft,
                canGoBack = navigation.canGoBack.takeIf { floats(BarAction.Back) },
                canGoForward = navigation.canGoForward.takeIf { floats(BarAction.Forward) },
                onBack = actions.onBack,
                onForward = actions.onForward,
                holdBack = navigation.holdBack,
                holdForward = navigation.holdForward,
                modifier = Modifier.align(BiasAbsoluteAlignment(navSide, 1f)),
                anchor = anchor,
                behindSwitcher = navigation.behindSwitcher,
            )
        }
        // Across from those, on a place of its own that comes down as the bar collapses, to stand beside the mini-pill: at
        // the inner side of one that is at a side.
        val miniWidth = remember { mutableIntStateOf(0) }
        val barWidth = remember { mutableIntStateOf(0) }
        val miniBias = pillPlacement(tier, BarMode.Collapsed, strategy, side, form).bias
        val isRightOfMini = if (miniBias == 0f) navUsuallyOnLeft else miniBias < 0f

        // Down with the bar and up again in one curve, which on its own stays clear of the bar's edge. A bar that hides
        // takes the pill along.
        val parkedDown =
            animateFloatAsState(
                if (placement.mini) 1f else 0f,
                if (placement.mini) motion.land() else motion.quick(FetchMotion.FRACTION_THRESHOLD),
                FetchMotion.FRACTION_THRESHOLD,
                label = "parkedDown",
            )
        val parkedBeside = animateFractionAsState(if (placement.mini) 1f else 0f, motion.bar, label = "parkedBeside")
        val parkedHidden = animateFractionAsState(if (placement.hidden) 1f else 0f, motion.pane, label = "parkedHidden")
        // As wide as it was over the bar, which is where it sets off from, however soon its name is gone.
        val parkedWidth = remember(parked.peek?.session) { intArrayOf(0) }
        val takenByParked = if (parked.peek != null) MINI_PILL_HEIGHT + spacing.sm else 0.dp
        val takenByWindow = windowPillWidth(isMini = true, iconOnly = false) + spacing.sm
        // Beside a small bar the button to the page's top is the outermost, or stays up where they leave it no room.
        val toTopStepMini = MINI_PILL_HEIGHT + spacing.sm
        val leastTaken =
            takenByParked + if (window != null) windowPillWidth(isMini = true, iconOnly = true) + spacing.sm else 0.dp
        val goesBesideMini =
            isToTopAcross && !joinsNav && !toTopHasOwnRow && toTop.paneFoot == null &&
                miniPillLeaves(maxWidth, miniBias, leastTaken + toTopStepMini)
        val takenByToTop = if (isToTopShown && goesBesideMini) toTopStepMini else 0.dp
        val isWindowIconOnly = !miniPillLeaves(maxWidth, miniBias, takenByParked + takenByWindow + takenByToTop)
        val besideMini =
            when {
                window == null -> 0.dp
                isWindowIconOnly -> windowPillWidth(isMini = true, iconOnly = true) + spacing.sm
                else -> takenByWindow
            }
        val takenByOthers = takenByParked + besideMini + takenByToTop
        val offerStepMini = MINI_PILL_HEIGHT + spacing.sm
        val fitsOfferMini =
            offer.isThere && miniPillLeaves(maxWidth, miniBias, takenByOthers + offerStepMini)
        val takenByOffer = if (fitsOfferMini) offerStepMini else 0.dp
        val miniMaxWidth = miniPillMaxWidth(maxWidth, miniBias, takenByOthers + takenByOffer)
        val miniSide by animateFractionAsState(if (isRightOfMini) 1f else 0f, motion.bar, label = "miniSide")
        val parkedRoom =
            (if (joinsNav) navSpan / 2 else navSpan) - besideParked - toTopRoom - offerRoom -
                if (window != null) windowRoom else 0.dp
        // From the end of the row inwards: the button to the top, a window's pill, the offer, a parked preview.
        val offerPlace =
            when {
                joinsNav -> besideParked
                window != null -> windowRoom + toTopRoom
                else -> toTopRoom
            }
        val offerInward by animateDpAsState(offerPlace, motion.bar(), label = "offerInward")
        val parkedInward by animateDpAsState(
            offerPlace + offerRoom,
            motion.bar(),
            label = "parkedInward",
        )
        val windowInward by animateDpAsState(toTopRoom, motion.bar(), label = "windowInward")
        val parkedSide by animateFractionAsState(if (isParkedRight) 1f else 0f, motion.bar, label = "parkedSide")
        val isBrowsing = mode == BarMode.Browsing || mode == BarMode.Collapsed
        // From left to right the two are in the same order over the bar and beside the mini-pill, so they never cross.
        val isParkedNearer = isRightOfMini == isParkedRight
        val parkedFromMini by animateDpAsState(
            if (isParkedNearer) 0.dp else besideMini + takenByToTop + takenByOffer,
            motion.bar(),
            label = "parkedFromMini",
        )
        val offerFromMini by animateDpAsState(
            if (isParkedNearer) takenByParked else besideMini + takenByToTop,
            motion.bar(),
            label = "offerFromMini",
        )
        val windowFromMini by animateDpAsState(
            if (isParkedNearer) takenByParked + takenByOffer else takenByToTop,
            motion.bar(),
            label = "windowFromMini",
        )

        // Has a pill [inward] from the end of the row over the full bar, and [fromMini] further out than right beside the mini-pill.
        fun Modifier.overTheBar(
            widthOverBar: IntArray,
            touchBesideMini: Dp,
            inward: () -> Dp,
            fromMini: () -> Dp,
        ): Modifier =
            this
                .align(Alignment.BottomCenter)
                .fillMaxWidth()
                .graphicsLayer { translationY = if (expanded) 0f else minOf(swipes.offsetY, 0f) }
                .layout { measurable, constraints ->
                    val pill = measurable.measure(constraints.copy(minWidth = 0))
                    val row = constraints.maxWidth
                    val beside = parkedBeside.value.coerceIn(0f, 1f)
                    val down = parkedDown.value.coerceIn(0f, 1f)
                    if (down == 0f || widthOverBar[0] == 0) widthOverBar[0] = pill.width
                    val width =
                        if (placement.mini) {
                            widthOverBar[0].toFloat()
                        } else {
                            // On its way up it has to end where it is as wide as it is.
                            lerp(pill.width.toFloat(), widthOverBar[0].toFloat(), (down * 5f).coerceAtMost(1f))
                        }
                    val mini = miniWidth.intValue
                    val miniLeft = (row - mini) * (1f + miniBias) / 2f
                    val end = (row - navSpan.toPx()) / 2f + inward().toPx()
                    val gap = (spacing.sm + fromMini()).toPx()
                    val overBar = lerp(end, row - end - width, parkedSide)
                    val overMini = lerp(miniLeft - gap - touchBesideMini.toPx(), miniLeft + mini + gap, miniSide)
                    // Straight there, if that is the way the bar's edge goes. If not, it has to be out of its way first.
                    val follows = (overMini > overBar) != isRightOfMini
                    val x = lerp(overBar, overMini, if (follows) down else beside)

                    // Whatever interrupts it, it is never lower than it takes to be round the end of the bar.
                    val barLeft = (row - barWidth.intValue) * (1f + bias) / 2f
                    val barEnd = lerp(barHeight, MINI_PILL_HEIGHT, beside).toPx() / 2f
                    val pillEnd = lerp(spacing.touchTarget, MINI_PILL_HEIGHT, down).toPx() / 2f
                    val between =
                        if (isRightOfMini) {
                            x + pillEnd - (barLeft + barWidth.intValue - barEnd)
                        } else {
                            barLeft + barEnd - (x + pill.width - pillEnd)
                        }
                    val clear = roundTheEnd(between, barEnd + pillEnd) + barEnd - pillEnd
                    // A mini-pill that has another name now has not moved.
                    val held = if (beside == 1f) 0f else clear.coerceAtLeast(0f)
                    val resting = (barHeight + spacing.pillMargin).toPx() * (1f - down)
                    val lift = maxOf(resting, held) * (1f - parkedHidden.value.coerceIn(0f, 1f))
                    layout(row, pill.height + lift.roundToInt()) { pill.place(x.roundToInt(), 0) }
                }

        ParkedPill(
            if (isBrowsing && !hidden) parked else parked.hidden(),
            ParkedPlace(
                onRight = isParkedRight,
                isRightOfMini = isRightOfMini,
                isMini = mode == BarMode.Collapsed && !alone,
                iconOnly = window != null || parkedRoom < PARKED_NAME_FROM,
                maxWidth = parkedRoom.coerceIn(spacing.touchTarget, PARKED_MAX),
                beside = parkedDown,
            ),
            Modifier.overTheBar(parkedWidth, spacing.touchTarget, { parkedInward }, { parkedFromMini }),
        )
        val offerWidth = remember { intArrayOf(0) }
        val showsOffer = isBrowsing && !hidden && if (mode == BarMode.Collapsed && !alone) fitsOfferMini else fitsOffer
        if (anchor != null) SideEffect { anchor.showsOffer = showsOffer }
        TranslationOfferPill(
            if (showsOffer) offer else offer.hidden(),
            ParkedPlace(
                onRight = isParkedRight,
                isRightOfMini = isRightOfMini,
                isMini = mode == BarMode.Collapsed && !alone,
                iconOnly = isOfferIconOnly,
                maxWidth = offerNamed,
                beside = parkedDown,
            ),
            // Not over a preview's pill that is still on its way out of the place, or back into it.
            room = {
                when {
                    parked.peek == null -> 1f
                    !placement.mini -> madeWay(parkedInward - offerInward, spacing.touchTarget + spacing.sm)
                    isParkedNearer -> 1f
                    else -> madeWay(parkedFromMini - offerFromMini, offerStepMini)
                }
            },
            onPlace = { anchor?.offerBounds = it },
            Modifier.overTheBar(offerWidth, spacing.touchTarget, { offerInward }, { offerFromMini }),
        )
        val windowWidth = remember { intArrayOf(0) }
        val windowPlace =
            WindowPlace(
                isMini = mode == BarMode.Collapsed && !alone,
                iconOnly = isWindowIconOnly,
                glassAtRight = !isRightOfMini,
            )
        WindowPill(
            window?.let { if (isBrowsing && !hidden) it else it.copy(shown = false) },
            windowPlace,
            // Not over a pill that is still on its way out of the place, or back into it.
            room = {
                when {
                    fitsOffer -> madeWay(offerInward - windowInward, windowRoom)
                    parked.peek != null -> madeWay(parkedInward - windowInward, windowRoom)
                    else -> 1f
                }
            },
            Modifier.overTheBar(
                windowWidth,
                maxOf(windowPillWidth(isMini = true, isWindowIconOnly), spacing.touchTarget),
                { windowInward },
                { windowFromMini },
            ),
        )
        if (anchor != null) {
            SideEffect {
                anchor.toTopRow =
                    if (!isToTopShown || toTop.paneFoot != null) {
                        0
                    } else if (toTopHasOwnRow) {
                        2
                    } else {
                        1
                    }
            }
        }
        val toTopFromMini by animateDpAsState(
            if (isParkedNearer) takenByParked + takenByOffer + besideMini else 0.dp,
            motion.bar(),
            label = "toTopFromMini",
        )
        val toTopWidth = remember { intArrayOf(0) }
        val bottomInsetPx = with(LocalDensity.current) { bottomInset.toPx() }
        ToTopPill(
            toTop.copy(shown = isToTopShown, paneFoot = toTop.paneFoot?.let { foot -> { foot() - bottomInsetPx } }),
            ToTopPlace(
                onRight = isToTopRight,
                lift =
                    barHeight + spacing.pillMargin +
                        if (toTopHasOwnRow) spacing.touchTarget + spacing.pillMargin else 0.dp,
                goesBesideMini = goesBesideMini,
                isMini = goesBesideMini && mode == BarMode.Collapsed && !alone,
                glassAtRight = !isRightOfMini,
                sharesRow =
                    !toTopHasOwnRow && toTop.paneFoot == null && (window != null || parked.peek != null || fitsOffer),
            ),
            // Not over a pill that is still on its way out of the place, or back into it.
            room = {
                when {
                    !placement.mini -> {
                        val next =
                            when {
                                window != null -> windowInward
                                fitsOffer -> offerInward
                                else -> parkedInward
                            }
                        madeWay(next, toTopStep)
                    }

                    isParkedNearer -> {
                        1f
                    }

                    window != null -> {
                        madeWay(windowFromMini, toTopStepMini)
                    }

                    fitsOfferMini -> {
                        madeWay(offerFromMini, toTopStepMini)
                    }

                    else -> {
                        madeWay(parkedFromMini, toTopStepMini)
                    }
                }
            },
            pulled = { if (expanded) 0f else minOf(swipes.offsetY, 0f) },
            if (goesBesideMini) {
                Modifier.overTheBar(toTopWidth, spacing.touchTarget, { 0.dp }, { toTopFromMini })
            } else {
                Modifier.align(Alignment.BottomCenter).width(navSpan)
            },
        )
        Box(
            modifier =
                Modifier
                    .align(BiasAbsoluteAlignment(bias, 1f))
                    .absoluteOffset { IntOffset(0, hideOffset.roundToPx()) }
                    .onSizeChanged { barWidth.intValue = it.width }
                    // Before the drag's translation, so the finger is measured on a still element.
                    // On the card, ahead of the tab strip's list, as in the strip on its own.
                    .pillSwipes(
                        swipes,
                        enabled = swipeable,
                        pass = if (content == PillContent.Card) PointerEventPass.Initial else PointerEventPass.Main,
                    ).graphicsLayer { translationY = swipes.offsetY }
                    // The mini-pill is drawn smaller than a touch target; its tap area is not.
                    .heightIn(min = spacing.touchTarget)
                    .then(
                        if (content == PillContent.Mini) {
                            Modifier
                                .combinedClickable(
                                    interactionSource = miniPress,
                                    indication = null,
                                    onClickLabel = expandLabel,
                                    role = Role.Button,
                                    onLongClickLabel = miniHold?.label,
                                    onLongClick = miniHold?.onPerform,
                                    onClick = actions.onExpand,
                                ).semantics { customActions = tabActions }
                        } else {
                            Modifier
                        },
                    ),
            contentAlignment = Alignment.BottomCenter,
        ) {
            contents.AnimatedContent(
                modifier =
                    Modifier
                        .then(lending)
                        .then(
                            // Editing and Find show muted text (a placeholder, no matches),
                            // which thin glass only carries over Fetch's own background (ADR 0002).
                            if (content == PillContent.Editing || content == PillContent.Find) {
                                Modifier.fetchGlassThick(glass, shape)
                            } else {
                                Modifier.fetchGlass(glass, shape)
                            },
                        )
                        // Inside the glass's clip, so the press keeps to the pill's shape.
                        .then(
                            if (content ==
                                PillContent.Mini
                            ) {
                                Modifier.indication(miniPress, pressIndication)
                            } else {
                                Modifier
                            },
                        ).then(anchoring)
                        .testTag(BAR_TAG)
                        .then(recordingFace),
                transitionSpec = {
                    (fadeIn(motion.quick()) togetherWith fadeOut(motion.quick()))
                        .using(SizeTransform(clip = true) { _, _ -> motion.bar() })
                },
                contentAlignment =
                    when {
                        // The address goes with the glass's top edge as the buttons under it come and go.
                        isPhoneCard -> {
                            Alignment.TopCenter
                        }

                        // The card's address row stays put as the tabs over it come and go.
                        form == BarForm.TwoRows -> {
                            Alignment.BottomCenter
                        }

                        else -> {
                            Alignment.Center
                        }
                    },
            ) { target ->
                val resting = transition.targetState == EnterExitState.Visible
                val onMenuPlace: ((LayoutCoordinates) -> Unit)? =
                    if (anchor != null && resting && !offScreen) {
                        { anchor.menuButton = Rect(it.positionInRoot(), it.size.toSize()) }
                    } else {
                        null
                    }
                val onMorePlace: ((LayoutCoordinates) -> Unit)? =
                    if (anchor != null && resting) {
                        { anchor.moreButton = Rect(it.positionInRoot(), it.size.toSize()) }
                    } else {
                        null
                    }
                val carries = anchor.takeIf { resting }
                // On its way out it keeps the buttons it had: what comes in may have others.
                val (inRow, yielding) =
                    rememberLast((rowButtons to room.yielding).takeIf { resting }) ?: (rowButtons to room.yielding)
                // A card is as wide as it was too, rather than squeezed or stretched to what comes in.
                val cardWidth = rememberLast(browsingWidth.takeIf { resting }) ?: browsingWidth
                KeyboardPrivacy(isPrivate) {
                    when (target) {
                        PillContent.PhoneCard -> {
                            val lower = shownButtons.below.orEmpty()
                            PhoneCard(
                                page = page,
                                buttons = rememberLast(lower.takeIf { resting }) ?: lower,
                                button = { id ->
                                    BarButton(
                                        id,
                                        tabCount,
                                        isPrivate,
                                        actions,
                                        gestures,
                                        onButton,
                                        pageActions,
                                        tooltips,
                                        enabled = resting,
                                        onMenuPlace = onMenuPlace,
                                    )
                                },
                                modifier = Modifier.width(cardWidth),
                            ) {
                                BrowsingRow(
                                    page,
                                    addresses,
                                    tabCount,
                                    isPrivate,
                                    actions,
                                    gestures,
                                    tabActions,
                                    buttons = inRow,
                                    yielding = yielding,
                                    activities = shownActivities,
                                    downloadsOnButton = onButton,
                                    progress = activities.downloads,
                                    standIn = standIn,
                                    pageActions = pageActions,
                                    tooltips = tooltips,
                                    enabled = resting,
                                    onMenuPlace = onMenuPlace,
                                    onMorePlace = onMorePlace,
                                    anchor = carries,
                                )
                            }
                        }

                        PillContent.Card -> {
                            BrowsingCard(
                                page = page,
                                strip = {
                                    TabStrip(
                                        tabs = stripTabs,
                                        isPrivate = isPrivate,
                                        actions = stripActions,
                                        list = cardList,
                                        swipeable = resting,
                                        lift = lift,
                                        onCard = true,
                                    )
                                },
                                modifier = Modifier.width(cardWidth),
                            ) {
                                BrowsingRow(
                                    page,
                                    addresses,
                                    tabCount,
                                    isPrivate,
                                    actions,
                                    gestures,
                                    tabActions,
                                    buttons = inRow,
                                    yielding = yielding,
                                    activities = shownActivities,
                                    downloadsOnButton = onButton,
                                    progress = activities.downloads,
                                    standIn = standIn,
                                    pageActions = pageActions,
                                    tooltips = tooltips,
                                    enabled = resting,
                                    onMenuPlace = onMenuPlace,
                                    onMorePlace = onMorePlace,
                                    anchor = carries,
                                    buttonsOutsideField = true,
                                )
                            }
                        }

                        PillContent.Full, PillContent.Alone -> {
                            BrowsingPill(
                                page,
                                addresses,
                                tabCount,
                                isPrivate,
                                actions,
                                gestures,
                                tabActions,
                                buttons = inRow,
                                yielding = yielding,
                                activities = shownActivities,
                                downloadsOnButton = onButton,
                                progress = activities.downloads,
                                standIn = standIn,
                                pageActions = pageActions,
                                tooltips = tooltips,
                                // Not again on its way out: a new tab's bar already has the address field.
                                enabled = resting,
                                onMenuPlace = onMenuPlace,
                                onMorePlace = onMorePlace,
                                anchor = carries,
                                modifier =
                                    Modifier.width(
                                        if (target ==
                                            PillContent.Alone
                                        ) {
                                            aloneWidth
                                        } else {
                                            browsingWidth
                                        },
                                    ),
                            )
                        }

                        PillContent.Mini -> {
                            MiniPill(
                                page,
                                addresses,
                                activities,
                                isPrivate,
                                Modifier.onSizeChanged { miniWidth.intValue = it.width },
                                maxWidth = miniMaxWidth,
                            )
                        }

                        // Keyed to the tier: after a fold the field takes the keyboard back.
                        PillContent.Editing -> {
                            FieldWithKeyboard(refocus = tier) { focusRequester ->
                                EditingPill(editor, actions, focusRequester, Modifier.width(inputWidth))
                            }
                        }

                        PillContent.Find -> {
                            FieldWithKeyboard(refocus = tier) { focusRequester ->
                                FindPill(find, actions, focusRequester, Modifier.width(inputWidth))
                            }
                        }
                    }
                }
            }
        }
    }
}

/**
 * What the pill shows, which it morphs between. Alone is the full pill of a bar that is otherwise out of
 * the way, back for what stands in for the address ([AddressStandIn]).
 */
private enum class PillContent { Full, Alone, Card, PhoneCard, Mini, Editing, Find }

/** The URL pill's shape while something stands in for the address, beside one for each number of activities. */
private const val STAND_IN_SHAPE = -1

/** Where the strip sits while it leaves; not state, it only remembers the last Expanded width. */
private class StripPlacement {
    var width: Dp = 0.dp
}

/**
 * The Expanded tier's URL pill: a modest share of the row, within bounds that still show the
 * lock, a host and the menu button, leaving at least [reserved] of the row to the strip beside
 * it. The strip, which holds every tab, gets the rest. The user's own [buttons] widen the pill by
 * as much as they take, up to half the row.
 */
internal fun expandedUrlPillWidth(
    rowWidth: Dp,
    reserved: Dp = 0.dp,
    buttons: Dp = 0.dp,
): Dp {
    val plain = (rowWidth * URL_PILL_FRACTION).coerceIn(URL_PILL_MIN, URL_PILL_MAX)
    return (plain + buttons)
        .coerceAtMost(maxOf(plain, rowWidth / 2))
        .coerceAtMost((rowWidth - reserved).coerceAtLeast(0.dp))
}

/** How wide the full bar of [form] is with [buttons] on it, in a row [rowWidth] wide. */
private fun FetchSpacing.fullBarWidth(
    form: BarForm,
    rowWidth: Dp,
    buttons: Int,
): Dp =
    when (form) {
        BarForm.Pill, BarForm.PhoneCard -> {
            minOf(rowWidth, COMPACT_PILL_MAX)
        }

        BarForm.OneRow -> {
            expandedUrlPillWidth(
                rowWidth,
                reserved = md + tabStripMinWidth(pillInset, touchTarget),
                // The menu has always been there; the others widen it.
                buttons = touchTarget * (buttons - 1).coerceAtLeast(0),
            )
        }

        BarForm.TwoRows -> {
            rowWidth
        }
    }

/** How many buttons there is room for beside the address on the full bar of [form] in a window [windowWidth] wide. */
internal fun FetchSpacing.roomForButtons(
    form: BarForm,
    windowWidth: Dp,
): Int = form.buttonsThatFit(fullBarWidth(form, windowWidth - gutter * 2, form.capacity))

/** Likewise in the row under it. */
internal fun FetchSpacing.roomForLowerButtons(
    form: BarForm,
    windowWidth: Dp,
): Int = form.lowerButtonsThatFit(fullBarWidth(form, windowWidth - gutter * 2, form.capacity))

/**
 * [target], morphed on [spec] when the [tier] (or the bar's form in it) changes and followed as it is
 * otherwise: a fold morphs the pill, while a resize within a tier (a split-screen divider) tracks the
 * window rather than trailing it, which would let the pill overlap the strip beside it. To and from
 * [cutsAt] it does not morph either.
 */
@Composable
private fun <T> morphAcrossTiers(
    target: Dp,
    tier: T,
    spec: AnimationSpec<Dp>,
    cutsAt: T? = null,
): Dp {
    val morph = remember { Animatable(target, Dp.VectorConverter) }
    var settledTier by remember { mutableStateOf(tier) }
    val cuts = cutsAt != null && (tier == cutsAt || settledTier == cutsAt)
    val following = cuts || (settledTier == tier && !morph.isRunning)
    LaunchedEffect(tier, target) {
        if (following) {
            morph.snapTo(target)
            settledTier = tier
        } else {
            // Restarted when the target moves mid-morph, it carries on from where the pill is.
            morph.animateTo(target, spec)
            settledTier = tier
        }
    }
    return if (following) target else morph.value
}

/** The gesture for assistive technology, unless that has it already. */
internal fun GestureAction.accessibilityAction(): CustomAccessibilityAction? =
    label?.let {
        CustomAccessibilityAction(it) {
            onPerform()
            true
        }
    }

private const val URL_PILL_FRACTION = 0.25f

/** The lock, about 16 characters of host and the menu button. */
private val URL_PILL_MIN = 240.dp
private val URL_PILL_MAX = 320.dp
private val COMPACT_PILL_MAX = 560.dp
private val EDITOR_MAX = 640.dp

/** How much of a pill can be in sight, from 0 to 1, where another has moved [by] of the [step] that makes its place. */
private fun madeWay(
    by: Dp,
    step: Dp,
): Float = (by / step * 2f - 1f).coerceIn(0f, 1f)

internal val MINI_PILL_HEIGHT = 36.dp
internal val MINI_PILL_MIN = 96.dp
internal val MINI_PILL_MAX = 240.dp
private val MINI_PILL_INSET = 14.dp

/** The strip's stand-in tab before the browser has reported any. */
private const val PLACEHOLDER_TAB_ID = "placeholder"

@Composable
private fun BrowsingPill(
    page: PageChrome,
    addresses: AddressSlide,
    tabCount: Int,
    isPrivate: Boolean,
    actions: BarActions,
    gestures: BarGestureActions,
    tabActions: List<CustomAccessibilityAction>,
    buttons: BarButtons,
    yielding: Set<BarAction>,
    activities: BarActivities,
    downloadsOnButton: DownloadProgress?,
    progress: DownloadProgress?,
    standIn: AddressStandIn?,
    pageActions: Map<BarAction, BrowserAction>,
    tooltips: HoldTooltipState?,
    enabled: Boolean,
    onMenuPlace: ((LayoutCoordinates) -> Unit)?,
    /** Likewise the button for more to do with the selected text. */
    onMorePlace: ((LayoutCoordinates) -> Unit)?,
    /** Follows the page's address; null on its way out. */
    anchor: BarAnchor?,
    modifier: Modifier = Modifier,
) {
    Box(modifier.height(FetchTheme.spacing.pillHeight)) {
        BrowsingRow(
            page,
            addresses,
            tabCount,
            isPrivate,
            actions,
            gestures,
            tabActions,
            buttons,
            yielding,
            activities,
            downloadsOnButton,
            progress,
            standIn,
            pageActions,
            tooltips,
            enabled,
            onMenuPlace,
            onMorePlace,
            anchor,
            Modifier.fillMaxSize().padding(FetchTheme.spacing.pillInset),
        )
        LoadProgress(page, Modifier.align(Alignment.BottomStart))
    }
}

/**
 * The Expanded tier's bar as one card (spec: Responsive tiers): the tab [strip] over the [address] row, whose
 * buttons stand on the card's glass, beside the address's field.
 */
@Composable
private fun BrowsingCard(
    page: PageChrome,
    strip: @Composable () -> Unit,
    modifier: Modifier = Modifier,
    address: @Composable () -> Unit,
) {
    val spacing = FetchTheme.spacing
    val inset = spacing.barInset(BarForm.TwoRows)
    Box(modifier.height(spacing.barHeight(BarForm.TwoRows))) {
        strip()
        Box(
            Modifier
                .align(Alignment.BottomCenter)
                .padding(start = inset, end = inset, bottom = inset)
                .height(spacing.touchTarget)
                .testTag(ADDRESS_ROW_TAG),
        ) { address() }
        LoadProgress(page, Modifier.align(Alignment.BottomStart))
    }
}

/** A field for the address on a card of two rows, sunk into the glass by its fill alone. */
@Composable
private fun Modifier.addressField(): Modifier = clip(FetchTheme.shapes.pill).background(FetchTheme.colors.glassField)

/**
 * The Compact tier's bar as one card (spec: Responsive tiers): the [address] row, at the top where the pill's
 * address goes from there, over a row of [buttons], each in the middle of an equal share of it. All of the address's
 * row is one field, with the buttons beside the address in it.
 */
@Composable
private fun PhoneCard(
    page: PageChrome,
    buttons: List<BarAction>,
    button: @Composable (BarAction) -> Unit,
    modifier: Modifier = Modifier,
    address: @Composable () -> Unit,
) {
    val spacing = FetchTheme.spacing
    Box(modifier.height(spacing.barHeight(BarForm.PhoneCard))) {
        val inset = spacing.barInset(BarForm.PhoneCard)
        Column(
            Modifier.fillMaxSize().padding(start = inset, top = inset, end = inset, bottom = spacing.pillInset),
            Arrangement.SpaceBetween,
        ) {
            Box(Modifier.height(spacing.touchTarget).addressField().testTag(ADDRESS_ROW_TAG)) { address() }
            Row(Modifier.fillMaxWidth().testTag(LOWER_ROW_TAG)) {
                for (id in buttons) {
                    key(id) { Box(Modifier.weight(1f), contentAlignment = Alignment.Center) { button(id) } }
                }
            }
        }
        LoadProgress(page, Modifier.align(Alignment.BottomStart))
    }
}

/**
 * The address with the bar's [buttons] before and after it, but for those [yielding]. The [activities] have
 * theirs right before the address, and a [standIn] takes the place of both. With [buttonsOutsideField], that place is a
 * field of its own, as wide as the buttons leave it.
 */
@Composable
private fun BrowsingRow(
    page: PageChrome,
    addresses: AddressSlide,
    tabCount: Int,
    isPrivate: Boolean,
    actions: BarActions,
    gestures: BarGestureActions,
    tabActions: List<CustomAccessibilityAction>,
    buttons: BarButtons,
    yielding: Set<BarAction>,
    activities: BarActivities,
    downloadsOnButton: DownloadProgress?,
    progress: DownloadProgress?,
    standIn: AddressStandIn?,
    pageActions: Map<BarAction, BrowserAction>,
    tooltips: HoldTooltipState?,
    /** False on its way out, when the user's buttons and shortcuts take no more taps. */
    enabled: Boolean,
    /** Follows the menu button, for the menu to open from. */
    onMenuPlace: ((LayoutCoordinates) -> Unit)?,
    /** Likewise the button for more to do with the selected text. */
    onMorePlace: ((LayoutCoordinates) -> Unit)?,
    /** Follows the page's address; null on its way out. */
    anchor: BarAnchor?,
    modifier: Modifier = Modifier,
    buttonsOutsideField: Boolean = false,
) {
    val motion = FetchTheme.motion
    val enter = fadeIn(motion.quick()) + expandHorizontally(motion.bar())
    val exit = fadeOut(motion.quick()) + shrinkHorizontally(motion.bar())

    @Composable
    fun RowScope.place(id: BarAction) =
        AnimatedVisibility(visible = id !in yielding, enter = enter, exit = exit) {
            BarButton(
                id,
                tabCount,
                isPrivate,
                actions,
                gestures,
                downloadsOnButton,
                pageActions,
                tooltips,
                enabled,
                onMenuPlace,
            )
        }

    // Goes with the last button on its side, so that the field then reaches the end of the row.
    @Composable
    fun RowScope.gapBeside(side: List<BarAction>) {
        if (!buttonsOutsideField) return
        AnimatedVisibility(visible = side.any { it !in yielding }, enter = enter, exit = exit) {
            Spacer(Modifier.width(FetchTheme.spacing.fieldGap))
        }
    }
    val field = if (buttonsOutsideField) Modifier.addressField().testTag(ADDRESS_FILL_TAG) else Modifier
    Row(modifier = modifier, verticalAlignment = Alignment.CenterVertically) {
        buttons.before.forEach { place(it) }
        gapBeside(buttons.before)
        AnimatedContent(
            targetState = standIn,
            // Its own changes, a title or a button of it, are no change of what stands here.
            contentKey = { it?.key },
            transitionSpec = { fadeIn(motion.quick()) togetherWith fadeOut(motion.quick()) using null },
            modifier = Modifier.weight(1f).fillMaxHeight().then(field),
            label = "address",
        ) { shown ->
            // On its way out it takes no more taps.
            val live = enabled && transition.targetState == EnterExitState.Visible
            when (shown) {
                null -> {
                    Row(Modifier.fillMaxSize(), verticalAlignment = Alignment.CenterVertically) {
                        ActivityButtons(activities, isPrivate, live, tooltips)
                        AddressButton(
                            page,
                            isPrivate,
                            addresses,
                            actions.onStartEditing,
                            hold = gestures.holdAddress.takeIf { live },
                            doubleTap = gestures.doubleTapAddress.takeIf { live },
                            tabActions = tabActions,
                            anchor = anchor,
                            modifier = Modifier.weight(1f).fillMaxHeight(),
                        )
                    }
                }

                is AddressStandIn.Selection -> {
                    SelectionStandIn(shown.actions, tooltips, live, onMorePlace.takeIf { live })
                }

                is AddressStandIn.Download -> {
                    DownloadStandIn(shown, progress, isPrivate, live)
                }

                is AddressStandIn.Media -> {
                    MediaStandIn(shown.media, shown.actions, tooltips, live)
                }
            }
        }
        gapBeside(buttons.after)
        buttons.after.forEach { place(it) }
    }
}

/** One of the bar's buttons, wherever on it: the tab count, the menu or an action of the page. */
@Composable
private fun BarButton(
    id: BarAction,
    tabCount: Int,
    isPrivate: Boolean,
    actions: BarActions,
    gestures: BarGestureActions,
    downloadsOnButton: DownloadProgress?,
    pageActions: Map<BarAction, BrowserAction>,
    tooltips: HoldTooltipState?,
    enabled: Boolean,
    onMenuPlace: ((LayoutCoordinates) -> Unit)?,
) {
    val hold = gestures.holdButtons[id].takeIf { enabled }
    val namedByHold = id !in gestures.holdButtons
    when (id) {
        BarAction.Tabs -> {
            TabCountButton(tabCount, isPrivate, actions.onTabs, gestures.holdTabCount)
        }

        BarAction.Menu -> {
            PillIconButton(
                icon = FetchIcons.More,
                label = stringResource(R.string.bar_menu),
                onClick = actions.onMenu,
                hold = gestures.holdMenu.takeIf { enabled },
                modifier =
                    Modifier
                        .then(onMenuPlace?.let { Modifier.onGloballyPositioned(it) } ?: Modifier)
                        .testTag(MENU_BUTTON_TAG),
            )
        }

        BarAction.Downloads if downloadsOnButton != null -> {
            pageActions[id]?.let {
                DownloadsButton(
                    downloadsOnButton,
                    it.onClick,
                    isPrivate,
                    enabled,
                    tooltips,
                    Modifier.testTag(barButtonTag(id)),
                    hold,
                    namedByHold,
                )
            }
        }

        else -> {
            pageActions[id]?.let { PinnedButton(it, isPrivate, tooltips, enabled, hold, namedByHold) }
        }
    }
}

/** The buttons of what goes on beside the page, making room for themselves as they come and go. */
@Composable
private fun RowScope.ActivityButtons(
    activities: BarActivities,
    isPrivate: Boolean,
    enabled: Boolean,
    tooltips: HoldTooltipState?,
) {
    val motion = FetchTheme.motion
    val enter = fadeIn(motion.quick()) + expandHorizontally(motion.bar())
    val exit = fadeOut(motion.quick()) + shrinkHorizontally(motion.bar())
    // What it last showed, for its way out.
    val media = rememberLast(activities.media)
    AnimatedVisibility(activities.media != null, enter = enter, exit = exit) {
        media?.let { MediaButton(it, activities.mediaActions, isPrivate, enabled, tooltips) }
    }
    val downloads = rememberLast(activities.downloads)
    AnimatedVisibility(activities.downloads != null, enter = enter, exit = exit) {
        downloads?.let {
            DownloadsButton(
                it,
                activities.onOpenDownloads,
                isPrivate,
                enabled,
                tooltips,
                Modifier.testTag(DOWNLOADS_BUTTON_TAG),
            )
        }
    }
}

/** [value], or the last there was once there is none. */
@Composable
internal fun <T : Any> rememberLast(value: T?): T? {
    val last = remember { arrayOfNulls<Any>(1) }
    if (value != null) last[0] = value
    @Suppress("UNCHECKED_CAST")
    return value ?: last[0] as T?
}

/** One of the user's own buttons on the bar: an icon that does [hold] when held, or says its name if it is [namedByHold]. */
@Composable
private fun PinnedButton(
    action: BrowserAction,
    isPrivate: Boolean,
    tooltips: HoldTooltipState?,
    enabled: Boolean,
    hold: GestureAction?,
    namedByHold: Boolean,
    modifier: Modifier = Modifier,
) {
    val colors = FetchTheme.colors
    val accent = if (isPrivate) colors.privateAccent else colors.accent
    val checked = action.checked
    PillIconButton(
        icon = action.icon,
        label = action.label,
        onClick = { if (enabled) action.onClick() },
        enabled = action.enabled,
        mirrored = action.id.isDirectional && LocalLayoutDirection.current == LayoutDirection.Rtl,
        tint = if (action.active) accent else colors.content,
        tooltips = tooltips,
        hold = hold,
        namedByHold = namedByHold,
        modifier =
            modifier
                .testTag(barButtonTag(action.id))
                .then(hold?.onPlace?.let { Modifier.onGloballyPositioned(it) } ?: Modifier)
                .then(
                    if (checked != null) {
                        Modifier.semantics { toggleableState = ToggleableState(checked) }
                    } else {
                        Modifier
                    },
                ).drawBehind {
                    // A switch that is on is marked by more than its color.
                    if (checked == true) {
                        drawCircle(accent, CHECKED_DOT.toPx() / 2, Offset(center.x, size.height - CHECKED_DOT.toPx()))
                    }
                },
    )
}

/** The address, which a tap edits. [hold] and [doubleTap] are the user's shortcuts on it, if any. */
@Composable
private fun AddressButton(
    page: PageChrome,
    isPrivate: Boolean,
    addresses: AddressSlide,
    onClick: () -> Unit,
    hold: GestureAction?,
    doubleTap: GestureAction?,
    tabActions: List<CustomAccessibilityAction>,
    anchor: BarAnchor?,
    modifier: Modifier = Modifier,
) {
    val inset = FetchTheme.spacing.md
    val haptics = FetchTheme.haptics
    SlidingAddress(
        page,
        addresses,
        feather = inset,
        modifier =
            modifier
                // Nothing says a double tap is there but this; holding is announced by itself.
                .semantics { customActions = tabActions + listOfNotNull(doubleTap?.accessibilityAction()) }
                .clip(FetchTheme.shapes.pillInner)
                .combinedClickable(
                    onClickLabel = stringResource(R.string.bar_edit_address),
                    role = Role.Button,
                    onLongClickLabel = hold?.label,
                    onLongClick = hold?.onPerform,
                    // Null while off, or every tap would wait for a second one.
                    onDoubleClick =
                        doubleTap?.let {
                            {
                                haptics.confirm()
                                it.onPerform()
                            }
                        },
                    onClick = onClick,
                ).testTag(ADDRESS_TAG),
    ) {
        val place = Modifier.padding(horizontal = inset)
        Address(it, isPrivate, if (anchor != null && it === page) place.carriedApart(anchor) else place)
    }
}

@Composable
private fun Address(
    page: PageChrome,
    isPrivate: Boolean,
    modifier: Modifier = Modifier,
) {
    val colors = FetchTheme.colors
    Row(
        modifier = modifier,
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(FetchTheme.spacing.sm),
    ) {
        PageGlyph(page, isPrivate, ADDRESS_GLYPH)
        val label = page.label
        if (label == AddressLabel.Empty) {
            // Muted text on thin glass is legible over Fetch's own background, the only thing
            // behind the placeholder: it shows on the new tab page, and for as long as a swipe to
            // or from one takes.
            Text(
                text = stringResource(R.string.address_placeholder),
                style = FetchTheme.typography.address,
                color = colors.contentMuted,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
            )
        } else {
            AddressText(label, FetchTheme.typography.address, colors.content)
        }
    }
}

@Composable
private fun MiniPill(
    page: PageChrome,
    addresses: AddressSlide,
    activities: BarActivities,
    isPrivate: Boolean,
    modifier: Modifier = Modifier,
    maxWidth: Dp = MINI_PILL_MAX,
) {
    Box(
        modifier
            // Swiped to another tab it stays, and takes that address's width.
            .animateContentSize(FetchTheme.motion.bar())
            .height(MINI_PILL_HEIGHT)
            .widthIn(min = MINI_PILL_MIN, max = maxWidth),
    ) {
        SlidingAddress(
            page,
            addresses,
            feather = MINI_PILL_INSET,
            modifier = Modifier.fillMaxHeight().testTag(MINI_PILL_TAG),
        ) { MiniAddress(it, activities, isPrivate, Modifier.padding(horizontal = MINI_PILL_INSET)) }
        LoadProgress(page, Modifier.align(Alignment.BottomStart))
    }
}

@Composable
private fun MiniAddress(
    page: PageChrome,
    activities: BarActivities,
    isPrivate: Boolean,
    modifier: Modifier = Modifier,
) {
    Row(
        modifier = modifier,
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(6.dp),
    ) {
        // A sign that it goes on; the mini-pill is one button, which brings the bar back.
        if (activities.media?.isPlaying == true) {
            Icon(
                imageVector = FetchIcons.Playing,
                contentDescription = stringResource(R.string.bar_media_playing),
                tint = FetchTheme.colors.content,
                modifier = Modifier.size(14.dp).testTag(MINI_MEDIA_TAG),
            )
        }
        activities.downloads?.let { progress ->
            val downloading = progressText(progress)
            DownloadRing(
                progress,
                isPrivate,
                Modifier.size(16.dp).semantics { contentDescription = downloading }.testTag(MINI_DOWNLOADS_TAG),
            )
        }
        PageGlyph(page, isPrivate, MINI_GLYPH)
        val label = page.label
        if (label == AddressLabel.Empty) {
            Text(
                text = stringResource(R.string.tab_untitled),
                style = FetchTheme.typography.label,
                color = FetchTheme.colors.content,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
            )
        } else {
            AddressText(label, FetchTheme.typography.label, FetchTheme.colors.content)
        }
    }
}

@Composable
private fun EditingPill(
    value: TextFieldValue,
    actions: BarActions,
    focusRequester: FocusRequester,
    modifier: Modifier = Modifier,
) {
    val colors = FetchTheme.colors
    val spacing = FetchTheme.spacing
    val context = LocalContext.current
    val clipboard: ClipboardManager? = remember(context) { context.getSystemService(ClipboardManager::class.java) }
    // Only the clip's description is read here, which never shows the system's paste notice.
    val canPaste =
        value.text.isEmpty() &&
            clipboard?.primaryClipDescription?.hasMimeType("text/*") == true
    val addressLabel = stringResource(R.string.address_field)
    Row(
        modifier = modifier.height(spacing.pillHeight).padding(spacing.pillInset),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Icon(
            imageVector = FetchIcons.Search,
            contentDescription = null,
            tint = colors.content,
            modifier = Modifier.padding(start = spacing.md).size(20.dp),
        )
        BasicTextField(
            value = value,
            onValueChange = actions.onEditorChange,
            modifier =
                Modifier
                    .weight(1f)
                    .padding(horizontal = spacing.md)
                    .focusRequester(focusRequester)
                    .semantics { contentDescription = addressLabel }
                    .testTag(ADDRESS_FIELD_TAG),
            textStyle = FetchTheme.typography.addressInput.copy(color = colors.content),
            keyboardOptions =
                KeyboardOptions(
                    autoCorrectEnabled = false,
                    keyboardType = KeyboardType.Uri,
                    imeAction = ImeAction.Go,
                ),
            keyboardActions = KeyboardActions(onGo = { actions.onSubmit() }),
            singleLine = true,
            cursorBrush = SolidColor(colors.accent),
            decorationBox = { field ->
                Box(contentAlignment = Alignment.CenterStart) {
                    if (value.text.isEmpty()) {
                        Text(
                            text = stringResource(R.string.address_placeholder),
                            style = FetchTheme.typography.addressInput,
                            color = colors.contentMuted,
                            maxLines = 1,
                        )
                    }
                    field()
                }
            },
        )
        when {
            value.text.isNotEmpty() -> {
                PillIconButton(
                    icon = FetchIcons.Close,
                    label = stringResource(R.string.address_clear),
                    onClick = { actions.onEditorChange(TextFieldValue()) },
                )
                GoButton(actions.onSubmit)
            }

            canPaste -> {
                PillIconButton(
                    icon = FetchIcons.Paste,
                    label = stringResource(R.string.address_paste),
                    onClick = {
                        val text =
                            clipboard.primaryClip
                                ?.takeIf { it.itemCount > 0 }
                                ?.getItemAt(0)
                                ?.coerceToText(context)
                                ?.toString()
                                ?.trim()
                                .orEmpty()
                        actions.onEditorChange(TextFieldValue(text, TextRange(text.length)))
                    },
                )
            }
        }
    }
}

/**
 * Find in page (spec: The bar): the query, the match count and previous / next, in place of
 * the address. The page is searched as the query is typed; the keyboard's action moves on.
 */
@Composable
private fun FindPill(
    find: FindChrome,
    actions: BarActions,
    focusRequester: FocusRequester,
    modifier: Modifier = Modifier,
) {
    val colors = FetchTheme.colors
    val spacing = FetchTheme.spacing
    val fieldLabel = stringResource(R.string.find_field)
    val hasQuery = find.query.text.isNotEmpty()
    // Stepping waits for the page's answer: the counts until then describe another query.
    val hasMatches = find.totalMatches > 0 && !find.searching
    Row(
        modifier = modifier.height(spacing.pillHeight).padding(spacing.pillInset),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        BasicTextField(
            value = find.query,
            onValueChange = actions.onFindQueryChange,
            modifier =
                Modifier
                    .weight(1f)
                    .padding(horizontal = spacing.md)
                    .focusRequester(focusRequester)
                    .semantics { contentDescription = fieldLabel }
                    .testTag(FIND_FIELD_TAG),
            textStyle = FetchTheme.typography.addressInput.copy(color = colors.content),
            keyboardOptions = KeyboardOptions(imeAction = ImeAction.Search),
            keyboardActions = KeyboardActions(onSearch = { actions.onFindNext() }),
            singleLine = true,
            cursorBrush = SolidColor(colors.accent),
            decorationBox = { field ->
                Box(contentAlignment = Alignment.CenterStart) {
                    if (!hasQuery) {
                        Text(
                            text = stringResource(R.string.find_placeholder),
                            style = FetchTheme.typography.addressInput,
                            color = colors.contentMuted,
                            maxLines = 1,
                        )
                    }
                    field()
                }
            },
        )
        if (hasQuery) {
            val count =
                if (find.totalMatches > 0) {
                    stringResource(R.string.find_matches, find.currentMatch, find.totalMatches)
                } else {
                    stringResource(R.string.find_no_matches)
                }
            Text(
                text = stringResource(R.string.find_count, find.currentMatch, find.totalMatches),
                style = FetchTheme.typography.label,
                // Muted while there is nothing to step to, including while the page searches.
                color = if (hasMatches) colors.content else colors.contentMuted,
                maxLines = 1,
                modifier =
                    Modifier
                        .padding(end = spacing.xs)
                        .semantics {
                            contentDescription = count
                            // Announced once the page answers, never a count left from another query.
                            if (!find.searching) liveRegion = LiveRegionMode.Polite
                        }.testTag(FIND_COUNT_TAG),
            )
        }
        PillIconButton(
            icon = FetchIcons.ChevronUp,
            label = stringResource(R.string.find_previous),
            onClick = actions.onFindPrevious,
            enabled = hasMatches,
            modifier = Modifier.testTag(FIND_PREVIOUS_TAG),
        )
        PillIconButton(
            icon = FetchIcons.ChevronDown,
            label = stringResource(R.string.find_next),
            onClick = actions.onFindNext,
            enabled = hasMatches,
            modifier = Modifier.testTag(FIND_NEXT_TAG),
        )
        PillIconButton(
            icon = FetchIcons.Close,
            label = stringResource(R.string.find_close),
            onClick = actions.onFindClose,
            modifier = Modifier.testTag(FIND_CLOSE_TAG),
        )
    }
}

@Composable
private fun GoButton(
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
) {
    val colors = FetchTheme.colors
    Box(
        modifier =
            modifier
                .size(FetchTheme.spacing.touchTarget)
                .clip(FetchTheme.shapes.pillInner)
                .background(colors.accent)
                .clickable(onClickLabel = null, role = Role.Button, onClick = onClick)
                .testTag(GO_BUTTON_TAG),
        contentAlignment = Alignment.Center,
    ) {
        Icon(
            imageVector = FetchIcons.ArrowForward,
            contentDescription = stringResource(R.string.address_go),
            tint = colors.onAccent,
            modifier = Modifier.size(22.dp),
        )
    }
}

/**
 * The open tabs, counted on a rounded square concentric with the button around it
 * ([FetchShapes.pillBadge]); in private mode a filled iris badge, so the mode is never missed.
 * A tap opens the switcher; [hold] is what holding it does.
 */
@Composable
private fun TabCountButton(
    count: Int,
    isPrivate: Boolean,
    onClick: () -> Unit,
    hold: GestureAction?,
    modifier: Modifier = Modifier,
) {
    val label =
        if (isPrivate) {
            pluralStringResource(R.plurals.bar_private_tab_count, count, count)
        } else {
            pluralStringResource(R.plurals.bar_tab_count, count, count)
        }
    Box(
        modifier =
            modifier
                .size(FetchTheme.spacing.touchTarget)
                .clip(FetchTheme.shapes.pillInner)
                .combinedClickable(
                    role = Role.Button,
                    onClick = onClick,
                    onLongClick = hold?.onPerform,
                    onLongClickLabel = hold?.label,
                ).semantics { contentDescription = label }
                .testTag(TAB_COUNT_TAG),
        contentAlignment = Alignment.Center,
    ) {
        TabCountBadge(
            count,
            isPrivate,
            Modifier.testTag(TAB_BADGE_TAG),
            if (isPrivate) Modifier.testTag(PRIVATE_INDICATOR_TAG) else Modifier,
        )
    }
}

/** The number of open tabs on its rounded square, on the bar and in its menu. */
@Composable
internal fun TabCountBadge(
    count: Int,
    isPrivate: Boolean,
    modifier: Modifier = Modifier,
    countModifier: Modifier = Modifier,
) {
    val colors = FetchTheme.colors
    val shape = FetchTheme.shapes.pillBadge
    Box(
        modifier =
            modifier
                .size(TAB_BADGE_SIZE)
                .then(
                    if (isPrivate) {
                        Modifier
                            .clip(shape)
                            .background(colors.privateAccent)
                    } else {
                        Modifier.border(TAB_BADGE_BORDER, colors.content, shape)
                    },
                ),
        contentAlignment = Alignment.Center,
    ) {
        val motion = FetchTheme.motion
        // A tab more is seen to arrive: its number comes up from below, as the last one goes.
        AnimatedContent(
            // The other mode's tabs are other tabs, not more or fewer.
            targetState = count to isPrivate,
            modifier = Modifier.clipToBounds(),
            transitionSpec = {
                val toward = if (targetState.first > initialState.first) 1 else -1
                if (motion.reducedMotion || targetState.second != initialState.second) {
                    fadeIn(motion.quick()) togetherWith fadeOut(motion.quick()) using null
                } else {
                    (slideInVertically(motion.bar()) { it * toward } + fadeIn(motion.quick())) togetherWith
                        (slideOutVertically(motion.bar()) { -it * toward } + fadeOut(motion.quick())) using null
                }
            },
            contentAlignment = Alignment.Center,
            label = "tabCount",
        ) { (shown, inPrivate) ->
            val isStaying = transition.targetState == EnterExitState.Visible
            Text(
                text = shown.toString(),
                style = FetchTheme.typography.caption,
                color = if (inPrivate) colors.onPrivateAccent else colors.content,
                modifier = if (isStaying) countModifier else Modifier.clearAndSetSemantics {},
            )
        }
    }
}

@Composable
internal fun PillIconButton(
    icon: ImageVector,
    label: String,
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
    enabled: Boolean = true,
    /** Concentric with what holds the button: [FetchShapes.pillInner] inset in the pill. */
    shape: Shape = FetchTheme.shapes.pillInner,
    /** Flips the icon sideways, for arrows in a right-to-left layout. */
    mirrored: Boolean = false,
    tint: Color = FetchTheme.colors.content,
    /** Shows its name when held, if it is [namedByHold], or under a mouse. */
    tooltips: HoldTooltipState? = null,
    /** Drawn instead of the [icon]. */
    glyph: (@Composable () -> Unit)? = null,
    /** What holding it does, in place of showing its name. Letting go afterwards is then no tap. */
    hold: GestureAction? = null,
    namedByHold: Boolean = hold == null,
) {
    val clicks =
        when {
            tooltips != null -> {
                Modifier.holdToName(tooltips, label, enabled, hold, namedByHold, onClick)
            }

            hold != null -> {
                Modifier.combinedClickable(
                    enabled = enabled,
                    role = Role.Button,
                    onLongClickLabel = hold.label,
                    onLongClick = hold.onPerform,
                    onClick = onClick,
                )
            }

            else -> {
                Modifier.clickable(enabled = enabled, role = Role.Button, onClick = onClick)
            }
        }
    Box(
        modifier =
            modifier
                .size(FetchTheme.spacing.touchTarget)
                .clip(shape)
                .then(clicks)
                // Inactive controls dim; WCAG exempts them from the contrast minimums.
                .alpha(if (enabled) 1f else DISABLED_ALPHA)
                .then(if (glyph != null) Modifier.semantics { contentDescription = label } else Modifier),
        contentAlignment = Alignment.Center,
    ) {
        if (glyph != null) {
            glyph()
            return@Box
        }
        Icon(
            imageVector = icon,
            contentDescription = label,
            tint = tint,
            modifier = Modifier.size(22.dp).graphicsLayer { scaleX = if (mirrored) -1f else 1f },
        )
    }
}

/**
 * What comes before the address: the site's icon, or its host's initial without one. A page over an open connection has the
 * open lock instead, so that no site can pass its icon off as a sign of safety.
 */
@Composable
private fun PageGlyph(
    page: PageChrome,
    isPrivate: Boolean,
    size: Dp,
) {
    val label = page.label
    val tint = FetchTheme.colors.content
    when {
        label is AddressLabel.Search || (label == AddressLabel.Empty && page.security == PageSecurity.None) -> {
            Icon(FetchIcons.Search, contentDescription = null, tint = tint, modifier = Modifier.size(size))
        }

        page.security == PageSecurity.Secure -> {
            SiteGlyph(page, isPrivate, size)
        }

        page.security == PageSecurity.NotSecure -> {
            Icon(FetchIcons.LockOpen, stringResource(R.string.bar_not_secure), Modifier.size(size), tint)
        }
    }
}

@Composable
private fun SiteGlyph(
    page: PageChrome,
    isPrivate: Boolean,
    size: Dp,
) {
    val secure = stringResource(R.string.bar_secure)
    // Larger than a lock would be: a mark in a circle takes more room.
    val across = size + GLYPH_PLATE
    val icon = rememberFavicon(page.url, isPrivate)
    if (icon != null) {
        FaviconPlate(
            icon,
            across,
            Modifier.semantics { contentDescription = secure },
            iconSize =
                size * GLYPH_ICON_SHARE,
        )
        return
    }
    val colors = FetchTheme.colors
    Box(
        Modifier
            // The letter is no word to read out.
            .clearAndSetSemantics { contentDescription = secure }
            .size(
                across,
            ).background(colors.glassFallbackTint, CircleShape)
            .border(1.dp, colors.glassBorder, CircleShape),
        contentAlignment = Alignment.Center,
    ) {
        val host = (page.label as? AddressLabel.Host)?.host.orEmpty()
        val style = FetchTheme.typography.caption
        val text = with(LocalDensity.current) { (across * INITIAL_SHARE).toSp() }
        Text(
            host.firstOrNull { it.isLetterOrDigit() }?.uppercase().orEmpty(),
            // Its circle does not grow with the text size either.
            style = style.copy(fontSize = text, lineHeight = text),
            color = colors.content,
            maxLines = 1,
        )
    }
}

/** How far above one another the middles of two round ends have to be to touch, [across] apart and [reach] in all. */
private fun roundTheEnd(
    across: Float,
    reach: Float,
): Float =
    when {
        across <= 0f -> reach
        across >= reach -> 0f
        else -> sqrt(reach * reach - across * across)
    }

private val ADDRESS_GLYPH = 18.dp
private val MINI_GLYPH = 14.dp
private val GLYPH_PLATE = 2.dp
private const val GLYPH_ICON_SHARE = 0.75f
private const val INITIAL_SHARE = 0.6f

/** A hairline of progress along the pill's bottom edge, clipped by its curve. */
@Composable
private fun LoadProgress(
    page: PageChrome,
    modifier: Modifier = Modifier,
) {
    val motion = FetchTheme.motion
    // A load shows a sliver at once, so a slow first byte still reads as progress.
    val fraction by animateFractionAsState(
        if (page.isLoading) page.progress.coerceAtLeast(MIN_VISIBLE_PROGRESS) / 100f else 1f,
        motion.quick,
        label = "progress",
    )
    val alpha by animateFloatAsState(if (page.isLoading) 1f else 0f, motion.quick(), label = "progressAlpha")
    if (!page.isLoading && alpha == 0f) return
    Box(
        modifier =
            modifier
                .fillMaxWidth(fraction)
                .height(PROGRESS_HEIGHT)
                .alpha(alpha)
                .background(FetchTheme.colors.accent)
                .then(
                    if (page.isLoading) {
                        Modifier
                            .semantics { progressBarRangeInfo = ProgressBarRangeInfo(page.progress / 100f, 0f..1f) }
                            .testTag(PROGRESS_TAG)
                    } else {
                        Modifier
                    },
                ),
    )
}

/** The tab count's badge, centered in its button: [FetchRadii.pillBadge] is concentric with it. */
internal val TAB_BADGE_SIZE = 24.dp
private val TAB_BADGE_BORDER = 1.75.dp

/** Under the icon of a switch that is on. */
private val CHECKED_DOT = 4.dp

private const val MIN_VISIBLE_PROGRESS = 5
private const val DISABLED_ALPHA = 0.45f
private val PROGRESS_HEIGHT: Dp = 2.dp

/** The page's [label] on one line, a host by [HostText] and anything else cut at its end. */
@Composable
private fun AddressText(
    label: AddressLabel,
    style: TextStyle,
    color: Color,
) {
    if (label is AddressLabel.Host) {
        HostText(label, style, color)
    } else {
        Text(text = label.text(), style = style, color = color, maxLines = 1, overflow = TextOverflow.Ellipsis)
    }
}

/**
 * A host reads from its start, and one too long for the pill is cut before its [site]
 * ([AddressLabel.Host.site]), which always stays whole: `en.…wikipedia.org`, never
 * `en.wikipedia.o…`. The site names who owns the page, so `paypal.com.verify.evil.test`
 * shows as `paypal.co…evil.test` and cannot pass for PayPal. Only a site too long on its own
 * loses its start. Hosts are left to right in every locale.
 */
@Composable
internal fun HostText(
    label: AddressLabel.Host,
    style: TextStyle,
    color: Color,
    modifier: Modifier = Modifier,
) {
    val site = label.site
    val start = label.host.removeSuffix(site)
    Layout(
        content = {
            // Read as one host, not two pieces of text.
            Text(
                text = start,
                modifier = Modifier.clearAndSetSemantics { testTag = HOST_START_TAG },
                style = style,
                color = color,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
            )
            Text(
                text = site,
                modifier = Modifier.clearAndSetSemantics { testTag = HOST_SITE_TAG },
                style = style,
                color = color,
                maxLines = 1,
                overflow = TextOverflow.StartEllipsis,
            )
        },
        modifier = modifier.semantics { text = AnnotatedString(label.host) },
    ) { measurables, constraints ->
        val loose = constraints.copy(minWidth = 0)
        val siteText = measurables[1]
        val siteFits = siteText.maxIntrinsicWidth(constraints.maxHeight) <= constraints.maxWidth
        val sitePlaced = siteText.measure(loose)
        // A site cut short is narrower than the room it had; none of that is the start's.
        val room = if (siteFits) (constraints.maxWidth - sitePlaced.width).coerceAtLeast(0) else 0
        val startPlaced = measurables[0].measure(loose.copy(maxWidth = room))
        val shown = if (start.isEmpty()) 0 else startPlaced.width
        val height = maxOf(startPlaced.height, sitePlaced.height)
        layout((shown + sitePlaced.width).coerceAtLeast(constraints.minWidth), height) {
            if (shown > 0) startPlaced.place(0, 0)
            sitePlaced.place(shown, 0)
        }
    }
}

private fun AddressLabel.text(): String =
    when (this) {
        AddressLabel.Empty -> ""
        is AddressLabel.Host -> host
        is AddressLabel.Search -> query
        is AddressLabel.Raw -> text
    }

const val BAR_TAG = "bar"
const val ADDRESS_ROW_TAG = "bar_address_row"

/** The address's field on a card whose buttons stand outside it. */
const val ADDRESS_FILL_TAG = "bar_address_fill"
const val LOWER_ROW_TAG = "bar_lower_row"
const val ADDRESS_TAG = "bar_address"
const val MINI_PILL_TAG = "bar_mini"
const val MINI_MEDIA_TAG = "bar_mini_media"
const val MINI_DOWNLOADS_TAG = "bar_mini_downloads"
internal const val HOST_START_TAG = "bar_host_start"
internal const val HOST_SITE_TAG = "bar_host_site"
const val ADDRESS_FIELD_TAG = "address_field"
const val GO_BUTTON_TAG = "address_go"
const val TAB_COUNT_TAG = "bar_tabs"
const val MENU_BUTTON_TAG = "bar_menu"

internal fun barButtonTag(action: BarAction) = "bar_button_${action.id}"

const val PROGRESS_TAG = "bar_progress"
const val PRIVATE_INDICATOR_TAG = "private_indicator"
const val TAB_BADGE_TAG = "bar_tabs_badge"
const val FIND_FIELD_TAG = "find_field"
const val FIND_COUNT_TAG = "find_count"
const val FIND_PREVIOUS_TAG = "find_previous"
const val FIND_NEXT_TAG = "find_next"
const val FIND_CLOSE_TAG = "find_close"
