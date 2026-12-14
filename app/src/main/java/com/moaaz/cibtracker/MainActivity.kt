package com.moaaz.cibtracker

import android.Manifest
import android.content.pm.PackageManager
import android.os.Build
import android.os.Bundle
import android.provider.OpenableColumns
import androidx.activity.ComponentActivity
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.compose.setContent
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.*
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalLayoutDirection
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.input.PasswordVisualTransformation
import androidx.compose.ui.unit.LayoutDirection
import androidx.compose.ui.unit.dp
import androidx.core.content.ContextCompat
import androidx.lifecycle.viewmodel.compose.viewModel
import com.moaaz.cibtracker.data.CardSettings
import com.moaaz.cibtracker.data.TransactionEntity
import com.moaaz.cibtracker.data.TransactionType
import com.moaaz.cibtracker.domain.CategoryEngine
import com.moaaz.cibtracker.pdf.StatementForecastReport
import com.moaaz.cibtracker.ui.CardFilter
import com.moaaz.cibtracker.ui.DashboardUiState
import com.moaaz.cibtracker.ui.MainViewModel
import com.moaaz.cibtracker.ui.PeriodMode
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

class MainActivity : ComponentActivity() {
    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        setContent {
            CompositionLocalProvider(LocalLayoutDirection provides LayoutDirection.Rtl) {
                MaterialTheme(
                    colorScheme = darkColorScheme(
                        primary = Color(0xFF38BDF8),
                        secondary = Color(0xFF34D399),
                        background = Color(0xFF0F172A),
                        surface = Color(0xFF1E293B),
                        onBackground = Color(0xFFF8FAFC),
                        onSurface = Color(0xFFF8FAFC)
                    )
                ) {
                    CibTrackerRoot()
                }
            }
        }
    }
}

