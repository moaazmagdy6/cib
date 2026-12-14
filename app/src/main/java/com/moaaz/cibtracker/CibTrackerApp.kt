package com.moaaz.cibtracker

import android.app.Application
import android.app.NotificationChannel
import android.app.NotificationManager
import android.os.Build
import com.tom_roush.pdfbox.android.PDFBoxResourceLoader

class CibTrackerApp : Application() {
    override fun onCreate() {
        super.onCreate()
        PDFBoxResourceLoader.init(applicationContext)
        createNotificationChannels()
    }

    private fun createNotificationChannels() {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
            val nm = getSystemService(NotificationManager::class.java)

            val txChannel = NotificationChannel(
                CHANNEL_TRANSACTIONS,
                "إشعارات العمليات الفورية (Pop-up)",
                NotificationManager.IMPORTANCE_HIGH
            ).apply {
                description = "إشعار فوري منبثق عند تسجيل أي عملية كارت جديدة من رسالة البنك"
                enableVibration(true)
                enableLights(true)
            }
            nm.createNotificationChannel(txChannel)

            val targetChannel = NotificationChannel(
                CHANNEL_BUDGET_ALERTS,
                "تنبيهات حد الصرف الشهري",
                NotificationManager.IMPORTANCE_HIGH
            ).apply {
                description = "تنبيه عند الاقتراب من هدف المصروف الشهري أو تخطيه"
                enableVibration(true)
            }
            nm.createNotificationChannel(targetChannel)
        }
    }

    companion object {
        const val CHANNEL_TRANSACTIONS = "cib_transactions_popup_v2"
        const val CHANNEL_BUDGET_ALERTS = "cib_budget_alerts_v1"
    }
}
