package org.halo.fleet.ui.agents

import android.text.format.DateFormat
import android.text.format.DateUtils
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.produceState
import androidx.compose.runtime.staticCompositionLocalOf
import androidx.compose.ui.platform.LocalConfiguration
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.compose.LocalLifecycleOwner
import androidx.lifecycle.repeatOnLifecycle
import kotlinx.coroutines.delay
import org.halo.fleet.R
import org.halo.fleet.sync.deadlineTime
import java.time.Clock
import java.time.Instant
import java.time.LocalTime
import kotlin.math.ceil

/** The clock that relative times and deadlines are shown against, fixed in screenshot tests. */
val LocalClock = staticCompositionLocalOf<Clock> { Clock.systemDefaultZone() }

/** How long ago or until a time, as Fleet Web words it: “now”, “5m”, “3h”, “2d”, or “in 5m” and so on. */
sealed interface RelativeTime {
    data object Now : RelativeTime

    data class Ago(val amount: Long, val unit: Unit) : RelativeTime

    /** A time in the future, rounded up. */
    data class In(val amount: Long, val unit: Unit) : RelativeTime

    enum class Unit { Minutes, Hours, Days }
}

fun relativeTime(time: Long, now: Long): RelativeTime {
    val minutes = Math.floorDiv(now - time + HALF_MINUTE, MINUTE)
    return when {
        minutes == 0L -> RelativeTime.Now
        minutes < 0 -> {
            val ahead = -minutes
            val hours = ceil(ahead / 60.0).toLong()
            when {
                ahead < 60 -> RelativeTime.In(ahead, RelativeTime.Unit.Minutes)
                hours < 24 -> RelativeTime.In(hours, RelativeTime.Unit.Hours)
                else -> RelativeTime.In(ceil(hours / 24.0).toLong(), RelativeTime.Unit.Days)
            }
        }
        minutes < 60 -> RelativeTime.Ago(minutes, RelativeTime.Unit.Minutes)
        minutes < 1440 -> RelativeTime.Ago(minutes / 60, RelativeTime.Unit.Hours)
        else -> RelativeTime.Ago(minutes / 1440, RelativeTime.Unit.Days)
    }
}

/** How long until [relativeTime] may read differently: when the minutes it rounds to change. */
fun untilRelativeTimeChanges(time: Long, now: Long): Long {
    val elapsed = now - time
    return Math.floorDiv(elapsed + HALF_MINUTE, MINUTE) * MINUTE + HALF_MINUTE - elapsed
}

/** [time] relative to now, updated only when its wording changes and while the screen is started. */
@Composable
fun relativeTimeText(time: Long): String {
    val clock = LocalClock.current
    val lifecycle = LocalLifecycleOwner.current.lifecycle
    val relative by produceState(relativeTime(time, clock.millis()), time, clock, lifecycle) {
        lifecycle.repeatOnLifecycle(Lifecycle.State.STARTED) {
            while (true) {
                val now = clock.millis()
                value = relativeTime(time, now)
                delay(untilRelativeTimeChanges(time, now))
            }
        }
    }
    return when (val it = relative) {
        RelativeTime.Now -> stringResource(R.string.time_now)
        is RelativeTime.Ago -> when (it.unit) {
            RelativeTime.Unit.Minutes -> stringResource(R.string.time_minutes_ago, it.amount)
            RelativeTime.Unit.Hours -> stringResource(R.string.time_hours_ago, it.amount)
            RelativeTime.Unit.Days -> stringResource(R.string.time_days_ago, it.amount)
        }
        is RelativeTime.In -> when (it.unit) {
            RelativeTime.Unit.Minutes -> stringResource(R.string.time_minutes_ahead, it.amount)
            RelativeTime.Unit.Hours -> stringResource(R.string.time_hours_ahead, it.amount)
            RelativeTime.Unit.Days -> stringResource(R.string.time_days_ahead, it.amount)
        }
    }
}

/** A deadline's local time, with its day when that is not today, updated at midnight. */
@Composable
fun deadlineText(until: Long): String {
    val clock = LocalClock.current
    val context = LocalContext.current
    val locale = LocalConfiguration.current.locales[0]
    val lifecycle = LocalLifecycleOwner.current.lifecycle
    fun format() = deadlineTime(until, clock.millis(), clock.zone, locale, DateFormat.is24HourFormat(context))
    val text by produceState(format(), until, clock, locale, lifecycle) {
        lifecycle.repeatOnLifecycle(Lifecycle.State.STARTED) {
            while (true) {
                value = format()
                val now = Instant.ofEpochMilli(clock.millis()).atZone(clock.zone)
                val midnight = now.toLocalDate().plusDays(1).atTime(LocalTime.MIDNIGHT).atZone(clock.zone)
                delay(midnight.toInstant().toEpochMilli() - clock.millis())
            }
        }
    }
    return text
}

/** A time's full local date and time, for screen readers. */
@Composable
fun fullDateTime(time: Long): String = DateUtils.formatDateTime(
    LocalContext.current,
    time,
    DateUtils.FORMAT_SHOW_DATE or DateUtils.FORMAT_SHOW_YEAR or DateUtils.FORMAT_SHOW_TIME,
)

private const val MINUTE = 60_000L
private const val HALF_MINUTE = 30_000L
