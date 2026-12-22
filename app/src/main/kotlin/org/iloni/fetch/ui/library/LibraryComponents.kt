package org.iloni.fetch.ui.library

import android.util.Log
import androidx.annotation.DrawableRes
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ColumnScope
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.RowScope
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.text.BasicTextField
import androidx.compose.foundation.text.KeyboardActions
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.platform.LocalFocusManager
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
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
import org.iloni.fetch.ui.bar.webHost
import org.iloni.fetch.ui.rememberFavicon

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
                .fetchGlassThick(FetchTheme.glass, FetchTheme.shapes.sheet)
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

@Composable
internal fun LibraryHeader(
    title: String,
    modifier: Modifier = Modifier,
    action: @Composable RowScope.() -> Unit,
) {
    Row(
        modifier =
            modifier
                .fillMaxWidth()
                .heightIn(min = FetchTheme.spacing.touchTarget)
                .padding(start = FetchTheme.spacing.gutter, end = FetchTheme.spacing.xs),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Text(
            text = title,
            style = FetchTheme.typography.title,
            color = FetchTheme.colors.content,
            modifier = Modifier.weight(1f).semantics { heading() },
        )
        action()
    }
}

/** A 48 dp icon button in the library's restrained style. */
@Composable
internal fun LibraryIconButton(
    @DrawableRes icon: Int,
    contentDescription: String,
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
    tint: Color = FetchTheme.colors.content,
) {
    // Material's IconButton draws 40 dp; the library's controls are full 48 dp targets.
    IconButton(onClick = onClick, modifier = modifier.size(FetchTheme.spacing.touchTarget)) {
        Icon(
            painter = painterResource(icon),
            contentDescription = contentDescription,
            tint = tint,
            modifier = Modifier.size(ICON_SIZE),
        )
    }
}

@Composable
internal fun LibrarySearchField(
    query: String,
    onQueryChange: (String) -> Unit,
    modifier: Modifier = Modifier,
) {
    SearchField(
        query = query,
        onQueryChange = onQueryChange,
        hint = stringResource(R.string.library_search_hint),
        modifier =
            modifier
                .fillMaxWidth()
                .padding(horizontal = FetchTheme.spacing.gutter)
                .background(FetchTheme.colors.secondary, FetchTheme.shapes.control),
    )
}

/** A search field without a surface of its own: [modifier] gives it one. */
@Composable
internal fun SearchField(
    query: String,
    onQueryChange: (String) -> Unit,
    hint: String,
    modifier: Modifier = Modifier,
) {
    val colors = FetchTheme.colors
    val type = FetchTheme.typography
    val focusManager = LocalFocusManager.current
    BasicTextField(
        value = query,
        onValueChange = onQueryChange,
        singleLine = true,
        textStyle = type.body.copy(color = colors.content),
        cursorBrush = SolidColor(colors.accent),
        keyboardOptions = KeyboardOptions(imeAction = ImeAction.Search),
        keyboardActions = KeyboardActions(onSearch = { focusManager.clearFocus() }),
        modifier = modifier.testTag(LIBRARY_SEARCH_TAG),
        decorationBox = { field ->
            Row(
                modifier =
                    Modifier
                        .heightIn(min = FetchTheme.spacing.touchTarget)
                        .padding(start = FetchTheme.spacing.md),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Icon(
                    painter = painterResource(R.drawable.ic_library_search),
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
                        icon = R.drawable.ic_library_close,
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
 * The icon is [iconUrl]'s, should it be kept under another address. The icons are regular browsing's, as bookmarks and history are, whatever tabs are showing.
 */
@Composable
internal fun LibraryRow(
    title: String,
    subtitle: String,
    url: String,
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
    iconUrl: String = url,
    trailing: @Composable RowScope.() -> Unit = {},
) {
    val colors = FetchTheme.colors
    val type = FetchTheme.typography
    Row(
        modifier =
            modifier
                .fillMaxWidth()
                .heightIn(min = ROW_HEIGHT)
                .clickable(onClick = onClick)
                .padding(start = FetchTheme.spacing.gutter, end = FetchTheme.spacing.xs),
        verticalAlignment = Alignment.CenterVertically,
    ) {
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
        Spacer(Modifier.width(FetchTheme.spacing.md))
        Column(
            modifier = Modifier.weight(1f).padding(vertical = FetchTheme.spacing.sm),
            verticalArrangement = Arrangement.spacedBy(FetchTheme.spacing.xxs),
        ) {
            Text(
                text = title,
                style = type.body,
                color = colors.content,
                maxLines = 1,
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

@Composable
internal fun LibrarySectionHeader(
    text: String,
    modifier: Modifier = Modifier,
) {
    Text(
        text = text,
        style = FetchTheme.typography.label,
        color = FetchTheme.colors.contentMuted,
        modifier =
            modifier
                .fillMaxWidth()
                .padding(
                    start = FetchTheme.spacing.gutter,
                    end = FetchTheme.spacing.gutter,
                    top = FetchTheme.spacing.lg,
                    bottom = FetchTheme.spacing.xs,
                ).semantics { heading() },
    )
}

@Composable
internal fun LibraryEmptyState(
    text: String,
    modifier: Modifier = Modifier,
) {
    Text(
        text = text,
        style = FetchTheme.typography.body,
        color = FetchTheme.colors.contentMuted,
        textAlign = TextAlign.Center,
        modifier = modifier.fillMaxWidth().padding(FetchTheme.spacing.xxl),
    )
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
private val HANDLE_WIDTH = 32.dp
private val HANDLE_HEIGHT = 4.dp

/** Quiet, as a hint: Back and a tap outside close the sheet too. */
private const val HANDLE_ALPHA = 0.5f
