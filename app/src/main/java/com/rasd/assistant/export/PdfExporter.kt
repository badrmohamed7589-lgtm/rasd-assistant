package com.rasd.assistant.export

import android.graphics.Canvas
import android.graphics.Color
import android.graphics.Paint
import android.graphics.RectF
import android.graphics.Typeface
import android.graphics.pdf.PdfDocument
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
     * كشف فصل أفقي A4: رأس مدرسة/فصل/فترة ووسيلة إيضاح الخانات، جدول
     * لكل أسبوع فيه أربعة مربعات بنفس سجل الرصد (تقييم/واجب/مواظبة/
     * مجموع، مختصرة ت/و/م/مج في الرأس)، ترقيم صفحات. درجات خارج
     * [ClassExportData.allowedWeeks] مستبعدة، والمتوسط ÷المقسوم عليه
     * الفعلي مقربًا للعرض، واليدوي منه مميز بـ«*» مع حاشية، والمجموع
     * القديم بلا خانات شرطات في خاناته وقيمته في مربع المجموع مع حاشية.
     *
     * عروض الأعمدة تتكيف مع عدد الأسابيع N حتى لا يفيض الجدول عن A4:
     * م=22 والمجاميع=186 والاسم 110 على الأقل، ومساحة الأسابيع الباقية
     * (452 عند A4) تُقسم على N ثم كل أسبوع على مربعاته الأربعة
     * (12 أسبوعًا ← ~37.7pt للأسبوع و~9.4pt للمربع، بخط يصغر ليناسب).
     * عند N كبير تصغر المربعات والخط بدل الفيض؛ التخطيط لا ينكسر.
     */
    fun exportClassPdf(
        data: ClassExportData,
        exportedAtMillis: Long = System.currentTimeMillis()
    ): ByteArray {
        val pageWidth = A4_LONG
        val pageHeight = A4_SHORT
        val contentWidth = pageWidth - 2 * MARGIN
        val weekCount = data.allowedWeeks.size
        val summaryWidths = floatArrayOf(42f, 50f, 54f, 40f)
        val weekArea = contentWidth - 22f - summaryWidths.sum() - 110f // 452 عند A4
        val weekWidth = minOf(44f, weekArea / weekCount)
        val nameWidth = contentWidth - 22f - summaryWidths.sum() - weekWidth * weekCount
        // مربعات الأسبوع: التقييم والمجموع أعرض قليلًا لقيمهما الأكبر
        val subWidths = floatArrayOf(0.27f, 0.23f, 0.23f, 0.27f)
            .map { it * weekWidth }.toFloatArray()
        // عروض أعمدة صف البيانات بالترتيب المنطقي، ومجموعها = عرض المحتوى
        val columnWidths = floatArrayOf(22f, nameWidth) +
            FloatArray(weekCount * 4) { subWidths[it % 4] } +
            summaryWidths
        check(abs(columnWidths.sum() - contentWidth) < 0.5f) {
            "مجموع عروض الأعمدة لا يساوي عرض الصفحة"
        }
        val headerRowHeight = 18f
        val headerBlockHeight = 80f
        val tableTop = MARGIN + headerBlockHeight
        val footerHeight = 28f
        val rowsPerPage = ((pageHeight - tableTop - headerRowHeight * 2 - footerHeight - MARGIN)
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
                // صف رأس أول: الأسبوع ممتدًا فوق مربعاته الأربعة
                drawRow(
                    canvas,
                    listOf("م", "الاسم") +
                        data.allowedWeeks.map { "أسبوع $it" } +
                        listOf(
                            "المجموع الكلي",
                            ExportFormat.averageLabel(data.allowedWeeks, data.divisor),
                            "المتوسط المرصود", "عدد الغياب"
                        ),
                    floatArrayOf(22f, nameWidth) +
                        FloatArray(weekCount) { weekWidth } + summaryWidths,
                    y, headerRowHeight, isHeader = true
                )
                y += headerRowHeight
                // صف رأس ثانٍ: مختصرات الخانات تحت كل أسبوع
                drawRow(
                    canvas,
                    listOf("", "") +
                        data.allowedWeeks.flatMap { listOf("ت", "و", "م", "مج") } +
                        listOf("", "", "", ""),
                    columnWidths, y, headerRowHeight, isHeader = true
                )
                y += headerRowHeight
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
                        data.allowedWeeks.flatMap {
                            ExportFormat.weekCells(student.weekGradeOf(it))
                        } +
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
                            .filter { student.weekGradeOf(data.allowedWeeks[it]).isAbsent }
                            .flatMap { idx -> (0..3).map { 2 + idx * 4 + it } }.toSet())
                    y += ROW_HEIGHT
                }
                // حاشيتا المتوسط اليدوي والمجموع القديم فوق التذييل
                var footnoteY = pageHeight - MARGIN - 10f
                if (data.hasLegacyTotals) {
                    drawRightAlignedText(
                        canvas, ExportFormat.LEGACY_TOTAL_FOOTNOTE,
                        pageWidth - MARGIN, footnoteY,
                        textPaint(8.5f).apply { color = Color.DKGRAY }
                    )
                    footnoteY -= 13f
                }
                if (data.hasAverageOverrides) {
                    drawRightAlignedText(
                        canvas, ExportFormat.AVERAGE_OVERRIDE_FOOTNOTE,
                        pageWidth - MARGIN, footnoteY,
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
            // جدول الأسبوع وخاناته الأربع في المنتصف، عمود الأسبوع يمينًا (RTL)
            val tableWidth = 470f
            val tableRight = (pageWidth + tableWidth) / 2f
            val widths = floatArrayOf(110f, 95f, 85f, 95f, 85f)
            drawRow(canvas, ExportFormat.studentWeekHeaders(), widths, y, HEADER_ROW_HEIGHT,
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
                val weekGrade = student.weekGradeOf(week)
                drawRow(
                    canvas,
                    listOf("أسبوع $week") + ExportFormat.weekCells(weekGrade),
                    widths, y, weekRowHeight,
                    isHeader = false, shaded = index % 2 == 1, rightEdge = tableRight,
                    absentColumns = if (weekGrade.isAbsent) setOf(1, 2, 3, 4)
                    else emptySet()
                )
                y += weekRowHeight
            }
            y += 16f
            val summary = mutableListOf(
                "المجموع الكلي: ${ExportFormat.sum(result.sum)}",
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
        y += 18f
        drawCenteredText(
            canvas,
            "لكل أسبوع: ت = تقييم أسبوعي (20)  •  و = كراس واجب (10)  •  " +
                "م = مواظبة وسلوك (10)  •  مج = مجموع (40)",
            pageWidth / 2f, y, textPaint(9.5f).apply { color = Color.DKGRAY }
        )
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
            // مربعات الخانات ضيقة: الخط يصغر حتى تناسب القيمة خليتها
            // بدل بترها (19.5 في مربع ~9pt)، بحد أدنى مقروء.
            if (!isHeader && width < 30f) {
                while (paint.textSize > 4.5f &&
                    paint.measureText(cells[i]) > width - 2f
                ) {
                    paint.textSize -= 0.5f
                }
            }
            // الاسم يُحاذى يمينًا داخل خليته، وكل ما عداه في المنتصف
            val isNameColumn = !isHeader && cells.size > 6 && i == 1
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
