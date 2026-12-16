package com.epen.tracker.pipeline

import com.epen.tracker.data.db.TimestampAmountRow
import java.util.Calendar
import kotlin.math.roundToInt

data class WeekdayWeekendSplit(
    val weekdayPaise: Long,
    val weekendPaise: Long
) {
    val totalPaise: Long get() = weekdayPaise + weekendPaise
    val weekdayPct: Int
        get() = if (totalPaise > 0L) ((weekdayPaise * 100.0) / totalPaise).roundToInt().coerceIn(0, 100) else 0
    val weekendPct: Int
        get() = if (totalPaise > 0L) (100 - weekdayPct).coerceIn(0, 100) else 0
}

object InsightsCalculator {
    fun computeWeekdayWeekend(rows: List<TimestampAmountRow>): WeekdayWeekendSplit {
        var weekday = 0L
        var weekend = 0L
        val cal = Calendar.getInstance()
        for (row in rows) {
            cal.timeInMillis = row.timestampMillis
            when (cal.get(Calendar.DAY_OF_WEEK)) {
                Calendar.SATURDAY, Calendar.SUNDAY -> weekend += row.netAmountPaise
                else -> weekday += row.netAmountPaise
            }
        }
        return WeekdayWeekendSplit(weekdayPaise = weekday, weekendPaise = weekend)
    }

    /**
     * Returns percentage change from [previousPaise] to [currentPaise], or null if [previousPaise] <= 0.
     */
    fun monthOverMonthDeltaPct(currentPaise: Long, previousPaise: Long): Int? {
        if (previousPaise <= 0L) return null
        return (((currentPaise - previousPaise) * 100.0) / previousPaise.toDouble()).roundToInt()
    }
}
