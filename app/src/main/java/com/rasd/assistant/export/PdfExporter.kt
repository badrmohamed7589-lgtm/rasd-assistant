package com.rasd.assistant.export

import android.graphics.Canvas
import android.graphics.Color
import android.graphics.Paint
import android.graphics.RectF
import android.graphics.Typeface
import android.graphics.pdf.PdfDocument
import com.rasd.assistant.domain.GradeState
import java.io.ByteArrayOutputStream
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale
import kotlin.math.abs

/**
 * تصدير PDF عبر PdfDocument وCanvas المدمجين في أندرويد، بلا مكتبات.
 *
 * الخط: خط النظام الافتراضي (لا خط مضمّن بعد)؛ محرك نصوص أندرويد
 * (minikin) يشكّل الحروف العربية ويعالج الاتجاه داخل السطر الواحد عند
 * Canvas.drawText، بينما ترتيب الأعمدة RTL هنا يدوي: أول عمود منطقي
 * (م) في أقصى اليمين، ثم الاسم، ثم الأسابيع، ثم المجاميع يسارًا.
 * قياس النص بـ Paint.measureText وبتر الأسماء الطويلة بعلامة حذف.
 */
object PdfExporter {

    // A4 بالنقاط (1/72 بوصة)
    private const val A4_LONG = 842
    private const val A4_SHORT = 595
    private const val MARGIN = 36f
    private const val ROW_HEIGHT = 20f
    private const val HEADER_ROW_HEIGHT = 32f

    /**
     * كشف فصل أفقي A4: رأس مدرسة/فصل/فترة، جدول بعمود لكل أسبوع في
     * [ClassExportData.allowedWeeks]، ترقيم صفحات. درجات خارج القائمة
     * مستبعدة، والمتوسط ÷المقسوم عليه الفعلي مقربًا للعرض، واليدوي
     * منه مميز بـ«*» مع حاشية أسفل كل صفحة فيها متوسط يدوي بالكشف.
     *
     * عروض الأعمدة تتكيف مع عدد الأسابيع N حتى لا يفيض الجدول عن A4:
     * الثوابت م=26 والمجاميع=196، ومساحة الأسابيع الأصلية 408
     * (12×34 عند الافتراضي). عند N≤12 يبقى عمود الأسبوع 34 ويأخذ عمود
     * الاسم الفائض؛ عند N>12 يصغر عمود الأسبوع إلى 408÷N (20 أسبوعًا
     * ← 20.4pt، 52 ← ~7.8pt) فتُلفّ الرؤوس وتُبتر عند الحاجة بدل الفيض.
     * عند أعداد قصوى تصبح الأعمدة ضيقة جدًا عمليًا، لكن التخطيط لا ينكسر.
     */
    fun exportClassPdf(
        data: ClassExportData,
        exportedAtMillis: Long = System.currentTimeMillis()
    ): ByteArray {
        val pageWidth = A4_LONG
        val pageHeight = A4_SHORT
        val contentWidth = pageWidth - 2 * MARGIN
        val weekCount = data.allowedWeeks.size
        val summaryWidths = floatArrayOf(44f, 52f, 56f, 44f)
        val weekArea = contentWidth - 26f - summaryWidths.sum() - 140f // 408 عند A4
        val weekWidth = minOf(34f, weekArea / weekCount)
        val nameWidth = contentWidth - 26f - summaryWidths.sum() - weekWidth * weekCount
        // عروض الأعمدة بالترتيب المنطقي، ومجموعها = عرض المحتوى دائمًا
        val columnWidths = floatArrayOf(26f, nameWidth) +
            FloatArray(weekCount) { weekWidth } +
            summaryWidths
        check(abs(columnWidths.sum() - contentWidth) < 0.5f) {
            "مجموع عروض الأعمدة لا يساوي عرض الصفحة"
        }

        val headerBlockHeight = 64f
        val tableTop = MARGIN + headerBlockHeight
        val footerHeight = 28f
        val rowsPerPage = ((pageHeight - tableTop - HEADER_ROW_HEIGHT - footerHeight - MARGIN)
            / ROW_HEIGHT).toInt().coerceAtLeast(1)
        val pageCount = maxOf(1, (data.students.size + rowsPerPage - 1) / rowsPerPage)

        val document = PdfDocument()
        try {
            for (pageIndex in 0 until pageCount) {
                val page = document.startPage(
                    PdfDocument.PageInfo.Builder(pageWidth, pageHeight, pageIndex + 1).create()
                )
                val canvas = page.canvas
                drawClassHeader(canvas, data, pageWidth)
                var y = tableTop
                drawRow(canvas, ExportFormat.classHeaders(data.allowedWeeks, data.divisor),
                    columnWidths, y, HEADER_ROW_HEIGHT, isHeader = true)
                y += HEADER_ROW_HEIGHT
                val from = pageIndex * rowsPerPage
                val to = minOf(from + rowsPerPage, data.students.size)
                if (data.students.isEmpty()) {
                    drawCenteredText(canvas, "لا يوجد طلاب في هذا الفصل بعد",
                        pageWidth / 2f, y + ROW_HEIGHT, textPaint(11f))
                }
                for (i in from until to) {
                    val student = data.students[i]
                    val result = student.averageOver(data.allowedWeeks, data.divisor)
                    val cells = listOf((i + 1).toString(), student.name) +
                        data.allowedWeeks.map { ExportFormat.cellSymbol(student.gradeOf(it)) } +
                        listOf(
                            ExportFormat.sum(result.sum),
                            ExportFormat.average(
                                result.average, data.rounding,
                                data.averageOverrides[student.id]
                            ),
                            ExportFormat.observedAverage(result, data.rounding),
                            result.absentCount.toString()
                        )
                    drawRow(canvas, cells, columnWidths, y, ROW_HEIGHT,
                        isHeader = false, shaded = (i - from) % 2 == 1,
                        absentColumns = data.allowedWeeks.indices
                            .filter { student.gradeOf(data.allowedWeeks[it]) is GradeState.Absent }
                            .map { it + 2 }.toSet())
                    y += ROW_HEIGHT
                }
                if (data.hasAverageOverrides) {
                    // حاشية فوق التذييل، تحت آخر صف ممكن في الصفحة
                    drawRightAlignedText(
                        canvas, ExportFormat.AVERAGE_OVERRIDE_FOOTNOTE,
                        pageWidth - MARGIN, pageHeight - MARGIN - 10f,
                        textPaint(8.5f).apply { color = Color.DKGRAY }
                    )
                }
                drawFooter(canvas, pageIndex + 1, pageCount, exportedAtMillis, pageWidth, pageHeight)
                document.finishPage(page)
            }
            val out = ByteArrayOutputStream()
            document.writeTo(out)
            return out.toByteArray()
        } finally {
            document.close()
        }
    }

