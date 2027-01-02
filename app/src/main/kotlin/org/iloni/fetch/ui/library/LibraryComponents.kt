package org.iloni.fetch.ui.library

import android.util.Log
import androidx.compose.animation.AnimatedContent
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.scaleIn
import androidx.compose.animation.togetherWith
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.combinedClickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ColumnScope
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.RowScope
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.text.BasicTextField
import androidx.compose.foundation.text.KeyboardActions
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Icon
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.platform.LocalFocusManager
import androidx.compose.ui.platform.LocalLayoutDirection
import androidx.compose.ui.platform.LocalSoftwareKeyboardController
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.semantics.toggleableState
import androidx.compose.ui.state.ToggleableState
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.LayoutDirection
import androidx.compose.ui.unit.dp
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineStart
import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import org.iloni.fetch.R
import org.iloni.fetch.core.design.FetchTheme
import org.iloni.fetch.core.design.fetchGlassThick
import org.iloni.fetch.ui.FaviconPlate
import org.iloni.fetch.ui.SelectionMark
import org.iloni.fetch.ui.bar.webHost
import org.iloni.fetch.ui.icons.FetchIcons
import org.iloni.fetch.ui.rememberFavicon
import org.iloni.fetch.ui.window.offersParking

/**
 * The body of a library sheet: thick glass, since lists of titles sit over a busy page
 * (ADR 0002), under a small handle that says it can be swiped away. The host decides how the
 * sheet is presented and how big it is, and handles the swipe.
 */
@Composable
internal fun LibrarySheetSurface(
    modifier: Modifier = Modifier,
    content: @Composable ColumnScope.() -> Unit,
) {
    Column(
        modifier =
            modifier
                .fillMaxWidth()
                .fetchGlassThick(FetchTheme.glass, FetchTheme.shapes.dockedSheet)
                .padding(top = FetchTheme.spacing.sm),
    ) {
        Box(
            Modifier
                .align(Alignment.CenterHorizontally)
                .size(HANDLE_WIDTH, HANDLE_HEIGHT)
                .background(FetchTheme.colors.contentMuted.copy(alpha = HANDLE_ALPHA), CircleShape),
        )
        content()
    }
}

/** A sheet's title and actions. [start] lines the title up with what is under it. */
@Composable
internal fun LibraryHeader(
    title: String,
    modifier: Modifier = Modifier,
    start: Dp = FetchTheme.spacing.gutter,
    action: @Composable RowScope.() -> Unit,
) = LibraryHeader(modifier = modifier, action = action) { LibraryTitle(title, Modifier.padding(start = start)) }

/** A header around a [title] of any making, whose first line stands beside the actions. */
@Composable
internal fun LibraryHeader(
    modifier: Modifier = Modifier,
    action: @Composable RowScope.() -> Unit = {},
    title: @Composable () -> Unit,
) {
    Row(modifier = modifier.fillMaxWidth().padding(end = FetchTheme.spacing.xs)) {
        Box(Modifier.weight(1f)) { title() }
        action()
    }
}

/** The name of a sheet, or of the place it shows. */
@Composable
internal fun LibraryTitle(
    text: String,
    modifier: Modifier = Modifier,
) {
    Box(
        modifier.fillMaxWidth().heightIn(min = FetchTheme.spacing.touchTarget),
        contentAlignment = Alignment.CenterStart,
    ) {
        Text(
            text = text,
            style = FetchTheme.typography.title,
            color = FetchTheme.colors.content,
            maxLines = 1,
            overflow = TextOverflow.Ellipsis,
            modifier = Modifier.semantics { heading() }.offersParking(stringResource(R.string.library_park)),
        )
    }
}

/** A 48 dp icon button in the library's restrained style. An icon that [points] turns with the reading direction. */
@Composable
internal fun LibraryIconButton(
    icon: ImageVector,
    contentDescription: String,
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
    tint: Color = FetchTheme.colors.content,
    points: Boolean = false,
) {
    val flips = points && LocalLayoutDirection.current == LayoutDirection.Rtl
    // Material's IconButton always has a ripple, where a press is to show as it does in all that is around it.
    Box(
        modifier
            .size(FetchTheme.spacing.touchTarget)
            .clip(CircleShape)
            .clickable(role = Role.Button, onClick = onClick),
        contentAlignment = Alignment.Center,
    ) {
        Icon(
            imageVector = icon,
            contentDescription = contentDescription,
            tint = tint,
            modifier = Modifier.size(ICON_SIZE).graphicsLayer { if (flips) scaleX = -1f },
        )
    }
}

