package com.moaaz.cibtracker.data

import androidx.room.Entity
import androidx.room.Index
import androidx.room.PrimaryKey

enum class CardType { CREDIT, DEBIT }
enum class TransactionType { CHARGE, REFUND }

@Entity(
    tableName = "transactions",
    indices = [Index(value = ["smsHash"], unique = true)]
)
data class TransactionEntity(
    @PrimaryKey(autoGenerate = true) val id: Long = 0,
    val smsHash: String,
    val cardLast4: String,
    val cardType: String,           // CREDIT or DEBIT
    val transactionType: String,    // CHARGE or REFUND
    val amount: Double,
    val currency: String = "EGP",
    val merchant: String,
    val category: String,
    val paymentMethod: String = "Card", // Card, CIB Pay, Manual, PDF
    val availableLimit: Double? = null,
    val timestampMillis: Long,
    val rawMessage: String = "",
    val isDeleted: Boolean = false
)

@Entity(tableName = "merchant_rules")
data class MerchantRuleEntity(
    @PrimaryKey val merchantKeyword: String,
    val category: String
)

@Entity(
    tableName = "epp_plans",
    indices = [Index(value = ["planHash"], unique = true)]
)
data class EppPlanEntity(
    @PrimaryKey(autoGenerate = true) val id: Long = 0,
    val planHash: String,
    val startDateStr: String,
    val startDateMillis: Long,
    val description: String,
    val tenorMonths: Int,
    val totalAmount: Double,
    val installmentAmount: Double,
    val currency: String = "EGP"
)
