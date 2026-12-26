package org.iloni.fetch.ui.browser

import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.snap
import androidx.compose.foundation.Image
import androidx.compose.foundation.LocalIndication
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.combinedClickable
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.layout.windowInsetsPadding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Icon
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.ColorFilter
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.input.KeyboardCapitalization
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.flowOf
import org.iloni.fetch.R
import org.iloni.fetch.appicon.AppIcon
import org.iloni.fetch.browser.shortcutIconOrigins
import org.iloni.fetch.core.data.shortcuts.PinnedShortcut
import org.iloni.fetch.core.data.shortcuts.ShortcutRepository
import org.iloni.fetch.core.design.FetchTheme
import org.iloni.fetch.core.engine.AddressResolver
import org.iloni.fetch.core.engine.LinkKind
import org.iloni.fetch.ui.FaviconPlate
import org.iloni.fetch.ui.consumeTaps
import org.iloni.fetch.ui.icons.FetchIcons
import org.iloni.fetch.ui.library.displayUrl
import org.iloni.fetch.ui.library.rememberLibraryWriter
import org.iloni.fetch.ui.rememberFavicon
import org.iloni.fetch.ui.splash.SplashHandoff
import org.iloni.fetch.ui.splash.splashFollowing
import org.iloni.fetch.ui.splash.splashLanding
import org.iloni.fetch.ui.steadyDrawing
import org.iloni.fetch.ui.tabs.NewTabEntrance
import org.iloni.fetch.ui.tabs.newTabContent
import org.iloni.fetch.ui.tabs.newTabSurface

/**
 * What a tab shows before its first page (spec: New tab page): the wordmark with [appIcon] and
 * the pinned shortcuts from [shortcuts], nothing else. A tap on a shortcut opens it ([onOpen]);
 * holding it lifts it, to be dragged to another place or, let go where it is, edited or removed
 * ([ShortcutDrag]). The `+` tile pins a new one.
 *
 * A private tab shows only what private browsing keeps, on the private surface: shortcuts are
 * regular browsing's, so they are neither shown nor editable there, and the page never reads
 * them. [onBackgroundTap] reports a tap outside any control, which ends address editing. The
 * icon of a cold start's [splash] flies to the wordmark's, and a tab just opened brings the page
 * in by its [entrance].
 */
@Composable
fun NewTabPage(
    appIcon: AppIcon,
    shortcuts: ShortcutRepository,
    searchTemplate: String,
    onOpen: (url: String) -> Unit,
    modifier: Modifier = Modifier,
    isPrivate: Boolean = false,
    onBackgroundTap: () -> Unit = {},
    splash: SplashHandoff? = null,
    entrance: NewTabEntrance? = null,
    barHeight: Dp = FetchTheme.spacing.pillHeight,
    /** False in the upper of two panes, which ends above the bar. */
    isUnderBar: Boolean = true,
) {
    val source: Flow<List<PinnedShortcut>> =
        remember(shortcuts, isPrivate) { if (isPrivate) flowOf(emptyList()) else shortcuts.shortcuts() }
    val pinned by source.collectAsStateWithLifecycle(initialValue = emptyList())
    val write = rememberLibraryWriter()
    NewTabPageContent(
        appIcon = appIcon,
        shortcuts = pinned,
        searchTemplate = searchTemplate,
        isPrivate = isPrivate,
        onOpen = { onOpen(it.url) },
        // An address already pinned is not pinned twice.
        onAdd = { title, url -> write { shortcuts.setPinned(title, url, pinned = true) } },
        onEdit = { shortcut, title, url ->
            write { shortcuts.update(shortcut.id, title, url) }
        },
        onReorder = { ids -> write { shortcuts.reorder(ids) } },
        onRemove = { shortcut -> write { shortcuts.unpin(shortcut.id) } },
        onBackgroundTap = onBackgroundTap,
        modifier = modifier,
        splash = splash,
        entrance = entrance,
        barHeight = barHeight,
        isUnderBar = isUnderBar,
    )
}