/** A search field without a surface of its own: [modifier] gives it one. */
@Composable
internal fun SearchField(
    query: String,
    onQueryChange: (String) -> Unit,
    hint: String,
    modifier: Modifier = Modifier,
    /** Has the keyboard ready in it, each time this turns true. */
    ready: Boolean = false,
) {
    val colors = FetchTheme.colors
    val type = FetchTheme.typography
    val focusManager = LocalFocusManager.current
    val focusRequester = remember { FocusRequester() }
    val keyboard = LocalSoftwareKeyboardController.current
    LaunchedEffect(ready) {
        if (ready) {
            focusRequester.requestFocus()
            keyboard?.show()
        }
    }
    BasicTextField(
        value = query,
        onValueChange = onQueryChange,
        singleLine = true,
        textStyle = type.body.copy(color = colors.content),
        cursorBrush = SolidColor(colors.accent),
        keyboardOptions = KeyboardOptions(imeAction = ImeAction.Search),
        keyboardActions = KeyboardActions(onSearch = { focusManager.clearFocus() }),
        modifier = modifier.focusRequester(focusRequester).testTag(LIBRARY_SEARCH_TAG),
        decorationBox = { field ->
            Row(
                modifier =
                    Modifier
                        .heightIn(min = FetchTheme.spacing.touchTarget)
                        .padding(start = FetchTheme.spacing.md),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Icon(
                    imageVector = FetchIcons.Search,
                    contentDescription = null,
                    tint = colors.contentMuted,
                    modifier = Modifier.size(SMALL_ICON_SIZE),
                )
                Spacer(Modifier.width(FetchTheme.spacing.sm))
                Box(modifier = Modifier.weight(1f)) {
                    if (query.isEmpty()) {
                        Text(
                            text = hint,
                            style = type.body,
                            color = colors.contentMuted,
                        )
                    }
                    field()
                }
                AnimatedVisibility(
                    visible = query.isNotEmpty(),
                    enter = fadeIn(FetchTheme.motion.quick()),
                    exit = fadeOut(FetchTheme.motion.quick()),
                ) {
                    LibraryIconButton(
                        icon = FetchIcons.Close,
                        contentDescription = stringResource(R.string.library_search_clear),
                        onClick = { onQueryChange("") },
                        tint = colors.contentMuted,
                    )
                }
                if (query.isEmpty()) Spacer(Modifier.width(FetchTheme.spacing.md))
            }
        },
    )
}

/**
 * A page in a library list: its site's icon (or its host's monogram), its title and a muted second line.
 * [inTile] fits it to a sheet's tile ([libraryTile]). One that can be held has [onHold], and says in place of its icon
 * whether it is [selected] while several are being, or null while none are. The icon is [iconUrl]'s, should it be kept under another address. The icons are regular browsing's, as bookmarks and history are, whatever tabs are showing.
 */
@Composable
internal fun LibraryRow(
    title: String,
    subtitle: String,
    url: String,
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
    iconUrl: String = url,
    inTile: Boolean = false,
    selected: Boolean? = null,
    onHold: (() -> Unit)? = null,
    trailing: @Composable RowScope.() -> Unit = {},
) = LibraryRowFrame(title, subtitle, onClick, inTile, trailing, selected, onHold, modifier) {
    val icon = rememberFavicon(iconUrl, isPrivate = false)
    if (icon != null) {
        FaviconPlate(
            icon = icon,
            size = MONOGRAM_SIZE,
            shape = FetchTheme.shapes.control,
            ring = FetchTheme.colors.border,
        )
    } else {
        Monogram(webHost(url)?.removePrefix("www.") ?: title)
    }
}

