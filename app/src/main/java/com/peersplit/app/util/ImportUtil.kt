package com.peersplit.app.util

import android.content.Context
import android.net.Uri
import android.util.Log
import com.peersplit.app.blockchain.SplitItem
import com.peersplit.app.data.model.ExpenseCategory
import com.peersplit.app.data.repository.GroupDetail
import org.xmlpull.v1.XmlPullParser
import org.xmlpull.v1.XmlPullParserFactory
import java.io.BufferedReader
import java.io.InputStream
import java.io.InputStreamReader
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale
import java.util.zip.ZipEntry
import java.util.zip.ZipInputStream

data class ParsedImportExpense(
    val description: String,
    val amount: Double,
    val category: String,
    val payerName: String,
    val dateString: String = "",
    val importKey: String = "",
    val timestamp: Long = System.currentTimeMillis()
)

data class ImportAnalysisResult(
    val totalFound: Int,
    val newExpenses: List<ParsedImportExpense>,
    val skippedDuplicates: Int,
    val totalAmount: Double,
    val detectedPayers: Set<String>,
    val errorMessage: String? = null
)

object ImportUtil {
    private const val TAG = "ImportUtil"

    private fun commonDateFormats() = listOf(
        SimpleDateFormat("yyyy-MM-dd HH:mm", Locale.getDefault()),
        SimpleDateFormat("yyyy-MM-dd", Locale.getDefault()),
        SimpleDateFormat("dd/MM/yyyy", Locale.getDefault()),
        SimpleDateFormat("MM/dd/yyyy", Locale.getDefault()),
        SimpleDateFormat("dd-MM-yyyy", Locale.getDefault())
    )

    /**
     * Parses an imported CSV, TSV, or XLSX spreadsheet and prepares expenses for addition.
     */
    fun analyzeFile(
        context: Context,
        uri: Uri,
        groupDetail: GroupDetail
    ): ImportAnalysisResult {
        return try {
            val contentResolver = context.contentResolver
            val mimeType = contentResolver.getType(uri) ?: ""
            val fileName = uri.lastPathSegment?.lowercase() ?: ""

            val rows: List<List<String>> = if (fileName.endsWith(".xlsx") || mimeType.contains("spreadsheetml")) {
                parseXlsx(contentResolver.openInputStream(uri) ?: return ImportAnalysisResult(0, emptyList(), 0, 0.0, emptySet(), "Could not open file"))
            } else {
                parseCsv(contentResolver.openInputStream(uri) ?: return ImportAnalysisResult(0, emptyList(), 0, 0.0, emptySet(), "Could not open file"))
            }

            if (rows.isEmpty()) {
                return ImportAnalysisResult(0, emptyList(), 0, 0.0, emptySet(), "File is empty or could not be read.")
            }

            parseRowsToExpenses(rows, groupDetail)
        } catch (e: Exception) {
            Log.e(TAG, "Error analyzing import file", e)
            ImportAnalysisResult(0, emptyList(), 0, 0.0, emptySet(), "Failed to read file: ${e.message}")
        }
    }

    private fun parseCsv(inputStream: InputStream): List<List<String>> {
        val rows = mutableListOf<List<String>>()
        BufferedReader(InputStreamReader(BoundedInput(inputStream, 8L * 1024 * 1024), Charsets.UTF_8)).use { reader ->
            var line: String?
            while (reader.readLine().also { line = it } != null) {
                val currentLine = line ?: continue
                if (currentLine.isBlank()) continue
                require(rows.size < 10000 && currentLine.length <= 65536) { "Import is too large (maximum 10,000 rows)" }
                rows.add(parseCsvLine(currentLine))
            }
        }
        return rows
    }

    private fun parseCsvLine(line: String): List<String> {
        val result = mutableListOf<String>()
        val sb = StringBuilder()
        var inQuotes = false
        val delimiter = if (line.contains("\t") && !line.contains(",")) '\t' else ','

        var i = 0
        while (i < line.length) {
            val c = line[i]
            if (c == '\"') {
                if (inQuotes && i + 1 < line.length && line[i + 1] == '\"') {
                    sb.append('\"')
                    i++
                } else {
                    inQuotes = !inQuotes
                }
            } else if (c == delimiter && !inQuotes) {
                result.add(cleanCellValue(sb.toString()))
                sb.clear()
            } else {
                sb.append(c)
            }
            i++
        }
        result.add(cleanCellValue(sb.toString()))
        return result
    }