@Composable
internal fun NewTabPageContent(
    appIcon: AppIcon,
    shortcuts: List<PinnedShortcut>,
    searchTemplate: String,
    isPrivate: Boolean,
    onOpen: (PinnedShortcut) -> Unit,
    onAdd: (title: String, url: String) -> Unit,
    onEdit: (PinnedShortcut, title: String, url: String) -> Unit,
    onReorder: (ids: List<Long>) -> Unit,
    onRemove: (PinnedShortcut) -> Unit,
    onBackgroundTap: () -> Unit,
    modifier: Modifier = Modifier,
    splash: SplashHandoff? = null,
    entrance: NewTabEntrance? = null,
    barHeight: Dp = FetchTheme.spacing.pillHeight,
    /** False in the upper of two panes, which ends above the bar. */
    isUnderBar: Boolean = true,
) {
    val colors = FetchTheme.colors
    val spacing = FetchTheme.spacing
    val latestBackgroundTap by rememberUpdatedState(onBackgroundTap)
    var adding by rememberSaveable { mutableStateOf(false) }
    var editingId by rememberSaveable { mutableStateOf<Long?>(null) }
    val scroll = rememberScrollState()
    val drag = rememberShortcutDrag(shortcuts, scroll, onEdit = { editingId = it }, onReorder = onReorder)
    val shown = drag.arrange(shortcuts)

    BoxWithConstraints(
        modifier =
            modifier
                // On its way in the page takes only its own shape; the rest takes no taps meanwhile.
                .then(if (entrance?.isRunning == true) Modifier.consumeTaps() else Modifier)
                .newTabSurface(entrance)
                .background(if (isPrivate) colors.privateSurface else colors.background)
                .pointerInput(Unit) { detectTapGestures { latestBackgroundTap() } }
                .newTabContent(entrance)
                .windowInsetsPadding(WindowInsets.steadyDrawing)
                // The floating bar sits over the bottom of the page.
                .padding(bottom = if (isUnderBar) barHeight + spacing.pillMargin * 2 else 0.dp)
                .shortcutDragArea(drag)
                .testTag(NEW_TAB_TAG),
    ) {
        Column(
            modifier =
                Modifier
                    .fillMaxWidth()
                    .verticalScroll(scroll)
                    .heightIn(min = maxHeight)
                    .padding(horizontal = spacing.gutter, vertical = spacing.xl),
            horizontalAlignment = Alignment.CenterHorizontally,
            verticalArrangement = Arrangement.spacedBy(spacing.xxl, Alignment.CenterVertically),
        ) {
            if (isPrivate) {
                PrivateIntro()
            } else {
                Wordmark(appIcon = appIcon, splash = splash)
                FlowRow(
                    modifier =
                        Modifier
                            .widthIn(max = SHORTCUT_GRID_MAX_WIDTH)
                            .fillMaxWidth()
                            .shortcutDragGrid(drag)
                            .testTag(SHORTCUT_GRID_TAG),
                    horizontalArrangement = Arrangement.spacedBy(spacing.sm, Alignment.CenterHorizontally),
                    verticalArrangement = Arrangement.spacedBy(spacing.md),
                    maxItemsInEachRow = SHORTCUTS_PER_ROW,
                ) {
                    shown.forEachIndexed { index, shortcut ->
                        key(shortcut.id) {
                            ShortcutTile(
                                label = shortcut.title.ifBlank { displayUrl(shortcut.url) },
                                url = shortcut.url,
                                place = ShortcutPlace(shortcut.id, index, shown.size),
                                drag = drag,
                                onClick = { onOpen(shortcut) },
                                modifier = Modifier.testTag(SHORTCUT_TAG),
                            )
                        }
                    }
                    AddShortcutTile(onClick = { adding = true })
                }
            }
        }
    }

    if (adding) {
        ShortcutDialog(
            initial = null,
            searchTemplate = searchTemplate,
            onDismiss = { adding = false },
            onSave = { title, url ->
                adding = false
                onAdd(title, url)
            },
            onRemove = null,
        )
    }
    shortcuts.firstOrNull { it.id == editingId }?.let { shortcut ->
        ShortcutDialog(
            initial = shortcut,
            searchTemplate = searchTemplate,
            onDismiss = { editingId = null },
            onSave = { title, url ->
                editingId = null
                if (title != shortcut.title || url != shortcut.url) onEdit(shortcut, title, url)
            },
            onRemove = {
                editingId = null
                onRemove(shortcut)
            },
        )
    }
}