private val ARABIC_MONTHS = listOf(
    "يناير", "فبراير", "مارس", "أبريل", "مايو", "يونيو",
    "يوليو", "أغسطس", "سبتمبر", "أكتوبر", "نوفمبر", "ديسمبر"
)

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun CibTrackerRoot(vm: MainViewModel = viewModel()) {
    val state by vm.uiState.collectAsState()
    val context = LocalContext.current
    var selectedTab by remember { mutableIntStateOf(0) }
    var showAddDialog by remember { mutableStateOf(false) }
    var editingTx by remember { mutableStateOf<TransactionEntity?>(null) }
    var showSettingsDialog by remember { mutableStateOf(false) }
    var pickingEppPdf by remember { mutableStateOf(false) }

    val permissionLauncher = rememberLauncherForActivityResult(
        ActivityResultContracts.RequestMultiplePermissions()
    ) { grants ->
        if (grants[Manifest.permission.READ_SMS] == true) {
            vm.syncSmsInbox()
        }
    }

    val pdfPickerLauncher = rememberLauncherForActivityResult(
        ActivityResultContracts.OpenDocument()
    ) { uri ->
        if (uri != null) {
            var name = "statement.pdf"
            context.contentResolver.query(uri, null, null, null, null)?.use { cursor ->
                val idx = cursor.getColumnIndex(OpenableColumns.DISPLAY_NAME)
                if (idx >= 0 && cursor.moveToFirst()) name = cursor.getString(idx) ?: name
            }
            vm.analyzePdf(uri, name, password = null, forceEpp = pickingEppPdf)
        }
    }

    val csvExportLauncher = rememberLauncherForActivityResult(
        ActivityResultContracts.CreateDocument("text/csv")
    ) { uri ->
        if (uri != null) vm.exportCsv(uri)
    }

    fun requestSmsAndSync() {
        val perms = mutableListOf(Manifest.permission.RECEIVE_SMS, Manifest.permission.READ_SMS)
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
            perms.add(Manifest.permission.POST_NOTIFICATIONS)
        }
        val missing = perms.filter {
            ContextCompat.checkSelfPermission(context, it) != PackageManager.PERMISSION_GRANTED
        }
        if (missing.isEmpty()) {
            vm.syncSmsInbox()
        } else {
            permissionLauncher.launch(missing.toTypedArray())
        }
    }

    val snackbarHostState = remember { SnackbarHostState() }
    LaunchedEffect(state.statusMessage) {
        state.statusMessage?.let {
            snackbarHostState.showSnackbar(it)
            vm.clearStatus()
        }
    }

    Scaffold(
        snackbarHost = { SnackbarHost(snackbarHostState) },
        topBar = {
            TopAppBar(
                title = { Text("CIB Tracker", fontWeight = FontWeight.Bold) },
                actions = {
                    IconButton(onClick = { requestSmsAndSync() }) {
                        Icon(Icons.Default.Sync, contentDescription = "استيراد SMS")
                    }
                    IconButton(onClick = { showSettingsDialog = true }) {
                        Icon(Icons.Default.Settings, contentDescription = "الإعدادات")
                    }
                }
            )
        },
        floatingActionButton = {
            if (selectedTab == 1) {
                FloatingActionButton(onClick = { showAddDialog = true }) {
                    Icon(Icons.Default.Add, contentDescription = "إضافة عملية")
                }
            }
        },
        bottomBar = {
            NavigationBar {
                NavigationBarItem(
                    selected = selectedTab == 0,
                    onClick = { selectedTab = 0 },
                    icon = { Icon(Icons.Default.PieChart, contentDescription = null) },
                    label = { Text("الملخص") }
                )
                NavigationBarItem(
                    selected = selectedTab == 1,
                    onClick = { selectedTab = 1 },
                    icon = { Icon(Icons.Default.ReceiptLong, contentDescription = null) },
                    label = { Text("العمليات") }
                )
                NavigationBarItem(
                    selected = selectedTab == 2,
                    onClick = { selectedTab = 2 },
                    icon = { Icon(Icons.Default.PictureAsPdf, contentDescription = null) },
                    label = { Text("توقع الكشف") }
                )
            }
        }
    ) { padding ->
        Box(modifier = Modifier.padding(padding).fillMaxSize()) {
            when (selectedTab) {
                0 -> DashboardTab(
                    state = state,
                    onPrevMonth = { vm.previousMonth() },
                    onNextMonth = { vm.nextMonth() },
                    onSelectPeriodMode = { vm.setPeriodMode(it) },
                    onSelectFilter = { vm.setCardFilter(it) },
                    onSyncSms = { requestSmsAndSync() },
                    onExportCsv = {
                        csvExportLauncher.launch("CIB_${state.selectedYear}_${state.selectedMonth + 1}.csv")
                    }
                )
                1 -> TransactionsTab(
                    state = state,
                    onPrevMonth = { vm.previousMonth() },
                    onNextMonth = { vm.nextMonth() },
                    onSelectPeriodMode = { vm.setPeriodMode(it) },
                    onSelectFilter = { vm.setCardFilter(it) },
                    onEditCategory = { editingTx = it },
                    onDelete = { vm.deleteTransaction(it.id) }
                )
                2 -> PdfForecastTab(
                    state = state,
                    onPickTransactionsPdf = {
                        pickingEppPdf = false
                        pdfPickerLauncher.launch(arrayOf("application/pdf"))
                    },
                    onPickEppPdf = {
                        pickingEppPdf = true
                        pdfPickerLauncher.launch(arrayOf("application/pdf"))
                    },
                    onOpenSettings = { showSettingsDialog = true }
                )
            }
        }
    }

    if (showAddDialog) {
        AddManualDialog(
            onDismiss = { showAddDialog = false },
            onSave = { merchant, amount, category, isRefund ->
                vm.addManualTransaction(merchant, amount, category, isRefund)
                showAddDialog = false
            }
        )
    }

    editingTx?.let { tx ->
        EditCategoryDialog(
            tx = tx,
            onDismiss = { editingTx = null },
            onConfirm = { newCat, applyAll ->
                vm.updateCategory(tx, newCat, applyAll)
                editingTx = null
            }
        )
    }

    if (showSettingsDialog) {
        SettingsDialog(
            current = state.settings,
            onDismiss = { showSettingsDialog = false },
            onSave = {
                vm.saveSettings(it)
                showSettingsDialog = false
            }
        )
    }

    if (state.needsPdfPassword && state.pendingPdfUri != null) {
        PdfPasswordDialog(
            fileName = state.pendingPdfName,
            onDismiss = { vm.dismissPasswordPrompt() },
            onSubmit = { pwd ->
                vm.analyzePdf(state.pendingPdfUri!!, state.pendingPdfName, pwd, state.pendingPdfForceEpp)
            }
        )
    }
}

