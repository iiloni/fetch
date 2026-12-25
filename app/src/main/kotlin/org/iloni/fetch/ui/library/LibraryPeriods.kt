package org.iloni.fetch.ui.library

import androidx.annotation.StringRes
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.lifecycle.compose.LifecycleResumeEffect
import org.iloni.fetch.R
import java.time.Instant
import java.time.ZoneId

/**
 * How long ago what a list has is from: whole days, from [daysBack] days ago on, or with none all that is older.
 * They go by the days since, not by the calendar's weeks and months, so that yesterday's things are not in
 * another group on a Monday or the first.
 */
internal enum class LibraryPeriod(
    @StringRes val label: Int,
    private val daysBack: Long?,
) {
    Today(R.string.history_today, 0),
    Yesterday(R.string.history_yesterday, 1),
    Last7Days(R.string.library_last_7_days, 6),
    Last30Days(R.string.library_last_30_days, 29),
    Earlier(R.string.history_earlier, null),
    ;

    fun startsAt(
        nowEpochMs: Long,
        zone: ZoneId,
    ): Long =
        if (daysBack == null) {
            Long.MIN_VALUE
        } else {
            Instant
                .ofEpochMilli(nowEpochMs)
                .atZone(zone)
                .toLocalDate()
                .minusDays(daysBack)
                .atStartOfDay(zone)
                .toInstant()
                .toEpochMilli()
        }

    companion object {
        /** For a list with much of every day in it. */
        val Days = listOf(Today, Yesterday, Earlier)
    }
}

/**
 * Splits [rows], the most recent first, into those of the [periods] that have any, in their order. What is from the
 * future (a clock that moved back) counts as from today.
 */
internal fun <T> groupByPeriod(
    rows: List<T>,
    periods: List<LibraryPeriod>,
    nowEpochMs: Long,
    zone: ZoneId,
    epochMsOf: (T) -> Long,
): List<Pair<LibraryPeriod, List<T>>> {
    // Worked out once, rather than a date for each of thousands of rows.
    val starts = periods.map { it to it.startsAt(nowEpochMs, zone) }
    return rows.groupBy { row -> starts.first { (_, start) -> epochMsOf(row) >= start }.first }.toList()
}

/**
 * The time to group [rows] by. It is worked out again whenever they change or the app comes back, so a sheet left
 * open overnight regroups on return.
 */
@Composable
internal fun rememberPeriodsNow(
    rows: Any?,
    clock: () -> Long = System::currentTimeMillis,
): Long {
    var resumes by remember { mutableIntStateOf(0) }
    LifecycleResumeEffect(Unit) {
        resumes++
        onPauseOrDispose {}
    }
    return remember(rows, resumes) { clock() }
}
