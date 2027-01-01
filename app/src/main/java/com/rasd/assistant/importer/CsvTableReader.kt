package com.rasd.assistant.importer

import java.nio.ByteBuffer
import java.nio.charset.Charset
import java.nio.charset.CodingErrorAction

/** صف خام من ملف: رقم الصف الأصلي (يبدأ من 1) وخلاياه نصوصًا مقصوصة الطرفين. */
internal data class RawRow(val number: Int, val cells: List<String>) {
    val isBlank: Boolean get() = cells.all { it.isEmpty() }
    fun cell(index: Int): String = cells.getOrElse(index) { "" }
}

/** جدول خام موحّد يخرج من قارئ CSV أو XLSX قبل كشف الأعمدة والتحقق. */
internal data class RawTable(
    val rows: List<RawRow>,
    val sheetName: String? = null,
    val sheetNames: List<String> = emptyList(),
    val delimiter: Char? = null,
    val encodingName: String? = null,
    val warnings: List<ImportIssue> = emptyList()
)

/** خطأ قاتل في قراءة الملف، برسالة عربية جاهزة للعرض في المعاينة. */
internal class ImportReadException(
    val code: ImportIssueCode,
    val messageAr: String
) : Exception(messageAr)

/**
 * قارئ CSV أوفلاين بلا مكتبات:
 * - UTF-8 مع BOM أو بدونه، وتراجع إلى windows-1256 إن لم يكن الملف
 *   UTF-8 صالحًا (شائع في CSV العربي المصدّر من Excel على ويندوز).
 * - كشف الفاصل بين ',' و';' وtab من خارج علامات الاقتباس.
 * - اقتباس RFC 4180: فاصلة/سطر جديد داخل "..." و"" لعلامة اقتباس.
 * الأرقام العربية/الهندية تبقى نصًا هنا وتُفسَّر في طبقة التحقق.
 */
internal object CsvTableReader {

    private val BOM = byteArrayOf(0xEF.toByte(), 0xBB.toByte(), 0xBF.toByte())
    private val CANDIDATE_DELIMITERS = listOf(',', ';', '\t')

    fun read(bytes: ByteArray, options: ImportOptions): RawTable {
        val (text, encoding) = decode(bytes)
        val delimiter = options.csvDelimiter ?: detectDelimiter(text)
        val records = parseRecords(text, delimiter, options.maxDataRows + MAX_HEADER_SCAN_ROWS + 2)
        val rows = records.mapIndexed { index, cells ->
            RawRow(
                number = index + 1,
                cells = cells.take(options.maxColumns).map { it.trimCell() }
            )
        }
        return RawTable(rows = rows, delimiter = delimiter, encodingName = encoding)
    }

    /** قصّ المسافات الطرفية بأنواعها (منها NBSP) دون مساس بداخل النص. */
    private fun String.trimCell(): String =
        trim { it.isWhitespace() || it == '\u00A0' || it == '\uFEFF' }

    private fun decode(bytes: ByteArray): Pair<String, String> {
        val body = if (bytes.size >= BOM.size &&
            bytes[0] == BOM[0] && bytes[1] == BOM[1] && bytes[2] == BOM[2]
        ) {
            bytes.copyOfRange(BOM.size, bytes.size)
        } else {
            bytes
        }
        // UTF-16 بعلامة BOM يصدّره Excel أحيانًا باسم «Unicode text».
        if (body.size >= 2 && body[0] == 0xFF.toByte() && body[1] == 0xFE.toByte()) {
            return String(body, Charset.forName("UTF-16LE")).removePrefix("\uFEFF") to "UTF-16LE"
        }
        if (body.size >= 2 && body[0] == 0xFE.toByte() && body[1] == 0xFF.toByte()) {
            return String(body, Charset.forName("UTF-16BE")).removePrefix("\uFEFF") to "UTF-16BE"
        }
        val strictUtf8 = try {
            Charsets.UTF_8.newDecoder()
                .onMalformedInput(CodingErrorAction.REPORT)
                .onUnmappableCharacter(CodingErrorAction.REPORT)
                .decode(ByteBuffer.wrap(body))
                .toString()
        } catch (e: Exception) {
            null
        }
        if (strictUtf8 != null) {
            return strictUtf8.removePrefix("\uFEFF") to "UTF-8"
        }
        // ليس UTF-8 صالحًا: الأرجح windows-1256 العربي من Excel ويندوز.
        val arabic1256 = try {
            Charset.forName("windows-1256")
        } catch (e: Exception) {
            null
        }
        return if (arabic1256 != null) {
            String(body, arabic1256).removePrefix("\uFEFF") to "windows-1256"
        } else {
            String(body, Charsets.UTF_8).removePrefix("\uFEFF") to "UTF-8"
        }
    }