@Composable
fun MonthAndFilterHeader(
    state: DashboardUiState,
    onPrevMonth: () -> Unit,
    onNextMonth: () -> Unit,
    onSelectPeriodMode: (PeriodMode) -> Unit,
    onSelectFilter: (CardFilter) -> Unit
) {
    Column(modifier = Modifier.fillMaxWidth(), verticalArrangement = Arrangement.spacedBy(4.dp)) {
        Row(
            modifier = Modifier.fillMaxWidth(),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.SpaceBetween
        ) {
            IconButton(onClick = onPrevMonth) { Icon(Icons.Default.ChevronRight, contentDescription = "السابق") }
            Column(horizontalAlignment = Alignment.CenterHorizontally) {
                Text(
                    text = if (state.periodMode == PeriodMode.BILLING_CYCLE)
                        "كشف ${ARABIC_MONTHS[state.selectedMonth]} ${state.selectedYear}"
                    else
                        "${ARABIC_MONTHS[state.selectedMonth]} ${state.selectedYear}",
                    style = MaterialTheme.typography.titleMedium,
                    fontWeight = FontWeight.Bold
                )
                if (state.periodMode == PeriodMode.BILLING_CYCLE) {
                    Text(
                        text = state.activeCycle.label,
                        style = MaterialTheme.typography.labelSmall,
                        color = Color(0xFF38BDF8)
                    )
                }
            }
            IconButton(onClick = onNextMonth) { Icon(Icons.Default.ChevronLeft, contentDescription = "التالي") }
        }

        Row(modifier = Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            FilterChip(
                selected = state.periodMode == PeriodMode.BILLING_CYCLE,
                onClick = { onSelectPeriodMode(PeriodMode.BILLING_CYCLE) },
                label = { Text("دورة الكشف (${state.settings.statementCutoffDay}←${state.settings.statementCutoffDay})") }
            )
            FilterChip(
                selected = state.periodMode == PeriodMode.CALENDAR_MONTH,
                onClick = { onSelectPeriodMode(PeriodMode.CALENDAR_MONTH) },
                label = { Text("شهر ميلادي") }
            )
        }

        Row(modifier = Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            FilterChip(
                selected = state.cardFilter == CardFilter.CREDIT_ONLY,
                onClick = { onSelectFilter(CardFilter.CREDIT_ONLY) },
                label = { Text("كريدت كارد") }
            )
            FilterChip(
                selected = state.cardFilter == CardFilter.ALL,
                onClick = { onSelectFilter(CardFilter.ALL) },
                label = { Text("الكل") }
            )
            FilterChip(
                selected = state.cardFilter == CardFilter.DEBIT_ONLY,
                onClick = { onSelectFilter(CardFilter.DEBIT_ONLY) },
                label = { Text("ديبت كارد") }
            )
        }
    }
}

