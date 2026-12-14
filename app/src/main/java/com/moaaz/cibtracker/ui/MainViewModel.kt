package com.moaaz.cibtracker.ui

import android.app.Application
import android.net.Uri
import androidx.lifecycle.AndroidViewModel
import androidx.lifecycle.viewModelScope
import com.moaaz.cibtracker.data.AppDatabase
import com.moaaz.cibtracker.data.CardSettings
import com.moaaz.cibtracker.data.CardType
import com.moaaz.cibtracker.data.EppPlanEntity
import com.moaaz.cibtracker.data.MerchantRuleEntity
import com.moaaz.cibtracker.data.SettingsStore
import com.moaaz.cibtracker.data.TransactionEntity
import com.moaaz.cibtracker.data.TransactionType
import com.moaaz.cibtracker.domain.ActiveEppDetail
import com.moaaz.cibtracker.domain.BillingCycleRange
import com.moaaz.cibtracker.domain.BillingCycleUtils
import com.moaaz.cibtracker.domain.CsvExporter
import com.moaaz.cibtracker.domain.TargetAlertHelper
import com.moaaz.cibtracker.pdf.BankPdfAnalyzer
import com.moaaz.cibtracker.pdf.PdfParseOutcome
import com.moaaz.cibtracker.pdf.StatementForecastReport
import com.moaaz.cibtracker.sms.CibSmsParser
import com.moaaz.cibtracker.sms.SmsInboxImporter
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.launch
import java.util.Calendar

enum class CardFilter { CREDIT_ONLY, ALL, DEBIT_ONLY }
enum class PeriodMode { BILLING_CYCLE, CALENDAR_MONTH }

data class DashboardUiState(
    val selectedYear: Int,
    val selectedMonth: Int,
    val periodMode: PeriodMode = PeriodMode.BILLING_CYCLE,
    val activeCycle: BillingCycleRange,
    val cardFilter: CardFilter = CardFilter.CREDIT_ONLY,
    val allTransactions: List<TransactionEntity> = emptyList(),
    val filteredTransactions: List<TransactionEntity> = emptyList(),
    val totalCharges: Double = 0.0,
    val totalRefunds: Double = 0.0,
    val netSpend: Double = 0.0,
    val latestAvailableLimit: Double? = null,
    val categoryTotals: List<Pair<String, Double>> = emptyList(),
    val savedEppPlans: List<EppPlanEntity> = emptyList(),
    val currentActiveEpps: List<ActiveEppDetail> = emptyList(),
    val currentActiveEppsTotal: Double = 0.0,
    val settings: CardSettings = CardSettings(),
    val statusMessage: String? = null,
    val isAnalyzingPdf: Boolean = false,
    val forecastReport: StatementForecastReport? = null,
    val needsPdfPassword: Boolean = false,
    val pendingPdfUri: Uri? = null,
    val pendingPdfName: String = "",
    val pendingPdfForceEpp: Boolean = false
)

class MainViewModel(application: Application) : AndroidViewModel(application) {
    private val db = AppDatabase.getInstance(application)
    private val settingsStore = SettingsStore(application)

    private val initialSettings = settingsStore.load()
    private val initialCycle = BillingCycleUtils.getCurrentUpcomingCycle(initialSettings.statementCutoffDay)

    private val selectedYear = MutableStateFlow(initialCycle.targetYear)
    private val selectedMonth = MutableStateFlow(initialCycle.targetMonth)
    private val periodMode = MutableStateFlow(PeriodMode.BILLING_CYCLE)
    private val cardFilter = MutableStateFlow(CardFilter.CREDIT_ONLY)
    private val settingsFlow = MutableStateFlow(initialSettings)
    private val statusMessage = MutableStateFlow<String?>(null)
    private val isAnalyzingPdf = MutableStateFlow(false)
    private val forecastReport = MutableStateFlow<StatementForecastReport?>(null)
    private val pendingPdf = MutableStateFlow<Triple<Uri, String, Boolean>?>(null)
    private val needsPdfPassword = MutableStateFlow(false)