/**
 * The brand's stacked wordmark: the app icon in use over the "Fetch" lettering, in the
 * proportions Catch, Throw and Bounce use. The icon starts as the channel's own; the channel,
 * version and engine are in Settings, under About. On a cold start the [splash]'s icon lands on it.
 */
@Composable
private fun Wordmark(
    appIcon: AppIcon,
    modifier: Modifier = Modifier,
    splash: SplashHandoff? = null,
) {
    val name = stringResource(R.string.app_name)
    DisposableEffect(splash) { onDispose { splash?.wordmarkBounds = null } }
    Column(
        modifier =
            modifier
                .testTag(WORDMARK_TAG)
                .clearAndSetSemantics {
                    contentDescription = name
                    heading()
                },
        horizontalAlignment = Alignment.CenterHorizontally,
        verticalArrangement = Arrangement.spacedBy(WORDMARK_ICON * WORDMARK_GAP),
    ) {
        Image(
            painter = painterResource(appIcon.brand),
            contentDescription = null,
            modifier = Modifier.size(WORDMARK_ICON).splashLanding(splash),
        )
        Image(
            painter = painterResource(R.drawable.fetch_lettering),
            contentDescription = null,
            modifier = Modifier.width(WORDMARK_ICON * WORDMARK_LETTERING).splashFollowing(splash),
            contentScale = ContentScale.FillWidth,
            colorFilter = ColorFilter.tint(FetchTheme.colors.content),
        )
    }
}

@Composable
private fun ShortcutTile(
    label: String,
    url: String,
    place: ShortcutPlace,
    drag: ShortcutDrag,
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
) {
    val lift = rememberShortcutLift(drag)
    Tile(
        label = label,
        modifier =
            Modifier
                .draggedShortcut(drag, lift, place)
                .then(modifier)
                .combinedClickable(
                    interactionSource = null,
                    // Raised, it shows that it is held by itself: the press would go along as a square behind it.
                    indication = LocalIndication.current.takeUnless { lift.isRaised },
                    role = Role.Button,
                    onClick = onClick,
                    onLongClick = { drag.onHold(place.id, lift) },
                    onLongClickLabel = stringResource(R.string.new_tab_shortcut_edit_action),
                    // The drag has its own, for a hold by a finger.
                    hapticFeedbackEnabled = false,
                ),
        glyphModifier = Modifier.liftedShortcut(lift),
    ) {
        ShortcutGlyph(label = label, url = url)
    }
}

/**
 * The icon of the site at [url], or [label]'s first letter while Fetch has none: it never goes
 * online for one, so that is until the site is opened. An icon found while the page shows fades in over the
 * letter, in the same place, or replaces it at once with reduced motion; one in memory is there from the
 * first frame. Only regular browsing has shortcuts, and only its icons are looked up.
 */
@Composable
private fun ShortcutGlyph(
    label: String,
    url: String,
) {
    val origins = remember(url) { shortcutIconOrigins(url) }
    // A shortcut edited to another site starts over, without a fade from the last one's icon.
    key(origins) {
        val icon = rememberFavicon(origins, isPrivate = false)
        val motion = FetchTheme.motion
        val fade =
            animateFloatAsState(
                targetValue = if (icon == null) 0f else 1f,
                animationSpec = if (motion.reducedMotion) snap() else motion.quick(),
                label = "shortcut icon",
            )
        Text(
            text = label.firstOrNull { it.isLetterOrDigit() }?.uppercase().orEmpty(),
            style = FetchTheme.typography.title,
            color = FetchTheme.colors.accent,
            modifier = Modifier.graphicsLayer { alpha = if (icon == null) 1f else 1f - fade.value },
        )
        if (icon != null) {
            FaviconPlate(
                icon = icon,
                // The whole tile is its plate: a smaller one would be a frame within a frame.
                size = TILE_GLYPH,
                shape = FetchTheme.shapes.card,
                ring = FetchTheme.colors.border,
                iconSize = SHORTCUT_ICON,
                iconShape = SHORTCUT_ICON_SHAPE,
                modifier = Modifier.graphicsLayer { alpha = fade.value },
            )
        }
    }
}