@Composable
fun DashboardTab(
    state: DashboardUiState,
    onPrevMonth: () -> Unit,
    onNextMonth: () -> Unit,
    onSelectPeriodMode: (PeriodMode) -> Unit,
    onSelectFilter: (CardFilter) -> Unit,
    onSyncSms: () -> Unit,
    onExportCsv: () -> Unit
) {
    LazyColumn(
        modifier = Modifier.fillMaxSize().padding(16.dp),
        verticalArrangement = Arrangement.spacedBy(12.dp)
    ) {
        item { MonthAndFilterHeader(state, onPrevMonth, onNextMonth, onSelectPeriodMode, onSelectFilter) }

        item {
            Card(
                modifier = Modifier.fillMaxWidth(),
                colors = CardDefaults.cardColors(containerColor = Color(0xFF1E3A5F))
            ) {
                Column(modifier = Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    Text(
                        if (state.periodMode == PeriodMode.BILLING_CYCLE) "صافي مصروفات الدورة (SMS)" else "صافي مصروفات الشهر (SMS)",
                        style = MaterialTheme.typography.labelLarge,
                        color = Color(0xFFBAE6FD)
                    )
                    Text(
                        text = "${"%,.2f".format(Locale.US, state.netSpend)} EGP",
                        style = MaterialTheme.typography.headlineMedium,
                        fontWeight = FontWeight.Bold,
                        color = Color.White
                    )
                    Row(modifier = Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween) {
                        Text("المشتريات: ${"%,.2f".format(Locale.US, state.totalCharges)}", color = Color(0xFFFCA5A5))
                        Text("المرتجعات: ${"%,.2f".format(Locale.US, state.totalRefunds)}", color = Color(0xFF86EFAC))
                    }
                    if (state.currentActiveEppsTotal > 0.0 && state.cardFilter != CardFilter.DEBIT_ONLY) {
                        HorizontalDivider(color = Color(0x33FFFFFF))
                        Text(
                            text = "الأقساط النشطة المحفوظة (${state.currentActiveEpps.size}): ${"%,.2f".format(Locale.US, state.currentActiveEppsTotal)} EGP",
                            style = MaterialTheme.typography.bodyMedium,
                            color = Color(0xFFFDE68A)
                        )
                    }
                    state.latestAvailableLimit?.let { avail ->
                        HorizontalDivider(color = Color(0x33FFFFFF))
                        Text(
                            text = "آخر رصيد متاح من CIB: ${"%,.2f".format(Locale.US, avail)} EGP",
                            style = MaterialTheme.typography.bodyMedium,
                            color = Color(0xFFE0F2FE)
                        )
                    }
                }
            }
        }


        if (state.settings.monthlySpendTarget > 0.0) {
            item {
                val target = state.settings.monthlySpendTarget
                val ratio = (state.netSpend / target).toFloat()
                val pct = (ratio * 100).toInt()
                val warnPct = state.settings.targetWarningPercent
                val barColor = when {
                    pct >= 100 -> Color(0xFFEF4444)
                    pct >= warnPct -> Color(0xFFF59E0B)
                    else -> Color(0xFF34D399)
                }
                val statusLabel = when {
                    pct >= 100 -> "تخطيت الهدف الشهري!"
                    pct >= warnPct -> "اقتربت من الهدف الشهري"
                    else -> "في حدود الهدف الشهري"
                }
                Card(
                    modifier = Modifier.fillMaxWidth(),
                    colors = CardDefaults.cardColors(containerColor = Color(0xFF1E293B))
                ) {
                    Column(modifier = Modifier.padding(14.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
                        Row(modifier = Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween) {
                            Text(statusLabel, fontWeight = FontWeight.Bold, color = barColor)
                            Text(
                                "$pct% (${"%,.0f".format(Locale.US, state.netSpend)} / ${"%,.0f".format(Locale.US, target)} EGP)",
                                style = MaterialTheme.typography.bodySmall,
                                color = Color.White
                            )
                        }
                        LinearProgressIndicator(
                            progress = { ratio.coerceIn(0f, 1f) },
                            color = barColor,
                            modifier = Modifier.fillMaxWidth().height(8.dp).clip(RoundedCornerShape(4.dp))
                        )
                    }
                }
            }
        }
        item {
            Row(modifier = Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                Button(onClick = onSyncSms, modifier = Modifier.weight(1f)) {
                    Icon(Icons.Default.Sms, contentDescription = null, modifier = Modifier.size(18.dp))
                    Spacer(Modifier.width(6.dp))
                    Text("استيراد رسائل CIB")
                }
                OutlinedButton(onClick = onExportCsv, modifier = Modifier.weight(1f)) {
                    Icon(Icons.Default.Download, contentDescription = null, modifier = Modifier.size(18.dp))
                    Spacer(Modifier.width(6.dp))
                    Text("تصدير CSV")
                }
            }
        }

        item {
            Text(
                text = "المصاريف حسب البند (${state.filteredTransactions.size} عملية)",
                style = MaterialTheme.typography.titleMedium,
                fontWeight = FontWeight.Bold
            )
        }

        if (state.categoryTotals.isEmpty()) {
            item {
                Card(modifier = Modifier.fillMaxWidth()) {
                    Text(
                        text = "مفيش عمليات مسجلة في الفترة دي لسه. اضغط 'استيراد رسائل CIB' فوق لسحب رسائل البنك.",
                        modifier = Modifier.padding(16.dp),
                        style = MaterialTheme.typography.bodyMedium
                    )
                }
            }
        } else {
            items(state.categoryTotals) { (category, amount) ->
                val ratio = if (state.totalCharges > 0) (amount / state.totalCharges).toFloat() else 0f
                Card(modifier = Modifier.fillMaxWidth()) {
                    Column(modifier = Modifier.padding(14.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
                        Row(modifier = Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween) {
                            Text(category, fontWeight = FontWeight.SemiBold)
                            Text(
                                "${"%,.2f".format(Locale.US, amount)} EGP (${(ratio * 100).toInt()}%)",
                                fontWeight = FontWeight.Bold,
                                color = MaterialTheme.colorScheme.primary
                            )
                        }
                        LinearProgressIndicator(
                            progress = { ratio.coerceIn(0f, 1f) },
                            modifier = Modifier.fillMaxWidth().height(8.dp).clip(RoundedCornerShape(4.dp))
                        )
                    }
                }
            }
        }
    }
}

@Composable
fun TransactionsTab(
    state: DashboardUiState,
    onPrevMonth: () -> Unit,
    onNextMonth: () -> Unit,
    onSelectPeriodMode: (PeriodMode) -> Unit,
    onSelectFilter: (CardFilter) -> Unit,
    onEditCategory: (TransactionEntity) -> Unit,
    onDelete: (TransactionEntity) -> Unit
) {
    var query by remember { mutableStateOf("") }
    val sdf = remember { SimpleDateFormat("dd/MM HH:mm", Locale.US) }

    val displayed = remember(state.filteredTransactions, query) {
        if (query.isBlank()) state.filteredTransactions
        else state.filteredTransactions.filter {
            it.merchant.contains(query, ignoreCase = true) ||
                it.category.contains(query, ignoreCase = true)
        }
    }

    LazyColumn(
        modifier = Modifier.fillMaxSize().padding(horizontal = 16.dp),
        contentPadding = PaddingValues(top = 16.dp, bottom = 92.dp),
        verticalArrangement = Arrangement.spacedBy(10.dp)
    ) {
        item { MonthAndFilterHeader(state, onPrevMonth, onNextMonth, onSelectPeriodMode, onSelectFilter) }
        item {
            OutlinedTextField(
                value = query,
                onValueChange = { query = it },
                placeholder = { Text("ابحث باسم المكان أو البند...") },
                leadingIcon = { Icon(Icons.Default.Search, contentDescription = null) },
                singleLine = true,
                modifier = Modifier.fillMaxWidth()
            )
        }

        items(displayed, key = { it.id }) { tx ->
            val isRefund = tx.transactionType == TransactionType.REFUND.name
            Card(modifier = Modifier.fillMaxWidth().clickable { onEditCategory(tx) }) {
                Row(
                    modifier = Modifier.padding(14.dp).fillMaxWidth(),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.SpaceBetween
                ) {
                    Column(modifier = Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(4.dp)) {
                        Text(tx.merchant, fontWeight = FontWeight.Bold, style = MaterialTheme.typography.bodyLarge)
                        Text(
                            "${sdf.format(Date(tx.timestampMillis))} • #${tx.cardLast4} (${tx.paymentMethod})",
                            style = MaterialTheme.typography.bodySmall,
                            color = Color(0xFF94A3B8)
                        )
                        Box(
                            modifier = Modifier
                                .clip(RoundedCornerShape(6.dp))
                                .background(Color(0xFF334155))
                                .padding(horizontal = 8.dp, vertical = 2.dp)
                        ) {
                            Text(tx.category, style = MaterialTheme.typography.labelSmall, color = Color(0xFF38BDF8))
                        }
                    }
                    Column(horizontalAlignment = Alignment.End) {
                        Text(
                            text = "${if (isRefund) "+" else "-"}${"%,.2f".format(Locale.US, tx.amount)} ${tx.currency}",
                            fontWeight = FontWeight.Bold,
                            color = if (isRefund) Color(0xFF4ADE80) else Color(0xFFF87171)
                        )
                        IconButton(onClick = { onDelete(tx) }, modifier = Modifier.size(28.dp)) {
                            Icon(
                                Icons.Default.DeleteOutline,
                                contentDescription = "حذف",
                                tint = Color(0xFF64748B),
                                modifier = Modifier.size(18.dp)
                            )
                        }
                    }
                }
            }
        }
    }
}

@Composable
fun PdfForecastTab(
    state: DashboardUiState,
    onPickTransactionsPdf: () -> Unit,
    onPickEppPdf: () -> Unit,
    onOpenSettings: () -> Unit
) {
    LazyColumn(
        modifier = Modifier.fillMaxSize().padding(16.dp),
        verticalArrangement = Arrangement.spacedBy(12.dp)
    ) {
        item {
            Card(modifier = Modifier.fillMaxWidth()) {
                Column(modifier = Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(10.dp)) {
                    Text(
                        "توقع مديونية كشف الحساب (دورة ${state.settings.statementCutoffDay} ← ${state.settings.statementCutoffDay})",
                        style = MaterialTheme.typography.titleMedium,
                        fontWeight = FontWeight.Bold
                    )
                    Text(
                        "ارفع ملف الأقساط (EPP PDF) وملف حركات الكارت (Transactions PDF) من تطبيق CIB. التطبيق يقرأهم أوفلاين بالـ OCR، يستبعد حركات EPP الأصلية وسداد الشهر السابق تلقائياً، ويحسبلك الرقم الحقيقي لكشف يوم ${state.settings.statementCutoffDay}.",
                        style = MaterialTheme.typography.bodySmall,
                        color = Color(0xFFCBD5E1)
                    )
                    Button(
                        onClick = onPickEppPdf,
                        enabled = !state.isAnalyzingPdf,
                        modifier = Modifier.fillMaxWidth(),
                        colors = ButtonDefaults.buttonColors(containerColor = Color(0xFFD97706))
                    ) {
                        Icon(Icons.Default.Payments, contentDescription = null)
                        Spacer(Modifier.width(8.dp))
                        Text("1. رفع ملف الأقساط (EPP Transactions PDF)")
                    }
                    Button(
                        onClick = onPickTransactionsPdf,
                        enabled = !state.isAnalyzingPdf,
                        modifier = Modifier.fillMaxWidth()
                    ) {
                        Icon(Icons.Default.UploadFile, contentDescription = null)
                        Spacer(Modifier.width(8.dp))
                        Text("2. رفع ملف حركات الكارت (Transactions PDF)")
                    }
                    OutlinedButton(onClick = onOpenSettings, modifier = Modifier.fillMaxWidth()) {
                        Text("تعديل يوم الإقفال (${state.settings.statementCutoffDay}) والحد الائتماني")
                    }
                    if (state.isAnalyzingPdf) {
                        Row(
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.spacedBy(8.dp)
                        ) {
                            CircularProgressIndicator(modifier = Modifier.size(20.dp), strokeWidth = 2.dp)
                            Text("جاري قراءة صفحات الـ PDF بالـ OCR أوفلاين...", style = MaterialTheme.typography.bodySmall)
                        }
                    }
                }
            }
        }

        // Show saved active EPPs summary even before Transactions PDF is uploaded
        if (state.currentActiveEpps.isNotEmpty() && state.forecastReport == null) {
            item {
                Card(
                    modifier = Modifier.fillMaxWidth(),
                    colors = CardDefaults.cardColors(containerColor = Color(0xFF1E293B))
                ) {
                    Column(modifier = Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
                        Text(
                            "الأقساط النشطة المحفوظة لكشف يوم ${state.settings.statementCutoffDay} (${state.currentActiveEpps.size} خطة)",
                            fontWeight = FontWeight.Bold,
                            color = Color(0xFFFBBF24)
                        )
                        Text(
                            "${"%,.2f".format(Locale.US, state.currentActiveEppsTotal)} EGP",
                            style = MaterialTheme.typography.headlineSmall,
                            fontWeight = FontWeight.Bold,
                            color = Color.White
                        )
                        Text(
                            "ارفع دلوقتي ملف حركات الكارت (زر رقم 2) عشان يحسبلك إجمالي المديونية الكاملة.",
                            style = MaterialTheme.typography.bodySmall,
                            color = Color(0xFF94A3B8)
                        )
                    }
                }
            }
        }

        state.forecastReport?.let { report ->
            item { ForecastResultCard(report) }

            if (report.activeEpps.isNotEmpty()) {
                item {
                    Text(
                        "تفاصيل الأقساط النشطة المحسوبة هذا الشهر (${report.activeEpps.size} قسط)",
                        style = MaterialTheme.typography.titleSmall,
                        fontWeight = FontWeight.Bold,
                        color = Color(0xFFFDE68A)
                    )
                }
                items(report.activeEpps) { detail ->
                    Card(modifier = Modifier.fillMaxWidth()) {
                        Row(
                            modifier = Modifier.padding(12.dp).fillMaxWidth(),
                            horizontalArrangement = Arrangement.SpaceBetween,
                            verticalAlignment = Alignment.CenterVertically
                        ) {
                            Column(modifier = Modifier.weight(1f)) {
                                Text(detail.plan.description, fontWeight = FontWeight.Medium)
                                Text(
                                    "تاريخ الشراء: ${detail.plan.startDateStr} • قسط ${detail.currentInstallmentIndex} من ${detail.plan.tenorMonths}",
                                    style = MaterialTheme.typography.bodySmall,
                                    color = Color(0xFF94A3B8)
                                )
                            }
                            Text(
                                "${"%,.2f".format(Locale.US, detail.plan.installmentAmount)} EGP",
                                fontWeight = FontWeight.Bold,
                                color = Color(0xFFFBBF24)
                            )
                        }
                    }
                }
            }
        }
    }
}

@Composable
fun ForecastResultCard(report: StatementForecastReport) {
    Card(
        modifier = Modifier.fillMaxWidth(),
        colors = CardDefaults.cardColors(containerColor = Color(0xFF1E3A5F))
    ) {
        Column(modifier = Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
            Text("دورة الكشف: ${report.cycle.label}", style = MaterialTheme.typography.labelMedium, color = Color(0xFFBAE6FD))
            Text("توقع مديونية كشف الحساب القادم", style = MaterialTheme.typography.labelLarge, color = Color(0xFF38BDF8))
            Text(
                "${"%,.2f".format(Locale.US, report.projectedStatementDue)} EGP",
                style = MaterialTheme.typography.headlineMedium,
                fontWeight = FontWeight.Bold,
                color = Color(0xFFFBBF24)
            )
            HorizontalDivider(color = Color(0x33FFFFFF))
            SummaryRow("مشتريات عادية في الدورة (${report.pdfCycleChargesCount} عملية)", report.pdfCycleChargesTotal)
            if (report.newSmsChargesNotInPdf > 0) {
                SummaryRow("عمليات SMS جديدة بعد الـ PDF (${report.newSmsCountNotInPdf})", report.newSmsChargesNotInPdf)
            }
            if (report.pdfCycleRefundsTotal + report.newSmsRefundsNotInPdf > 0) {
                SummaryRow("المرتجعات الفعلية في الدورة", -(report.pdfCycleRefundsTotal + report.newSmsRefundsNotInPdf))
            }
            SummaryRow("الأقساط النشطة المستحقة (${report.activeEpps.size} قسط)", report.activeEppsTotal)
            if (report.manualExtraInstallments > 0) {
                SummaryRow("أقساط إضافية يدوية", report.manualExtraInstallments)
            }
            if (report.excludedEppPrincipalCount > 0 || report.excludedBillPaymentsTotal > 0) {
                HorizontalDivider(color = Color(0x33FFFFFF))
                Text(
                    "تم استبعاد ${report.excludedEppPrincipalCount} عملية أصل تقسيط (EPP -) وسداد فاتورة سابقة بقيمة ${"%,.2f".format(Locale.US, report.excludedBillPaymentsTotal)} EGP تلقائياً لمنع التكرار.",
                    style = MaterialTheme.typography.bodySmall,
                    color = Color(0xFFCBD5E1)
                )
            }
            report.limitBasedUsedBalance?.let { used ->
                HorizontalDivider(color = Color(0x33FFFFFF))
                Text(
                    "الرصيد المستخدم حسب الحد الائتماني: ${"%,.2f".format(Locale.US, used)} EGP",
                    style = MaterialTheme.typography.bodySmall,
                    color = Color(0xFF86EFAC)
                )
            }
        }
    }
}

@Composable
fun SummaryRow(label: String, value: Double) {
    Row(modifier = Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween) {
        Text(label, style = MaterialTheme.typography.bodySmall, color = Color.White)
        Text(
            "${"%,.2f".format(Locale.US, value)} EGP",
            fontWeight = FontWeight.SemiBold,
            style = MaterialTheme.typography.bodySmall,
            color = if (value < 0) Color(0xFF86EFAC) else Color.White
        )
    }
}

@Composable
fun EditCategoryDialog(
    tx: TransactionEntity,
    onDismiss: () -> Unit,
    onConfirm: (String, Boolean) -> Unit
) {
    var selected by remember { mutableStateOf(tx.category) }
    var applyAll by remember { mutableStateOf(true) }

    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text("تعديل البند: ${tx.merchant}") },
        text = {
            Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
                CategoryEngine.DEFAULT_CATEGORIES.forEach { cat ->
                    Row(
                        modifier = Modifier.fillMaxWidth().clickable { selected = cat }.padding(vertical = 4.dp),
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        RadioButton(selected = selected == cat, onClick = { selected = cat })
                        Text(cat)
                    }
                }
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Checkbox(checked = applyAll, onCheckedChange = { applyAll = it })
                    Text("تطبيق على كل عمليات هذا المكان مستقبلاً", style = MaterialTheme.typography.bodySmall)
                }
            }
        },
        confirmButton = { Button(onClick = { onConfirm(selected, applyAll) }) { Text("حفظ") } },
        dismissButton = { TextButton(onClick = onDismiss) { Text("إلغاء") } }
    )
}