    private fun cleanCellValue(value: String): String {
        var trimmed = value.trim()
        if (trimmed.startsWith("'") && trimmed.length > 1) {
            trimmed = trimmed.substring(1)
        }
        return trimmed
    }

    /**
     * Parses modern Excel (.xlsx) files natively using ZipInputStream and XmlPullParser.
     * Zero external dependencies required.
     */
    private fun parseXlsx(inputStream: InputStream): List<List<String>> {
        val sharedStrings = mutableListOf<String>()
        val sheetRows = mutableListOf<List<String>>()

        // Step 1: Read shared strings and worksheet from XLSX ZIP package
        val bytes = inputStream.use { BoundedInput(it, 8L * 1024 * 1024).readBytes() }

        // Pass 1: Extract shared strings if present
        ZipInputStream(bytes.inputStream()).use { zip ->
            val bounded = BoundedInput(zip, 16L * 1024 * 1024)
            val discard = ByteArray(8192)
            var entry: ZipEntry?
            while (zip.nextEntry.also { entry = it } != null) {
                if (entry!!.name.equals("xl/sharedStrings.xml", ignoreCase = true)) {
                    sharedStrings.addAll(extractSharedStrings(bounded))
                    break
                }
                // Drain skipped entries through the same limit before nextEntry can inflate them.
                while (bounded.read(discard) != -1) { }
            }
        }

        // Pass 2: Extract first sheet data
        ZipInputStream(bytes.inputStream()).use { zip ->
            val bounded = BoundedInput(zip, 16L * 1024 * 1024)
            val discard = ByteArray(8192)
            var entry: ZipEntry?
            while (zip.nextEntry.also { entry = it } != null) {
                if (entry!!.name.matches(Regex("xl/worksheets/sheet\\d+\\.xml", RegexOption.IGNORE_CASE))) {
                    sheetRows.addAll(extractSheetRows(bounded, sharedStrings))
                    break
                }
                // Drain skipped entries through the same limit before nextEntry can inflate them.
                while (bounded.read(discard) != -1) { }
            }
        }

        return sheetRows
    }

    private fun extractSharedStrings(inputStream: InputStream): List<String> {
        val strings = mutableListOf<String>()
        val factory = XmlPullParserFactory.newInstance()
        val parser = factory.newPullParser()
        parser.setInput(inputStream, "UTF-8")

        var eventType = parser.eventType
        var inSi = false
        var inText = false
        val currentText = StringBuilder()

        while (eventType != XmlPullParser.END_DOCUMENT) {
            when (eventType) {
                XmlPullParser.START_TAG -> {
                    when (parser.name.lowercase()) {
                        "si" -> {
                            inSi = true
                            currentText.clear()
                        }
                        "t" -> if (inSi) inText = true
                    }
                }
                XmlPullParser.TEXT -> {
                    if (inSi && inText) {
                        require(currentText.length + parser.text.length <= 65536) { "Spreadsheet text is too large" }
                        currentText.append(parser.text)
                    }
                }
                XmlPullParser.END_TAG -> {
                    when (parser.name.lowercase()) {
                        "t" -> inText = false
                        "si" -> {
                            require(strings.size < 100000) { "Spreadsheet text is too large" }
                            strings.add(currentText.toString())
                            inSi = false
                            inText = false
                        }
                    }
                }
            }
            eventType = parser.next()
        }
        return strings
    }

    private fun parseColumnIndex(cellRef: String?): Int? {
        if (cellRef.isNullOrBlank()) return null
        var col = 0
        var hasLetters = false
        for (ch in cellRef) {
            if (ch in 'A'..'Z') {
                col = col * 26 + (ch - 'A' + 1)
                hasLetters = true
            } else if (ch in 'a'..'z') {
                col = col * 26 + (ch - 'a' + 1)
                hasLetters = true
            } else {
                break
            }
        }
        return if (hasLetters) col - 1 else null
    }

