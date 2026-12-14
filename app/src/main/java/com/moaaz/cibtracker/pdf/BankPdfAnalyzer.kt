package com.moaaz.cibtracker.pdf

import android.content.Context
import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.pdf.PdfRenderer
import android.net.Uri
import com.google.mlkit.vision.common.InputImage
import com.google.mlkit.vision.text.TextRecognition
import com.google.mlkit.vision.text.latin.TextRecognizerOptions
import com.moaaz.cibtracker.data.CardSettings
import com.moaaz.cibtracker.data.CardType
import com.moaaz.cibtracker.data.EppPlanEntity
import com.moaaz.cibtracker.data.TransactionEntity
import com.moaaz.cibtracker.data.TransactionType
import com.moaaz.cibtracker.domain.ActiveEppDetail
import com.moaaz.cibtracker.domain.BillingCycleRange
import com.moaaz.cibtracker.domain.BillingCycleUtils
import com.moaaz.cibtracker.sms.CibSmsParser
import com.tom_roush.pdfbox.pdmodel.PDDocument
import com.tom_roush.pdfbox.pdmodel.encryption.InvalidPasswordException
import com.tom_roush.pdfbox.text.PDFTextStripper
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.tasks.await
import kotlinx.coroutines.withContext
import java.text.SimpleDateFormat
import java.util.Locale
import kotlin.math.abs

data class PdfTransactionItem(
    val dateStr: String,
    val timestampMillis: Long,
    val description: String,
    val amount: Double,
    val isRefund: Boolean,
    val isEppPrincipal: Boolean,
    val isBillPayment: Boolean
)

data class StatementForecastReport(
    val fileName: String,
    val cycle: BillingCycleRange,
    val usedOcr: Boolean,
    val pdfCycleChargesCount: Int,
    val pdfCycleChargesTotal: Double,
    val pdfCycleRefundsTotal: Double,
    val excludedEppPrincipalCount: Int,
    val excludedBillPaymentsTotal: Double,
    val newSmsChargesNotInPdf: Double,
    val newSmsRefundsNotInPdf: Double,
    val newSmsCountNotInPdf: Int,
    val activeEpps: List<ActiveEppDetail>,
    val activeEppsTotal: Double,
    val manualExtraInstallments: Double,
    val projectedStatementDue: Double,
    val latestSmsAvailableLimit: Double?,
    val limitBasedUsedBalance: Double?,
    val cyclePdfItems: List<PdfTransactionItem>
)

sealed class PdfParseOutcome {
    data class TransactionsSuccess(val report: StatementForecastReport) : PdfParseOutcome()
    data class EppSuccess(
        val fileName: String,
        val parsedPlans: List<EppPlanEntity>,
        val usedOcr: Boolean
    ) : PdfParseOutcome()
    data object PasswordRequired : PdfParseOutcome()
    data class Error(val message: String) : PdfParseOutcome()
}

object BankPdfAnalyzer {

    // Matches CIB EPP row reconstructed from OCR/text:
    // 29/11/2026 Amazon Marketplace EPP 3 Months 1339.48 446.49 EGP
    private val EPP_ROW_REGEX = Regex(
        """(\d{2}[/-]\d{2}[/-]\d{2,4})\s+(.+?)\s+(\d{1,2})\s*Months?\s+([\d,]+(?:\.\d{1,2})?)\s+([\d,]+(?:\.\d{1,2})?)\s*(EGP|USD|EUR)?""",
        RegexOption.IGNORE_CASE
    )

    // Matches CIB Credit Card Transactions row:
    // 13/12/2026 HYPER ONE - ZAYED NEW 6TH OCT. -01A -473.8 EGP
    // 11/12/2026 Amazon Retail EPP CAIRO S. -07E 266.69 EGP
    private val CIB_TX_ROW_REGEX = Regex(
        """(\d{2}[/-]\d{2}[/-]\d{2,4})\s+(.+?)\s+(-?\s*[\d,]+(?:\.\d{1,2})?)\s*(EGP|USD|EUR|CR|DR)\b""",
        RegexOption.IGNORE_CASE
    )

