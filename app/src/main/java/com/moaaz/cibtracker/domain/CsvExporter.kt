package com.moaaz.cibtracker.domain

import android.content.Context
import android.net.Uri
import com.moaaz.cibtracker.data.TransactionEntity
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

object CsvExporter {
    suspend fun exportToUri(context: Context, uri: Uri, transactions: List<TransactionEntity>): Int =
        withContext(Dispatchers.IO) {
            val sdf = SimpleDateFormat("yyyy-MM-dd HH:mm", Locale.US)
            context.contentResolver.openOutputStream(uri)?.bufferedWriter(Charsets.UTF_8)?.use { out ->
                // UTF-8 BOM so Excel opens Arabic cleanly
                out.write("\uFEFF")
                out.write("Date,Card,CardType,Type,Amount,Currency,Merchant,Category,Method,AvailableLimit\n")
                for (tx in transactions) {
                    val safeMerchant = tx.merchant.replace("\"", "\"\"")
                    val safeCategory = tx.category.replace("\"", "\"\"")
                    out.write(
                        "${sdf.format(Date(tx.timestampMillis))}," +
                            "#${tx.cardLast4}," +
                            "${tx.cardType}," +
                            "${tx.transactionType}," +
                            "${"%.2f".format(Locale.US, tx.amount)}," +
                            "${tx.currency}," +
                            "\"$safeMerchant\"," +
                            "\"$safeCategory\"," +
                            "${tx.paymentMethod}," +
                            "${tx.availableLimit?.let { "%.2f".format(Locale.US, it) } ?: ""}\n"
                    )
                }
            }
            transactions.size
        }
}
