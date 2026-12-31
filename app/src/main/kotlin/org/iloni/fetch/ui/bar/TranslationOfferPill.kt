package org.iloni.fetch.ui.bar

import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.EnterExitState
import androidx.compose.animation.EnterTransition
import androidx.compose.animation.ExitTransition
import androidx.compose.animation.core.animateDpAsState
import androidx.compose.animation.core.animateFloat
import androidx.compose.animation.expandHorizontally
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.shrinkHorizontally
import androidx.compose.foundation.LocalIndication
import androidx.compose.foundation.combinedClickable
import androidx.compose.foundation.indication
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.widthIn
import androidx.compose.material3.Icon
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.Immutable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.layout.boundsInRoot
import androidx.compose.ui.layout.onGloballyPositioned
import androidx.compose.ui.platform.LocalConfiguration
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.LiveRegionMode
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.customActions
import androidx.compose.ui.semantics.liveRegion
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.rememberTextMeasurer
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.IntOffset
import androidx.compose.ui.unit.dp
import org.iloni.fetch.R
import org.iloni.fetch.core.design.FetchMotion
import org.iloni.fetch.core.design.FetchTheme
import org.iloni.fetch.core.design.fetchGlass
import org.iloni.fetch.core.design.fetchGlassFade
import org.iloni.fetch.core.engine.languageName
import org.iloni.fetch.ui.icons.FetchIcons
import kotlin.math.roundToInt

/**
 * The offer to translate a page from its [language], a BCP 47 tag, or the way back once it [isTranslated], where Google's copy of
 * a page has no language to say.
 */
@Immutable
data class TranslationOfferChrome(
    val language: String? = null,
    /** The page is shown translated: the pill is the icon alone, in the accent. */
    val isTranslated: Boolean = false,
    /** The offer has been made in words: the icon is enough. */
    val isSmall: Boolean = false,
    val onTranslate: () -> Unit = {},
    val onDismiss: () -> Unit = {},
    /** What holding the pill does. */
    val hold: GestureAction? = null,
    /** What assistive technology is offered beside the tap, before sending it away. */
    val moreActions: List<GestureAction> = emptyList(),
) {
    val isThere: Boolean get() = language != null || isTranslated

    val isIconOnly: Boolean get() = isTranslated || isSmall

    fun hidden(): TranslationOfferChrome = copy(language = null, isTranslated = false)
}

/**
 * [TranslationOfferChrome] on a glass pill in the row over the bar (spec: Page translation), in its [place]: the icon, and what
 * a tap does where there is room to say it. Held, it does its [TranslationOfferChrome.hold], and a swipe to a side sends it away.
 * It rises out of the bar and sinks back into it, no more in sight than it has [room] for, from 0 to 1, while a pill beside it
 * moves over. [onPlace] is told where its glass is.
 */
