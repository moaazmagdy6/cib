package com.moaaz.cibtracker.sms

import com.moaaz.cibtracker.data.CardType
import com.moaaz.cibtracker.data.MerchantRuleEntity
import com.moaaz.cibtracker.data.TransactionEntity
import com.moaaz.cibtracker.data.TransactionType
import com.moaaz.cibtracker.domain.CategoryEngine
import java.security.MessageDigest
import java.text.SimpleDateFormat
import java.util.Locale

object CibSmsParser {

    // Pattern 1: CIB Credit Card Charge (English - standard or CIB Pay / Apple Pay / Google Pay)
    // Example:
    // Your credit card ending with#5628 using CIB Pay was charged for EGP 473.80 at HYPER ONE - ZA on 13/12/26  at 22:22. Card available limit is EGP  19279.47.
    private val EN_CREDIT_CHARGE = Regex(
        pattern = """Your credit card ending with\s*#?(\d{4})\s*(?:using\s+(.+?)\s+)?was charged for\s+([A-Z]{3})\s*([\d,]+\.\d{2})\s+at\s+(.+?)\s+on\s+(\d{2}/\d{2}/\d{2,4})\s+at\s+(\d{2}:\d{2})\.?(?:.*?available limit is\s+[A-Z]{3}\s*([\d,]+\.\d{2}))?""",
        options = setOf(RegexOption.IGNORE_CASE, RegexOption.DOT_MATCHES_ALL)
    )

    // Pattern 2: CIB Credit Card Refund (Arabic)
    // Example:
    // لقد تم رد EGP266.69 على بطاقتكم الائتمانية المنتهية بـ# 5628 من <Amazon Retail . يرجى ملاحظة...
    private val AR_CREDIT_REFUND = Regex(
        pattern = """تم رد\s+([A-Z]{3})\s*([\d,]+\.\d{2})\s+على بطاقتكم الائتمانية المنتهية بـ\s*#?\s*(\d{4})\s+من\s*[<>]?\s*([^.\n]+)""",
        options = setOf(RegexOption.DOT_MATCHES_ALL)
    )

    // Pattern 3: CIB Debit Card Charge / Withdrawal (Arabic)
    // Example:
    // تم سحب مبلغ 7000.00 EGP من بطاقة الخصم المباشر المنتهية بـ **6768 من CIB في Vodafone Internati ، 11/12/26 20:00 الرصيد المتاح 24325.50 EGP
    private val AR_DEBIT_CHARGE = Regex(
        pattern = """تم (?:سحب|خصم) مبلغ\s+([\d,]+\.\d{2})\s+([A-Z]{3})\s+من بطاقة الخصم المباشر المنتهية بـ\s*\**\s*(\d{4})\s+من\s+CIB\s+في\s+(.+?)\s*[،,]\s*(\d{2}/\d{2}/\d{2,4})\s+(\d{2}:\d{2})(?:.*?الرصيد المتاح\s+([\d,]+\.\d{2}))?""",
        options = setOf(RegexOption.DOT_MATCHES_ALL)
    )

    // Pattern 4: CIB Credit Card Charge (Arabic fallback)
    private val AR_CREDIT_CHARGE = Regex(
        pattern = """تم (?:خصم|سحب|استخدام) مبلغ\s+([\d,]+\.\d{2})\s*([A-Z]{3})\s+.*?الائتمانية المنتهية بـ\s*[#*]?\s*(\d{4})\s+(?:في|لدى)\s+(.+?)\s*[،,]\s*(\d{2}/\d{2}/\d{2,4})\s+(\d{2}:\d{2})(?:.*?(?:الحد المتاح|الرصيد المتاح)\s+([\d,]+\.\d{2}))?""",
        options = setOf(RegexOption.DOT_MATCHES_ALL)
    )

    fun isCibSender(sender: String?): Boolean {
        if (sender.isNullOrBlank()) return false
        val clean = sender.uppercase(Locale.US).replace("-", "").replace(" ", "")
        return clean.contains("CIB")
    }

