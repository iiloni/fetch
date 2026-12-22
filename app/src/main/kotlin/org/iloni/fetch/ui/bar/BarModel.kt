package org.iloni.fetch.ui.bar

import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import org.iloni.fetch.core.data.settings.BarForm
import org.iloni.fetch.core.data.settings.CollapseStrategy
import org.iloni.fetch.core.data.settings.ExpandedBarStyle
import org.iloni.fetch.core.data.settings.UrlPillSide
import org.iloni.fetch.core.design.FetchSpacing
import org.iloni.fetch.tier.LayoutTier
import java.net.URLDecoder
import kotlin.math.abs

/** The bar's states (spec: The bar). */
enum class BarMode { Browsing, Collapsed, Editing, FindInPage }

/**
 * The bar's state from what the chrome is doing: editing the address wins over finding in the
 * page, and both over scroll collapse, so a page scrolling to a match never shrinks the bar.
 */
fun barMode(
    editing: Boolean,
    finding: Boolean,
    collapsed: Boolean,
): BarMode =
    when {
        editing -> BarMode.Editing
        finding -> BarMode.FindInPage
        collapsed -> BarMode.Collapsed
        else -> BarMode.Browsing
    }

/** When the bar collapses and comes back, in engine scroll pixels. */
data class ScrollCollapsePolicy(
    /** Downward scrolling, in one go, that collapses the bar. */
    val collapseAfter: Int = 48,
    /** Upward scrolling, in one go, that brings it back: less, so it is quick to recall. */
    val expandAfter: Int = 24,
    /** Near the top of the page the bar is always shown. */
    val topZone: Int = 16,
    /**
     * A change this large in one report is the page jumping (an anchor link, a restored
     * position), not the user scrolling, and leaves the bar as it is.
     */
    val jump: Int = 2_000,
    /**
     * Whether scrolling back up brings a collapsed bar back. Without it only a tap, the top of
     * the page or the page's own request does.
     */
    val expandOnScrollUp: Boolean = true,
    /** Whether a collapsed bar leaves something to tap. */
    val leavesHandle: Boolean = true,
) {
    companion object {
        /**
         * The policy for the user's settings: [expandOnlyOnTap] stops an upward scroll from
         * bringing the bar back, except under [CollapseStrategy.Hide], which leaves nothing to tap.
         */
        fun of(
            strategy: CollapseStrategy,
            expandOnlyOnTap: Boolean,
        ): ScrollCollapsePolicy =
            ScrollCollapsePolicy(
                expandOnScrollUp =
                    !expandOnlyOnTap || strategy == CollapseStrategy.Hide,
                leavesHandle = strategy != CollapseStrategy.Hide,
            )
    }
}

/**
 * Scroll collapse as a pure state machine (spec: Scroll collapse): it counts how far the page
 * scrolled toward the other state and flips once past that state's threshold; scrolling the
 * other way starts the count over. Positions arrive conflated, which is safe because only
 * the distance between them matters. With [ScrollCollapsePolicy.expandOnScrollUp] off, scrolling
 * up never counts toward expanding: only the top of the page or [expanded] brings the bar back.
 */