    private fun extractSheetRows(inputStream: InputStream, sharedStrings: List<String>): List<List<String>> {
        val rows = mutableListOf<List<String>>()
        val factory = XmlPullParserFactory.newInstance()
        val parser = factory.newPullParser()
        parser.setInput(inputStream, "UTF-8")

        var eventType = parser.eventType
        var currentRow = mutableListOf<String>()
        var cellType: String? = null
        var cellColIndex: Int? = null
        var inVal = false
        var hasCellValue = false
        val cellVal = StringBuilder()

        while (eventType != XmlPullParser.END_DOCUMENT) {
            when (eventType) {
                XmlPullParser.START_TAG -> {
                    when (parser.name.lowercase()) {
                        "row" -> {
                            currentRow = mutableListOf()
                        }
                        "c" -> {
                            cellType = parser.getAttributeValue(null, "t")
                            cellColIndex = parseColumnIndex(parser.getAttributeValue(null, "r"))
                            cellVal.clear()
                            hasCellValue = false
                            inVal = false
                        }
                        "v" -> {
                            inVal = true
                            hasCellValue = true
                        }
                        "t" -> {
                            if (cellType == "inlineStr") {
                                inVal = true
                                hasCellValue = true
                            }
                        }
                    }
                }
                XmlPullParser.TEXT -> {
                    if (inVal) {
                        require(cellVal.length + parser.text.length <= 65536) { "Spreadsheet cell is too large" }
                        cellVal.append(parser.text)
                    }
                }
                XmlPullParser.END_TAG -> {
                    when (parser.name.lowercase()) {
                        "v", "t" -> {
                            inVal = false
                        }
                        "c" -> {
                            inVal = false
                            val value = if (hasCellValue) {
                                val raw = cellVal.toString().trim()
                                if (cellType == "s") {
                                    val idx = raw.toIntOrNull()
                                    if (idx != null && idx in sharedStrings.indices) sharedStrings[idx] else raw
                                } else {
                                    raw
                                }
                            } else {
                                ""
                            }
                            val targetIdx = cellColIndex ?: currentRow.size
                            require(targetIdx < 256 && value.length <= 65536) { "Spreadsheet row is too large" }
                            while (currentRow.size < targetIdx) {
                                currentRow.add("")
                            }
                            if (targetIdx == currentRow.size) {
                                currentRow.add(value)
                            } else {
                                currentRow[targetIdx] = value
                            }
                        }
                        "row" -> {
                            if (currentRow.any { it.isNotBlank() }) {
                                require(rows.size < 10000) { "Import exceeds 10,000 rows" }
                                rows.add(currentRow)
                            }
                        }
                    }
                }
            }
            eventType = parser.next()
        }
        return rows
    }