@Composable
internal fun TranslationOfferPill(
    offer: TranslationOfferChrome,
    place: ParkedPlace,
    room: () -> Float,
    onPlace: (Rect) -> Unit,
    modifier: Modifier = Modifier,
) {
    val motion = FetchTheme.motion
    val spacing = FetchTheme.spacing
    val isShown = offer.isThere
    AnimatedVisibility(
        visible = isShown,
        modifier = modifier,
        enter = EnterTransition.None,
        exit = ExitTransition.None,
    ) {
        // What it said, for its way out.
        val last = rememberLast(offer.takeIf { isShown }) ?: return@AnimatedVisibility
        val away =
            transition.animateFloat({ motion.bar(FetchMotion.FRACTION_THRESHOLD) }, label = "offer") { state ->
                if (state == EnterExitState.Visible) 0f else 1f
            }
        val sweep = rememberPillSweep(offer.onDismiss)
        LaunchedEffect(isShown) { if (isShown) sweep.reset() }
        val name =
            last.language?.let {
                stringResource(
                    if (last.isTranslated) R.string.translate_shown else R.string.translate_offer,
                    languageName(it, LocalConfiguration.current.locales[0]),
                )
            } ?: stringResource(R.string.translate_shown_google)
        val dismiss =
            GestureAction(
                stringResource(
                    if (last.isTranslated) R.string.translate_shown_dismiss else R.string.translate_offer_dismiss,
                ),
                offer.onDismiss,
            )
        val opens = stringResource(R.string.translate_shown_open).takeIf { last.isTranslated }
        val actions = (offer.moreActions + dismiss).mapNotNull { it.accessibilityAction() }
        val press = remember { MutableInteractionSource() }
        Box(
            Modifier
                .graphicsLayer {
                    translationX = sweep.aside(size.width, away.value, motion.reducedMotion)
                    translationY =
                        if (motion.reducedMotion || sweep.swept != 0f) 0f else away.value * spacing.touchTarget.toPx()
                }.then(
                    if (isShown) {
                        Modifier
                            .then(sweep.modifier)
                            .combinedClickable(
                                interactionSource = press,
                                indication = null,
                                role = Role.Button,
                                onClickLabel = opens,
                                onLongClickLabel = offer.hold?.label,
                                onLongClick = offer.hold?.onPerform,
                                onClick = offer.onTranslate,
                            ).semantics(mergeDescendants = true) {
                                contentDescription = name
                                // Not said again on every page of a site.
                                if (!last.isSmall) liveRegion = LiveRegionMode.Polite
                                customActions = actions
                            }.testTag(OFFER_PILL_TAG)
                    } else {
                        Modifier.clearAndSetSemantics {}
                    },
                ).height(spacing.touchTarget)
                .widthIn(min = spacing.touchTarget),
            contentAlignment =
                remember(place) {
                    Alignment { size, space, _ ->
                        val x = (space.width - size.width) * place.glassAt()
                        IntOffset(x.roundToInt(), space.height - size.height)
                    }
                },
        ) {
            OfferGlass(
                place,
                last,
                Modifier
                    .onGloballyPositioned { if (isShown) onPlace(it.boundsInRoot()) }
                    .fetchGlassFade { minOf(1f - away.value, room()).coerceIn(0f, 1f) * sweep.sight() }
                    .fetchGlass(FetchTheme.glass, FetchTheme.shapes.pill)
                    .clip(FetchTheme.shapes.pill)
                    .indication(press, LocalIndication.current),
            )
        }
    }
}

/** What is on the glass: the icon, and beside it what a tap does. */
@Composable
private fun OfferGlass(
    place: ParkedPlace,
    offer: TranslationOfferChrome,
    modifier: Modifier = Modifier,
) {
    val motion = FetchTheme.motion
    val spacing = FetchTheme.spacing
    val isNamed = !place.iconOnly && !place.isMini && !offer.isIconOnly
    val height by animateDpAsState(
        if (place.isMini) MINI_PILL_HEIGHT else spacing.touchTarget,
        motion.quick(),
        "offerHeight",
    )
    val inset = (height - ICON) / 2
    val apart by animateDpAsState(if (isNamed) spacing.sm else inset, motion.quick(), "offerApart")
    Row(
        modifier.height(height).widthIn(min = height, max = place.maxWidth),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Icon(
            FetchIcons.Translate,
            contentDescription = null,
            Modifier.padding(start = inset, end = apart).size(ICON),
            // As the bar's own buttons have it: in the accent while it is on.
            tint = if (offer.isTranslated) FetchTheme.colors.accent else FetchTheme.colors.content,
        )
        AnimatedVisibility(
            visible = isNamed,
            modifier = Modifier.weight(1f, fill = false),
            enter = fadeIn(motion.quick()) + expandHorizontally(motion.pane(), Alignment.Start),
            exit = fadeOut(motion.quick()) + shrinkHorizontally(motion.quick(), Alignment.Start),
        ) {
            Text(
                text = stringResource(R.string.translate_short),
                style = FetchTheme.typography.label,
                color = FetchTheme.colors.content,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
                modifier = Modifier.padding(end = spacing.lg).testTag(OFFER_NAME_TAG),
            )
        }
    }
}

/** How wide the pill is over the full bar with what it says, in the user's font size. */
@Composable
internal fun translationOfferWidth(): Dp {
    val spacing = FetchTheme.spacing
    val text =
        rememberTextMeasurer().measure(
            stringResource(R.string.translate_short),
            FetchTheme.typography.label,
            maxLines = 1,
        )
    val said = with(LocalDensity.current) { text.size.width.toDp() }
    // A pixel more than it takes, so that no rounding cuts it.
    return (spacing.touchTarget + ICON) / 2 + spacing.sm + said + spacing.lg + 1.dp
}

private val ICON = 20.dp

const val OFFER_PILL_TAG = "bar_translate_offer"
const val OFFER_NAME_TAG = "bar_translate_offer_name"
