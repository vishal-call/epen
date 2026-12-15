package com.epen.tracker.pipeline

import com.epen.tracker.data.db.EmiReminderDao
import com.epen.tracker.data.db.EmiReminderEntity
import java.text.SimpleDateFormat
import java.util.Calendar
import java.util.Date
import java.util.Locale
import kotlin.math.abs

class EmiReminderManager(
    private val emiReminderDao: EmiReminderDao
) {
    suspend fun tryAutoCompleteFromPayment(
        payee: String?,
        amountPaise: Long,
        timestampMillis: Long = System.currentTimeMillis()
    ): EmiReminderEntity? {
        val currentYm = currentYearMonth(timestampMillis)
        val cal = Calendar.getInstance().apply { timeInMillis = timestampMillis }
        val todayDay = cal.get(Calendar.DAY_OF_MONTH)
        val maxDay = cal.getActualMaximum(Calendar.DAY_OF_MONTH)
        val candidates = emiReminderDao.getAll().filter {
            it.lastPaidYearMonth != currentYm && circularDayDistance(it.dueDayOfMonth, todayDay, maxDay) <= 3
        }
        val lowerPayee = payee?.lowercase().orEmpty()
        val match = candidates.firstOrNull { emi ->
            val amtDiff = abs(emi.amountPaise - amountPaise).toDouble() / emi.amountPaise.coerceAtLeast(1L)
            val nameTokens = emi.name.lowercase().split(" ").filter { it.length >= 3 }
            val nameHit = nameTokens.any { lowerPayee.contains(it) }
            amtDiff <= 0.05 && (nameHit || candidates.count {
                abs(it.amountPaise - amountPaise) <= 1000L
            } == 1)
        } ?: return null

        emiReminderDao.markPaid(match.id, currentYm)
        return match
    }

    companion object {
        fun circularDayDistance(dayA: Int, dayB: Int, maxDayInMonth: Int = 30): Int {
            val direct = abs(dayA - dayB)
            val wrapped = maxDayInMonth - direct
            return minOf(direct, wrapped.coerceAtLeast(0))
        }

        fun currentYearMonth(nowMillis: Long = System.currentTimeMillis()): String =
            SimpleDateFormat("yyyy-MM", Locale.US).format(Date(nowMillis))

        fun daysUntilDue(dueDayOfMonth: Int, nowMillis: Long = System.currentTimeMillis()): Int {
            val cal = Calendar.getInstance().apply { timeInMillis = nowMillis }
            val today = cal.get(Calendar.DAY_OF_MONTH)
            if (dueDayOfMonth >= today) return dueDayOfMonth - today
            val maxDay = cal.getActualMaximum(Calendar.DAY_OF_MONTH)
            return if (today >= 28 && dueDayOfMonth <= 3) {
                (maxDay - today) + dueDayOfMonth
            } else {
                dueDayOfMonth - today
            }
        }

        fun isDueSoon(emi: EmiReminderEntity, nowMillis: Long = System.currentTimeMillis()): Boolean {
            val ym = currentYearMonth(nowMillis)
            if (emi.lastPaidYearMonth == ym) return false
            if (emi.snoozedUntilMillis > nowMillis) return false
            val diff = daysUntilDue(emi.dueDayOfMonth, nowMillis)
            return diff in 0..1
        }
    }
}
