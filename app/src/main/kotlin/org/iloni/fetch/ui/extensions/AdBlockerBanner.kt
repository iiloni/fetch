package org.iloni.fetch.ui.extensions

import androidx.annotation.StringRes
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.expandVertically
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.shrinkVertically
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.StrokeJoin
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.graphics.vector.path
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.LiveRegionMode
import androidx.compose.ui.semantics.liveRegion
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.dp
import org.iloni.fetch.R
import org.iloni.fetch.core.design.FetchTheme
import org.iloni.fetch.core.design.fetchGlassThick
import org.iloni.fetch.core.engine.extensions.AdBlockerProblem
import org.iloni.fetch.core.engine.extensions.AdBlockerStatus
import org.iloni.fetch.ui.icons.FetchIcons

const val AD_BLOCKER_BANNER_TAG = "adBlockerBanner"
const val AD_BLOCKER_STATUS_CARD_TAG = "adBlockerStatusCard"

/**
 * A calm, dismissible note for when uBlock Origin could not be installed
 * ([AdBlockerStatus.OfflineRetry] or [AdBlockerStatus.Failed]); hidden otherwise. It sits over
 * the page, so it is thick glass (ADR 0002). Retry stays on screen while the retry runs, so a
 * quick second failure does not flash the banner away and back. A dismissed problem stays
 * dismissed while the screen lives; a different problem shows again. [visible] false hides it
 * for a while (the chrome has something else open) without forgetting a dismissal or a retry.
 */
@Composable
fun AdBlockerBanner(
    status: AdBlockerStatus,
    onRetry: () -> Unit,
    modifier: Modifier = Modifier,
    visible: Boolean = true,
) {
    var dismissed by rememberSaveable { mutableStateOf<AdBlockerProblem?>(null) }
    var retrying by remember { mutableStateOf(false) }
    // The last problem, so the banner keeps its text while it animates out. A plain holder,
    // not state: it only follows [status]. The content reads [shown], a value, so it always
    // recomposes with the current problem.
    val lastProblem = remember { LastProblem() }
    val problem = status.problem
    if (problem != null) lastProblem.status = status
    val shown = if (problem != null) status else lastProblem.status

    // Each run's failure is a new value (its attempt number), so this also ends a retry that
    // failed again before any in-progress state was composed.
    LaunchedEffect(status) {
        if (!status.isInProgress) retrying = false
    }

    val motion = FetchTheme.motion
    AnimatedVisibility(
        visible = visible && ((problem != null && problem != dismissed) || (retrying && status.isInProgress)),
        enter = fadeIn(motion.quick()) + expandVertically(motion.sheet()),
        exit = fadeOut(motion.quick()) + shrinkVertically(motion.sheet()),
        modifier = modifier,
    ) {
        AdBlockerBannerContent(
            status = shown ?: return@AnimatedVisibility,
            retrying = retrying,
            onRetry = {
                retrying = true
                onRetry()
            },
            onDismiss = {
                dismissed = shown?.problem
                retrying = false
            },
        )
    }
}

@Composable
private fun AdBlockerBannerContent(
    status: AdBlockerStatus,
    retrying: Boolean,
    onRetry: () -> Unit,
    onDismiss: () -> Unit,
) {
    val colors = FetchTheme.colors
    val type = FetchTheme.typography
    val spacing = FetchTheme.spacing
    val problem = status.problem ?: return
    Row(
        modifier =
            Modifier
                .fillMaxWidth()
                .fetchGlassThick(FetchTheme.glass, FetchTheme.shapes.card)
                .padding(start = spacing.lg, top = spacing.md, end = spacing.xs, bottom = spacing.xs)
                .semantics { liveRegion = LiveRegionMode.Polite }
                .testTag(AD_BLOCKER_BANNER_TAG),
        verticalAlignment = Alignment.Top,
    ) {
        ShieldBadge(modifier = Modifier.padding(top = spacing.xxs))
        Column(
            modifier = Modifier.weight(1f).padding(start = spacing.md),
            verticalArrangement = Arrangement.spacedBy(spacing.xxs),
        ) {
            Text(
                text = stringResource(problem.titleRes),
                style = type.label,
                color = colors.content,
            )
            Text(
                text =
                    stringResource(
                        R.string.adblock_banner_body,
                        stringResource(problem.messageRes),
                        stringResource(R.string.adblock_still_protected),
                    ),
                style = type.bodySmall,
                color = colors.contentMuted,
            )
            RetryButton(retrying = retrying, onRetry = onRetry, modifier = Modifier.padding(top = spacing.xxs))
        }
        IconButton(onClick = onDismiss, modifier = Modifier.size(spacing.touchTarget)) {
            Icon(
                imageVector = FetchIcons.Close,
                contentDescription = stringResource(R.string.adblock_dismiss),
                tint = colors.contentMuted,
                modifier = Modifier.size(ICON_SIZE),
            )
        }
    }
}

/**
 * uBlock Origin's state in one compact row, with Retry when the install needs it. Built for
 * Settings (FET-18) and the debug panel; it draws on the secondary surface, not glass.
 */