    /**
     * اختيار الفاصل الأقوى: أكثر فاصل يتكرر خارج الاقتباس في أول
     * أسطر غير فارغة، مع تفضيل الفاصل الحاضر في أسطر أكثر عند التعادل.
     */
    private fun detectDelimiter(text: String): Char {
        val sampleLines = text.lineSequence()
            .filter { it.isNotBlank() }
            .take(10)
            .toList()
        if (sampleLines.isEmpty()) return ','
        var best = ','
        var bestScore = -1
        for (candidate in CANDIDATE_DELIMITERS) {
            var total = 0
            var linesWith = 0
            for (line in sampleLines) {
                val count = countOutsideQuotes(line, candidate)
                total += count
                if (count > 0) linesWith++
            }
            // الحضور في أسطر أكثر أهم من تكرار كثيف في سطر واحد.
            val score = linesWith * 1000 + total
            if (score > bestScore) {
                bestScore = score
                best = candidate
            }
        }
        return best
    }

    private fun countOutsideQuotes(line: String, delimiter: Char): Int {
        var count = 0
        var inQuotes = false
        var i = 0
        while (i < line.length) {
            val c = line[i]
            when {
                c == '"' && inQuotes && i + 1 < line.length && line[i + 1] == '"' -> i++
                c == '"' -> inQuotes = !inQuotes
                c == delimiter && !inQuotes -> count++
            }
            i++
        }
        return count
    }

    /**
     * تحليل سجلات CSV بآلة حالة واحدة: اقتباس، فاصل، ونهايات أسطر
     * CRLF/LF/CR. يتوقف بعد [maxRecords] سجلًا حمايةً من ملف ضخم.
     */
    private fun parseRecords(text: String, delimiter: Char, maxRecords: Int): List<List<String>> {
        val records = mutableListOf<List<String>>()
        var record = mutableListOf<String>()
        val cell = StringBuilder()
        var inQuotes = false
        var cellStarted = false
        var i = 0

        fun endCell() {
            record += cell.toString()
            cell.setLength(0)
            cellStarted = false
        }

        fun endRecord() {
            endCell()
            records += record
            record = mutableListOf()
        }

        while (i < text.length && records.size < maxRecords) {
            val c = text[i]
            when {
                inQuotes -> when {
                    c == '"' && i + 1 < text.length && text[i + 1] == '"' -> {
                        cell.append('"')
                        i++
                    }
                    c == '"' -> inQuotes = false
                    else -> cell.append(c)
                }
                c == '"' && !cellStarted && cell.isEmpty() -> {
                    inQuotes = true
                    cellStarted = true
                }
                c == delimiter -> endCell()
                c == '\r' || c == '\n' -> {
                    if (c == '\r' && i + 1 < text.length && text[i + 1] == '\n') i++
                    endRecord()
                }
                else -> {
                    cell.append(c)
                    cellStarted = true
                }
            }
            i++
        }
        // سجل أخير بلا نهاية سطر.
        if (records.size < maxRecords && (cellStarted || cell.isNotEmpty() || record.isNotEmpty())) {
            endRecord()
        }
        return records
    }

    /** أسطر مسموحة قبل/حول العناوين فوق حد صفوف البيانات. */
    const val MAX_HEADER_SCAN_ROWS: Int = 20
}