data class ScrollCollapse(
    val collapsed: Boolean = false,
    val scrollY: Int = 0,
    /** Distance scrolled toward the other state since the count last started over. */
    val travel: Int = 0,
) {
    fun scrolledTo(
        newScrollY: Int,
        policy: ScrollCollapsePolicy = ScrollCollapsePolicy(),
    ): ScrollCollapse {
        val delta = newScrollY - scrollY
        val towardOtherState = if (collapsed) delta < 0 && policy.expandOnScrollUp else delta > 0
        return when {
            // Already there, as in the split view's other pane: only scrolling up to the top counts.
            collapsed && newScrollY <= policy.topZone && delta >= 0 -> {
                copy(scrollY = newScrollY, travel = 0)
            }

            newScrollY <= policy.topZone -> {
                ScrollCollapse(collapsed = false, scrollY = newScrollY)
            }

            delta == 0 -> {
                this
            }

            abs(delta) >= policy.jump || !towardOtherState -> {
                copy(scrollY = newScrollY, travel = 0)
            }

            else -> {
                val travelled = travel + abs(delta)
                val threshold = if (collapsed) policy.expandAfter else policy.collapseAfter
                if (travelled >= threshold) {
                    ScrollCollapse(collapsed = !collapsed, scrollY = newScrollY)
                } else {
                    copy(scrollY = newScrollY, travel = travelled)
                }
            }
        }
    }

    /**
     * The focus moved to another page already on screen, at [newScrollY]: the bar stays as it is, and
     * counting starts over there. A hidden bar comes back over the top of a page, which may have
     * nowhere to scroll to bring it back.
     */
    fun movedTo(
        newScrollY: Int,
        policy: ScrollCollapsePolicy = ScrollCollapsePolicy(),
    ): ScrollCollapse =
        ScrollCollapse(
            collapsed = collapsed && (policy.leavesHandle || newScrollY > policy.topZone),
            scrollY = newScrollY,
        )

    /** Shown again by a tap, a new page or the page's request; the scroll position is kept. */
    fun expanded(): ScrollCollapse = copy(collapsed = false, travel = 0)
}

/** What the pill shows for the page it is over. */
sealed interface AddressLabel {
    /** Nothing loaded: the placeholder. */
    data object Empty : AddressLabel

    /** A web page: its host, without `www.`. */
    data class Host(
        val host: String,
    ) : AddressLabel {
        /** The end of [host] that names who owns the site, kept whole however short the pill. */
        val site: String get() = siteOf(host)
    }

    /** A results page of the search engine: the query. */
    data class Search(
        val query: String,
    ) : AddressLabel

    /** Anything else (`about:` pages): the address as is. */
    data class Raw(
        val text: String,
    ) : AddressLabel
}

/**
 * The end of [host] that names who owns it: roughly the registrable domain (`wikipedia.org`
 * for `en.wikipedia.org`, `bbc.co.uk` for `news.bbc.co.uk`) without a public suffix list. It
 * errs long, never short: a two-letter country code takes a third label whenever the one
 * before it could be a second-level suffix (three letters or fewer). An IP address or a host
 * of two labels or fewer is all site.
 */
internal fun siteOf(host: String): String {
    val bare = host.removeSuffix(".")
    val labels = bare.split('.')
    val numeric = labels.all { label -> label.isNotEmpty() && label.all(Char::isDigit) }
    if (bare.startsWith('[') || numeric || labels.size <= 2) return host
    val countryCode = labels.last().length == 2 && labels[labels.size - 2].length <= 3
    val kept = if (countryCode) 3 else 2
    return labels.takeLast(kept).joinToString(".") + host.substring(bare.length)
}

/**
 * The label for [url]. Hosts are shown as the engine reports them: an internationalized host
 * stays in punycode, so a look-alike domain cannot pass for another.
 */
fun addressLabel(
    url: String,
    searchTemplate: String,
): AddressLabel {
    if (url.isBlank() || url == "about:blank") return AddressLabel.Empty
    searchQuery(url, searchTemplate)?.let { return AddressLabel.Search(it) }
    return webHost(url)?.let { AddressLabel.Host(it.removePrefix("www.")) } ?: AddressLabel.Raw(url)
}

/**
 * The host of an `http` or `https` [url], lower-cased, without credentials or port. Read by
 * hand rather than with `java.net.URI`, which rejects characters Gecko leaves unescaped
 * (`|`, `^`, `{`) and would leave the whole address, credentials included, to be shown.
 */