/** A row like [LibraryRow] for something that is not a page, such as a folder, with an [icon] of Fetch's own. */
@Composable
internal fun LibraryIconRow(
    icon: ImageVector,
    title: String,
    subtitle: String,
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
    inTile: Boolean = false,
    selected: Boolean? = null,
    onHold: (() -> Unit)? = null,
    trailing: @Composable RowScope.() -> Unit = {},
) = LibraryRowFrame(title, subtitle, onClick, inTile, trailing, selected, onHold, modifier) {
    Box(
        modifier = Modifier.size(MONOGRAM_SIZE).background(FetchTheme.colors.secondary, FetchTheme.shapes.control),
        contentAlignment = Alignment.Center,
    ) {
        Icon(
            imageVector = icon,
            contentDescription = null,
            tint = FetchTheme.colors.content,
            modifier = Modifier.size(ICON_SIZE),
        )
    }
}

@Composable
private fun LibraryRowFrame(
    title: String,
    subtitle: String,
    onClick: () -> Unit,
    inTile: Boolean,
    trailing: @Composable RowScope.() -> Unit,
    selected: Boolean?,
    onHold: (() -> Unit)?,
    modifier: Modifier = Modifier,
    leading: @Composable () -> Unit,
) {
    val colors = FetchTheme.colors
    val type = FetchTheme.typography
    Row(
        modifier =
            modifier
                .fillMaxWidth()
                .heightIn(min = ROW_HEIGHT)
                .rowTaps(onClick, selected, onHold)
                .padding(
                    start = if (inTile) FetchTheme.spacing.md else FetchTheme.spacing.gutter,
                    end = FetchTheme.spacing.xs,
                ),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        if (onHold == null) leading() else RowChoice(selected, leading)
        Spacer(Modifier.width(FetchTheme.spacing.md))
        Column(
            modifier = Modifier.weight(1f).padding(vertical = FetchTheme.spacing.sm),
            verticalArrangement = Arrangement.spacedBy(FetchTheme.spacing.xxs),
        ) {
            Text(
                text = title,
                style = type.body,
                color = colors.content,
                maxLines = if (inTile) tileTitleLines() else 1,
                overflow = TextOverflow.Ellipsis,
            )
            Text(
                text = subtitle,
                style = type.bodySmall,
                color = colors.contentMuted,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
            )
        }
        trailing()
    }
}

/** A tap on a row, and if it has one a hold. While several rows are being [selected], it is one of their checkboxes. */
@Composable
private fun Modifier.rowTaps(
    onClick: () -> Unit,
    selected: Boolean?,
    onHold: (() -> Unit)?,
): Modifier {
    if (onHold == null) return clickable(onClick = onClick)
    return combinedClickable(
        role = if (selected != null) Role.Checkbox else null,
        onLongClickLabel = stringResource(R.string.tab_select),
        onLongClick = onHold,
        // The hold has a haptic of its own.
        hapticFeedbackEnabled = false,
        onClick = onClick,
    ).semantics { if (selected != null) toggleableState = ToggleableState(selected) }
}

/** A row's own [icon], or while several rows are being [selected], whether it is chosen. */
@Composable
private fun RowChoice(
    selected: Boolean?,
    icon: @Composable () -> Unit,
) {
    val motion = FetchTheme.motion
    val wasSelected = remember { booleanArrayOf(false) }
    if (selected != null) wasSelected[0] = selected
    AnimatedContent(
        targetState = selected != null,
        transitionSpec = {
            val enter = fadeIn(motion.quick())
            val lands = if (motion.reducedMotion) enter else enter + scaleIn(motion.menu(), initialScale = 0.5f)
            lands togetherWith fadeOut(motion.quick())
        },
        modifier = Modifier.size(MONOGRAM_SIZE),
        contentAlignment = Alignment.Center,
        label = "choice",
    ) { isChoice ->
        Box(Modifier.size(MONOGRAM_SIZE), contentAlignment = Alignment.Center) {
            // On its way out it no longer knows, and is not to change.
            if (isChoice) SelectionMark(selected ?: wasSelected[0], isPrivate = false) else icon()
        }
    }
}

@Composable
private fun Monogram(
    name: String,
    modifier: Modifier = Modifier,
) {
    Box(
        modifier =
            modifier
                .size(MONOGRAM_SIZE)
                .background(FetchTheme.colors.accentSubtle, FetchTheme.shapes.control)
                .testTag(LIBRARY_MONOGRAM_TAG),
        contentAlignment = Alignment.Center,
    ) {
        Text(
            text = name.firstOrNull { it.isLetterOrDigit() }?.uppercase() ?: "",
            style = FetchTheme.typography.label,
            color = FetchTheme.colors.accent,
        )
    }
}