    private val coreFlow = combine(
        db.transactionDao().observeAll(),
        db.eppPlanDao().observeAll(),
        selectedYear,
        selectedMonth,
        periodMode
    ) { allTx, epps, year, month, mode ->
        arrayOf<Any?>(allTx, epps, year, month, mode)
    }

    private val uiControlFlow = combine(
        cardFilter,
        settingsFlow,
        statusMessage,
        isAnalyzingPdf,
        forecastReport
    ) { filter, settings, status, analyzing, report ->
        arrayOf<Any?>(filter, settings, status, analyzing, report)
    }

    val uiState: StateFlow<DashboardUiState> = combine(
        coreFlow,
        uiControlFlow,
        needsPdfPassword,
        pendingPdf
    ) { core, ctrl, needPwd, pdfTriple ->
        @Suppress("UNCHECKED_CAST")
        val allTx = core[0] as List<TransactionEntity>
        @Suppress("UNCHECKED_CAST")
        val epps = core[1] as List<EppPlanEntity>
        val year = core[2] as Int
        val month = core[3] as Int
        val mode = core[4] as PeriodMode

        val filter = ctrl[0] as CardFilter
        val settings = ctrl[1] as CardSettings
        val status = ctrl[2] as String?
        val analyzing = ctrl[3] as Boolean
        val report = ctrl[4] as StatementForecastReport?

        val cycle = BillingCycleUtils.getCycleForStatementMonth(year, month, settings.statementCutoffDay)
        val cal = Calendar.getInstance()

        val periodTx = allTx.filter { tx ->
            val matchDate = when (mode) {
                PeriodMode.BILLING_CYCLE -> tx.timestampMillis in cycle.startMillis..cycle.endMillis
                PeriodMode.CALENDAR_MONTH -> {
                    cal.timeInMillis = tx.timestampMillis
                    cal.get(Calendar.YEAR) == year && cal.get(Calendar.MONTH) == month
                }
            }
            val matchCard = when (filter) {
                CardFilter.CREDIT_ONLY -> tx.cardType == CardType.CREDIT.name
                CardFilter.DEBIT_ONLY -> tx.cardType == CardType.DEBIT.name
                CardFilter.ALL -> true
            }
            matchDate && matchCard
        }

        val charges = periodTx.filter { it.transactionType == TransactionType.CHARGE.name }.sumOf { it.amount }
        val refunds = periodTx.filter { it.transactionType == TransactionType.REFUND.name }.sumOf { it.amount }
        val byCategory = periodTx
            .filter { it.transactionType == TransactionType.CHARGE.name }
            .groupBy { it.category }
            .mapValues { entry -> entry.value.sumOf { it.amount } }
            .toList()
            .sortedByDescending { it.second }

        val latestLimit = allTx
            .filter {
                val typeOk = when (filter) {
                    CardFilter.DEBIT_ONLY -> it.cardType == CardType.DEBIT.name
                    else -> it.cardType == CardType.CREDIT.name
                }
                typeOk && it.availableLimit != null
            }
            .maxByOrNull { it.timestampMillis }
            ?.availableLimit

        val upcomingCycle = BillingCycleUtils.getCurrentUpcomingCycle(settings.statementCutoffDay)
        val activeEpps = BillingCycleUtils.getActiveEppsForCycle(epps, upcomingCycle)
        val activeEppsSum = activeEpps.sumOf { it.plan.installmentAmount }

        DashboardUiState(
            selectedYear = year,
            selectedMonth = month,
            periodMode = mode,
            activeCycle = cycle,
            cardFilter = filter,
            allTransactions = allTx,
            filteredTransactions = periodTx,
            totalCharges = charges,
            totalRefunds = refunds,
            netSpend = (charges - refunds).coerceAtLeast(0.0),
            latestAvailableLimit = latestLimit,
            categoryTotals = byCategory,
            savedEppPlans = epps,
            currentActiveEpps = activeEpps,
            currentActiveEppsTotal = activeEppsSum,
            settings = settings,
            statusMessage = status,
            isAnalyzingPdf = analyzing,
            forecastReport = report,
            needsPdfPassword = needPwd,
            pendingPdfUri = pdfTriple?.first,
            pendingPdfName = pdfTriple?.second ?: "",
            pendingPdfForceEpp = pdfTriple?.third ?: false
        )
    }.stateIn(
        scope = viewModelScope,
        started = SharingStarted.WhileSubscribed(5000),
        initialValue = DashboardUiState(
            selectedYear = initialCycle.targetYear,
            selectedMonth = initialCycle.targetMonth,
            activeCycle = initialCycle,
            settings = initialSettings
        )
    )

