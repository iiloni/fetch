package org.iloni.fetch.ui.settings

import androidx.compose.animation.AnimatedContent
import androidx.compose.animation.SizeTransform
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.togetherWith
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.consumeWindowInsets
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.safeDrawing
import androidx.compose.foundation.layout.width
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.focus.focusProperties
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalWindowInfo
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.testTag
import androidx.compose.ui.text.input.TextFieldValue
import androidx.compose.ui.unit.Density
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import dev.chrisbanes.haze.rememberHazeState
import org.iloni.fetch.R
import org.iloni.fetch.core.data.settings.BarAction
import org.iloni.fetch.core.data.settings.BarButtons
import org.iloni.fetch.core.data.settings.BarForm
import org.iloni.fetch.core.data.settings.BrowserSettings
import org.iloni.fetch.core.design.FetchTheme
import org.iloni.fetch.core.design.LocalFetchGlassState
import org.iloni.fetch.core.design.fetchGlassSource
import org.iloni.fetch.tier.LayoutTier
import org.iloni.fetch.ui.actions.BrowserAction
import org.iloni.fetch.ui.actions.icon
import org.iloni.fetch.ui.actions.title
import org.iloni.fetch.ui.bar.AddressLabel
import org.iloni.fetch.ui.bar.BarActions
import org.iloni.fetch.ui.bar.BarMode
import org.iloni.fetch.ui.bar.BrowserBar
import org.iloni.fetch.ui.bar.NavigationChrome
import org.iloni.fetch.ui.bar.PageChrome
import org.iloni.fetch.ui.bar.PageSecurity
import org.iloni.fetch.ui.bar.TabStripItem
import org.iloni.fetch.ui.bar.barForm

/**
 * The browser's own bar in [tier], over a sketch of a page, as [settings] and the [buttons] being
 * arranged make it. It is laid out at the [width] of a window of that tier and drawn smaller to fit, so what
 * has no room there has none here. It is only looked at: it takes no touches, focus or accessibility of its own.
 */
@Composable
internal fun BarPreview(
    tier: LayoutTier,
    settings: BrowserSettings,
    buttons: BarButtons,
    width: Dp,
    modifier: Modifier = Modifier,
) {
    val label = stringResource(R.string.bar_editor_preview)
    val motion = FetchTheme.motion
    val shape = FetchTheme.shapes.card
    val density = LocalDensity.current
    BoxWithConstraints(
        modifier =
            modifier
                .fillMaxWidth()
                .clearAndSetSemantics {
                    contentDescription = label
                    testTag = BAR_EDITOR_PREVIEW_TAG
                },
        contentAlignment = Alignment.TopCenter,
    ) {
        val room = maxWidth
        AnimatedContent(
            targetState = tier,
            transitionSpec = {
                (fadeIn(motion.quick()) togetherWith fadeOut(motion.quick()))
                    .using(SizeTransform(clip = false) { _, _ -> motion.bar() })
            },
            contentAlignment = Alignment.BottomCenter,
            label = "previewTier",
        ) { shown ->
            val expanded = shown == LayoutTier.Expanded
            // The one on its way out keeps its own.
            val wide = remember { mutableStateOf(width) }
            if (shown == tier) wide.value = width
            val scale = (room / wide.value).coerceAtMost(1f)
            CompositionLocalProvider(
                LocalDensity provides Density(density.density * scale, density.fontScale),
                LocalFetchGlassState provides rememberHazeState(),
            ) {
                Box(
                    Modifier
                        .width(wide.value)
                        .height(if (expanded) UNFOLDED_HEIGHT else PHONE_HEIGHT)
                        .clip(shape)
                        .border(1.dp / scale, FetchTheme.colors.border, shape)
                        .consumeWindowInsets(WindowInsets.safeDrawing)
                        .focusProperties { onEnter = { cancelFocusChange() } },
                ) {
                    PageSketch(Modifier.fillMaxSize().fetchGlassSource(FetchTheme.glass))
                    SampleBar(shown, settings, buttons, Modifier.align(Alignment.BottomCenter))
                    // Over all of it, so that nothing under it is touched; the page still scrolls.
                    Box(
                        Modifier.fillMaxSize().pointerInput(Unit) {
                            awaitPointerEventScope { while (true) awaitPointerEvent() }
                        },
                    )
                }
            }
        }
    }
}

