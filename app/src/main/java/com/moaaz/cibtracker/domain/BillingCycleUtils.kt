package com.moaaz.cibtracker.domain

import com.moaaz.cibtracker.data.EppPlanEntity
import java.text.SimpleDateFormat
import java.util.Calendar
import java.util.Date
import java.util.Locale

data class BillingCycleRange(
    val startMillis: Long,      // (cutoffDay + 1) of previous month at 00:00:00
    val endMillis: Long,        // cutoffDay of target month at 23:59:59
    val targetYear: Int,
    val targetMonth: Int,       // 0-based Calendar.MONTH
    val cutoffDay: Int,
    val label: String
)

data class ActiveEppDetail(
    val plan: EppPlanEntity,
    val currentInstallmentIndex: Int // 1..tenorMonths
)

object BillingCycleUtils {

    /**
     * Returns the billing cycle that closes on [cutoffDay] of [targetYear]/[targetMonth].
     * Example: targetMonth = Dec 2026, cutoffDay = 20 => 21/11/2026 00:00:00 to 20/12/2026 23:59:59.
     */
    fun getCycleForStatementMonth(targetYear: Int, targetMonth: Int, cutoffDay: Int): BillingCycleRange {
        val safeCutoff = cutoffDay.coerceIn(1, 28)
        val endCal = Calendar.getInstance().apply {
            set(Calendar.YEAR, targetYear)
            set(Calendar.MONTH, targetMonth)
            set(Calendar.DAY_OF_MONTH, safeCutoff.coerceAtMost(getActualMaximum(Calendar.DAY_OF_MONTH)))
            set(Calendar.HOUR_OF_DAY, 23)
            set(Calendar.MINUTE, 59)
            set(Calendar.SECOND, 59)
            set(Calendar.MILLISECOND, 999)
        }
        val startCal = Calendar.getInstance().apply {
            set(Calendar.YEAR, targetYear)
            set(Calendar.MONTH, targetMonth)
            add(Calendar.MONTH, -1)
            val prevCutoff = safeCutoff.coerceAtMost(getActualMaximum(Calendar.DAY_OF_MONTH))
            set(Calendar.DAY_OF_MONTH, prevCutoff)
            add(Calendar.DAY_OF_MONTH, 1) // day after previous cutoff (e.g. 21st)
            set(Calendar.HOUR_OF_DAY, 0)
            set(Calendar.MINUTE, 0)
            set(Calendar.SECOND, 0)
            set(Calendar.MILLISECOND, 0)
        }
        val sdf = SimpleDateFormat("dd/MM/yyyy", Locale.US)
        val label = "${sdf.format(Date(startCal.timeInMillis))} ← ${sdf.format(Date(endCal.timeInMillis))}"
        return BillingCycleRange(
            startMillis = startCal.timeInMillis,
            endMillis = endCal.timeInMillis,
            targetYear = targetYear,
            targetMonth = targetMonth,
            cutoffDay = safeCutoff,
            label = label
        )
    }

    /**
     * Determines the current upcoming statement cycle based on today's date and [cutoffDay].
     * If today is Dec 14 and cutoff is 20 -> upcoming statement is Dec 20 (Nov 21 -> Dec 20).
     * If today is Dec 22 and cutoff is 20 -> upcoming statement is Jan 20 (Dec 21 -> Jan 20).
     */
    fun getCurrentUpcomingCycle(cutoffDay: Int): BillingCycleRange {
        val now = Calendar.getInstance()
        val safeCutoff = cutoffDay.coerceIn(1, 28)
        if (now.get(Calendar.DAY_OF_MONTH) > safeCutoff) {
            now.add(Calendar.MONTH, 1)
        }
        return getCycleForStatementMonth(now.get(Calendar.YEAR), now.get(Calendar.MONTH), safeCutoff)
    }

    /**
     * Filters EPP plans to those billed on the target statement cutoff ([cycle.targetYear], [cycle.targetMonth], [cycle.cutoffDay]).
     * CIB rule: First installment is billed on the first statement cutoff date on or after the EPP start date.
     */
    fun getActiveEppsForCycle(plans: List<EppPlanEntity>, cycle: BillingCycleRange): List<ActiveEppDetail> {
        val result = mutableListOf<ActiveEppDetail>()
        val targetYm = cycle.targetYear * 12 + cycle.targetMonth

        for (plan in plans) {
            val cal = Calendar.getInstance().apply { timeInMillis = plan.startDateMillis }
            val startDay = cal.get(Calendar.DAY_OF_MONTH)
            var firstStmtYear = cal.get(Calendar.YEAR)
            var firstStmtMonth = cal.get(Calendar.MONTH)
            if (startDay > cycle.cutoffDay) {
                firstStmtMonth += 1
                if (firstStmtMonth > 11) {
                    firstStmtMonth = 0
                    firstStmtYear += 1
                }
            }
            val firstStmtYm = firstStmtYear * 12 + firstStmtMonth
            val installmentNumber = (targetYm - firstStmtYm) + 1
            if (installmentNumber in 1..plan.tenorMonths) {
                result.add(ActiveEppDetail(plan = plan, currentInstallmentIndex = installmentNumber))
            }
        }
        return result.sortedByDescending { it.plan.startDateMillis }
    }
}