    fun parse(
        sender: String?,
        body: String,
        receivedTimestampMillis: Long,
        customRules: List<MerchantRuleEntity>
    ): TransactionEntity? {
        if (!isCibSender(sender) && !body.contains("CIB", ignoreCase = true) && !body.contains("cib.eg", ignoreCase = true)) {
            return null
        }

        val normalizedBody = body.replace('\u00A0', ' ').trim()

        // 1. English Credit Card Charge
        EN_CREDIT_CHARGE.find(normalizedBody)?.let { m ->
            val last4 = m.groupValues[1]
            val method = m.groupValues[2].ifBlank { "Card" }.trim()
            val currency = m.groupValues[3].uppercase(Locale.US)
            val amount = parseAmount(m.groupValues[4])
            val merchant = m.groupValues[5].trim()
            val ts = parseDateTime(m.groupValues[6], m.groupValues[7]) ?: receivedTimestampMillis
            val avail = m.groupValues[8].takeIf { it.isNotBlank() }?.let { parseAmount(it) }

            return TransactionEntity(
                smsHash = computeHash("EN_CC|$last4|$amount|$merchant|$ts"),
                cardLast4 = last4,
                cardType = CardType.CREDIT.name,
                transactionType = TransactionType.CHARGE.name,
                amount = amount,
                currency = currency,
                merchant = merchant,
                category = CategoryEngine.categorize(merchant, customRules),
                paymentMethod = method,
                availableLimit = avail,
                timestampMillis = ts,
                rawMessage = normalizedBody
            )
        }

        // 2. Arabic Credit Card Refund
        AR_CREDIT_REFUND.find(normalizedBody)?.let { m ->
            val currency = m.groupValues[1].uppercase(Locale.US)
            val amount = parseAmount(m.groupValues[2])
            val last4 = m.groupValues[3]
            val merchant = m.groupValues[4].trim().trimEnd('>', '<')
            // Include minute-level timestamp bucket so legitimate multiple identical refunds in separate messages are preserved
            val bucket = receivedTimestampMillis / 1000L

            return TransactionEntity(
                smsHash = computeHash("AR_REFUND|$last4|$amount|$merchant|$bucket"),
                cardLast4 = last4,
                cardType = CardType.CREDIT.name,
                transactionType = TransactionType.REFUND.name,
                amount = amount,
                currency = currency,
                merchant = merchant,
                category = CategoryEngine.categorize(merchant, customRules),
                paymentMethod = "Refund",
                availableLimit = null,
                timestampMillis = receivedTimestampMillis,
                rawMessage = normalizedBody
            )
        }

        // 3. Arabic Debit Card Charge
        AR_DEBIT_CHARGE.find(normalizedBody)?.let { m ->
            val amount = parseAmount(m.groupValues[1])
            val currency = m.groupValues[2].uppercase(Locale.US)
            val last4 = m.groupValues[3]
            val merchant = m.groupValues[4].trim()
            val ts = parseDateTime(m.groupValues[5], m.groupValues[6]) ?: receivedTimestampMillis
            val avail = m.groupValues[7].takeIf { it.isNotBlank() }?.let { parseAmount(it) }

            return TransactionEntity(
                smsHash = computeHash("AR_DEBIT|$last4|$amount|$merchant|$ts|$avail"),
                cardLast4 = last4,
                cardType = CardType.DEBIT.name,
                transactionType = TransactionType.CHARGE.name,
                amount = amount,
                currency = currency,
                merchant = merchant,
                category = CategoryEngine.categorize(merchant, customRules),
                paymentMethod = "Debit Card",
                availableLimit = avail,
                timestampMillis = ts,
                rawMessage = normalizedBody
            )
        }

        // 4. Arabic Credit Card Charge fallback
        AR_CREDIT_CHARGE.find(normalizedBody)?.let { m ->
            val amount = parseAmount(m.groupValues[1])
            val currency = m.groupValues[2].uppercase(Locale.US)
            val last4 = m.groupValues[3]
            val merchant = m.groupValues[4].trim()
            val ts = parseDateTime(m.groupValues[5], m.groupValues[6]) ?: receivedTimestampMillis
            val avail = m.groupValues[7].takeIf { it.isNotBlank() }?.let { parseAmount(it) }

            return TransactionEntity(
                smsHash = computeHash("AR_CC|$last4|$amount|$merchant|$ts|$avail"),
                cardLast4 = last4,
                cardType = CardType.CREDIT.name,
                transactionType = TransactionType.CHARGE.name,
                amount = amount,
                currency = currency,
                merchant = merchant,
                category = CategoryEngine.categorize(merchant, customRules),
                paymentMethod = "Card",
                availableLimit = avail,
                timestampMillis = ts,
                rawMessage = normalizedBody
            )
        }

        return null
    }

    private fun parseAmount(raw: String): Double {
        return raw.replace(",", "").trim().toDoubleOrNull() ?: 0.0
    }

    private fun parseDateTime(dateStr: String, timeStr: String): Long? {
        val patterns = listOf("dd/MM/yy HH:mm", "dd/MM/yyyy HH:mm")
        for (p in patterns) {
            try {
                val sdf = SimpleDateFormat(p, Locale.US)
                sdf.isLenient = false
                return sdf.parse("$dateStr $timeStr")?.time
            } catch (_: Exception) {
            }
        }
        return null
    }

    fun computeHash(input: String): String {
        val digest = MessageDigest.getInstance("SHA-256").digest(input.toByteArray(Charsets.UTF_8))
        return digest.joinToString("") { "%02x".format(it) }
    }
}
