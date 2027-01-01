package com.rasd.assistant.export

import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

/**
 * تصدير CSV عربي يفتح في Excel مباشرة: UTF-8 مع BOM، فواصل أسطر CRLF،
 * واقتباس قياسي RFC 4180. نقي تمامًا (بلا أندرويد) وقابل لاختبار الوحدة.
 */
object CsvExporter {

    /** علامة BOM التي تجعل Excel يقرأ العربية UTF-8 بدل ترميز محلي مشوّه. */
    private val BOM = byteArrayOf(0xEF.toByte(), 0xBB.toByte(), 0xBF.toByte())

    /**
     * كشف فصل أفقي: صف لكل طالب بترتيب الكشف، ولكل أسبوع في
     * [ClassExportData.allowedWeeks] أربعة أعمدة بنفس مربعات السجل
     * (تقييم/واجب/مواظبة/مجموع). درجات خارج القائمة مستبعدة أعمدةً
     * ومتوسطًا، والمتوسط ÷المقسوم عليه الفعلي وبالتقريب المختار،
     * واليدوي منه مميز بـ«*» مع حاشية أسفل الكشف.
     */
    fun exportClassCsv(data: ClassExportData): ByteArray {
        val rows = mutableListOf(
            ExportFormat.classHeaders(data.allowedWeeks, data.divisor)
        )
        data.students.forEachIndexed { index, student ->
            val result = student.averageOver(data.allowedWeeks, data.divisor)
            rows += listOf((index + 1).toString(), student.name) +
                data.allowedWeeks.flatMap { ExportFormat.weekCells(student.weekGradeOf(it)) } +
                listOf(
                    ExportFormat.sum(result.sum),
                    ExportFormat.average(
                        result.average, data.rounding,
                        data.averageOverrides[student.id]
                    ),
                    ExportFormat.observedAverage(result, data.rounding),
                    result.absentCount.toString()
                )
        }
        if (data.hasAverageOverrides) {
            rows += listOf(ExportFormat.AVERAGE_OVERRIDE_FOOTNOTE)
        }
        if (data.hasLegacyTotals) {
            rows += listOf(ExportFormat.LEGACY_TOTAL_FOOTNOTE)
        }
        return toCsvBytes(rows)
    }

    /** تقرير طالب عمودي: بيانات تعريفية ثم صف لكل أسبوع بخاناته ثم الملخص. */
    fun exportStudentCsv(data: ClassExportData, student: StudentExportData): ByteArray {
        val result = student.averageOver(data.allowedWeeks, data.divisor)
        val override = data.averageOverrides[student.id]
        val rows = mutableListOf<List<String>>()
        rows += listOf("الاسم", student.name)
        rows += listOf("الفصل", data.className)
        if (data.schoolName.isNotBlank()) rows += listOf("المدرسة", data.schoolName)
        if (data.periodLabel.isNotBlank()) rows += listOf("الفترة", data.periodLabel)
        rows += listOf("النهاية العظمى", ExportFormat.maxScore(data.maxScore))
        rows.add(emptyList())
        rows += ExportFormat.studentWeekHeaders()
        for (week in data.allowedWeeks) {
            rows += listOf("أسبوع $week") +
                ExportFormat.weekCells(student.weekGradeOf(week))
        }
        rows.add(emptyList())
        rows += listOf("المجموع الكلي", ExportFormat.sum(result.sum))
        rows += listOf(
            ExportFormat.averageLabel(data.allowedWeeks, data.divisor),
            ExportFormat.average(result.average, data.rounding, override)
        )
        if (override != null) {
            rows += listOf(ExportFormat.AVERAGE_OVERRIDE_FOOTNOTE)
        }
        rows += listOf(
            "المتوسط المرصود",
            ExportFormat.observedAverage(result, data.rounding)
        )
        rows += listOf("عدد الغياب", result.absentCount.toString())
        rows += listOf("أسابيع مرصودة", result.observedCount.toString())
        return toCsvBytes(rows)
    }

    /** سجل التعديلات مرتبًا كما يصل؛ الترتيب الزمني مسؤولية المستدعي. */
    fun exportEditLogCsv(logs: List<EditLogExportData>): ByteArray {
        val rows = mutableListOf(
            listOf("الوقت", "الإجراء", "الفصل", "الطالب", "الأسبوع", "الخانة", "القيمة القديمة", "القيمة الجديدة", "المصدر")
        )
        for (log in logs) {
            rows += listOf(
                formatTimestamp(log.timestampMillis),
                log.action,
                log.className,
                log.studentName,
                log.week?.toString() ?: "—",
                log.component.ifBlank { "—" },
                log.oldValue.ifBlank { "—" },
                log.newValue.ifBlank { "—" },
                log.source
            )
        }
        return toCsvBytes(rows)
    }

    /** وقت بصيغة ثابتة قابلة للفرز، بأرقام غربية. */
    internal fun formatTimestamp(millis: Long): String =
        SimpleDateFormat("yyyy-MM-dd HH:mm", Locale.US).format(Date(millis))

    private fun toCsvBytes(rows: List<List<String>>): ByteArray {
        val text = rows.joinToString(separator = "\r\n") { row ->
            row.joinToString(separator = ",") { escapeCell(it) }
        } + "\r\n"
        return BOM + text.toByteArray(Charsets.UTF_8)
    }

    /**
     * اقتباس الخلية عند الحاجة، مع حماية من حقن الصيغ: خلية نصية تبدأ
     * بـ = أو + أو - أو @ تُسبق بفاصلة عليا حتى لا ينفّذها Excel كصيغة.
     */
    internal fun escapeCell(raw: String): String {
        var value = raw
        if (value.isNotEmpty() && value[0] in "=+-@\t\r") value = "'$value"
        val needsQuote = value.any { it == ',' || it == '"' || it == '\n' || it == '\r' }
        return if (needsQuote) "\"" + value.replace("\"", "\"\"") + "\"" else value
    }
}