@Composable
fun AddManualDialog(
    onDismiss: () -> Unit,
    onSave: (String, Double, String, Boolean) -> Unit
) {
    var merchant by remember { mutableStateOf("") }
    var amountText by remember { mutableStateOf("") }
    var category by remember { mutableStateOf(CategoryEngine.DEFAULT_CATEGORIES.first()) }
    var isRefund by remember { mutableStateOf(false) }

    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text("إضافة عملية يدوياً") },
        text = {
            Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                OutlinedTextField(
                    value = merchant,
                    onValueChange = { merchant = it },
                    label = { Text("اسم المكان") },
                    singleLine = true
                )
                OutlinedTextField(
                    value = amountText,
                    onValueChange = { amountText = it },
                    label = { Text("المبلغ (EGP)") },
                    keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Decimal),
                    singleLine = true
                )
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Checkbox(checked = isRefund, onCheckedChange = { isRefund = it })
                    Text("مرتجع (Refund)")
                }
            }
        },
        confirmButton = {
            Button(onClick = {
                val amt = amountText.toDoubleOrNull() ?: 0.0
                if (merchant.isNotBlank() && amt > 0) onSave(merchant, amt, category, isRefund)
            }) { Text("إضافة") }
        },
        dismissButton = { TextButton(onClick = onDismiss) { Text("إلغاء") } }
    )
}