/**
 * The width a bar of this [form] is previewed at in [tier]: the window's if it is of that tier, or else a usual one.
 * A phone's two rows are never seen on its side, so there it is the width of the phone upright.
 */
@Composable
internal fun barPreviewWidth(
    tier: LayoutTier,
    form: BarForm,
    isWindowTier: Boolean,
): Dp {
    val size = LocalWindowInfo.current.containerSize
    val window =
        with(LocalDensity.current) {
            (if (form == BarForm.PhoneCard) minOf(size.width, size.height) else size.width).toDp()
        }
    return when {
        isWindowTier && window > 0.dp -> window
        tier == LayoutTier.Expanded -> UNFOLDED_WIDTH
        else -> PHONE_WIDTH
    }
}

@Composable
private fun SampleBar(
    tier: LayoutTier,
    settings: BrowserSettings,
    buttons: BarButtons,
    modifier: Modifier = Modifier,
) {
    val titles =
        listOf(
            stringResource(R.string.bar_editor_sample_one),
            stringResource(R.string.bar_editor_sample_two),
            stringResource(R.string.bar_editor_sample_three),
        )
    BrowserBar(
        tier = tier,
        mode = BarMode.Browsing,
        strategy = settings.collapseStrategy,
        side = settings.urlPillSide,
        form = settings.barForm(tier),
        page =
            PageChrome(
                label = AddressLabel.Host(SAMPLE_HOST),
                security = PageSecurity.Secure,
                tabTitle = titles[1],
            ),
        editor = TextFieldValue(),
        actions = remember { BarActions() },
        tabCount = SAMPLE_TAB_COUNT,
        tabs =
            titles.mapIndexed { index, title ->
                TabStripItem("sample$index", title, isActive = index == 1, host = title)
            },
        navigation = NavigationChrome(shown = true, canGoBack = true),
        pinned = buttons,
        pageActions =
            BarAction.entries.associateWith { action ->
                BrowserAction(
                    id = action,
                    label = stringResource(action.title),
                    icon = action.icon,
                    onClick = {},
                    enabled = action != BarAction.Forward,
                )
            },
        modifier = modifier,
    )
}

/** Something for the glass to stand over: a heading, a picture and some lines of text. */
@Composable
private fun PageSketch(modifier: Modifier = Modifier) {
    val colors = FetchTheme.colors
    val spacing = FetchTheme.spacing
    val shape = FetchTheme.shapes.control
    Column(
        modifier.background(colors.background).padding(spacing.xl),
        verticalArrangement = Arrangement.spacedBy(spacing.md),
    ) {
        Box(
            Modifier
                .fillMaxWidth(0.55f)
                .height(spacing.xl)
                .clip(shape)
                .background(colors.border),
        )
        Box(
            Modifier
                .fillMaxWidth()
                .height(88.dp)
                .clip(shape)
                .background(colors.accentSubtle),
        )
        for (width in listOf(1f, 0.92f, 0.97f, 0.6f, 0.95f, 0.88f, 1f)) {
            Box(
                Modifier
                    .fillMaxWidth(width)
                    .height(spacing.md)
                    .clip(shape)
                    .background(colors.secondary),
            )
        }
    }
}

/** As many as [SampleBar] has titles for. */
internal const val SAMPLE_TAB_COUNT = 3

/** A site that is nobody's (RFC 2606). */
private const val SAMPLE_HOST = "example.com"

private val PHONE_WIDTH = 411.dp
private val PHONE_HEIGHT = 224.dp
private val UNFOLDED_WIDTH = 841.dp
private val UNFOLDED_HEIGHT = 320.dp
