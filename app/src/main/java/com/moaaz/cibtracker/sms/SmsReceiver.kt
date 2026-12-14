package com.moaaz.cibtracker.sms

import android.Manifest
import android.app.PendingIntent
import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.provider.Telephony
import androidx.core.app.NotificationCompat
import androidx.core.app.NotificationManagerCompat
import androidx.core.content.ContextCompat
import com.moaaz.cibtracker.CibTrackerApp
import com.moaaz.cibtracker.MainActivity
import com.moaaz.cibtracker.data.AppDatabase
import com.moaaz.cibtracker.data.SettingsStore
import com.moaaz.cibtracker.data.TransactionType
import com.moaaz.cibtracker.domain.TargetAlertHelper
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import java.util.Locale

class SmsReceiver : BroadcastReceiver() {
    override fun onReceive(context: Context, intent: Intent) {
        if (intent.action != Telephony.Sms.Intents.SMS_RECEIVED_ACTION) return
        val messages = Telephony.Sms.Intents.getMessagesFromIntent(intent)
        if (messages.isNullOrEmpty()) return

        val sender = messages.firstOrNull()?.displayOriginatingAddress
        val fullBody = messages.joinToString(separator = "") { it.messageBody ?: "" }
        val timestamp = messages.firstOrNull()?.timestampMillis ?: System.currentTimeMillis()

        val pendingResult = goAsync()
        CoroutineScope(Dispatchers.IO).launch {
            try {
                val db = AppDatabase.getInstance(context)
                val rules = db.merchantRuleDao().getAll()
                val parsed = CibSmsParser.parse(sender, fullBody, timestamp, rules)
                if (parsed != null) {
                    val insertedId = db.transactionDao().insertIgnore(parsed)
                    if (insertedId != -1L) {
                        notifyUserPopup(
                            context,
                            parsed.merchant,
                            parsed.amount,
                            parsed.currency,
                            parsed.category,
                            parsed.transactionType
                        )
                        val settings = SettingsStore(context).load()
                        val allActive = db.transactionDao().getAllActive()
                        TargetAlertHelper.checkAndNotify(context, settings, allActive)
                    }
                }
            } finally {
                pendingResult.finish()
            }
        }
    }

    private fun notifyUserPopup(
        context: Context,
        merchant: String,
        amount: Double,
        currency: String,
        category: String,
        txType: String
    ) {
        if (ContextCompat.checkSelfPermission(context, Manifest.permission.POST_NOTIFICATIONS)
            != PackageManager.PERMISSION_GRANTED
        ) return

        val isRefund = txType == TransactionType.REFUND.name
        val title = if (isRefund) "تم تسجيل مرتجع CIB" else "تم تسجيل مصروف CIB"
        val body = "${"%,.2f".format(Locale.US, amount)} $currency في $merchant • بند: $category"

        val openIntent = PendingIntent.getActivity(
            context,
            1001,
            Intent(context, MainActivity::class.java),
            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE
        )

        val notification = NotificationCompat.Builder(context, CibTrackerApp.CHANNEL_TRANSACTIONS)
            .setSmallIcon(android.R.drawable.ic_dialog_info)
            .setContentTitle(title)
            .setContentText(body)
            .setStyle(NotificationCompat.BigTextStyle().bigText(body))
            .setPriority(NotificationCompat.PRIORITY_HIGH)
            .setCategory(NotificationCompat.CATEGORY_MESSAGE)
            .setDefaults(NotificationCompat.DEFAULT_ALL)
            .setContentIntent(openIntent)
            .setAutoCancel(true)
            .build()

        NotificationManagerCompat.from(context).notify(System.currentTimeMillis().toInt(), notification)
    }
}