@Composable
fun AdBlockerStatusCard(
    status: AdBlockerStatus,
    onRetry: () -> Unit,
    modifier: Modifier = Modifier,
) {
    val colors = FetchTheme.colors
    val type = FetchTheme.typography
    val spacing = FetchTheme.spacing
    Row(
        modifier =
            modifier
                .fillMaxWidth()
                .heightIn(min = spacing.pillHeight)
                .background(colors.secondary, FetchTheme.shapes.card)
                .padding(start = spacing.lg, end = spacing.xs, top = spacing.sm, bottom = spacing.sm)
                .semantics(mergeDescendants = true) { liveRegion = LiveRegionMode.Polite }
                .testTag(AD_BLOCKER_STATUS_CARD_TAG),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        ShieldBadge()
        Column(modifier = Modifier.weight(1f).padding(start = spacing.md, end = spacing.sm)) {
            Text(text = stringResource(R.string.adblock_name), style = type.label, color = colors.content)
            Text(text = statusText(status), style = type.bodySmall, color = colors.contentMuted)
        }
        if (status.problem != null) {
            RetryButton(retrying = false, onRetry = onRetry)
        }
    }
}

@Composable
private fun statusText(status: AdBlockerStatus): String =
    when (status) {
        AdBlockerStatus.NotInstalled -> {
            stringResource(R.string.adblock_status_not_installed)
        }

        AdBlockerStatus.Checking -> {
            stringResource(R.string.adblock_status_checking)
        }

        AdBlockerStatus.Downloading -> {
            stringResource(R.string.adblock_status_downloading)
        }

        AdBlockerStatus.Installing -> {
            stringResource(R.string.adblock_status_installing)
        }

        is AdBlockerStatus.Installed -> {
            stringResource(
                if (status.enabledInPrivate) {
                    R.string.adblock_status_installed
                } else {
                    R.string.adblock_status_installed_regular_only
                },
                status.version,
            )
        }

        is AdBlockerStatus.OfflineRetry -> {
            stringResource(R.string.adblock_status_offline)
        }

        is AdBlockerStatus.Failed -> {
            stringResource(R.string.adblock_status_failed)
        }
    }

@Composable
private fun RetryButton(
    retrying: Boolean,
    onRetry: () -> Unit,
    modifier: Modifier = Modifier,
) {
    TextButton(
        onClick = onRetry,
        enabled = !retrying,
        shape = FetchTheme.shapes.control,
        modifier = modifier.heightIn(min = FetchTheme.spacing.touchTarget),
    ) {
        Text(
            text = stringResource(if (retrying) R.string.adblock_retrying else R.string.adblock_retry),
            style = FetchTheme.typography.label,
            color = if (retrying) FetchTheme.colors.contentMuted else FetchTheme.colors.accent,
        )
    }
}

@Composable
private fun ShieldBadge(modifier: Modifier = Modifier) {
    Box(
        modifier = modifier.size(BADGE_SIZE).background(FetchTheme.colors.accentSubtle, CircleShape),
        contentAlignment = Alignment.Center,
    ) {
        Icon(
            imageVector = Shield,
            contentDescription = null,
            tint = FetchTheme.colors.accent,
            modifier = Modifier.size(ICON_SIZE),
        )
    }
}

private class LastProblem {
    var status: AdBlockerStatus? = null
}

/** The problem to explain, or null while the install is fine or still running. */
private val AdBlockerStatus.problem: AdBlockerProblem?
    get() =
        when (this) {
            is AdBlockerStatus.OfflineRetry -> reason
            is AdBlockerStatus.Failed -> reason
            else -> null
        }

private val AdBlockerStatus.isInProgress: Boolean
    get() =
        this == AdBlockerStatus.Checking ||
            this == AdBlockerStatus.Downloading ||
            this == AdBlockerStatus.Installing

@get:StringRes
private val AdBlockerProblem.titleRes: Int
    get() =
        when (this) {
            AdBlockerProblem.Network -> R.string.adblock_banner_offline_title
            AdBlockerProblem.ServerBusy -> R.string.adblock_banner_busy_title
            else -> R.string.adblock_banner_failed_title
        }

@get:StringRes
private val AdBlockerProblem.messageRes: Int
    get() =
        when (this) {
            AdBlockerProblem.Network -> R.string.adblock_problem_network
            AdBlockerProblem.ServerBusy -> R.string.adblock_problem_server_busy
            AdBlockerProblem.BadResponse -> R.string.adblock_problem_bad_response
            AdBlockerProblem.HashMismatch -> R.string.adblock_problem_hash_mismatch
            AdBlockerProblem.InstallRejected -> R.string.adblock_problem_install_rejected
        }

private val ICON_SIZE = 20.dp
private val BADGE_SIZE = 36.dp

/** A shield, drawn on FetchIcons' 24-unit grid and 2-unit round stroke. */
private val Shield: ImageVector by lazy {
    ImageVector
        .Builder(
            name = "Shield",
            defaultWidth = 24.dp,
            defaultHeight = 24.dp,
            viewportWidth = 24f,
            viewportHeight = 24f,
        ).path(
            stroke = SolidColor(Color.Black),
            strokeLineWidth = 2f,
            strokeLineCap = StrokeCap.Round,
            strokeLineJoin = StrokeJoin.Round,
        ) {
            moveTo(12f, 3f)
            lineTo(19f, 6f)
            lineTo(19f, 11.5f)
            curveTo(19f, 15.8f, 16.1f, 19.4f, 12f, 21f)
            curveTo(7.9f, 19.4f, 5f, 15.8f, 5f, 11.5f)
            lineTo(5f, 6f)
            close()
            moveTo(9f, 12f)
            lineTo(11f, 14f)
            lineTo(15f, 10f)
        }.build()
}