@Composable
private fun AddShortcutTile(
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
) {
    val description = stringResource(R.string.new_tab_add_shortcut_description)
    Tile(
        label = stringResource(R.string.new_tab_add_shortcut),
        muted = true,
        modifier =
            modifier
                .combinedClickable(role = Role.Button, onClick = onClick)
                .semantics(mergeDescendants = true) { contentDescription = description }
                .testTag(ADD_SHORTCUT_TAG),
    ) {
        Icon(imageVector = FetchIcons.Plus, contentDescription = null, tint = FetchTheme.colors.contentMuted)
    }
}

/** A shortcut's square with its label below: 80 dp wide, the square a full touch target. */
@Composable
private fun Tile(
    label: String,
    modifier: Modifier = Modifier,
    glyphModifier: Modifier = Modifier,
    muted: Boolean = false,
    glyph: @Composable () -> Unit,
) {
    val colors = FetchTheme.colors
    val spacing = FetchTheme.spacing
    Column(
        modifier = modifier.width(TILE_WIDTH).padding(vertical = spacing.xs),
        horizontalAlignment = Alignment.CenterHorizontally,
        verticalArrangement = Arrangement.spacedBy(spacing.xs),
    ) {
        Box(
            modifier =
                glyphModifier
                    .size(TILE_GLYPH)
                    .background(if (muted) colors.background else colors.surface, FetchTheme.shapes.card)
                    .border(1.dp, colors.border, FetchTheme.shapes.card),
            contentAlignment = Alignment.Center,
        ) {
            glyph()
        }
        Text(
            text = label,
            style = FetchTheme.typography.caption,
            color = if (muted) colors.contentMuted else colors.content,
            maxLines = 1,
            overflow = TextOverflow.Ellipsis,
            textAlign = TextAlign.Center,
            modifier = Modifier.padding(horizontal = spacing.xxs),
        )
    }
}

/**
 * Adds a shortcut, or edits or removes [initial]. The address is resolved as the address bar
 * would ([AddressResolver]), so `example.com` pins `https://example.com` and words pin a
 * search; anything that is not a web address is refused.
 */
