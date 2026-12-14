package com.moaaz.cibtracker.domain

import com.moaaz.cibtracker.data.MerchantRuleEntity

object CategoryEngine {
    val DEFAULT_CATEGORIES = listOf(
        "سوبرماركت",
        "تسوق أونلاين",
        "أكل ومطاعم",
        "بنزين ومواصلات",
        "اتصالات وفواتير",
        "صحة وصيدليات",
        "ملابس وترفيه",
        "أخرى"
    )

    private val BUILTIN_RULES: List<Pair<List<String>, String>> = listOf(
        listOf(
            "HYPER ONE", "HYPERONE", "CARREFOUR", "SPINNEYS", "KAZYON", "BIM",
            "FATHALLA", "SEOUDI", "METRO", "GOURMET", "OSCAR", "ZAHRAN", "LULU", "FRESH"
        ) to "سوبرماركت",
        listOf(
            "AMAZON", "NOON", "JUMIA", "TEMU", "SHEIN", "B.TECH", "BTECH", "IKEA", "2B"
        ) to "تسوق أونلاين",
        listOf(
            "TALABAT", "ELMENUS", "BREADFAST", "RABBIT", "MCDONALD", "KFC", "PIZZA",
            "BURGER", "STARBUCKS", "COSTA", "CILANTRO", "TBS", "CAFE", "RESTAURANT", "COOK DOOR"
        ) to "أكل ومطاعم",
        listOf(
            "TOTAL", "CHILLOUT", "MOBIL", "SHELL", "GASTEC", "WATANIYA", "EMARAT",
            "UBER", "CAREEM", "INDRIVE", "SWVL", "OLA ENERGY", "TAQA"
        ) to "بنزين ومواصلات",
        listOf(
            "VODAFONE", "ORANGE", "ETISALAT", "TELECOM", "FAWRY", "INSTAPAY",
            "ELECTRIC", "GAS", "WATER", "MYWE", "VALU"
        ) to "اتصالات وفواتير",
        listOf(
            "EZABY", "SEIF", "19011", "PHARMACY", "HOSPITAL", "CLINIC", "MOKHTABAR",
            "AL BORG", "ALBORG", "LAB", "DENTAL", "ROSHDY", "MISR PHARM"
        ) to "صحة وصيدليات",
        listOf(
            "ZARA", "H&M", "LC WAIKIKI", "DEFACTO", "MAX", "ADIDAS", "NIKE",
            "VOX", "CINEMA", "NETFLIX", "SPOTIFY", "APPLE.COM", "GOOGLE"
        ) to "ملابس وترفيه"
    )

    fun categorize(merchant: String, customRules: List<MerchantRuleEntity>): String {
        val upper = merchant.uppercase()
        // 1. User-learned custom rules take priority
        for (rule in customRules) {
            if (rule.merchantKeyword.isNotBlank() && upper.contains(rule.merchantKeyword.uppercase())) {
                return rule.category
            }
        }
        // 2. Built-in Egyptian merchant dictionary
        for ((keywords, category) in BUILTIN_RULES) {
            if (keywords.any { upper.contains(it) }) {
                return category
            }
        }
        return "أخرى"
    }
}
