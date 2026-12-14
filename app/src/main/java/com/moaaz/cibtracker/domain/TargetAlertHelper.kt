package com.moaaz.cibtracker.domain

import android.Manifest
import android.app.PendingIntent
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import androidx.core.app.NotificationCompat
import androidx.core.app.NotificationManagerCompat
import androidx.core.content.ContextCompat
import com.moaaz.cibtracker.CibTrackerApp
import com.moaaz.cibtracker.MainActivity
import com.moaaz.cibtracker.data.CardSettings
import com.moaaz.cibtracker.data.CardType
import com.moaaz.cibtracker.data.TransactionEntity
import com.moaaz.cibtracker.data.TransactionType
import java.util.Locale

object TargetAlertHelper {

    fun checkAndNotify(
        context: Context,
        settings: CardSettings,
        activeTransactions: List<TransactionEntity>
    ) {
        if (settings.monthlySpendTarget <= 0.0) return
        if (ContextCompat.checkSelfPermission(context, Manifest.permission.POST_NOTIFICATIONS)
            != PackageManager.PERMISSION_GRANTED
        ) return

        val cycle = BillingCycleUtils.getCurrentUpcomingCycle(settings.statementCutoffDay)
        val cycleTx = activeTransactions.filter {
            it.cardType == CardType.CREDIT.name && it.timestampMillis in cycle.startMillis..cycle.endMillis
        }
        val charges = cycleTx.filter { it.transactionType == TransactionType.CHARGE.name }.sumOf { it.amount }
        val refunds = cycleTx.filter { it.transactionType == TransactionType.REFUND.name }.sumOf { it.amount }
        val netSpend = (charges - refunds).coerceAtLeast(0.0)

        val ratioPct = (netSpend / settings.monthlySpendTarget) * 100.0
        val currentLevel = when {
            ratioPct >= 100.0 -> 2 // EXCEEDED
            ratioPct >= settings.targetWarningPercent -> 1 // NEAR
            else -> 0
        }
        if (currentLevel == 0) return

        val prefs = context.getSharedPreferences("cib_target_alerts", Context.MODE_PRIVATE)
        val cycleKey = "level_${cycle.targetYear}_${cycle.targetMonth}"
        val lastNotifiedLevel = prefs.getInt(cycleKey, 0)
        if (currentLevel <= lastNotifiedLevel) return

        prefs.edit().putInt(cycleKey, currentLevel).apply()

        val title: String
        val body: String
        if (currentLevel == 2) {
            title = "تخطيت هدف المصروف الشهري!"
            body = "صرفت ${"%,.2f".format(Locale.US, netSpend)} EGP من هدف ${"%,.0f".format(Locale.US, settings.monthlySpendTarget)} EGP (${ratioPct.toInt()}%)"
        } else {
            title = "تنبيه: اقتربت من هدف المصروف الشهري"
            body = "وصلت إلى ${ratioPct.toInt()}% من هدفك (${"%,.2f".format(Locale.US, netSpend)} / ${"%,.0f".format(Locale.US, settings.monthlySpendTarget)} EGP)"
        }

        val openIntent = PendingIntent.getActivity(
            context,
            1002,
            Intent(context, MainActivity::class.java),
            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE
        )

        val notif = NotificationCompat.Builder(context, CibTrackerApp.CHANNEL_BUDGET_ALERTS)
            .setSmallIcon(android.R.drawable.ic_dialog_alert)
            .setContentTitle(title)
            .setContentText(body)
            .setStyle(NotificationCompat.BigTextStyle().bigText(body))
            .setPriority(NotificationCompat.PRIORITY_HIGH)
            .setDefaults(NotificationCompat.DEFAULT_ALL)
            .setContentIntent(openIntent)
            .setAutoCancel(true)
            .build()

        NotificationManagerCompat.from(context).notify(9001 + currentLevel, notif)
    }
}