internal fun webHost(url: String): String? {
    val schemeEnd = url.indexOf("://")
    if (schemeEnd < 0) return null
    val scheme = url.substring(0, schemeEnd).lowercase()
    if (scheme != "http" && scheme != "https") return null
    val authority =
        url
            .substring(schemeEnd + 3)
            .substringBefore('/')
            .substringBefore('?')
            .substringBefore('#')
    // `user:password@` before the host lets one site pose as another; it is never shown.
    val hostAndPort = authority.substringAfterLast('@')
    val host =
        if (hostAndPort.startsWith('[')) {
            hostAndPort.substringBefore(']') + "]"
        } else {
            hostAndPort.substringBefore(':')
        }
    return host.lowercase().takeIf { it.isNotEmpty() }
}

private fun searchQuery(
    url: String,
    template: String,
): String? {
    val prefix = template.substringBefore("%s")
    if (!url.startsWith(prefix, ignoreCase = true)) return null
    val encoded = url.substring(prefix.length).substringBefore('&').substringBefore('#')
    if (encoded.isEmpty()) return null
    return try {
        URLDecoder.decode(encoded, "UTF-8").takeIf { it.isNotBlank() }
    } catch (_: IllegalArgumentException) {
        null
    }
}

/** The form the full bar has in [tier], laid out in [style] where it is Expanded. */
fun barForm(
    tier: LayoutTier,
    style: ExpandedBarStyle,
): BarForm =
    when {
        tier != LayoutTier.Expanded -> BarForm.Pill
        style == ExpandedBarStyle.TwoRows -> BarForm.TwoRows
        else -> BarForm.OneRow
    }

/** How tall the full bar of this [form] is: a pill, or the tab strip's row on top of the address row. */
fun FetchSpacing.barHeight(form: BarForm): Dp =
    if (form == BarForm.TwoRows) pillHeight + touchTarget + pillInset else pillHeight

/**
 * How many buttons fit on a bar of this form [width] wide beside its own controls, leaving the address
 * enough room to be read: at most its [BarForm.capacity].
 */
internal fun BarForm.buttonsThatFit(width: Dp): Int {
    val room = width - PILL_INSETS - BUTTON * controls - addressMin
    return (room / BUTTON).toInt().coerceIn(0, capacity)
}

/** What always stands at the bar's end: the menu, and on a phone's pill the tab count. */
private val BarForm.controls: Int get() = if (this == BarForm.Pill) 2 else 1

/** The lock and about ten characters of host, or more where there is plenty of room. */
private val BarForm.addressMin: Dp get() = if (this == BarForm.TwoRows) 200.dp else 112.dp

private val PILL_INSETS = 8.dp
private val BUTTON = 48.dp

/** Where the pill sits and whether it is on screen, for each tier, state and setting. */
data class PillPlacement(
    /** Horizontal position from -1 (left edge) to 1 (right edge); physical, not mirrored for RTL. */
    val bias: Float,
    /** The full pill, or the host-only mini-pill. */
    val mini: Boolean,
    /** Slid off the bottom of the screen. */
    val hidden: Boolean,
)

fun pillPlacement(
    tier: LayoutTier,
    mode: BarMode,
    strategy: CollapseStrategy,
    side: UrlPillSide,
    style: ExpandedBarStyle = ExpandedBarStyle.OneRow,
): PillPlacement {
    val sideBias = if (side == UrlPillSide.Right) 1f else -1f
    // The card of two rows is as wide as the row, and what it turns into stays in the middle of it.
    val homeBias = if (barForm(tier, style) == BarForm.OneRow) sideBias else 0f
    return when {
        // The address field, wider than the URL pill, takes the middle of the row in either tier.
        mode == BarMode.Editing -> PillPlacement(0f, mini = false, hidden = false)

        mode != BarMode.Collapsed -> PillPlacement(homeBias, mini = false, hidden = false)

        strategy == CollapseStrategy.Center -> PillPlacement(0f, mini = true, hidden = false)

        strategy == CollapseStrategy.Side -> PillPlacement(sideBias, mini = true, hidden = false)

        else -> PillPlacement(homeBias, mini = false, hidden = true)
    }
}