    /** تقرير طالب عمودي A4 في صفحة واحدة: بيانات، أسابيع، ملخص. */
    fun exportStudentPdf(
        data: ClassExportData,
        student: StudentExportData,
        exportedAtMillis: Long = System.currentTimeMillis()
    ): ByteArray {
        val pageWidth = A4_SHORT
        val pageHeight = A4_LONG
        val result = student.averageOver(data.allowedWeeks, data.divisor)
        val override = data.averageOverrides[student.id]
        val document = PdfDocument()
        try {
            val page = document.startPage(
                PdfDocument.PageInfo.Builder(pageWidth, pageHeight, 1).create()
            )
            val canvas = page.canvas
            val right = pageWidth - MARGIN
            var y = MARGIN + 20f
            drawCenteredText(canvas, "تقرير طالب", pageWidth / 2f, y, textPaint(16f, bold = true))
            y += 30f
            val info = mutableListOf(
                "الاسم: ${student.name}",
                "الفصل: ${data.className}"
            )
            if (data.schoolName.isNotBlank()) info += "المدرسة: ${data.schoolName}"
            if (data.periodLabel.isNotBlank()) info += "الفترة: ${data.periodLabel}"
            info += "النهاية العظمى: ${ExportFormat.maxScore(data.maxScore)}"
            for (line in info) {
                drawRightAlignedText(canvas, line, right, y, textPaint(12f))
                y += 22f
            }
            y += 10f
            // جدول الأسبوع/الدرجة في المنتصف، عمود الأسبوع يمينًا (RTL)
            val tableWidth = 320f
            val tableRight = (pageWidth + tableWidth) / 2f
            val widths = floatArrayOf(170f, 150f)
            drawRow(canvas, listOf("الأسبوع", "الدرجة"), widths, y, HEADER_ROW_HEIGHT,
                isHeader = true, rightEdge = tableRight)
            y += HEADER_ROW_HEIGHT
            // ارتفاع صف الأسبوع يتكيف مع عدد الأسابيع حتى يبقى التقرير
            // صفحة واحدة: 20pt عند الافتراضي، ويصغر عند قوائم أطول
            // (بحد أدنى 9pt؛ عند أعداد قصوى كـ52 يزدحم الجدول ولا يفيض).
            val summaryHeight = 16f + (if (override != null) 5 else 4) * 24f
            val availableForWeeks = pageHeight - MARGIN - 28f - y - summaryHeight
            val weekRowHeight = minOf(
                ROW_HEIGHT,
                (availableForWeeks / data.allowedWeeks.size).coerceAtLeast(9f)
            )
            for ((index, week) in data.allowedWeeks.withIndex()) {
                val state = student.gradeOf(week)
                drawRow(
                    canvas,
                    listOf("أسبوع $week", ExportFormat.cellSymbol(state)),
                    widths, y, weekRowHeight,
                    isHeader = false, shaded = index % 2 == 1, rightEdge = tableRight,
                    absentColumns = if (state is GradeState.Absent) setOf(1) else emptySet()
                )
                y += weekRowHeight
            }
            y += 16f
            val summary = mutableListOf(
                "المجموع: ${ExportFormat.sum(result.sum)}",
                "${ExportFormat.averageLabel(data.allowedWeeks, data.divisor)}: " +
                    ExportFormat.average(result.average, data.rounding, override)
            )
            if (override != null) summary += ExportFormat.AVERAGE_OVERRIDE_FOOTNOTE
            summary += listOf(
                "المتوسط المرصود: " +
                    ExportFormat.observedAverage(result, data.rounding),
                "عدد الغياب: ${result.absentCount}"
            )
            for (line in summary) {
                drawRightAlignedText(canvas, line, right, y, textPaint(12f, bold = true))
                y += 24f
            }
            drawFooter(canvas, 1, 1, exportedAtMillis, pageWidth, pageHeight)
            document.finishPage(page)
            val out = ByteArrayOutputStream()
            document.writeTo(out)
            return out.toByteArray()
        } finally {
            document.close()
        }
    }