@Composable
fun SettingsDialog(
    current: CardSettings,
    onDismiss: () -> Unit,
    onSave: (CardSettings) -> Unit
) {
    var limit by remember { mutableStateOf(current.creditLimit.toString()) }
    var cutoff by remember { mutableStateOf(current.statementCutoffDay.toString()) }
    var installments by remember { mutableStateOf(current.monthlyInstallments.toString()) }
    var last4 by remember { mutableStateOf(current.trackedCreditCardLast4) }
    var target by remember { mutableStateOf(if (current.monthlySpendTarget > 0) current.monthlySpendTarget.toInt().toString() else "") }
    var warnPct by remember { mutableStateOf(current.targetWarningPercent.toString()) }

    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text("إعدادات الكريدت كارد") },
        text = {
            Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                OutlinedTextField(
                    value = limit,
                    onValueChange = { limit = it },
                    label = { Text("الحد الائتماني الكلي (EGP)") },
                    keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Decimal)
                )
                OutlinedTextField(
                    value = cutoff,
                    onValueChange = { cutoff = it },
                    label = { Text("يوم إقفال كشف الحساب (افتراضي 20)") },
                    keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Number)
                )
                OutlinedTextField(
                    value = installments,
                    onValueChange = { installments = it },
                    label = { Text("أقساط إضافية غير موجودة بملف EPP") },
                    keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Decimal)
                )
                OutlinedTextField(
                    value = last4,
                    onValueChange = { last4 = it },
                    label = { Text("آخر 4 أرقام في الكريدت كارد") },
                    keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Number)
                )
                OutlinedTextField(
                    value = target,
                    onValueChange = { target = it },
                    label = { Text("هدف المصروف الشهري (EGP) - اختياري") },
                    keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Decimal)
                )
                OutlinedTextField(
                    value = warnPct,
                    onValueChange = { warnPct = it },
                    label = { Text("نسبة تنبيه الاقتراب من الهدف (%)") },
                    keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Number)
                )
            }
        },
        confirmButton = {
            Button(onClick = {
                onSave(
                    CardSettings(
                        creditLimit = limit.toDoubleOrNull() ?: current.creditLimit,
                        statementCutoffDay = (cutoff.toIntOrNull() ?: 20).coerceIn(1, 28),
                        monthlyInstallments = installments.toDoubleOrNull() ?: 0.0,
                        trackedCreditCardLast4 = last4.take(4),
                        monthlySpendTarget = target.toDoubleOrNull() ?: 0.0,
                        targetWarningPercent = (warnPct.toIntOrNull() ?: 80).coerceIn(50, 99)
                    )
                )
            }) { Text("حفظ") }
        },
        dismissButton = { TextButton(onClick = onDismiss) { Text("إلغاء") } }
    )
}

@Composable
fun PdfPasswordDialog(
    fileName: String,
    onDismiss: () -> Unit,
    onSubmit: (String) -> Unit
) {
    var password by remember { mutableStateOf("") }
    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text("كلمة سر ملف الـ PDF") },
        text = {
            Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                Text("الملف $fileName محمي بكلمة سر.")
                OutlinedTextField(
                    value = password,
                    onValueChange = { password = it },
                    label = { Text("كلمة السر") },
                    visualTransformation = PasswordVisualTransformation(),
                    singleLine = true
                )
            }
        },
        confirmButton = { Button(onClick = { onSubmit(password) }) { Text("فتح وتحليل") } },
        dismissButton = { TextButton(onClick = onDismiss) { Text("إلغاء") } }
    )
}