    fun previousMonth() {
        val cal = Calendar.getInstance().apply {
            set(Calendar.YEAR, selectedYear.value)
            set(Calendar.MONTH, selectedMonth.value)
            add(Calendar.MONTH, -1)
        }
        selectedYear.value = cal.get(Calendar.YEAR)
        selectedMonth.value = cal.get(Calendar.MONTH)
    }

    fun nextMonth() {
        val cal = Calendar.getInstance().apply {
            set(Calendar.YEAR, selectedYear.value)
            set(Calendar.MONTH, selectedMonth.value)
            add(Calendar.MONTH, 1)
        }
        selectedYear.value = cal.get(Calendar.YEAR)
        selectedMonth.value = cal.get(Calendar.MONTH)
    }

    fun setPeriodMode(mode: PeriodMode) {
        periodMode.value = mode
    }

    fun setCardFilter(filter: CardFilter) {
        cardFilter.value = filter
    }

    fun syncSmsInbox() {
        viewModelScope.launch {
            statusMessage.value = "جاري فحص رسائل CIB..."
            try {
                val res = SmsInboxImporter.syncInbox(getApplication())
                val active = db.transactionDao().getAllActive()
                TargetAlertHelper.checkAndNotify(getApplication(), settingsFlow.value, active)
                refreshOpenForecastIfNeeded(active)
                statusMessage.value = "تم فحص ${res.scannedCount} رسالة CIB وإضافة ${res.importedCount} عملية جديدة"
            } catch (_: Exception) {
                statusMessage.value = "تعذر قراءة الرسائل: تأكد من تفعيل صلاحية SMS من إعدادات شاومي"
            }
        }
    }

    fun updateCategory(tx: TransactionEntity, newCategory: String, applyToMerchant: Boolean) {
        viewModelScope.launch {
            if (applyToMerchant) {
                val keyword = tx.merchant.trim().uppercase()
                db.merchantRuleDao().upsert(MerchantRuleEntity(keyword, newCategory))
                db.transactionDao().updateCategoryByMerchantKeyword(keyword, newCategory)
            } else {
                db.transactionDao().updateCategoryById(tx.id, newCategory)
            }
        }
    }

    fun addManualTransaction(merchant: String, amount: Double, category: String, isRefund: Boolean) {
        viewModelScope.launch {
            val nowMs = System.currentTimeMillis()
            val tx = TransactionEntity(
                smsHash = CibSmsParser.computeHash("MANUAL|$merchant|$amount|$nowMs"),
                cardLast4 = settingsFlow.value.trackedCreditCardLast4.ifBlank { "5628" },
                cardType = CardType.CREDIT.name,
                transactionType = if (isRefund) TransactionType.REFUND.name else TransactionType.CHARGE.name,
                amount = amount,
                currency = "EGP",
                merchant = merchant.trim(),
                category = category,
                paymentMethod = "Manual",
                timestampMillis = nowMs
            )
            db.transactionDao().insertIgnore(tx)
            val active = db.transactionDao().getAllActive()
            TargetAlertHelper.checkAndNotify(getApplication(), settingsFlow.value, active)
            refreshOpenForecastIfNeeded(active)
            statusMessage.value = "تم إضافة العملية يدوياً"
        }
    }

