package com.moaaz.cibtracker.data

import android.content.Context

data class CardSettings(
    val creditLimit: Double = 30000.0,
    val statementCutoffDay: Int = 20,
    val monthlyInstallments: Double = 0.0,
    val trackedCreditCardLast4: String = "5628",
    val monthlySpendTarget: Double = 0.0,
    val targetWarningPercent: Int = 80
)

class SettingsStore(context: Context) {
    private val prefs = context.getSharedPreferences("cib_tracker_prefs", Context.MODE_PRIVATE)

    fun load(): CardSettings {
        return CardSettings(
            creditLimit = prefs.getFloat("credit_limit", 30000f).toDouble(),
            statementCutoffDay = prefs.getInt("cutoff_day", 20).coerceIn(1, 28),
            monthlyInstallments = prefs.getFloat("monthly_installments", 0f).toDouble(),
            trackedCreditCardLast4 = prefs.getString("credit_last4", "5628") ?: "5628",
            monthlySpendTarget = prefs.getFloat("monthly_spend_target", 0f).toDouble(),
            targetWarningPercent = prefs.getInt("target_warning_pct", 80).coerceIn(50, 99)
        )
    }

    fun save(settings: CardSettings) {
        prefs.edit()
            .putFloat("credit_limit", settings.creditLimit.toFloat())
            .putInt("cutoff_day", settings.statementCutoffDay.coerceIn(1, 28))
            .putFloat("monthly_installments", settings.monthlyInstallments.toFloat())
            .putString("credit_last4", settings.trackedCreditCardLast4.trim())
            .putFloat("monthly_spend_target", settings.monthlySpendTarget.toFloat())
            .putInt("target_warning_pct", settings.targetWarningPercent.coerceIn(50, 99))
            .apply()
    }
}
