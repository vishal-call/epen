package com.epen.tracker.pipeline

import com.epen.tracker.data.db.CategoryEntity
import java.util.Calendar

/**
 * Zero-token on-device statistical chip ranker.
 * Combines Time-of-Day + Amount Bucket + Day-of-Month + optional rule hint
 * to surface the 5 most likely categories in <1ms.
 */
object ChipRanker {

    fun rankTop5(
        categories: List<CategoryEntity>,
        amountPaise: Long,
        timestampMillis: Long,
        hintCategoryId: String? = null
    ): List<CategoryEntity> {
        if (categories.isEmpty()) return emptyList()

        val cal = Calendar.getInstance().apply { timeInMillis = timestampMillis }
        val hour = cal.get(Calendar.HOUR_OF_DAY)
        val dayOfMonth = cal.get(Calendar.DAY_OF_MONTH)
        val rupees = amountPaise / 100.0

        val scores = HashMap<String, Int>(categories.size)
        for (cat in categories) {
            var score = 0
            if (cat.id == hintCategoryId) score += 100

            when (cat.id) {
                "food" -> {
                    if (rupees in 10.0..600.0) score += 25
                    if (hour in 7..10 || hour in 12..14 || hour in 16..22) score += 20
                }
                "travel" -> {
                    if (rupees in 15.0..500.0) score += 20
                    if (hour in 8..11 || hour in 17..21) score += 20
                }
                "groceries" -> {
                    if (rupees in 100.0..2500.0) score += 20
                    if (hour in 7..11 || hour in 17..21) score += 15
                }
                "bills" -> {
                    if (rupees >= 500.0) score += 20
                    if (rupees >= 5000.0) score += 25
                    if (dayOfMonth in 1..7) score += 25
                }
                "shopping" -> {
                    if (rupees in 300.0..10000.0) score += 18
                    if (hour in 12..23) score += 10
                }
                "health" -> {
                    if (rupees in 50.0..3000.0) score += 12
                }
                "entertainment" -> {
                    if (hour >= 18 || cal.get(Calendar.DAY_OF_WEEK) in listOf(Calendar.SATURDAY, Calendar.SUNDAY)) {
                        score += 18
                    }
                }
                "other" -> score += 5
            }
            scores[cat.id] = score
        }

        return categories
            .sortedByDescending { scores[it.id] ?: 0 }
            .take(5)
    }
}
