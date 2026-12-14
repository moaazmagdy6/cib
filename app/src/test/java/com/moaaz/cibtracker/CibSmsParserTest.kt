package com.moaaz.cibtracker

import com.moaaz.cibtracker.data.CardType
import com.moaaz.cibtracker.data.TransactionType
import com.moaaz.cibtracker.sms.CibSmsParser
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Test

class CibSmsParserTest {
    @Test
    fun parsesCibPayCreditCharge() {
        val sms = "Your credit card ending with#5628 using CIB Pay was charged for EGP 473.80 at HYPER ONE - ZA on 13/12/26  at 22:22. Card available limit is EGP  19279.47. For more details, please visit https://cib.eg/mb"
        val tx = CibSmsParser.parse("CIB", sms, 1700000000000L, emptyList())
        assertNotNull(tx)
        assertEquals("5628", tx!!.cardLast4)
        assertEquals(CardType.CREDIT.name, tx.cardType)
        assertEquals(473.80, tx.amount, 0.001)
        assertEquals("HYPER ONE - ZA", tx.merchant)
        assertEquals("سوبرماركت", tx.category)
        assertEquals("CIB Pay", tx.paymentMethod)
        assertEquals(19279.47, tx.availableLimit!!, 0.001)
    }

    @Test
    fun parsesArabicCreditRefund() {
        val sms = "لقد تم رد EGP266.69 على بطاقتكم الائتمانية المنتهية بـ# 5628 من <Amazon Retail . يرجى ملاحظة أن هذا المبلغ سيتم إضافته إلى رصيد بطاقتك ولا يتم اعتباره بمثابة دفعة للمديونيات المستحقة لهذا الشهر."
        val tx = CibSmsParser.parse("CIB", sms, 1700000000000L, emptyList())
        assertNotNull(tx)
        assertEquals(TransactionType.REFUND.name, tx!!.transactionType)
        assertEquals(266.69, tx.amount, 0.001)
        assertEquals("Amazon Retail", tx.merchant)
        assertEquals("تسوق أونلاين", tx.category)
    }

    @Test
    fun parsesArabicDebitCharge() {
        val sms = "تم سحب مبلغ 7000.00 EGP من بطاقة الخصم المباشر المنتهية بـ **6768 من CIB في Vodafone Internati ، 11/12/26 20:00 الرصيد المتاح 24325.50 EGP"
        val tx = CibSmsParser.parse("CIB", sms, 1700000000000L, emptyList())
        assertNotNull(tx)
        assertEquals(CardType.DEBIT.name, tx!!.cardType)
        assertEquals("6768", tx.cardLast4)
        assertEquals(7000.00, tx.amount, 0.001)
        assertEquals("Vodafone Internati", tx.merchant)
        assertEquals("اتصالات وفواتير", tx.category)
        assertEquals(24325.50, tx.availableLimit!!, 0.001)
    }
}