/** Names the group of tiles under it, in line with what is on them. */
@Composable
internal fun LibrarySectionHeader(
    text: String,
    modifier: Modifier = Modifier,
    top: Dp = FetchTheme.spacing.lg,
) {
    Text(
        text = text,
        style = FetchTheme.typography.label,
        color = FetchTheme.colors.contentMuted,
        modifier =
            modifier
                .fillMaxWidth()
                .padding(
                    start = FetchTheme.spacing.md,
                    end = FetchTheme.spacing.md,
                    top = top,
                    bottom = FetchTheme.spacing.sm,
                ).semantics { heading() },
    )
}

/** What a sheet shows for want of rows: what is missing, and what would be there or how to find it. */
@Composable
internal fun LibraryEmptyState(
    icon: ImageVector,
    title: String,
    detail: String,
    contentPadding: PaddingValues,
    modifier: Modifier = Modifier,
) {
    val colors = FetchTheme.colors
    val spacing = FetchTheme.spacing
    // Scrolls where large text or a short window leaves it too little room.
    BoxWithConstraints(modifier.fillMaxSize()) {
        Column(
            modifier =
                Modifier
                    .fillMaxWidth()
                    .verticalScroll(rememberScrollState())
                    .heightIn(min = if (constraints.hasBoundedHeight) maxHeight else 0.dp)
                    .padding(contentPadding)
                    .padding(horizontal = spacing.xl, vertical = spacing.lg),
            horizontalAlignment = Alignment.CenterHorizontally,
            verticalArrangement = Arrangement.spacedBy(spacing.xs, Alignment.CenterVertically),
        ) {
            Box(
                modifier =
                    Modifier
                        .padding(bottom = spacing.md)
                        .size(EMPTY_ICON_TILE)
                        .background(colors.accentSubtle, FetchTheme.shapes.pill),
                contentAlignment = Alignment.Center,
            ) {
                Icon(
                    imageVector = icon,
                    contentDescription = null,
                    tint = colors.accent,
                    modifier = Modifier.size(EMPTY_ICON_SIZE),
                )
            }
            Text(
                text = title,
                style = FetchTheme.typography.title,
                color = colors.content,
                textAlign = TextAlign.Center,
            )
            Text(
                text = detail,
                style = FetchTheme.typography.bodySmall,
                color = colors.contentMuted,
                textAlign = TextAlign.Center,
            )
        }
    }
}

/**
 * Runs a sheet's data writes. A write starts on the spot and finishes even if the sheet
 * leaves composition in the same frame as the tap; a failure is logged instead of crashing
 * the app.
 */
@Composable
internal fun rememberLibraryWriter(): (suspend () -> Unit) -> Unit {
    val scope = rememberCoroutineScope()
    return remember(scope) {
        { block ->
            scope.launch(start = CoroutineStart.UNDISPATCHED) {
                withContext(NonCancellable) {
                    try {
                        block()
                    } catch (error: CancellationException) {
                        throw error
                    } catch (error: Exception) {
                        Log.w(LOG_TAG, "Library write failed", error)
                    }
                }
            }
        }
    }
}

/** A URL as people read it: no scheme, `www.` or trailing slash. */
internal fun displayUrl(url: String): String =
    url
        .trim()
        .substringAfter("://")
        .removePrefix("www.")
        .removeSuffix("/")

internal const val LIBRARY_SEARCH_TAG = "library_search"
internal const val LIBRARY_MONOGRAM_TAG = "library_monogram"
private const val LOG_TAG = "FetchLibrary"

private val ICON_SIZE = 22.dp
private val SMALL_ICON_SIZE = 20.dp
private val MONOGRAM_SIZE = 40.dp
private val ROW_HEIGHT = 64.dp
private val EMPTY_ICON_TILE = 72.dp
private val EMPTY_ICON_SIZE = 32.dp
private val HANDLE_WIDTH = 32.dp
private val HANDLE_HEIGHT = 4.dp

/** Quiet, as a hint: Back and a tap outside close the sheet too. */
private const val HANDLE_ALPHA = 0.5f
