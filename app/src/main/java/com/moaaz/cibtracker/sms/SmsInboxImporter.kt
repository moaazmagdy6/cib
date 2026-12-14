package com.moaaz.cibtracker.sms

import android.content.Context
import android.net.Uri
import com.moaaz.cibtracker.data.AppDatabase
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext

data class ImportResult(val scannedCount: Int, val importedCount: Int)

object SmsInboxImporter {
    suspend fun syncInbox(context: Context): ImportResult = withContext(Dispatchers.IO) {
        val db = AppDatabase.getInstance(context)
        val rules = db.merchantRuleDao().getAll()
        val uri = Uri.parse("content://sms/inbox")
        val projection = arrayOf("address", "body", "date")

        var scanned = 0
        val parsedList = mutableListOf<com.moaaz.cibtracker.data.TransactionEntity>()

        context.contentResolver.query(uri, projection, null, null, "date DESC")?.use { cursor ->
            val addrIdx = cursor.getColumnIndex("address")
            val bodyIdx = cursor.getColumnIndex("body")
            val dateIdx = cursor.getColumnIndex("date")

            while (cursor.moveToNext()) {
                val sender = if (addrIdx >= 0) cursor.getString(addrIdx) else null
                val body = if (bodyIdx >= 0) cursor.getString(bodyIdx) else null
                val date = if (dateIdx >= 0) cursor.getLong(dateIdx) else System.currentTimeMillis()
                if (body.isNullOrBlank()) continue

                if (CibSmsParser.isCibSender(sender) || body.contains("CIB", ignoreCase = true)) {
                    scanned++
                    CibSmsParser.parse(sender, body, date, rules)?.let { parsedList.add(it) }
                }
            }
        }

        val results = db.transactionDao().insertAllIgnore(parsedList)
        val newlyInserted = results.count { it != -1L }
        ImportResult(scannedCount = scanned, importedCount = newlyInserted)
    }
}