    suspend fun analyzeAuto(
        context: Context,
        uri: Uri,
        fileName: String,
        password: String?,
        allSmsTransactions: List<TransactionEntity>,
        savedEppPlans: List<EppPlanEntity>,
        settings: CardSettings,
        forceEppMode: Boolean = false
    ): PdfParseOutcome = withContext(Dispatchers.IO) {
        try {
            // 1. Try standard text extraction first (also checks if password-protected)
            var usedOcr = false
            var lines = extractTextViaPdfBox(context, uri, password)
            val alphaCount = lines.sumOf { line -> line.count { it.isLetterOrDigit() } }

            // 2. Fallback to offline ML Kit OCR if PDF is image-only (CIB Mobile Banking exports)
            if (alphaCount < 60) {
                usedOcr = true
                lines = extractLinesViaOfflineOcr(context, uri)
            }

            if (lines.isEmpty()) {
                return@withContext PdfParseOutcome.Error("تعذر قراءة محتوى الـ PDF. تأكد أن الملف غير تالف.")
            }

            val fullText = lines.joinToString("\n")
            val isEppDocument = forceEppMode ||
                fullText.contains("CREDIT CARD EPP TRANSACTIONS", ignoreCase = true) ||
                (fullText.contains("Tenor", ignoreCase = true) && fullText.contains("Installment", ignoreCase = true))

            if (isEppDocument) {
                val plans = parseEppLines(lines)
                if (plans.isEmpty()) {
                    return@withContext PdfParseOutcome.Error("لم يتم العثور على صفوف أقساط (EPP) داخل الملف.")
                }
                return@withContext PdfParseOutcome.EppSuccess(
                    fileName = fileName,
                    parsedPlans = plans,
                    usedOcr = usedOcr
                )
            }

            // Regular CIB Transactions PDF
            val allPdfTx = parseTransactionLines(lines)
            if (allPdfTx.isEmpty()) {
                return@withContext PdfParseOutcome.Error("لم يتم العثور على حركات بنكية داخل ملف الـ PDF.")
            }

            val report = buildForecastReport(
                fileName = fileName,
                allPdfTx = allPdfTx,
                usedOcr = usedOcr,
                allSmsTransactions = allSmsTransactions,
                savedEppPlans = savedEppPlans,
                settings = settings
            )
            PdfParseOutcome.TransactionsSuccess(report)
        } catch (_: InvalidPasswordException) {
            PdfParseOutcome.PasswordRequired
        } catch (e: Exception) {
            PdfParseOutcome.Error("خطأ أثناء تحليل الملف: ${e.localizedMessage ?: "غير معروف"}")
        }
    }

