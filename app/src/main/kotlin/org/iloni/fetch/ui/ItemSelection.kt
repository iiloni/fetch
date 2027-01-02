package org.iloni.fetch.ui

import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.text.TextAutoSize
import androidx.compose.material3.Icon
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.Stable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.alpha
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import org.iloni.fetch.core.design.FetchTheme
import org.iloni.fetch.ui.icons.FetchIcons

/**
 * A list's selection mode: [isActive] from [start] to [end], with the items chosen meanwhile, by their ids,
 * which may be none. It may still name an item that has gone since.
 */
@Stable
class ItemSelection<K : Any> {
    private var chosen by mutableStateOf<Set<K>?>(null)
    private var drag by mutableStateOf<Drag<K>?>(null)

    val isActive: Boolean get() = chosen != null

    /** A finger still holds what it chose, and chooses more as it moves. */
    val isDragging: Boolean get() = drag != null

    /** What is chosen, in the order it was; what one drag took in goes by the list's. */
    val inOrder: List<K> get() = chosen.orEmpty().toList()

    operator fun contains(id: K): Boolean = chosen?.contains(id) == true

    fun start(ids: Collection<K> = emptyList()) {
        chosen = ids.toSet()
    }

    /**
     * Held: chooses [ids] on top of what is chosen, starting the selection if need be. Until [drop], a
     * drag carries the choice on from them ([dragTo]).
     */
    fun hold(ids: List<K>) {
        val before = chosen
        chosen = before.orEmpty() + ids
        drag = Drag(before, ids)
    }

    /** What is held turned out not to be a choice: everything is as it was before [hold]. */
    fun undoHold() {
        val drag = drag ?: return
        chosen = drag.before
        this.drag = null
    }

    /**
     * The finger holding is over [ids] now: chooses everything from what was held to them in [order], and
     * lets go of what it only passed over before. Says whether that changed anything.
     */
    fun dragTo(
        ids: List<K>,
        order: List<K>,
    ): Boolean {
        val drag = drag ?: return false
        val spots = (drag.held + ids).map(order::indexOf).filter { it >= 0 }
        if (chosen == null || spots.isEmpty()) return false
        val now = drag.before.orEmpty() + order.subList(spots.min(), spots.max() + 1)
        if (now == chosen) return false
        chosen = now
        return true
    }

    fun drop() {
        drag = null
    }

    /** Chooses all of [ids], or lets go of them when they all are already. */
    fun toggle(ids: Collection<K>) {
        val now = chosen ?: return
        chosen = if (now.containsAll(ids)) now - ids.toSet() else now + ids
    }

    fun end() {
        chosen = null
        drag = null
    }

    /** What was chosen [before] the hold, null if nothing was being selected, and what is [held]. */
    private class Drag<K>(
        val before: Set<K>?,
        val held: List<K>,
    )
}

/** Whether an item, or a whole group of them, is chosen: a disc in the accent with a check, or an empty ring. */
@Composable
internal fun SelectionMark(
    selected: Boolean,
    isPrivate: Boolean,
    modifier: Modifier = Modifier,
) {
    val colors = FetchTheme.colors
    Box(
        modifier
            .size(MARK_SIZE)
            .clip(CircleShape)
            .then(
                if (selected) {
                    Modifier.background(if (isPrivate) colors.privateAccent else colors.accent)
                } else {
                    Modifier.border(2.dp, colors.contentMuted, CircleShape)
                },
            ),
        contentAlignment = Alignment.Center,
    ) {
        if (selected) {
            Icon(
                imageVector = FetchIcons.Check,
                contentDescription = null,
                tint = if (isPrivate) colors.onPrivateAccent else colors.onAccent,
                modifier = Modifier.size(MARK_SIZE * 2 / 3),
            )
        }
    }
}

/** One of the things to do with all that is chosen, in a bar of them: its icon over a short [label]. */
@Composable
internal fun BulkAction(
    icon: ImageVector,
    label: String,
    description: String,
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
    enabled: Boolean = true,
    tint: Color = FetchTheme.colors.content,
) {
    val spacing = FetchTheme.spacing
    Column(
        modifier
            .heightIn(min = spacing.touchTarget)
            .clip(FetchTheme.shapes.pillInner)
            .clickable(enabled = enabled, role = Role.Button, onClick = onClick)
            .semantics { contentDescription = description }
            // Inactive controls dim; WCAG exempts them from the contrast minimums.
            .alpha(if (enabled) 1f else DISABLED_ALPHA)
            .padding(horizontal = spacing.xxs),
        horizontalAlignment = Alignment.CenterHorizontally,
        verticalArrangement = Arrangement.spacedBy(spacing.xxs, Alignment.CenterVertically),
    ) {
        Icon(imageVector = icon, contentDescription = null, tint = tint, modifier = Modifier.size(BULK_ICON_SIZE))
        Text(
            text = label,
            style = FetchTheme.typography.caption,
            color = tint,
            maxLines = 1,
            overflow = TextOverflow.Ellipsis,
            // Six of them side by side are narrow on a small phone.
            autoSize = TextAutoSize.StepBased(SMALLEST_LABEL, FetchTheme.typography.caption.fontSize, 0.5.sp),
        )
    }
}

private val MARK_SIZE = 24.dp
private val BULK_ICON_SIZE = 22.dp
private val SMALLEST_LABEL = 9.sp
private const val DISABLED_ALPHA = 0.38f