@Composable
private fun ShortcutDialog(
    initial: PinnedShortcut?,
    searchTemplate: String,
    onDismiss: () -> Unit,
    onSave: (title: String, url: String) -> Unit,
    onRemove: (() -> Unit)?,
) {
    val colors = FetchTheme.colors
    var title by rememberSaveable(initial?.id) { mutableStateOf(initial?.title.orEmpty()) }
    var address by rememberSaveable(initial?.id) { mutableStateOf(initial?.url.orEmpty()) }
    val resolved = AddressResolver.resolve(address, searchTemplate)?.takeIf { LinkKind.of(it) == LinkKind.Web }
    val showError = address.isNotBlank() && resolved == null

    AlertDialog(
        onDismissRequest = onDismiss,
        modifier = Modifier.testTag(SHORTCUT_DIALOG_TAG),
        shape = FetchTheme.shapes.dialog,
        containerColor = colors.surfaceElevated,
        title = {
            Text(
                text =
                    stringResource(
                        if (initial ==
                            null
                        ) {
                            R.string.shortcut_add_title
                        } else {
                            R.string.shortcut_edit_title
                        },
                    ),
                style = FetchTheme.typography.title,
            )
        },
        text = {
            Column(verticalArrangement = Arrangement.spacedBy(FetchTheme.spacing.sm)) {
                OutlinedTextField(
                    value = title,
                    onValueChange = { title = it },
                    label = { Text(stringResource(R.string.shortcut_field_title)) },
                    singleLine = true,
                    shape = FetchTheme.shapes.control,
                    keyboardOptions =
                        KeyboardOptions(
                            capitalization = KeyboardCapitalization.Words,
                            imeAction = ImeAction.Next,
                        ),
                    modifier = Modifier.fillMaxWidth().testTag(SHORTCUT_TITLE_FIELD_TAG),
                )
                OutlinedTextField(
                    value = address,
                    onValueChange = { address = it },
                    label = { Text(stringResource(R.string.shortcut_field_url)) },
                    singleLine = true,
                    isError = showError,
                    supportingText =
                        if (showError) {
                            { Text(stringResource(R.string.shortcut_invalid_url)) }
                        } else {
                            null
                        },
                    shape = FetchTheme.shapes.control,
                    keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Uri, imeAction = ImeAction.Done),
                    modifier = Modifier.fillMaxWidth().testTag(SHORTCUT_URL_FIELD_TAG),
                )
            }
        },
        confirmButton = {
            TextButton(
                enabled = resolved != null,
                onClick = {
                    val url = resolved ?: return@TextButton
                    onSave(title.trim().ifEmpty { displayUrl(url) }, url)
                },
            ) {
                Text(stringResource(R.string.shortcut_save))
            }
        },
        dismissButton = {
            Row {
                if (onRemove != null) {
                    TextButton(onClick = onRemove) {
                        Text(stringResource(R.string.shortcut_remove), color = colors.destructive)
                    }
                }
                TextButton(onClick = onDismiss) {
                    Text(stringResource(R.string.shortcut_cancel))
                }
            }
        },
    )
}

@Composable
private fun PrivateIntro(modifier: Modifier = Modifier) {
    val colors = FetchTheme.colors
    val type = FetchTheme.typography
    Column(
        modifier = modifier.widthIn(max = 360.dp),
        horizontalAlignment = Alignment.CenterHorizontally,
        verticalArrangement = Arrangement.spacedBy(FetchTheme.spacing.sm),
    ) {
        Icon(
            imageVector = FetchIcons.Private,
            contentDescription = null,
            tint = colors.privateAccent,
            modifier = Modifier.padding(bottom = FetchTheme.spacing.xs),
        )
        Text(
            text = stringResource(R.string.new_tab_private_title),
            style = type.display,
            color = colors.content,
            modifier = Modifier.testTag(PRIVATE_NEW_TAB_TAG),
        )
        Text(
            text = stringResource(R.string.new_tab_private_body),
            style = type.bodySmall,
            color = colors.contentMuted,
            textAlign = TextAlign.Center,
        )
    }
}

private const val SHORTCUTS_PER_ROW = 4
private val TILE_WIDTH = 80.dp
private val TILE_GLYPH = 56.dp

/** A site's icon in its tile, no larger than `EngineFavicon.MAX_SIZE_PX` keeps crisp. */
private val SHORTCUT_ICON = 28.dp
private val SHORTCUT_ICON_SHAPE = RoundedCornerShape(6.dp)
private val SHORTCUT_GRID_MAX_WIDTH = 360.dp

/** The wordmark's icon; its small detail tier (`ic_brand`) is drawn for 48 to 128 dp. */
private val WORDMARK_ICON = 88.dp

/** The stacked lockup's proportions, in icon widths: the lettering's width and the gap above it. */
private const val WORDMARK_LETTERING = 1.5f
private const val WORDMARK_GAP = 0.1875f

const val NEW_TAB_TAG = "new_tab"
const val WORDMARK_TAG = "new_tab_wordmark"
const val PRIVATE_NEW_TAB_TAG = "new_tab_private"
const val SHORTCUT_GRID_TAG = "new_tab_shortcuts"
const val SHORTCUT_TAG = "new_tab_shortcut"
const val ADD_SHORTCUT_TAG = "new_tab_add_shortcut"
const val SHORTCUT_DIALOG_TAG = "shortcut_dialog"
const val SHORTCUT_TITLE_FIELD_TAG = "shortcut_title_field"
const val SHORTCUT_URL_FIELD_TAG = "shortcut_url_field"