    /**
     * Inspects column headers and maps rows into structured expenses.
     */
    private fun parseRowsToExpenses(
        rows: List<List<String>>,
        groupDetail: GroupDetail
    ): ImportAnalysisResult {
        if (rows.isEmpty()) return ImportAnalysisResult(0, emptyList(), 0, 0.0, emptySet(), "No data found")

        val header = rows.first().map { it.trim().lowercase() }
        var descIdx = header.indexOfFirst { it.contains("desc") || it.contains("item") || it.contains("title") || it.contains("for") }
        var amountIdx = header.indexOfFirst { it.contains("amount") || it.contains("cost") || it.contains("total") || it.contains("price") }
        var payerIdx = header.indexOfFirst { it.contains("payer") || it.contains("paid by") || it.contains("who paid") || it.contains("paid") }
        var categoryIdx = header.indexOfFirst { it.contains("cat") }
        var dateIdx = header.indexOfFirst { it.contains("date") || it.contains("time") }
        var statusIdx = header.indexOfFirst { it.contains("status") }

        // If no explicit header was matched, fall back to default column index assumptions:
        // Col 0 = Date/Desc, Col 1 = Desc/Amount, etc.
        val dataStartIndex: Int
        if (descIdx == -1 && amountIdx == -1) {
            dataStartIndex = 0
            descIdx = 0
            amountIdx = 1
            payerIdx = 2
            categoryIdx = 3
        } else {
            dataStartIndex = 1
            if (descIdx == -1) descIdx = 0
            if (amountIdx == -1) amountIdx = 1
        }

        val existingExpenses = groupDetail.expenses.filter { !it.isVoided }
        val newExpenses = mutableListOf<ParsedImportExpense>()
        var skippedDuplicates = 0
        val detectedPayers = mutableSetOf<String>()
        val occurrences = mutableMapOf<String, Int>()

        for (r in dataStartIndex until rows.size) {
            val row = rows[r]
            if (row.all { it.isBlank() }) continue

            // If status is VOIDED / CANCELLED, skip
            if (statusIdx != -1 && statusIdx < row.size) {
                val statusVal = row[statusIdx].trim().uppercase()
                if (statusVal == "VOIDED" || statusVal == "CANCELLED" || statusVal == "DELETED") {
                    continue
                }
            }

            val desc = if (descIdx < row.size) row[descIdx].trim() else ""
            val rawAmount = if (amountIdx < row.size) row[amountIdx].trim()
                .removePrefix(groupDetail.group.currency).replace(Regex("[₹$€£¥\\s]"), "") else ""
            val normalizedAmount = if (rawAmount.contains('.')) rawAmount.replace(",", "") else rawAmount
            val amount = (AmountInputValidator.validate(normalizedAmount) as? AmountValidationResult.Valid)?.majorAmount ?: 0.0

            if (desc.isBlank() || !amount.isFinite() || amount <= 0.0 || amount > 1_000_000_000.0) continue

            val rawPayer = if (payerIdx != -1 && payerIdx < row.size) row[payerIdx].trim() else ""
            val resolvedPayer = if (rawPayer.isNotBlank()) rawPayer else groupDetail.group.creatorPubkey
            if (rawPayer.isNotBlank()) detectedPayers.add(rawPayer)

            val rawCategory = if (categoryIdx != -1 && categoryIdx < row.size) row[categoryIdx].trim() else "General"
            val category = ExpenseCategory.fromName(rawCategory).displayName

            val dateStr = if (dateIdx != -1 && dateIdx < row.size) row[dateIdx].trim() else ""
            var parsedTimestamp = System.currentTimeMillis()
            if (dateStr.isNotBlank()) {
                for (fmt in commonDateFormats()) {
                    try {
                        val parsed = fmt.parse(dateStr)
                        if (parsed != null) {
                            parsedTimestamp = parsed.time
                            break
                        }
                    } catch (_: Exception) {
                    }
                }
            }

            val fingerprint = com.peersplit.app.crypto.HashUtil.sha256Hex(
                "$desc|${com.peersplit.app.protocol.MoneyMath.toMinorUnits(amount)}|$resolvedPayer|$dateStr|$category"
            )
            val occurrence = occurrences[fingerprint] ?: 0
            occurrences[fingerprint] = occurrence + 1
            val importKey = "$fingerprint:$occurrence"
            val isDuplicate = existingExpenses.any { it.note.contains("[PeerSplit import:$importKey]") }

            if (isDuplicate) {
                skippedDuplicates++
            } else {
                newExpenses.add(
                    ParsedImportExpense(
                        description = desc,
                        amount = amount,
                        category = category,
                        payerName = resolvedPayer,
                        dateString = dateStr,
                        timestamp = parsedTimestamp,
                        importKey = importKey
                    )
                )
            }
        }

        if (newExpenses.isEmpty() && skippedDuplicates == 0) {
            return ImportAnalysisResult(0, emptyList(), 0, 0.0, emptySet(), "No valid expenses found in file.")
        }

        val totalAmount = newExpenses.sumOf { it.amount }
        return ImportAnalysisResult(
            totalFound = newExpenses.size + skippedDuplicates,
            newExpenses = newExpenses,
            skippedDuplicates = skippedDuplicates,
            totalAmount = totalAmount,
            detectedPayers = detectedPayers
        )
    }
}