    fun deleteTransaction(id: Long) {
        viewModelScope.launch {
            db.transactionDao().deleteById(id)
            refreshOpenForecastIfNeeded(db.transactionDao().getAllActive())
        }
    }

    private suspend fun refreshOpenForecastIfNeeded(activeTx: List<TransactionEntity>) {
        val current = forecastReport.value ?: return
        val epps = db.eppPlanDao().getAll()
        forecastReport.value = BankPdfAnalyzer.buildForecastReport(
            fileName = current.fileName,
            allPdfTx = current.cyclePdfItems,
            usedOcr = current.usedOcr,
            allSmsTransactions = activeTx,
            savedEppPlans = epps,
            settings = settingsFlow.value
        )
    }

    fun saveSettings(newSettings: CardSettings) {
        settingsStore.save(newSettings)
        settingsFlow.value = newSettings
        statusMessage.value = "تم حفظ إعدادات الكارت (إقفال يوم ${newSettings.statementCutoffDay})"
    }

    fun analyzePdf(uri: Uri, fileName: String, password: String? = null, forceEpp: Boolean = false) {
        viewModelScope.launch {
            pendingPdf.value = Triple(uri, fileName, forceEpp)
            needsPdfPassword.value = false
            isAnalyzingPdf.value = true
            statusMessage.value = "جاري قراءة الـ PDF (مع OCR لملفات CIB)..."

            val currentEpps = db.eppPlanDao().getAll()
            val outcome = BankPdfAnalyzer.analyzeAuto(
                context = getApplication(),
                uri = uri,
                fileName = fileName,
                password = password,
                allSmsTransactions = uiState.value.allTransactions,
                savedEppPlans = currentEpps,
                settings = settingsFlow.value,
                forceEppMode = forceEpp
            )
            isAnalyzingPdf.value = false

            when (outcome) {
                is PdfParseOutcome.EppSuccess -> {
                    db.eppPlanDao().clearAll()
                    db.eppPlanDao().upsertAll(outcome.parsedPlans)
                    val upcoming = BillingCycleUtils.getCurrentUpcomingCycle(settingsFlow.value.statementCutoffDay)
                    val active = BillingCycleUtils.getActiveEppsForCycle(outcome.parsedPlans, upcoming)
                    // If a transactions report is already open, refresh it immediately with the new EPPs!
                    forecastReport.value?.let { oldReport ->
                        forecastReport.value = BankPdfAnalyzer.buildForecastReport(
                            fileName = oldReport.fileName,
                            allPdfTx = oldReport.cyclePdfItems,
                            usedOcr = oldReport.usedOcr,
                            allSmsTransactions = uiState.value.allTransactions,
                            savedEppPlans = outcome.parsedPlans,
                            settings = settingsFlow.value
                        )
                    }
                    statusMessage.value = "تم استخراج ${outcome.parsedPlans.size} خطة تقسيط (${active.size} نشطة هذا الشهر)"
                }
                is PdfParseOutcome.TransactionsSuccess -> {
                    forecastReport.value = outcome.report
                    statusMessage.value = "تم تحليل الدورة (${outcome.report.cycle.label}) بنجاح"
                }
                is PdfParseOutcome.PasswordRequired -> {
                    needsPdfPassword.value = true
                    statusMessage.value = "الملف محمي بكلمة سر — أدخل كلمة سر كشف الحساب"
                }
                is PdfParseOutcome.Error -> {
                    statusMessage.value = outcome.message
                }
            }
        }
    }

    fun dismissPasswordPrompt() {
        needsPdfPassword.value = false
    }

    fun exportCsv(uri: Uri) {
        viewModelScope.launch {
            val count = CsvExporter.exportToUri(getApplication(), uri, uiState.value.filteredTransactions)
            statusMessage.value = "تم تصدير $count عملية إلى ملف CSV"
        }
    }

    fun clearStatus() {
        statusMessage.value = null
    }
}