    fun buildForecastReport(
        fileName: String,
        allPdfTx: List<PdfTransactionItem>,
        usedOcr: Boolean,
        allSmsTransactions: List<TransactionEntity>,
        savedEppPlans: List<EppPlanEntity>,
        settings: CardSettings
    ): StatementForecastReport {
        val cycle = BillingCycleUtils.getCurrentUpcomingCycle(settings.statementCutoffDay)

        // Filter PDF transactions strictly to the 20th -> 20th billing cycle
        val cycleItems = allPdfTx.filter { it.timestampMillis in cycle.startMillis..cycle.endMillis }

        val regularCharges = cycleItems.filter { !it.isRefund && !it.isEppPrincipal && !it.isBillPayment }
        val merchantRefunds = cycleItems.filter { it.isRefund && !it.isBillPayment }
        val excludedEppCount = cycleItems.count { it.isEppPrincipal }
        val excludedPaymentsTotal = cycleItems.filter { it.isBillPayment }.sumOf { it.amount }

        val pdfChargesTotal = regularCharges.sumOf { it.amount }
        val pdfRefundsTotal = merchantRefunds.sumOf { it.amount }

        val latestPdfDayEnd = cycleItems.maxOfOrNull { it.timestampMillis }
            ?.let { it + 24L * 60 * 60 * 1000L - 1L }
            ?: cycle.startMillis

        // Find Credit Card SMS transactions strictly AFTER the latest PDF date that are NOT in PDF and NOT an EPP plan
        val creditSmsInCycle = allSmsTransactions.filter {
            it.cardType == CardType.CREDIT.name &&
                it.timestampMillis in (latestPdfDayEnd + 1L)..cycle.endMillis
        }

        val newSmsOnly = creditSmsInCycle.filter { sms ->
            val inPdf = cycleItems.any { pdf ->
                abs(pdf.amount - sms.amount) <= 0.05 &&
                    abs(pdf.timestampMillis - sms.timestampMillis) <= 3L * 24 * 60 * 60 * 1000
            }
            val isEppPlan = savedEppPlans.any { epp ->
                abs(epp.totalAmount - sms.amount) <= 0.5
            }
            !inPdf && !isEppPlan
        }

        val newSmsCharges = newSmsOnly
            .filter { it.transactionType == TransactionType.CHARGE.name }
            .sumOf { it.amount }
        val newSmsRefunds = newSmsOnly
            .filter { it.transactionType == TransactionType.REFUND.name }
            .sumOf { it.amount }

        // Compute ACTIVE EPP installments for this target statement date (e.g. 20/12/2026)
        val activeEpps = BillingCycleUtils.getActiveEppsForCycle(savedEppPlans, cycle)
        val activeEppsTotal = activeEpps.sumOf { it.plan.installmentAmount }

        val netRegularSpend = (pdfChargesTotal + newSmsCharges) - (pdfRefundsTotal + newSmsRefunds)
        val projectedDue = (netRegularSpend + activeEppsTotal + settings.monthlyInstallments).coerceAtLeast(0.0)

        // Cross-check against latest CIB SMS available limit
        val latestAvail = allSmsTransactions
            .filter { it.cardType == CardType.CREDIT.name && it.availableLimit != null }
            .maxByOrNull { it.timestampMillis }
            ?.availableLimit
        val limitUsed = if (latestAvail != null && settings.creditLimit > 0.0) {
            (settings.creditLimit - latestAvail).coerceAtLeast(0.0)
        } else null

        return StatementForecastReport(
            fileName = fileName,
            cycle = cycle,
            usedOcr = usedOcr,
            pdfCycleChargesCount = regularCharges.size,
            pdfCycleChargesTotal = pdfChargesTotal,
            pdfCycleRefundsTotal = pdfRefundsTotal,
            excludedEppPrincipalCount = excludedEppCount,
            excludedBillPaymentsTotal = excludedPaymentsTotal,
            newSmsChargesNotInPdf = newSmsCharges,
            newSmsRefundsNotInPdf = newSmsRefunds,
            newSmsCountNotInPdf = newSmsOnly.size,
            activeEpps = activeEpps,
            activeEppsTotal = activeEppsTotal,
            manualExtraInstallments = settings.monthlyInstallments,
            projectedStatementDue = projectedDue,
            latestSmsAvailableLimit = latestAvail,
            limitBasedUsedBalance = limitUsed,
            cyclePdfItems = cycleItems
        )
    }

    private fun extractTextViaPdfBox(context: Context, uri: Uri, password: String?): List<String> {
        val text = context.contentResolver.openInputStream(uri)?.use { input ->
            val doc = if (password.isNullOrEmpty()) PDDocument.load(input) else PDDocument.load(input, password)
            doc.use { PDFTextStripper().getText(it) }
        } ?: ""
        return text.lines().map { it.trim() }.filter { it.isNotEmpty() }
    }

    /**
     * Renders each PDF page to a high-resolution Bitmap using Android's built-in PdfRenderer
     * and runs offline ML Kit OCR, grouping recognized text elements into horizontal table rows by Y-coordinate.
     */
    private suspend fun extractLinesViaOfflineOcr(context: Context, uri: Uri): List<String> {
        val pfd = context.contentResolver.openFileDescriptor(uri, "r") ?: return emptyList()
        val recognizer = TextRecognition.getClient(TextRecognizerOptions.DEFAULT_OPTIONS)
        val reconstructedLines = mutableListOf<String>()

        pfd.use { descriptor ->
            PdfRenderer(descriptor).use { renderer ->
                for (pageIndex in 0 until renderer.pageCount) {
                    renderer.openPage(pageIndex).use { page ->
                        val scale = 2.0f
                        val width = (page.width * scale).toInt().coerceAtMost(2400)
                        val height = (page.height * scale).toInt().coerceAtMost(3400)
                        val bitmap = Bitmap.createBitmap(width, height, Bitmap.Config.ARGB_8888)
                        val canvas = Canvas(bitmap)
                        canvas.drawColor(Color.WHITE)
                        page.render(bitmap, null, null, PdfRenderer.Page.RENDER_MODE_FOR_DISPLAY)

                        val visionText = recognizer.process(InputImage.fromBitmap(bitmap, 0)).await()
                        bitmap.recycle()

                        // Collect all text lines with their bounding boxes and cluster into table rows by Y center
                        data class BoxedLine(val centerY: Int, val leftX: Int, val text: String)
                        val boxed = mutableListOf<BoxedLine>()
                        for (block in visionText.textBlocks) {
                            for (line in block.lines) {
                                val box = line.boundingBox ?: continue
                                boxed.add(BoxedLine(box.centerY(), box.left, line.text.trim()))
                            }
                        }
                        boxed.sortBy { it.centerY }

                        val rows = mutableListOf<MutableList<BoxedLine>>()
                        val yTolerance = (height * 0.012f).toInt().coerceIn(14, 28)
                        for (item in boxed) {
                            val matchingRow = rows.lastOrNull { row ->
                                abs(row.first().centerY - item.centerY) <= yTolerance
                            }
                            if (matchingRow != null) {
                                matchingRow.add(item)
                            } else {
                                rows.add(mutableListOf(item))
                            }
                        }

                        for (row in rows) {
                            row.sortBy { it.leftX }
                            val joined = row.joinToString(" ") { it.text }.trim()
                            if (joined.isNotEmpty()) reconstructedLines.add(joined)
                        }
                    }
                }
            }
        }
        recognizer.close()
        return reconstructedLines
    }