    // ---- الرسم ----

    private fun drawClassHeader(canvas: Canvas, data: ClassExportData, pageWidth: Int) {
        var y = MARGIN + 18f
        val title = if (data.schoolName.isNotBlank()) data.schoolName else "كشف درجات"
        drawCenteredText(canvas, title, pageWidth / 2f, y, textPaint(16f, bold = true))
        y += 24f
        val parts = mutableListOf("الفصل: ${data.className}")
        if (data.periodLabel.isNotBlank()) parts += data.periodLabel
        parts += "النهاية العظمى: ${ExportFormat.maxScore(data.maxScore)}"
        drawCenteredText(canvas, parts.joinToString("  •  "), pageWidth / 2f, y, textPaint(11f))
        y += 12f
        val linePaint = Paint().apply { color = Color.DKGRAY; strokeWidth = 1f }
        canvas.drawLine(MARGIN, y, pageWidth - MARGIN, y, linePaint)
    }

    private fun drawFooter(
        canvas: Canvas, page: Int, pageCount: Int,
        exportedAtMillis: Long, pageWidth: Int, pageHeight: Int
    ) {
        val paint = textPaint(9f).apply { color = Color.DKGRAY }
        drawCenteredText(canvas, "صفحة $page من $pageCount",
            pageWidth / 2f, pageHeight - MARGIN + 6f, paint)
        val date = SimpleDateFormat("yyyy-MM-dd", Locale.US).format(Date(exportedAtMillis))
        drawRightAlignedText(canvas, date, pageWidth - MARGIN, pageHeight - MARGIN + 6f, paint)
    }

