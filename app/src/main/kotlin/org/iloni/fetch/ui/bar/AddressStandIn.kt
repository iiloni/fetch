package org.iloni.fetch.ui.bar

import androidx.compose.runtime.Immutable
import androidx.compose.runtime.Stable
import androidx.compose.runtime.derivedStateOf
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import org.iloni.fetch.core.data.settings.BarAction
import org.iloni.fetch.core.data.settings.BarButtons
import org.iloni.fetch.core.data.settings.BarForm
import org.iloni.fetch.core.design.FetchSpacing

/**
 * What takes the address's place on the bar for a while (spec: The bar, While something is going on).
 * The rest of the bar stays: the tab count, the menu, the gestures, and the user's own buttons where
 * there is room for them. It is no [BarMode], as the page is still being browsed.
 */
sealed interface AddressStandIn {
    /** What stands there: another key is another stand-in, which fades in over the last. */
    val key: Any

    /** What can be done with the text selected in the page. */
    @Immutable
    data class Selection(
        val actions: SelectionActions,
    ) : AddressStandIn {
        override val key: Any get() = "selection"
    }

    /** The controls of the media playing, opened from its button on the bar. */
    @Immutable
    data class Media(
        val media: MediaChrome,
        val actions: MediaActions,
    ) : AddressStandIn {
        override val key: Any get() = "media"
    }

    /** A download that just started or ended, for a moment, and one tap away from its file or the list. */
    @Immutable
    data class Download(
        /** Which notice it is: the next one is another stand-in. */
        val number: Int,
        val stage: Stage,
        /** The file; a private tab's is only named in private browsing. */
        val title: String,
        val detail: String,
        /** Both in one sentence, as it is read out. */
        val said: String,
        /** Whether a tap opens the file rather than the Downloads list. */
        val opensFile: Boolean,
        val onClick: () -> Unit,
        val onDismiss: () -> Unit,
    ) : AddressStandIn {
        override val key: Any get() = number

        enum class Stage { Started, Completed, Failed }
    }
}

/** What the bar shows of the media playing, in whichever tab. */
@Immutable
data class MediaChrome(
    /** What is playing; a private tab's only says so outside private browsing. */
    val title: String,
    /** By whom or on which site; empty where there is nothing to add. */
    val subtitle: String = "",
    val isPlaying: Boolean = false,
    /** Whether the page lets go of or take up its media now. */
    val canToggle: Boolean = true,
    /** It is the tab on screen that plays. */
    val isActiveTab: Boolean = false,
)

@Immutable
data class SelectionActions(
    val onCopy: () -> Unit = {},
    /** Looks it up with the user's search engine, in a new tab. */
    val onSearch: () -> Unit = {},
    val onShare: () -> Unit = {},
    /** The rest: selecting everything, and other apps' actions for text. */
    val onMore: () -> Unit = {},
)

@Immutable
data class MediaActions(
    val onToggle: () -> Unit = {},
    val onStop: () -> Unit = {},
    /** Shows the tab that is playing. */
    val onShowTab: () -> Unit = {},
    val onOpen: () -> Unit = {},
    val onClose: () -> Unit = {},
)

/**
 * How far the downloads being saved are. It changes many times a second, so only what draws it reads it,
 * and assistive technology hears of it in quarters.
 */
@Stable
class DownloadProgress {
    /** From 0 to 1, or null while a site has not said how much is coming. */
    var fraction: Float? by mutableStateOf(null)

    val percent: Int? by derivedStateOf { fraction?.let { (it * 4).toInt() * 25 } }
}

/** What goes on beside the page, each with a small button before the address for as long as it does. */
@Immutable
data class BarActivities(
    val media: MediaChrome? = null,
    val mediaActions: MediaActions = MediaActions(),
    val downloads: DownloadProgress? = null,
    val onOpenDownloads: () -> Unit = {},
) {
    val count: Int get() = listOfNotNull(media, downloads).size

    /** Those shown where there is room for [count]: the media first, as the page itself says it downloads. */
    fun fitting(count: Int): BarActivities =
        when {
            count >= this.count -> this
            count > 0 -> copy(downloads = null)
            else -> None
        }

    companion object {
        val None = BarActivities()
    }
}

/**
 * Which stand-in the bar shows (spec: The bar). Editing the address and finding in the page are the
 * user's own doing and keep the bar. So is selecting text, which comes before the rest. A download's notice is over in a moment, and comes before the
 * controls that stay for longer.
 */
fun addressStandIn(
    mode: BarMode,
    selection: AddressStandIn.Selection? = null,
    download: AddressStandIn.Download? = null,
    media: AddressStandIn.Media? = null,
): AddressStandIn? = if (mode == BarMode.Editing || mode == BarMode.FindInPage) null else selection ?: download ?: media

/** How the full bar shares its width while something is going on. */
internal data class BarRoom(
    /** How many of the activities have a button. */
    val activities: Int,
    /** Buttons that step aside for them or for the stand-in, and are in the menu meanwhile. */
    val yielding: Set<BarAction>,
)

/**
 * Makes room for [activities] buttons, or for a stand-in, on a bar [width] wide with [buttons] on it. The
 * address keeps its least width: where it would not, one activity still shows, and the last of the user's
 * own buttons step aside. A stand-in takes them all if it has to, and in the narrowest window the tab count
 * too, but never the menu. [alone], as on a bar that was collapsed, it leaves out the user's own anyway. [last] is
 * the button to step aside after the others, if any.
 */
internal fun BarForm.roomFor(
    width: Dp,
    buttons: BarButtons,
    activities: Int,
    standIn: Boolean,
    alone: Boolean = false,
    last: BarAction? = null,
): BarRoom {
    val own = buttons.all.filterNot { it.isControl }.sortedBy { it != last }
    if (standIn) {
        fun left(count: Int) = width - PILL_INSETS - BUTTON * count
        val controls = buttons.size - own.size
        return BarRoom(
            activities = 0,
            yielding =
                when {
                    !alone && left(buttons.size) >= STAND_IN_ROOM -> emptySet()
                    left(controls) >= STAND_IN_MIN -> own.toSet()
                    else -> own.toSet() + BarAction.Tabs
                },
        )
    }
    // A bar too narrow for its own buttons keeps them all: only what is added has to find room.
    val spare = (buttonsThatFit(width, limit = Int.MAX_VALUE) - buttons.size).coerceAtLeast(0)
    val shown = activities.coerceAtMost(maxOf(spare, 1))
    return BarRoom(shown, own.takeLast((shown - spare).coerceIn(0, own.size)).toSet())
}

/**
 * How wide the Expanded tier's URL pill grows from [resting] in a row [rowWidth] wide, up to half of it, for
 * [activities] more buttons, or for a stand-in beside its [controls].
 */
internal fun FetchSpacing.urlPillWidth(
    resting: Dp,
    rowWidth: Dp,
    activities: Int,
    standIn: Boolean,
    controls: Int,
): Dp {
    val wanted =
        when {
            standIn -> maxOf(resting, pillInset * 2 + touchTarget * controls + STAND_IN_WIDE)
            else -> resting + touchTarget * activities
        }
    return wanted.coerceAtMost(maxOf(resting, rowWidth / 2))
}

/** Room for a stand-in beside the user's own buttons, and what it needs at least: four buttons. */
private val STAND_IN_ROOM = 224.dp
private val STAND_IN_MIN = 192.dp

/** What the URL pill gives a stand-in, room allowing. */
private val STAND_IN_WIDE = 272.dp
