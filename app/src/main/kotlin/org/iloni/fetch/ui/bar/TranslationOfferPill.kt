package org.iloni.fetch.ui.bar

import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.EnterExitState
import androidx.compose.animation.EnterTransition
import androidx.compose.animation.ExitTransition
import androidx.compose.animation.core.animateDpAsState
import androidx.compose.animation.core.animateFloat
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.material3.Icon
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.Immutable
import androidx.compose.runtime.getValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.BiasAbsoluteAlignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.graphics.vector.ImageVector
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
import androidx.compose.ui.semantics.liveRegion
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.rememberTextMeasurer
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import org.iloni.fetch.R
import org.iloni.fetch.browser.ScreenSide
import org.iloni.fetch.core.design.FetchMotion
import org.iloni.fetch.core.design.FetchTheme
import org.iloni.fetch.core.design.animateFractionAsState
import org.iloni.fetch.core.design.fetchGlass
import org.iloni.fetch.core.design.fetchGlassFade
import org.iloni.fetch.core.engine.languageName
import org.iloni.fetch.ui.icons.FetchIcons

/** The offer to translate a page from its [language], a BCP 47 tag; without one there is none. */
@Immutable
data class TranslationOfferChrome(
    val language: String? = null,
    val onTranslate: () -> Unit = {},
    /** Opens what else there is to say to it. */
    val onMore: () -> Unit = {},
    val onDismiss: () -> Unit = {},
    /** The side of the page's pane, of two beside each other; null for the middle. */
    val side: ScreenSide? = null,
)

/**
 * [TranslationOfferChrome] on a small glass pill, [lift] above the foot of what holds it: what a tap does, a button for more
 * and one to send it away. It rises into its place and sinks out of it, or only fades with reduced motion, and takes no taps on
 * its way out. [bias] is where it is across its room, from -1 at the left to 1 at the right. [pulled] is how far a drag has the bar's pill, which it goes along with, and [onPlace] is told where it is.
 */
@Composable
internal fun TranslationOfferPill(
    offer: TranslationOfferChrome,
    lift: Dp,
    bias: Float,
    pulled: () -> Float,
    onPlace: (Rect) -> Unit,
    modifier: Modifier = Modifier,
) {
    val motion = FetchTheme.motion
    val spacing = FetchTheme.spacing
    val isShown = offer.language != null
    AnimatedVisibility(
        visible = isShown,
        modifier = modifier,
        enter = EnterTransition.None,
        exit = ExitTransition.None,
    ) {
        // What it said and where, for its way out.
        val (language, height, across) =
            rememberLast(offer.language?.let { Triple(it, lift, bias) })
                ?: return@AnimatedVisibility
        val away =
            transition.animateFloat({ motion.bar(FetchMotion.FRACTION_THRESHOLD) }, label = "offer") { state ->
                if (state == EnterExitState.Visible) 0f else 1f
            }
        val bottom by animateDpAsState(height, motion.bar(), label = "offerLift")
        val place by animateFractionAsState(across, motion.bar, label = "offerPlace")
        val name =
            stringResource(R.string.translate_offer, languageName(language, LocalConfiguration.current.locales[0]))
        val shape = FetchTheme.shapes.pill
        Box(Modifier.fillMaxWidth(), contentAlignment = BiasAbsoluteAlignment(place, 1f)) {
            Row(
                modifier =
                    Modifier
                        .padding(bottom = bottom.coerceAtLeast(0.dp))
                        .graphicsLayer {
                            val sunk = if (motion.reducedMotion) 0f else away.value * spacing.touchTarget.toPx() / 2
                            translationY = sunk + pulled()
                        }.onGloballyPositioned { if (isShown) onPlace(it.boundsInRoot()) }
                        .fetchGlassFade { (1f - away.value).coerceIn(0f, 1f) }
                        .fetchGlass(FetchTheme.glass, shape)
                        .clip(shape)
                        .height(spacing.touchTarget)
                        .then(if (isShown) Modifier.testTag(OFFER_PILL_TAG) else Modifier.clearAndSetSemantics {}),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Row(
                    modifier =
                        Modifier
                            .weight(1f, fill = false)
                            .fillMaxHeight()
                            .clickable(enabled = isShown, role = Role.Button, onClick = offer.onTranslate)
                            .semantics {
                                liveRegion = LiveRegionMode.Polite
                                contentDescription = name
                            }.padding(start = spacing.lg, end = spacing.xs)
                            .testTag(OFFER_TRANSLATE_TAG),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(spacing.sm),
                ) {
                    Icon(FetchIcons.Translate, null, Modifier.size(ICON), tint = FetchTheme.colors.accent)
                    Text(
                        text = stringResource(R.string.translate_short),
                        style = FetchTheme.typography.label,
                        color = FetchTheme.colors.content,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                    )
                }
                OfferButton(FetchIcons.More, R.string.translate_offer_more, isShown, offer.onMore, OFFER_MORE_TAG)
                OfferButton(
                    FetchIcons.Close,
                    R.string.translate_offer_dismiss,
                    isShown,
                    offer.onDismiss,
                    OFFER_DISMISS_TAG,
                )
            }
        }
    }
}

/** How wide the pill is with all that it says, in the user's font size. */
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
    return spacing.lg + ICON + spacing.sm + said + spacing.xs + spacing.touchTarget * 2
}

@Composable
private fun OfferButton(
    icon: ImageVector,
    label: Int,
    enabled: Boolean,
    onClick: () -> Unit,
    tag: String,
) {
    val name = stringResource(label)
    Box(
        Modifier
            .size(FetchTheme.spacing.touchTarget)
            .clickable(enabled = enabled, role = Role.Button, onClick = onClick)
            .semantics { contentDescription = name }
            .testTag(tag),
        contentAlignment = Alignment.Center,
    ) { Icon(icon, null, Modifier.size(ICON), tint = FetchTheme.colors.content) }
}

private val ICON = 20.dp

/** With less room than this there is none for its two buttons and enough of what it says. */
internal val OFFER_LEAST = 200.dp

/** In a lower window than this a second row over the bar would take too much of the page. */
internal val OFFER_ABOVE_FROM = 440.dp

const val OFFER_PILL_TAG = "bar_translate_offer"
const val OFFER_TRANSLATE_TAG = "bar_translate_offer_translate"
const val OFFER_MORE_TAG = "bar_translate_offer_more"
const val OFFER_DISMISS_TAG = "bar_translate_offer_dismiss"