    private fun parseEppLines(lines: List<String>): List<EppPlanEntity> {
        val result = mutableListOf<EppPlanEntity>()
        for (line in lines) {
            val clean = line.replace("—", "-").replace("–", "-")
            val m = EPP_ROW_REGEX.find(clean) ?: continue
            val dateStr = m.groupValues[1].replace("-", "/")
            val desc = m.groupValues[2].trim()
            val tenor = m.groupValues[3].toIntOrNull() ?: continue
            val totalAmt = m.groupValues[4].replace(",", "").toDoubleOrNull() ?: continue
            val instAmt = m.groupValues[5].replace(",", "").toDoubleOrNull() ?: continue
            val currency = m.groupValues[6].ifBlank { "EGP" }.uppercase(Locale.US)
            val ts = parseFlexibleDate(dateStr) ?: continue

            result.add(
                EppPlanEntity(
                    planHash = CibSmsParser.computeHash("EPP|$dateStr|$desc|$tenor|$totalAmt|$instAmt"),
                    startDateStr = dateStr,
                    startDateMillis = ts,
                    description = desc,
                    tenorMonths = tenor,
                    totalAmount = totalAmt,
                    installmentAmount = instAmt,
                    currency = currency
                )
            )
        }
        return result
    }

    private fun parseTransactionLines(lines: List<String>): List<PdfTransactionItem> {
        val result = mutableListOf<PdfTransactionItem>()
        for (line in lines) {
            val clean = line.replace("—", "-").replace("–", "-")
            val m = CIB_TX_ROW_REGEX.find(clean) ?: continue
            val dateStr = m.groupValues[1].replace("-", "/")
            val desc = m.groupValues[2].trim()
            val rawNum = m.groupValues[3].replace(" ", "").replace(",", "")
            val flag = m.groupValues[4].uppercase(Locale.US)
            val signedVal = rawNum.toDoubleOrNull() ?: continue
            val absAmount = abs(signedVal)
            val ts = parseFlexibleDate(dateStr) ?: continue

            val upperDesc = desc.uppercase(Locale.US)
            val isBillPayment = upperDesc.contains("PAYMENT RECEIVED") || upperDesc.contains("AUTO PAYMENT")
            // CIB marks transactions converted to installments with "EPP -" prefix (e.g. "EPP -Amazon Retail EPP")
            val isEppPrincipal = upperDesc.startsWith("EPP -") || upperDesc.startsWith("EPP-")
            // In CIB Transactions PDF: charges are negative (-473.8 EGP), refunds & payments are positive (266.69 EGP)
            val isRefund = !isBillPayment && (signedVal > 0.0 || flag == "CR")

            result.add(
                PdfTransactionItem(
                    dateStr = dateStr,
                    timestampMillis = ts,
                    description = desc,
                    amount = absAmount,
                    isRefund = isRefund,
                    isEppPrincipal = isEppPrincipal,
                    isBillPayment = isBillPayment
                )
            )
        }
        return result
    }

    private fun parseFlexibleDate(raw: String): Long? {
        val formats = listOf("dd/MM/yyyy", "dd/MM/yy", "dd-MM-yyyy", "dd-MM-yy")
        for (fmt in formats) {
            try {
                val sdf = SimpleDateFormat(fmt, Locale.US)
                sdf.isLenient = false
                return sdf.parse(raw)?.time
            } catch (_: Exception) {
            }
        }
        return null
    }
}