    /**
     * صف جدول RTL: الأعمدة بالترتيب المنطقي تُرسم من اليمين لليسار.
     * عمود الاسم (الثاني في كشف الفصل) يُحاذى يمينًا، والباقي توسيط.
     */
    private fun drawRow(
        canvas: Canvas,
        cells: List<String>,
        columnWidths: FloatArray,
        top: Float,
        height: Float,
        isHeader: Boolean,
        shaded: Boolean = false,
        rightEdge: Float = A4_LONG - MARGIN,
        absentColumns: Set<Int> = emptySet()
    ) {
        val fillPaint = Paint().apply {
            style = Paint.Style.FILL
            color = when {
                isHeader -> Color.rgb(31, 78, 121)
                shaded -> Color.rgb(242, 245, 248)
                else -> Color.WHITE
            }
        }
        val borderPaint = Paint().apply {
            style = Paint.Style.STROKE
            color = Color.rgb(176, 176, 176)
            strokeWidth = 0.7f
        }
        var right = rightEdge
        for (i in cells.indices) {
            val width = columnWidths[i]
            val left = right - width
            val rect = RectF(left, top, right, top + height)
            canvas.drawRect(rect, fillPaint)
            canvas.drawRect(rect, borderPaint)
            val paint = when {
                isHeader -> textPaint(9.5f, bold = true).apply { color = Color.WHITE }
                i in absentColumns -> textPaint(10f, bold = true)
                    .apply { color = Color.rgb(183, 28, 28) }
                cells[i] == "—" -> textPaint(10f).apply { color = Color.GRAY }
                else -> textPaint(10f)
            }
            // الاسم يُحاذى يمينًا داخل خليته، وكل ما عداه في المنتصف
            val isNameColumn = !isHeader && cells.size > 2 && i == 1
            if (isNameColumn) {
                drawRightAlignedText(canvas, cells[i], right - 6f,
                    baselineFor(top, height, paint), paint, maxWidth = width - 12f)
            } else {
                drawWrappedCentered(canvas, cells[i], (left + right) / 2f,
                    top, height, paint, maxWidth = width - 6f)
            }
            right = left
        }
    }

    /** نص موّسط أفقيًا، يُلفّ على سطرين كحد أقصى داخل الخلية (لرؤوس الأعمدة). */
    private fun drawWrappedCentered(
        canvas: Canvas, text: String, centerX: Float,
        top: Float, height: Float, paint: Paint, maxWidth: Float
    ) {
        val lines = wrapText(text, paint, maxWidth, maxLines = 2)
        val lineHeight = paint.textSize + 2f
        val blockHeight = lineHeight * lines.size
        var baseline = top + (height - blockHeight) / 2f - paint.fontMetrics.ascent
        for (line in lines) {
            drawCenteredText(canvas, line, centerX, baseline, paint)
            baseline += lineHeight
        }
    }

    private fun wrapText(text: String, paint: Paint, maxWidth: Float, maxLines: Int): List<String> {
        if (paint.measureText(text) <= maxWidth) return listOf(text)
        val lines = mutableListOf<String>()
        var current = ""
        for (word in text.split(" ")) {
            val candidate = if (current.isEmpty()) word else "$current $word"
            if (paint.measureText(candidate) <= maxWidth || current.isEmpty()) {
                current = candidate
            } else {
                lines += current
                current = word
                if (lines.size == maxLines - 1) break
            }
        }
        // ما تبقى من كلمات بعد كسر اللف يلتحق بالسطر الأخير ثم يُبتر عند الحاجة
        val consumedWords = lines.joinToString(" ").split(" ").filter { it.isNotEmpty() }.size
        val rest = text.split(" ").drop(consumedWords).joinToString(" ")
        lines += ellipsize(rest.ifEmpty { current }, paint, maxWidth)
        return lines.take(maxLines)
    }

    /** بتر نص بعلامة حذف حتى يناسب العرض، بقياس فعلي لا بعدد حروف. */
    private fun ellipsize(text: String, paint: Paint, maxWidth: Float): String {
        if (paint.measureText(text) <= maxWidth) return text
        val ellipsis = "…"
        val fit = paint.breakText(text, true, maxWidth - paint.measureText(ellipsis), null)
        return text.take(fit.coerceAtLeast(0)).trimEnd() + ellipsis
    }

    private fun drawCenteredText(
        canvas: Canvas, text: String, centerX: Float, baseline: Float, paint: Paint
    ) {
        val width = paint.measureText(text)
        canvas.drawText(text, centerX - width / 2f, baseline, paint)
    }

    private fun drawRightAlignedText(
        canvas: Canvas, text: String, right: Float, baseline: Float,
        paint: Paint, maxWidth: Float = Float.MAX_VALUE
    ) {
        val shown = if (maxWidth == Float.MAX_VALUE) text else ellipsize(text, paint, maxWidth)
        canvas.drawText(shown, right - paint.measureText(shown), baseline, paint)
    }

    private fun baselineFor(top: Float, height: Float, paint: Paint): Float {
        val metrics = paint.fontMetrics
        return top + height / 2f - (metrics.ascent + metrics.descent) / 2f
    }

    private fun textPaint(size: Float, bold: Boolean = false): Paint = Paint().apply {
        isAntiAlias = true
        textSize = size
        color = Color.BLACK
        typeface = if (bold) Typeface.create(Typeface.DEFAULT, Typeface.BOLD)
            else Typeface.DEFAULT
    }
}
